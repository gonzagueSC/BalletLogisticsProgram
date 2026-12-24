package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.FormsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Scholarships (staff with Finances): a fund is a dollar budget for a period; an award gives one student a percent off
 * each tuition charge, or a fixed amount off each charge, from a fund, optionally capped in total. An award comes off
 * the tuition run (after the student's own discount) for every cycle that starts within its dates, once its contract
 * is signed: the fund's contract is one of the studio's forms meant for scholarship families, signed in the portal like
 * any form, or marked signed on paper. Tuition stays on the books at its price; each scholarship is its own credit, to
 * the "Scholarships given" account. Going over a fund's budget is allowed after the director confirms it.
 * An award may also add volunteer hours to the family's yearly requirement (VolunteerHours).
 */
final class Scholarships {

	private Scholarships () { }

	static final String BASE = "/tuition/scholarships", AUDIENCE = "scholarship"; // AUDIENCE: a form's "Who it's for" value, FormsRegistry's neededBy
	private static final String PERCENT = "Percent off each tuition charge", AMOUNT = "Dollar amount off each charge", NO_CONTRACT = "No contract";

	record Fund( long id, String name, LocalDate starts, LocalDate ends, long budget, String contract ) {

		String period () { return starts.format(StudentPages.DAY) + " to " + ends.format(StudentPages.DAY); }

	}

	record Award( long id, long fund, String student, BigDecimal percent, Long amount, Long cap, LocalDate starts, LocalDate ends, double extraHours, String status, boolean paper ) {

		String what () { return percent != null ? percent.stripTrailingZeros().toPlainString() + "% off each tuition charge" : Ledger.money(amount) + " off each tuition charge"; }

	}

	/** What one award takes off one charge. */
	record Use( Award award, long cents ) { }

	/** The awards that come off tuition now (active, contract signed), by student, with each award's fund and what it has taken so far. */
	record Ready( Map<String, List<Award>> awards, Map<Long, Fund> funds, Map<Long, Long> used ) { }

	// ---- reading ----

	private static final String FUND = "select id, name, starts, ends, budget, contract_form from scholarship_funds where studio_id = {studio} ";
	private static final String AWARD = "select id, fund_id, student_id, percent, amount, cap, starts, ends, extra_hours, status, paper_signed is not null from scholarship_awards where studio_id = {studio} ";

	private static Fund fund ( Object[] r ) {

		return new Fund(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), ((java.sql.Date) r[3]).toLocalDate(), ((Number) r[4]).longValue(), (String) r[5]);

	}

	private static Award award ( Object[] r ) {

		return new Award(((Number) r[0]).longValue(), ((Number) r[1]).longValue(), (String) r[2], (BigDecimal) r[3], r[4] == null ? null : ((Number) r[4]).longValue(),
			   r[5] == null ? null : ((Number) r[5]).longValue(), ((java.sql.Date) r[6]).toLocalDate(), ((java.sql.Date) r[7]).toLocalDate(), ((Number) r[8]).doubleValue(), (String) r[9], (Boolean) r[10]);

	}

	static List<Fund> funds ( PostgresStore store ) throws SQLException { return Sql.rows(store, FUND + "order by starts desc, name").stream().map(Scholarships::fund).toList(); }

	static Fund fund ( PostgresStore store, String id ) throws SQLException {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Object[]> r = Sql.rows(store, FUND + "and id = ?", Long.parseLong(id));
		return r.isEmpty() ? null : fund(r.getFirst());

	}

	static List<Award> awards ( PostgresStore store, long fund ) throws SQLException { return Sql.rows(store, AWARD + "and fund_id = ? order by id", fund).stream().map(Scholarships::award).toList(); }

	/** The student's awards, ended ones too. */
	static List<Award> awardsOf ( PostgresStore store, String student ) throws SQLException { return Sql.rows(store, AWARD + "and student_id = ? order by starts", student).stream().map(Scholarships::award).toList(); }

	/** Cents each award has taken off tuition so far. */
	static Map<Long, Long> used ( PostgresStore store ) throws SQLException {

		Map<Long, Long> used = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select award_id, sum(cents) from scholarship_uses where studio_id = {studio} group by award_id") ) used.put(((Number) r[0]).longValue(), ((Number) r[1]).longValue());
		return used;

	}

	/** The forms a fund may use as its contract: active forms meant for scholarship families. */
	static List<String> contracts () {

		FormsRegistry forms = EntityMapper.get(FormsRegistry.class);
		return forms.active().stream().filter(f -> AUDIENCE.equals(forms.neededBy(f))).toList();

	}

	/** The students who must sign this form: those with an award still running from a fund that uses it as its contract. */
	static java.util.Set<String> mustSign ( PostgresStore store, String form ) throws SQLException {

		java.util.Set<String> students = new java.util.LinkedHashSet<>();
		for ( Object[] r : Sql.rows(store, "select a.student_id from scholarship_awards a join scholarship_funds f on f.id = a.fund_id where a.studio_id = {studio} and f.contract_form = ? and a.status <> 'ended'", form) )
			students.add((String) r[0]);
		return students;

	}

	/** True when the award's contract is done: no contract, signed on paper, or every signature its form needs (current version). */
	static boolean signed ( PostgresStore store, Award a, Fund f ) throws Exception {

		if ( f.contract() == null || a.paper() ) return true;
		if ( !EntityMapper.get(FormsRegistry.class).getOrderedIDs().contains(f.contract()) ) return false; // the form was removed: staff can mark it signed on paper
		return FormPages.missing(f.contract(), a.student(), FormPages.signedNow(store, f.contract()).getOrDefault(a.student(), List.of())).isEmpty();

	}

	// ---- tuition ----

	static Ready ready ( PostgresStore store ) throws Exception {

		Map<Long, Fund> funds = new HashMap<>();
		for ( Fund f : funds(store) ) funds.put(f.id(), f);
		Map<String, List<Award>> awards = new HashMap<>();
		for ( Object[] r : Sql.rows(store, AWARD + "and status = 'active' order by id") ) {
			Award a = award(r);
			if ( signed(store, a, funds.get(a.fund())) ) awards.computeIfAbsent(a.student(), k -> new ArrayList<>()).add(a);
		}
		return new Ready(awards, funds, used(store));

	}

	/**
	 * What the student's awards take off a charge of amount cents for this cycle: each award whose dates hold the cycle's
	 * start, in the order given; a percent is of the charge, a fixed amount at most what's left of it, and neither past the award's cap.
	 */
	static List<Use> uses ( Ready r, String student, TuitionPricing.Cycle c, long amount ) {

		List<Use> uses = new ArrayList<>();
		long left = amount;
		for ( Award a : r.awards().getOrDefault(student, List.of()) ) {
			if ( left <= 0 || c.start().isBefore(a.starts()) || c.start().isAfter(a.ends()) ) continue;
			long off = Math.min(left, perCharge(a, amount));
			if ( a.cap() != null ) off = Math.min(off, a.cap() - r.used().getOrDefault(a.id(), 0L));
			if ( off <= 0 ) continue;
			uses.add(new Use(a, off));
			left -= off;
		}
		return uses;

	}

	private static long perCharge ( Award a, long amount ) {

		return a.percent() != null ? a.percent().multiply(BigDecimal.valueOf(amount)).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValue() : a.amount();

	}

	/** Takes the student's scholarships off a tuition charge just made, each once per cycle: a credit on the books per award. */
	static void apply ( PostgresStore store, Ready r, String student, TuitionPricing.Cycle c, long amount, LocalDate day ) throws Exception {

		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		for ( Use u : uses(r, student, c, amount) ) {
			// recorded first, so a second press (or a retry) can't give the credit twice
			if ( Sql.update(store, "insert into scholarship_uses (studio_id, award_id, cycle, student_id, cents, used_by) values ({studio}, ?, ?, ?, ?, ?) on conflict do nothing",
				   u.award().id(), c.key(), student, u.cents(), SignedIn.adminID()) != 1 ) continue;
			r.used().merge(u.award().id(), u.cents(), Long::sum);
			entries.scholarship(student, day, u.cents() / 100.0, "Scholarship: " + r.funds().get(u.award().fund()).name() + ", " + c.label(), SignedIn.adminID(), "scholarship:" + u.award().id() + ":" + c.key());
		}

	}

	/** Cents each student's scholarships took off this cycle's tuition. */
	static Map<String, Long> taken ( PostgresStore store, TuitionPricing.Cycle c ) throws SQLException {

		Map<String, Long> taken = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select student_id, sum(cents) from scholarship_uses where studio_id = {studio} and cycle = ? group by student_id", c.key() ) )
			taken.put((String) r[0], ((Number) r[1]).longValue());
		return taken;

	}

	/**
	 * What an award is expected to give over its dates: what it takes off the student's current tuition (after their
	 * discount) each cycle that starts within them, up to its cap. An ended award: what it took. Drop-in students: 0.
	 */
	static long projected ( PostgresStore store, Award a, Map<Long, Long> used ) throws Exception {

		if ( "ended".equals(a.status()) ) return used.getOrDefault(a.id(), 0L);
		TuitionPricing.Settings s = TuitionPricing.settings(store);
		String plan = TuitionPricing.plan(s, a.student());
		if ( !plan.equals(TuitionPricing.MONTHLY) && !plan.equals(TuitionPricing.QUARTERLY) ) return used.getOrDefault(a.id(), 0L);
		Long[] row = TuitionPricing.prices(store).get(TuitionPricing.perWeek(store, a.student()));
		Long price = row == null ? null : row[plan.equals(TuitionPricing.QUARTERLY) ? 1 : 0];
		if ( price == null ) return used.getOrDefault(a.id(), 0L);
		long charge = Math.round(price * (1 - EntityMapper.get(StudentsRegistryEntity.class).getStudent(a.student()).discount() / 100));
		int cycles = 0;
		for ( TuitionPricing.Cycle c = TuitionPricing.cycle(s, plan, a.starts()); !c.start().isAfter(a.ends()); c = TuitionPricing.cycle(s, plan, c.end().plusDays(1)) )
			if ( !c.start().isBefore(a.starts()) ) cycles++;
		long total = Math.min(charge, perCharge(a, charge)) * cycles;
		return a.cap() == null ? total : Math.min(total, a.cap());

	}

	// ---- pages ----

	static void register ( Web.Site site ) {

		site.get(BASE, Scholarships::fundsPage);
		site.post(BASE, ctx -> saveFund(ctx, null));
		site.get(BASE + "/{fund}", ctx -> fundPage(ctx, null, null));
		site.post(BASE + "/{fund}", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			Fund f = fund(store, ctx.pathParam("fund"));
			if ( f == null ) Web.notFound(ctx);
			else saveFund(ctx, f);
		});
		site.get(BASE + "/{fund}/awards/{award}", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			Fund f = fund(store, ctx.pathParam("fund"));
			Award a = f == null ? null : awards(store, f.id()).stream().filter(x -> String.valueOf(x.id()).equals(ctx.pathParam("award"))).findFirst().orElse(null);
			if ( a == null ) Web.notFound(ctx);
			else fundPage(ctx, a, null);
		});
		site.post(BASE + "/{fund}/awards", Scholarships::saveAward);
		site.post(BASE + "/{fund}/awards/{award}/{do}", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			Fund f = fund(store, ctx.pathParam("fund"));
			Award a = f == null ? null : awards(store, f.id()).stream().filter(x -> String.valueOf(x.id()).equals(ctx.pathParam("award"))).findFirst().orElse(null);
			String to = switch ( ctx.pathParam("do") ) {
				case "pause" -> "paused";
				case "resume" -> "active";
				case "end" -> "ended";
				case "paper" -> "paper";
				default -> null;
			};
			if ( a == null || to == null || "ended".equals(a.status()) ) {
				Web.notFound(ctx);
				return;
			}
			if ( to.equals("paper") ) Sql.update(store, "update scholarship_awards set paper_signed = now(), paper_signed_by = ? where studio_id = {studio} and id = ?", SignedIn.adminID(), a.id());
			else Sql.update(store, "update scholarship_awards set status = ?, changed_by = ?, changed = now() where studio_id = {studio} and id = ?", to, SignedIn.adminID(), a.id());
			ServerMain.LOG.info("Scholarship award changed: studio=" + ServerMain.studioKey(ctx) + " award=" + a.id() + " to=" + to + " admin=" + SignedIn.adminID());
			ctx.redirect(BASE + "/" + f.id());
		});

	}

	/** The studio's store after checking Finances; null (answered) otherwise. */
	private static PostgresStore store ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.notFound(ctx);
		return store;

	}

	private static void fundsPage ( Context ctx ) throws Exception {

		PostgresStore store = store(ctx);
		if ( store == null ) return;
		fundsPage(ctx, store, null);

	}

	private static void fundsPage ( Context ctx, PostgresStore store, String problem ) throws Exception {

		View view = new View("Scholarships", "/tuition");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		Map<Long, Long> used = used(store);
		List<View.Row> rows = new ArrayList<>();
		for ( Fund f : funds(store) ) {
			long[] t = totals(store, f, used);
			rows.add(new View.Row(List.of(View.Cell.link(f.name(), BASE + "/" + f.id()), View.Cell.of(f.period()), View.Cell.of(Ledger.money(f.budget())), View.Cell.of(Ledger.money(t[0])),
				   View.Cell.of(Ledger.money(t[1])), new View.Cell(Ledger.money(f.budget() - t[0]), null, t[0] > f.budget())), List.of()));
		}
		view.add(View.Block.table("Funds", new View.Table(List.of("Fund", "Period", "Budget", "Awarded", "Taken off bills", "Left"), rows, "No scholarship funds yet."), List.of()));
		view.add(fundForm(null));
		Web.render(ctx, view);

	}

	/** { awarded (projected), taken off bills } for a fund, in cents. */
	private static long[] totals ( PostgresStore store, Fund f, Map<Long, Long> used ) throws Exception {

		long awarded = 0, taken = 0;
		for ( Award a : awards(store, f.id()) ) {
			awarded += projected(store, a, used);
			taken += used.getOrDefault(a.id(), 0L);
		}
		return new long[]{ awarded, taken };

	}

	private static View.Block fundForm ( Fund f ) {

		FormsRegistry forms = EntityMapper.get(FormsRegistry.class);
		List<String> contracts = new ArrayList<>(List.of(NO_CONTRACT));
		contracts.addAll(contracts().stream().map(forms::title).toList());
		String contract = f == null || f.contract() == null || !forms.getOrderedIDs().contains(f.contract()) ? NO_CONTRACT : forms.title(f.contract());
		return View.Block.form(f == null ? "Add a fund" : "Change the fund", "The contract is a form under Students, Forms, with Who it's for set to Scholarship families. Awards wait for it to be signed.",
			   new View.Inline(f == null ? BASE : BASE + "/" + f.id(), List.of(new View.Filter("name", "Name", f == null ? "" : f.name(), null),
				   new View.Filter("starts", "From", f == null ? "" : f.starts().toString(), null, "date"), new View.Filter("ends", "To", f == null ? "" : f.ends().toString(), null, "date"),
				   new View.Filter("budget", "Budget (dollars)", f == null ? "" : Payments.dollars(f.budget()), null), new View.Filter("contract", "Contract", contract, contracts)), "Save"));

	}

	private static void saveFund ( Context ctx, Fund old ) throws Exception {

		PostgresStore store = store(ctx);
		if ( store == null ) return;
		String name = form(ctx, "name");
		LocalDate starts = day(form(ctx, "starts")), ends = day(form(ctx, "ends"));
		Long budget = cents(form(ctx, "budget"));
		String contract = contracts().stream().filter(id -> EntityMapper.get(FormsRegistry.class).title(id).equals(ctx.formParam("contract"))).findFirst().orElse(null);
		if ( name.isEmpty() || name.length() > 80 || starts == null || ends == null || ends.isBefore(starts) || budget == null
			   || contract == null && !NO_CONTRACT.equals(ctx.formParam("contract")) ) {
			ctx.status(422);
			if ( old == null ) fundsPage(ctx, store, "Enter a name (up to 80 characters), the dates (the end on or after the start) and the budget in dollars.");
			else fundPage(ctx, null, "Enter a name (up to 80 characters), the dates (the end on or after the start) and the budget in dollars.");
			return;
		}
		boolean taken = Sql.one(store, "select count(*) from scholarship_funds where studio_id = {studio} and name = ? and id <> ?", name, old == null ? -1L : old.id()) > 0;
		if ( taken ) {
			ctx.status(HttpStatus.CONFLICT);
			if ( old == null ) fundsPage(ctx, store, "There's already a fund called " + name + ".");
			else fundPage(ctx, null, "There's already a fund called " + name + ".");
			return;
		}
		long id;
		if ( old == null ) id = Sql.one(store, "insert into scholarship_funds (studio_id, name, starts, ends, budget, contract_form, created_by) values ({studio}, ?, ?, ?, ?, ?, ?) returning id",
			   name, java.sql.Date.valueOf(starts), java.sql.Date.valueOf(ends), budget, contract, SignedIn.adminID());
		else {
			id = old.id();
			Sql.update(store, "update scholarship_funds set name = ?, starts = ?, ends = ?, budget = ?, contract_form = ? where studio_id = {studio} and id = ?",
				   name, java.sql.Date.valueOf(starts), java.sql.Date.valueOf(ends), budget, contract, id);
		}
		ServerMain.LOG.info("Scholarship fund saved: studio=" + ServerMain.studioKey(ctx) + " fund=" + id + " admin=" + SignedIn.adminID());
		ctx.redirect(BASE + "/" + id);

	}

	/** A fund: its totals, its awards, the award form (filled in with editing, when changing one). */
	private static void fundPage ( Context ctx, Award editing, String problem ) throws Exception {

		PostgresStore store = store(ctx);
		if ( store == null ) return;
		Fund f = fund(store, ctx.pathParam("fund"));
		if ( f == null ) {
			Web.notFound(ctx);
			return;
		}
		Map<Long, Long> used = used(store);
		long[] t = totals(store, f, used);
		FormsRegistry forms = EntityMapper.get(FormsRegistry.class);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		View view = new View(f.name(), BASE);
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(View.Block.facts(null, List.of(new View.Fact("Period", f.period()), new View.Fact("Budget", Ledger.money(f.budget())), new View.Fact("Awarded", Ledger.money(t[0])),
			   new View.Fact("Taken off bills", Ledger.money(t[1])), new View.Fact("Left", Ledger.money(f.budget() - t[0])),
			   new View.Fact("Contract", f.contract() == null ? "None" : forms.getOrderedIDs().contains(f.contract()) ? forms.title(f.contract()) : "Its form was removed")), List.of()));
		List<View.Row> rows = new ArrayList<>();
		for ( Award a : awards(store, f.id()) ) {
			boolean signed = signed(store, a, f);
			String status = "ended".equals(a.status()) ? "Ended" : "paused".equals(a.status()) ? "Paused" : signed ? "Active" : "Waiting for the contract";
			String path = BASE + "/" + f.id() + "/awards/" + a.id();
			List<View.Action> actions = new ArrayList<>();
			if ( !"ended".equals(a.status()) ) {
				actions.add(View.Action.link("Change", path));
				if ( !signed ) actions.add(new View.Action("Signed on paper", path + "/paper", true, false, "Mark the contract as signed on paper? The award starts with the next tuition run."));
				actions.add("paused".equals(a.status()) ? View.Action.post("Resume", path + "/resume") : View.Action.post("Pause", path + "/pause"));
				actions.add(View.Action.danger("End", path + "/end", "End this award? It stops coming off tuition and can't be restarted; award it again instead."));
			}
			rows.add(new View.Row(List.of(View.Cell.link(students.getDisplay(a.student()), "/students/" + a.student()), View.Cell.of(a.what() + (a.cap() == null ? "" : ", up to " + Ledger.money(a.cap()))),
				   View.Cell.of(a.starts().format(StudentPages.DAY) + " to " + a.ends().format(StudentPages.DAY)), View.Cell.of(a.extraHours() == 0 ? "" : Volunteers.hours(a.extraHours())),
				   new View.Cell(status, null, "Waiting for the contract".equals(status)), View.Cell.of(Ledger.money(used.getOrDefault(a.id(), 0L)))), actions));
		}
		view.add(View.Block.table("Awards", new View.Table(List.of("Student", "Award", "Dates", "Extra volunteer hours", "Status", "Taken off bills"), rows, "No awards from this fund yet."), List.of()));
		view.add(awardForm(store, f, editing));
		view.add(fundForm(f));
		Web.render(ctx, view);

	}

	private static View.Block awardForm ( PostgresStore store, Fund f, Award a ) throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<String> choices = Rosters.activeLevels().keySet().stream().map(s -> students.getDisplay(s) + " · " + s).sorted().toList();
		String reason = a == null ? "" : reason(store, a.id());
		return View.Block.form(a == null ? "Award a scholarship" : "Change " + students.getDisplay(a.student()) + "'s award",
			   "It comes off each tuition charge (after the student's own discount) for cycles that start between these dates. The reason is kept private to staff with Finances.",
			   new View.Inline(BASE + "/" + f.id() + "/awards", List.of(new View.Filter("student", "Student", a == null ? "" : students.getDisplay(a.student()) + " · " + a.student(), choices),
				   new View.Filter("kind", "Kind", a != null && a.amount() != null ? AMOUNT : PERCENT, List.of(PERCENT, AMOUNT)),
				   new View.Filter("value", "Percent or dollars", a == null ? "" : a.percent() != null ? a.percent().stripTrailingZeros().toPlainString() : Payments.dollars(a.amount()), null),
				   new View.Filter("cap", "Most in total (dollars, optional)", a == null || a.cap() == null ? "" : Payments.dollars(a.cap()), null),
				   new View.Filter("starts", "From", (a == null ? f.starts() : a.starts()).toString(), null, "date"), new View.Filter("ends", "To", (a == null ? f.ends() : a.ends()).toString(), null, "date"),
				   new View.Filter("hours", "Extra volunteer hours for the family", a == null ? "0" : Volunteers.hours(a.extraHours()), null), View.Filter.textarea("reason", "Reason (private)", reason),
				   View.Filter.checkbox("over", "Award it even if the fund goes over its budget")), a == null ? "Award" : "Save"));

	}

	private static String reason ( PostgresStore store, long award ) throws SQLException {

		List<Object[]> r = Sql.rows(store, "select reason from scholarship_awards where studio_id = {studio} and id = ?", award);
		return r.isEmpty() || r.getFirst()[0] == null ? "" : new String(store.open((byte[]) r.getFirst()[0], "scholarship-reason:" + award), StandardCharsets.UTF_8);

	}

	/** Awards a student, or changes their award from this fund (one per student and fund). */
	private static void saveAward ( Context ctx ) throws Exception {

		PostgresStore store = store(ctx);
		if ( store == null ) return;
		Fund f = fund(store, ctx.pathParam("fund"));
		if ( f == null ) {
			Web.notFound(ctx);
			return;
		}
		String choice = form(ctx, "student"), student = choice.contains(" · ") ? choice.substring(choice.lastIndexOf(" · ") + 3) : "";
		boolean percent = PERCENT.equals(ctx.formParam("kind"));
		String value = form(ctx, "value").replace("$", "").replace("%", "").replace(",", ""), reasonText = form(ctx, "reason");
		BigDecimal pct = percent && value.matches("\\d{1,3}(\\.\\d{1,2})?") ? new BigDecimal(value) : null;
		Long amount = percent ? null : cents(value), cap = form(ctx, "cap").isEmpty() ? null : cents(form(ctx, "cap"));
		LocalDate starts = day(form(ctx, "starts")), ends = day(form(ctx, "ends"));
		String hoursText = form(ctx, "hours").isEmpty() ? "0" : form(ctx, "hours");
		boolean bad = !Rosters.activeLevels().containsKey(student) || (percent ? pct == null || pct.signum() <= 0 || pct.compareTo(BigDecimal.valueOf(100)) > 0 : amount == null || amount <= 0)
			   || !form(ctx, "cap").isEmpty() && (cap == null || cap <= 0) || starts == null || ends == null || ends.isBefore(starts) || !hoursText.matches("\\d{1,3}(\\.\\d{1,2})?")
			   || reasonText.length() > 1000;
		if ( bad ) {
			ctx.status(422);
			fundPage(ctx, null, "Choose a student, then enter a percent (up to 100) or a dollar amount, the dates (the end on or after the start), and the extra hours (0 or more). The cap is optional; the reason is up to 1000 characters.");
			return;
		}
		Award draft = new Award(0, f.id(), student, pct, amount, cap, starts, ends, Double.parseDouble(hoursText), "active", false);
		Map<Long, Long> used = used(store);
		long awarded = 0;
		for ( Award other : awards(store, f.id()) ) if ( !other.student().equals(student) ) awarded += projected(store, other, used);
		long after = awarded + projected(store, draft, used);
		if ( after > f.budget() && !"on".equals(ctx.formParam("over")) ) {
			ctx.status(HttpStatus.CONFLICT);
			fundPage(ctx, null, "This award brings the fund to " + Ledger.money(after) + ", over its budget of " + Ledger.money(f.budget()) + ". Tick the box to award it anyway.");
			return;
		}
		Long id = Sql.one(store, """
			   insert into scholarship_awards (studio_id, fund_id, student_id, percent, amount, cap, starts, ends, extra_hours, status, awarded_by) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, 'active', ?)
			   on conflict (studio_id, fund_id, student_id) do update set percent = excluded.percent, amount = excluded.amount, cap = excluded.cap, starts = excluded.starts, ends = excluded.ends,
			   extra_hours = excluded.extra_hours, status = 'active', changed_by = excluded.awarded_by, changed = now() returning id""",
			   f.id(), student, pct, amount, cap, java.sql.Date.valueOf(starts), java.sql.Date.valueOf(ends), new BigDecimal(hoursText), SignedIn.adminID());
		Sql.update(store, "update scholarship_awards set reason = ? where studio_id = {studio} and id = ?",
			   reasonText.isEmpty() ? null : store.seal(reasonText.getBytes(StandardCharsets.UTF_8), "scholarship-reason:" + id), id);
		ServerMain.LOG.info("Scholarship awarded: studio=" + ServerMain.studioKey(ctx) + " fund=" + f.id() + " award=" + id + " admin=" + SignedIn.adminID());
		ctx.redirect(BASE + "/" + f.id());

	}

	// ---- the portal ----

	/** A child's scholarships for their family's page, or null when they have none running. */
	static View.Block forPortal ( PostgresStore store, String student ) throws Exception {

		List<View.Row> rows = new ArrayList<>();
		for ( Award a : awardsOf(store, student) ) {
			if ( "ended".equals(a.status()) || a.ends().isBefore(Core.Utilities.Chronos.today()) ) continue;
			Fund f = fund(store, String.valueOf(a.fund()));
			String status = "paused".equals(a.status()) ? "Paused" : signed(store, a, f) ? "Active" : "Sign the contract under Forms";
			rows.add(new View.Row(List.of(View.Cell.of(f.name()), View.Cell.of(a.what()), View.Cell.of(a.starts().format(StudentPages.DAY) + " to " + a.ends().format(StudentPages.DAY)),
				   View.Cell.of(a.extraHours() == 0 ? "" : Volunteers.hours(a.extraHours())), new View.Cell(status, null, status.startsWith("Sign"))), List.of()));
		}
		return rows.isEmpty() ? null : View.Block.table("Scholarship", new View.Table(List.of("Scholarship", "Award", "Dates", "Extra volunteer hours", "Status"), rows, ""), List.of());

	}

	// ---- export ----

	/** Funds, awards and what each took, for the studio's data download. Reasons stay out. */
	static String csv ( PostgresStore store ) throws SQLException {

		Map<Long, Long> used = used(store);
		StringBuilder out = new StringBuilder("fund,fund_from,fund_to,budget,student,percent,amount_per_charge,cap,from,to,extra_hours,status,signed_on_paper,taken\n");
		for ( Fund f : funds(store) ) {
			for ( Award a : awards(store, f.id()) )
				out.append(String.join(",", Csv.cell(f.name()), f.starts().toString(), f.ends().toString(), Payments.dollars(f.budget()), Csv.cell(a.student()),
					   a.percent() == null ? "" : a.percent().toPlainString(), a.amount() == null ? "" : Payments.dollars(a.amount()), a.cap() == null ? "" : Payments.dollars(a.cap()),
					   a.starts().toString(), a.ends().toString(), Volunteers.hours(a.extraHours()), a.status(), String.valueOf(a.paper()), Payments.dollars(used.getOrDefault(a.id(), 0L)))).append('\n');
		}
		return out.toString();

	}

	// ---- helpers ----

	static LocalDate day ( String text ) {

		try {
			return text == null || text.isBlank() ? null : LocalDate.parse(text.strip());
		} catch ( Exception notIso ) {
			return StudentPages.date(text, null);
		}

	}

	/** "120", "120.50" or "$1,200" as cents; null when it isn't an amount. */
	static Long cents ( String text ) {

		String t = text == null ? "" : text.replace("$", "").replace(",", "").strip();
		return t.matches("\\d{1,9}(\\.\\d{1,2})?") ? new BigDecimal(t).movePointRight(2).longValueExact() : null;

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

}
