package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TeachersRegistry;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * Volunteer hours each family owes the studio over a period (a school year, or any dates): the same hours for every
 * family, plus the extra hours of any scholarship the family's students hold. Any family member's hours count: show
 * shifts they were checked in for, and hours logged here. Parents and students log hours in the portal, which wait for
 * a teacher or staff to confirm them; staff with Productions, and teachers for the students they teach, can also log
 * hours for a student directly (confirmed at once). Families short of their hours are emailed 30 and 7 days before the
 * period ends; after it ends staff decide, per family: charge the missing hours, pause the family's scholarships, or excuse.
 */
final class VolunteerHours {

	private VolunteerHours () { }

	static final String BASE = "/volunteers/hours", PORTAL = "/parent/hours";
	private static final String ME = "Me";

	record Period( long id, String name, LocalDate starts, LocalDate ends, double hours, long feePerHour ) {

		String dates () { return starts.format(StudentPages.DAY) + " to " + ends.format(StudentPages.DAY); }

		boolean holds ( LocalDate day ) { return day != null && !day.isBefore(starts) && !day.isAfter(ends); }

	}

	record Log( long id, long family, String student, String parent, LocalDate on, double hours, String what, String loggedBy, String status ) { }

	// ---- reading ----

	static List<Period> periods ( PostgresStore store ) throws SQLException {

		List<Period> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, starts, ends, hours, fee_per_hour from volunteer_periods where studio_id = {studio} order by starts desc, name") )
			list.add(new Period(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), ((java.sql.Date) r[3]).toLocalDate(), ((Number) r[4]).doubleValue(), ((Number) r[5]).longValue()));
		return list;

	}

	static Period period ( PostgresStore store, String id ) throws SQLException {

		return periods(store).stream().filter(p -> String.valueOf(p.id()).equals(id)).findFirst().orElse(null);

	}

	private static final String LOG = "select id, family_id, student_id, parent_id, worked_on, hours, what, logged_by, status from volunteer_hour_logs where studio_id = {studio} ";

	private static List<Log> logs ( PostgresStore store, String where, Object... values ) throws SQLException {

		List<Log> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, LOG + where, values) ) {
			long family = ((Number) r[1]).longValue();
			list.add(new Log(((Number) r[0]).longValue(), family, (String) r[2], (String) r[3], ((java.sql.Date) r[4]).toLocalDate(), ((Number) r[5]).doubleValue(),
				   new String(store.open((byte[]) r[6], "volunteer-log:" + family), StandardCharsets.UTF_8), (String) r[7], (String) r[8]));
		}
		return list;

	}

	/** The families that owe hours: those with an active student. */
	static Set<Long> owing ( PostgresStore store ) throws SQLException {

		Set<Long> families = new LinkedHashSet<>();
		for ( String student : Rosters.activeLevels().keySet() ) families.add(Families.of(store, student));
		return families;

	}

	/** Each family's hours in the period, confirmed (logged and confirmed, or checked in for a show shift on a performance day in it), or still waiting (logged, not yet confirmed). */
	static Map<Long, double[]> hours ( PostgresStore store, Period p ) throws Exception {

		Map<Long, double[]> hours = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select family_id, status, sum(hours) from volunteer_hour_logs where studio_id = {studio} and status <> 'declined' and worked_on between ? and ? group by family_id, status",
			   java.sql.Date.valueOf(p.starts()), java.sql.Date.valueOf(p.ends())) )
			hours.computeIfAbsent(((Number) r[0]).longValue(), k -> new double[2])["confirmed".equals(r[1]) ? 0 : 1] += ((Number) r[2]).doubleValue();
		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		for ( Object[] r : Sql.rows(store, "select j.production, s.performance, v.family_id, j.hours from volunteer_shifts s join volunteer_jobs j on j.id = s.job_id "
			   + "join volunteers v on v.studio_id = s.studio_id and v.account = s.account where s.studio_id = {studio} and s.checked_in is not null and v.family_id is not null") ) {
			String production = (String) r[0];
			if ( productions.productionExists(production) && p.holds(Volunteers.date(productions.getProduction(production), (String) r[1])) )
				hours.computeIfAbsent(((Number) r[2]).longValue(), k -> new double[2])[0] += ((Number) r[3]).doubleValue();
		}
		return hours;

	}

	/** Hours each family owes in the period, where it's more than the period's own: the extra hours of scholarships held during it. */
	static Map<Long, Double> extra ( PostgresStore store, Period p ) throws SQLException {

		Map<Long, Double> extra = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select student_id, extra_hours from scholarship_awards where studio_id = {studio} and status <> 'ended' and extra_hours > 0 and starts <= ? and ends >= ?",
			   java.sql.Date.valueOf(p.ends()), java.sql.Date.valueOf(p.starts())) )
			extra.merge(Families.of(store, (String) r[0]), ((Number) r[1]).doubleValue(), Double::sum);
		return extra;

	}

	// ---- who may confirm and log ----

	/** The menu shows Volunteer hours to Productions and to anyone linked to a teacher. */
	static boolean visible () { return Session.allows(PERM_PRODUCTIONS) || teacher(); }

	private static boolean manages () { return Session.allows(PERM_PRODUCTIONS); }

	private static boolean teacher () { return SignedIn.adminID() != null && EntityMapper.get(TeachersRegistry.class).linkedTo(SignedIn.adminID()) != null; }

	/** The students the signed-in person may log hours for: every active student for Productions, else the students of the classes they teach. */
	private static Set<String> students ( PostgresStore store ) throws SQLException {

		Map<String, String> active = Rosters.activeLevels();
		if ( manages() ) return active.keySet();
		Set<String> taught = new LinkedHashSet<>();
		Map<String, Map<String, Boolean>> changes = Rosters.changes(store);
		for ( Rosters.SchoolClass c : Rosters.classes().values() ) if ( Rosters.teaches(c, SignedIn.adminID()) ) taught.addAll(Rosters.roster(c, active, changes));
		return taught;

	}

	/** The families whose logs the signed-in person may confirm: every family for Productions, else the families of the students they teach. */
	private static Set<Long> families ( PostgresStore store ) throws SQLException {

		Set<Long> families = new LinkedHashSet<>();
		for ( String s : students(store) ) families.add(Families.of(store, s));
		return families;

	}

	/** The studio's store for a staff page, after checking Productions or a teacher's link; null (answered) otherwise. */
	private static PostgresStore staffStore ( Context ctx, boolean managersOnly ) {

		if ( !(managersOnly ? manages() : visible()) ) {
			Web.allowed(ctx, PERM_PRODUCTIONS); // answers "not allowed"
			return null;
		}
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.notFound(ctx);
		return store;

	}

	// ---- pages ----

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> staffPage(ctx, null));
		site.post(BASE + "/logs", ctx -> {
			PostgresStore store = staffStore(ctx, false);
			if ( store == null ) return;
			String choice = form(ctx, "student"), student = choice.contains(" · ") ? choice.substring(choice.lastIndexOf(" · ") + 3) : "";
			Entry e = entry(ctx);
			if ( !students(store).contains(student) || e == null ) {
				ctx.status(422);
				staffPage(ctx, "Choose a student, the day (within the last year), the hours (more than 0, up to 24) and what they did (up to 200 characters).");
				return;
			}
			long family = Families.of(store, student);
			Sql.update(store, "insert into volunteer_hour_logs (studio_id, family_id, student_id, worked_on, hours, what, logged_by, logged_as, status, decided_by, decided) "
				   + "values ({studio}, ?, ?, ?, ?, ?, ?, 'staff', 'confirmed', ?, now())", family, student, java.sql.Date.valueOf(e.on()), e.hours(),
				   store.seal(e.what().getBytes(StandardCharsets.UTF_8), "volunteer-log:" + family), SignedIn.adminID(), SignedIn.adminID());
			ctx.redirect(BASE);
		});
		site.post(BASE + "/logs/{id}/{do}", ctx -> {
			PostgresStore store = staffStore(ctx, false);
			if ( store == null ) return;
			String id = ctx.pathParam("id"), to = "confirm".equals(ctx.pathParam("do")) ? "confirmed" : "decline".equals(ctx.pathParam("do")) ? "declined" : null;
			List<Log> found = to == null || !id.matches("\\d{1,18}") ? List.of() : logs(store, "and id = ? and status = 'pending'", Long.parseLong(id));
			if ( found.isEmpty() || !families(store).contains(found.getFirst().family()) ) {
				Web.notFound(ctx);
				return;
			}
			Sql.update(store, "update volunteer_hour_logs set status = ?, decided_by = ?, decided = now() where studio_id = {studio} and id = ? and status = 'pending'", to, SignedIn.adminID(), Long.parseLong(id));
			ctx.redirect(BASE);
		});
		site.post(BASE + "/periods", ctx -> {
			PostgresStore store = staffStore(ctx, true);
			if ( store == null ) return;
			String name = form(ctx, "name"), hours = form(ctx, "hours");
			LocalDate starts = Scholarships.day(form(ctx, "starts")), ends = Scholarships.day(form(ctx, "ends"));
			Long fee = form(ctx, "fee").isEmpty() ? Long.valueOf(0) : Scholarships.cents(form(ctx, "fee"));
			if ( name.isEmpty() || name.length() > 80 || starts == null || ends == null || ends.isBefore(starts) || !hours.matches("\\d{1,4}(\\.\\d{1,2})?") || fee == null ) {
				ctx.status(422);
				staffPage(ctx, "Enter a name (up to 80 characters), the dates (the end on or after the start), the hours each family owes, and the fee per missing hour in dollars (or 0).");
				return;
			}
			if ( Sql.update(store, "insert into volunteer_periods (studio_id, name, starts, ends, hours, fee_per_hour, created_by) values ({studio}, ?, ?, ?, ?, ?, ?) on conflict do nothing",
				   name, java.sql.Date.valueOf(starts), java.sql.Date.valueOf(ends), new BigDecimal(hours), fee, SignedIn.adminID()) == 0 ) {
				ctx.status(409);
				staffPage(ctx, "There's already a requirement called " + name + ".");
				return;
			}
			ctx.redirect(BASE);
		});
		site.get(BASE + "/periods/{id}", VolunteerHours::periodPage);
		site.post(BASE + "/periods/{id}/families/{family}/{do}", ctx -> {
			PostgresStore store = staffStore(ctx, true);
			if ( store == null ) return;
			Period p = period(store, ctx.pathParam("id"));
			String family = ctx.pathParam("family"), decision = switch ( ctx.pathParam("do") ) {
				case "charge" -> "charged";
				case "pause" -> "paused";
				case "excuse" -> "excused";
				default -> null;
			};
			Families.Family f = p == null || decision == null || !family.matches("\\d{1,18}") ? null : Families.find(store, Long.parseLong(family));
			if ( f == null || !p.ends().isBefore(Core.Utilities.Chronos.today()) || f.students().isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			double owed = p.hours() + extra(store, p).getOrDefault(f.id(), 0.0), worked = hours(store, p).getOrDefault(f.id(), new double[2])[0], missing = owed - worked;
			long cents = Math.round(Math.max(0, missing) * p.feePerHour());
			if ( missing <= 0 || decision.equals("charged") && cents <= 0 ) {
				Web.notFound(ctx);
				return;
			}
			// recorded first, so a second press can't charge twice
			if ( Sql.update(store, "insert into volunteer_hour_outcomes (studio_id, period_id, family_id, outcome, cents, decided_by) values ({studio}, ?, ?, ?, ?, ?) on conflict do nothing",
				   p.id(), f.id(), decision, decision.equals("charged") ? cents : 0, SignedIn.adminID()) == 1 ) {
				if ( decision.equals("charged") ) EntityMapper.get(TuitionEntriesRegistry.class).adjust(f.students().getFirst(), false, Payments.dollars(cents),
					   "Volunteer hours short for " + p.name() + ": " + Volunteers.hours(worked) + " of " + Volunteers.hours(owed) + " hours", Session.adminName());
				if ( decision.equals("paused") ) for ( String s : f.students() )
					Sql.update(store, "update scholarship_awards set status = 'paused', changed_by = ?, changed = now() where studio_id = {studio} and student_id = ? and status = 'active'", SignedIn.adminID(), s);
				ServerMain.LOG.info("Volunteer hours decided: studio=" + ServerMain.studioKey(ctx) + " period=" + p.id() + " family=" + f.id() + " outcome=" + decision + " admin=" + SignedIn.adminID());
			}
			ctx.redirect(BASE + "/periods/" + p.id());
		});
		site.config().routes.get(PORTAL, ParentPages.parentPage(site, false, ctx -> portalPage(ctx, null)));
		site.config().routes.post(PORTAL, ParentPages.parentPage(site, true, VolunteerHours::portalLog));

	}

	private static void staffPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = staffStore(ctx, false);
		if ( store == null ) return;
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		Set<String> mine = students(store);
		Set<Long> families = families(store);
		View view = new View("Volunteer hours", manages() ? "/volunteers" : null);
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		List<View.Row> waiting = new ArrayList<>(), decided = new ArrayList<>();
		for ( Log l : logs(store, "and status = 'pending' order by worked_on, id") ) {
			if ( !families.contains(l.family()) ) continue;
			waiting.add(new View.Row(row(store, l), List.of(View.Action.post("Confirm", BASE + "/logs/" + l.id() + "/confirm"),
				   View.Action.danger("Decline", BASE + "/logs/" + l.id() + "/decline", "Decline these hours? They won't count."))));
		}
		view.add(View.Block.table("Waiting to be confirmed", new View.Table(List.of("Day", "Who", "Family", "Hours", "What they did"), waiting, "Nothing waiting."), List.of()));
		List<String> choices = mine.stream().map(s -> students.getDisplay(s) + " · " + s).sorted().toList();
		view.add(View.Block.form("Log hours for a student", "Hours you log count right away, for the student's family.", new View.Inline(BASE + "/logs", List.of(
			   new View.Filter("student", "Student", "", choices), new View.Filter("on", "Day", Core.Utilities.Chronos.today().toString(), null, "date"),
			   new View.Filter("hours", "Hours", "", null), new View.Filter("what", "What they did", "", null)), "Log")));
		if ( manages() ) {
			List<View.Row> rows = new ArrayList<>();
			for ( Period p : periods(store) )
				rows.add(new View.Row(List.of(View.Cell.link(p.name(), BASE + "/periods/" + p.id()), View.Cell.of(p.dates()), View.Cell.of(Volunteers.hours(p.hours())),
					   View.Cell.of(p.feePerHour() == 0 ? "" : Ledger.money(p.feePerHour()))), List.of()));
			view.add(View.Block.table("Requirements", new View.Table(List.of("Requirement", "Dates", "Hours per family", "Fee per missing hour"), rows, "No requirements yet."), List.of()));
			view.add(View.Block.form("Add a requirement", "Every family with an active student owes these hours, plus any extra hours of their scholarships. Show shifts count too.",
				   new View.Inline(BASE + "/periods", List.of(new View.Filter("name", "Name", "", null), new View.Filter("starts", "From", "", null, "date"),
					   new View.Filter("ends", "To", "", null, "date"), new View.Filter("hours", "Hours per family", "", null), new View.Filter("fee", "Fee per missing hour (dollars, optional)", "", null)), "Add")));
		}
		for ( Log l : logs(store, "and status <> 'pending' order by decided desc nulls last, id desc limit 200") )
			if ( families.contains(l.family()) && decided.size() < 50 ) {
				List<View.Cell> cells = new ArrayList<>(row(store, l));
				cells.add(View.Cell.of("confirmed".equals(l.status()) ? "Confirmed" : "Declined"));
				decided.add(new View.Row(cells, List.of()));
			}
		view.add(View.Block.table("Recently confirmed or declined", new View.Table(List.of("Day", "Who", "Family", "Hours", "What they did", "Status"), decided, "None yet."), List.of()));
		Web.render(ctx, view);

	}

	private static List<View.Cell> row ( PostgresStore store, Log l ) throws SQLException {

		Families.Family f = Families.find(store, l.family());
		return List.of(View.Cell.of(l.on().format(StudentPages.DAY)), View.Cell.of(who(l)), View.Cell.of(f == null ? "" : FamilyPages.name(f)), View.Cell.of(Volunteers.hours(l.hours())), View.Cell.of(l.what()));

	}

	private static String who ( Log l ) {

		return l.student() != null ? EntityMapper.get(StudentsRegistryEntity.class).getDisplay(l.student())
			   : ParentPages.parents().getOrderedIDs().contains(l.parent()) ? ParentPages.parents().name(l.parent()) : "A parent";

	}

	/** A requirement: each family's hours, and after it ends, what staff decided for those short. */
	private static void periodPage ( Context ctx ) throws Exception {

		PostgresStore store = staffStore(ctx, true);
		if ( store == null ) return;
		Period p = period(store, ctx.pathParam("id"));
		if ( p == null ) {
			Web.notFound(ctx);
			return;
		}
		boolean over = p.ends().isBefore(Core.Utilities.Chronos.today());
		Map<Long, double[]> hours = hours(store, p);
		Map<Long, Double> extra = extra(store, p);
		Map<Long, String[]> outcomes = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select family_id, outcome, cents from volunteer_hour_outcomes where studio_id = {studio} and period_id = ?", p.id()) )
			outcomes.put(((Number) r[0]).longValue(), new String[]{ (String) r[1], Ledger.money(((Number) r[2]).longValue()) });
		Set<Long> scholars = new java.util.HashSet<>();
		for ( Object[] r : Sql.rows(store, "select distinct student_id from scholarship_awards where studio_id = {studio} and status = 'active'") ) scholars.add(Families.of(store, (String) r[0]));
		List<View.Row> rows = new ArrayList<>();
		int short_ = 0;
		for ( long family : owing(store) ) {
			Families.Family f = Families.find(store, family);
			double owed = p.hours() + extra.getOrDefault(family, 0.0), worked = hours.getOrDefault(family, new double[2])[0], waiting = hours.getOrDefault(family, new double[2])[1], missing = owed - worked;
			String[] outcome = outcomes.get(family);
			String decision = outcome == null ? "" : switch ( outcome[0] ) {
				case "charged" -> "Charged " + outcome[1];
				case "paused" -> "Scholarships paused";
				default -> "Excused";
			};
			List<View.Action> actions = new ArrayList<>();
			String path = BASE + "/periods/" + p.id() + "/families/" + family;
			if ( over && missing > 0 && outcome == null ) {
				long cents = Math.round(missing * p.feePerHour());
				if ( cents > 0 ) actions.add(new View.Action("Charge " + Ledger.money(cents), path + "/charge", true, true, "Charge " + FamilyPages.name(f) + " " + Ledger.money(cents) + " for " + Volunteers.hours(missing) + " missing hours?"));
				if ( scholars.contains(family) ) actions.add(new View.Action("Pause scholarships", path + "/pause", true, true, "Pause this family's scholarships? They stop coming off tuition until resumed."));
				actions.add(View.Action.post("Excuse", path + "/excuse"));
			}
			if ( missing > 0 ) short_++;
			rows.add(new View.Row(List.of(View.Cell.of(FamilyPages.name(f)), View.Cell.of(Volunteers.hours(owed)), View.Cell.meter(Volunteers.hours(worked), owed == 0 ? 1 : worked / owed),
				   View.Cell.of(waiting == 0 ? "" : Volunteers.hours(waiting)), new View.Cell(missing > 0 ? Volunteers.hours(missing) : "", null, missing > 0), View.Cell.of(decision)), actions));
		}
		View view = new View(p.name(), BASE);
		view.add(View.Block.facts(null, List.of(new View.Fact("Dates", p.dates()), new View.Fact("Hours per family", Volunteers.hours(p.hours())),
			   new View.Fact("Fee per missing hour", p.feePerHour() == 0 ? "None" : Ledger.money(p.feePerHour())), new View.Fact("Families short", String.valueOf(short_))), List.of()));
		view.add(View.Block.table("Families", new View.Table(List.of("Family", "Owes", "Worked", "Waiting to confirm", "Short", "Decision"), rows, "No families with active students."), List.of()));
		view.add(View.Block.note(null, over ? "Choose for each family that's short: charge the missing hours, pause its scholarships, or excuse it."
			   : "Families still short get an email 30 and 7 days before " + p.ends().format(StudentPages.DAY) + ". Once it ends, you choose what happens for each family that's short.", List.of()));
		Web.render(ctx, view);

	}

	// ---- the portal ----

	/** What the signed-in account may log hours for: label -> { family, student or null, parent or null }. */
	private static Map<String, Object[]> workers ( Context ctx, PostgresStore store ) throws SQLException {

		Map<String, Object[]> workers = new java.util.LinkedHashMap<>();
		String account = ParentPages.signedIn(ctx), self = ParentPages.parents().selfOf(account);
		if ( !self.isEmpty() ) { // a student's own login (a teen's, or an adult student's)
			workers.put(ME, new Object[]{ Families.of(store, self), self, null });
			return workers;
		}
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<Long> families = ParentPages.families(ctx, store);
		for ( long f : families ) workers.put(families.size() == 1 ? ME : ME + ", for " + FamilyPages.name(Families.find(store, f)), new Object[]{ f, null, account });
		for ( String child : ParentPages.children(ctx) ) workers.put(students.getDisplay(child) + " · " + child, new Object[]{ Families.of(store, child), child, null });
		return workers;

	}

	private static void portalPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		Map<String, Object[]> workers = workers(ctx, store);
		Set<Long> families = new LinkedHashSet<>();
		for ( Object[] w : workers.values() ) families.add((Long) w[0]);
		View view = new View("Volunteer hours", "/parent");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		if ( families.isEmpty() ) {
			Web.render(ctx, view.add(View.Block.note(null, "Hours count for a family. Ask the studio to link your account to your children.", List.of())));
			return;
		}
		LocalDate today = Core.Utilities.Chronos.today();
		for ( Period p : periods(store) ) {
			if ( p.ends().isBefore(today.minusDays(90)) || p.starts().isAfter(today) ) continue;
			Map<Long, double[]> hours = hours(store, p);
			Map<Long, Double> extra = extra(store, p);
			List<View.Row> rows = new ArrayList<>();
			for ( long f : families ) {
				double owed = p.hours() + extra.getOrDefault(f, 0.0), worked = hours.getOrDefault(f, new double[2])[0], waiting = hours.getOrDefault(f, new double[2])[1];
				rows.add(new View.Row(List.of(View.Cell.of(FamilyPages.name(Families.find(store, f))), View.Cell.of(Volunteers.hours(owed)), View.Cell.meter(Volunteers.hours(worked), owed == 0 ? 1 : worked / owed),
					   View.Cell.of(waiting == 0 ? "" : Volunteers.hours(waiting))), List.of()));
			}
			view.add(View.Block.table(p.name() + ": " + p.dates(), new View.Table(List.of("Family", "Hours owed", "Hours confirmed", "Waiting for the studio"), rows, ""), List.of()));
		}
		view.add(View.Block.form("Log your hours", "A teacher or the studio confirms them; then they count for your family. Show shifts count on their own.",
			   new View.Inline(PORTAL, List.of(new View.Filter("who", "Who volunteered", workers.keySet().iterator().next(), new ArrayList<>(workers.keySet())),
				   new View.Filter("on", "Day", today.toString(), null, "date"), new View.Filter("hours", "Hours", "", null), new View.Filter("what", "What you did", "", null)), "Log")));
		List<View.Row> rows = new ArrayList<>();
		StringBuilder in = new StringBuilder();
		for ( long f : families ) in.append(in.isEmpty() ? "" : ",").append(f);
		for ( Log l : logs(store, "and family_id in (" + in + ") order by worked_on desc, id desc limit 100") ) // in: numbers from the database, not typed
			rows.add(new View.Row(List.of(View.Cell.of(l.on().format(StudentPages.DAY)), View.Cell.of(who(l)), View.Cell.of(Volunteers.hours(l.hours())), View.Cell.of(l.what()),
				   new View.Cell("pending".equals(l.status()) ? "Waiting" : "confirmed".equals(l.status()) ? "Confirmed" : "Declined", null, "declined".equals(l.status()))), List.of()));
		view.add(View.Block.table("Hours logged", new View.Table(List.of("Day", "Who", "Hours", "What", "Status"), rows, "No hours logged yet."), List.of()));
		Web.render(ctx, view);

	}

	private static void portalLog ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String who = form(ctx, "who");
		Map<String, Object[]> workers = workers(ctx, store);
		Object[] w = who.contains(" · ") ? workers.values().stream().filter(x -> x[1] != null && who.endsWith(" · " + x[1])).findFirst().orElse(null) : workers.get(who); // a child by their ID
		Entry e = entry(ctx);
		if ( w == null || e == null ) {
			ctx.status(422);
			portalPage(ctx, "Choose who volunteered, the day (within the last year), the hours (more than 0, up to 24) and what you did (up to 200 characters).");
			return;
		}
		String account = ParentPages.signedIn(ctx);
		long family = (Long) w[0];
		Sql.update(store, "insert into volunteer_hour_logs (studio_id, family_id, student_id, parent_id, worked_on, hours, what, logged_by, logged_as) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?)",
			   family, w[1], w[2], java.sql.Date.valueOf(e.on()), e.hours(), store.seal(e.what().getBytes(StandardCharsets.UTF_8), "volunteer-log:" + family), account,
			   ParentPages.parents().selfOf(account).isEmpty() ? "parent" : "student");
		ctx.redirect(PORTAL);

	}

	private record Entry( LocalDate on, BigDecimal hours, String what ) { }

	/** The day, hours and what from a log form; null when any is off. */
	private static Entry entry ( Context ctx ) {

		LocalDate on = Scholarships.day(form(ctx, "on")), today = Core.Utilities.Chronos.today();
		String hours = form(ctx, "hours"), what = form(ctx, "what");
		if ( on == null || on.isAfter(today) || on.isBefore(today.minusYears(1)) || !hours.matches("\\d{1,2}(\\.\\d{1,2})?") || what.isEmpty() || what.length() > 200 ) return null;
		BigDecimal h = new BigDecimal(hours);
		return h.signum() > 0 && h.compareTo(BigDecimal.valueOf(24)) <= 0 ? new Entry(on, h, what) : null;

	}

	// ---- reminders ----

	/** Emails families short of a requirement's hours, 30 and 7 days before it ends (each once). Hourly; safe to repeat. */
	static void remind ( StudioDirectory studios, LocalDate today, Function<String, String> origin ) throws Exception {

		studios.each("Volunteer hour reminders", ( store, key ) -> remind(store, Zones.local(today), origin.apply(key)));

	}

	static void remind ( PostgresStore store, LocalDate today, String origin ) throws Exception {

		String studio = EntityMapper.get(ConfigEntity.class).studioName();
		for ( Period p : periods(store) ) {
			long days = ChronoUnit.DAYS.between(today, p.ends());
			String when = days > 7 && days <= 30 ? "30" : days >= 0 && days <= 7 ? "7" : null;
			Map<Long, Double> extra = when == null ? Map.of() : extra(store, p);
			if ( when == null || p.hours() <= 0 && extra.isEmpty() ) continue;
			Map<Long, double[]> hours = hours(store, p);
			for ( long family : owing(store) ) {
				double owed = p.hours() + extra.getOrDefault(family, 0.0), missing = owed - hours.getOrDefault(family, new double[2])[0];
				Families.Family f = Families.find(store, family);
				if ( missing <= 0 || f == null ) continue;
				Set<String> parents = new LinkedHashSet<>();
				for ( String s : f.students() ) parents.addAll(ParentPages.parents().parentsOf(s));
				for ( String parent : parents ) {
					String email = ParentPages.parents().getFieldValue(parent, EMAIL);
					if ( !ParentPages.parents().isActive(parent) || !Mail.isAddress(email) ) continue;
					Mail.queue(store, studio, new Mail.Message(email, null, "Volunteer hours: " + Volunteers.hours(missing) + " to go by " + p.ends().format(StudentPages.DAY),
						   "Hello " + ParentPages.parents().name(parent) + ",\n\nYour family has " + Volunteers.hours(owed - missing) + " of its " + Volunteers.hours(owed) + " volunteer hours for "
						   + p.name() + ", which ends " + p.ends().format(StudentPages.DAY) + ". Hours you've logged count once the studio confirms them.\n\nLog hours and see your total: " + origin + PORTAL + "\n"),
						   "hours-reminder:" + p.id() + ":" + family + ":" + when + ":" + parent);
				}
			}
		}

	}

	// ---- export ----

	/** Requirements, logged hours and decisions, for the studio's data download. */
	static String csv ( PostgresStore store ) throws SQLException {

		StringBuilder out = new StringBuilder("record,requirement_or_family,from_or_day,to_or_who,hours,fee_or_what,status\n");
		for ( Period p : periods(store) )
			out.append(String.join(",", "requirement", Csv.cell(p.name()), p.starts().toString(), p.ends().toString(), Volunteers.hours(p.hours()), Payments.dollars(p.feePerHour()), "")).append('\n');
		for ( Log l : logs(store, "order by worked_on, id") )
			out.append(String.join(",", "hours", "FAMILY-" + l.family(), l.on().toString(), Csv.cell(l.student() != null ? l.student() : l.parent()), Volunteers.hours(l.hours()), Csv.cell(l.what()), l.status())).append('\n');
		for ( Object[] r : Sql.rows(store, "select p.name, o.family_id, o.outcome, o.cents from volunteer_hour_outcomes o join volunteer_periods p on p.id = o.period_id where o.studio_id = {studio}") )
			out.append(String.join(",", "decision", Csv.cell((String) r[0]), "", "FAMILY-" + r[1], "", Payments.dollars(((Number) r[3]).longValue()), (String) r[2])).append('\n');
		return out.toString();

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

}
