package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Locale;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * Late fees on overdue tuition, on the studio's rule (staff with Finances set it): a flat amount or a percent of the
 * overdue charge, once per charge, after a grace period counted from the charge's date (its due date). Payments pay
 * the oldest charges first; a late fee never gets a fee of its own. Families are emailed a few days before; families on
 * auto-pay follow the same rule, which gives a failed charge's retry its chance first. Staff can waive a fee with a
 * reason, which is kept. Hourly, for every studio.
 */
final class LateFees {

	private LateFees () { }

	static final String PAGE = "/tuition/late-fees";
	private static final String CHECK_IN = "check-in"; // who TuitionEntriesRegistry.chargeClass records a check-in's charge as
	private static final String BY = "late fees", FLAT = "Flat amount", PERCENT = "Percent of the charge", ON = "Charge late fees"; // BY: who the fee entries are recorded by

	record Rule( boolean active, String mode, BigDecimal amount, int graceDays, int warnDays ) {

		long fee ( long overdueCents ) {

			return "percent".equals(mode) ? amount.multiply(BigDecimal.valueOf(overdueCents)).divide(BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP).longValue()
				   : amount.movePointRight(2).longValue();

		}

		String text () { return "percent".equals(mode) ? amount.stripTrailingZeros().toPlainString() + "% of the overdue charge" : Ledger.money(amount.movePointRight(2).longValue()); }

	}

	/** A charge still owed (in part), from a student's tuition. */
	/** charge: the tuition entry, or "checkins:<student>:<yyyy-mm>" for a month of drop-in check-ins; what: how emails and notes name it. */
	record Overdue( String charge, String student, LocalDate due, long cents, String what ) { }

	static void register ( Web.Site site ) {

		site.get(PAGE, LateFees::page);
		site.get(PAGE + "/{id}/waive", LateFees::waiveForm);
		site.post(PAGE, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String mode = PERCENT.equals(ctx.formParam("mode")) ? "percent" : "flat", amount = form(ctx, "amount").replace("$", "").replace("%", ""), grace = form(ctx, "grace"), warn = form(ctx, "warn");
			BigDecimal value = amount.matches("\\d{1,6}(\\.\\d{1,2})?") ? new BigDecimal(amount) : null;
			if ( store == null || value == null || !grace.matches("\\d{1,3}") || Integer.parseInt(grace) > 120 || !warn.matches("\\d{1,2}") || Integer.parseInt(warn) > 30
				   || "percent".equals(mode) && value.compareTo(BigDecimal.valueOf(100)) > 0 ) {
				refuse(ctx, "Enter the fee (a dollar amount, or a percent up to 100), the grace days (0 to 120) and the warning days (0 to 30).");
				return;
			}
			Sql.update(store, """
				   insert into late_fee_rules (studio_id, active, mode, amount, grace_days, warn_days) values ({studio}, ?, ?, ?, ?, ?)
				   on conflict (studio_id) do update set active = excluded.active, mode = excluded.mode, amount = excluded.amount, grace_days = excluded.grace_days, warn_days = excluded.warn_days""",
				   ON.equals(ctx.formParam("active")), mode, value, Integer.parseInt(grace), Integer.parseInt(warn));
			ServerMain.LOG.info("Late fee rule changed: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			ctx.redirect(PAGE);
		});
		site.post(PAGE + "/{id}/waive", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String id = ctx.pathParam("id"), reason = form(ctx, "reason");
			List<Object[]> found = store == null || !id.matches("\\d{1,18}") ? List.of()
				   : Sql.rows(store, "select student_id, cents, status, fee from late_fees where studio_id = {studio} and id = ? and status in ('warned', 'charged')", Long.parseLong(id));
			if ( found.isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			if ( reason.isEmpty() || reason.length() > 500 ) {
				refuse(ctx, "Write why the fee is waived (up to 500 characters); it's kept with the fee.");
				return;
			}
			Object[] f = found.getFirst();
			if ( "charged".equals(f[2]) && f[3] != null ) // the fee is on the books: a credit takes it back
				EntityMapper.get(TuitionEntriesRegistry.class).adjust((String) f[0], true, dollars(((Number) f[1]).longValue()), "Late fee waived: " + reason, Session.adminName());
			Sql.update(store, "update late_fees set status = 'waived', reason = ?, decided_by = ? where studio_id = {studio} and id = ?", reason, SignedIn.adminID(), Long.parseLong(id));
			ctx.redirect(PAGE);
		});

	}

	// ---- the hourly run ----

	static void hourly ( StudioDirectory studios, LocalDate today, Function<String, String> origin ) throws Exception {

		studios.each("Late fees", ( store, key ) -> run(store, Zones.local(today), origin.apply(key)));

	}

	/**
	 * Warns about fees coming in the next few days, and charges those due, each once. A fee is never charged without
	 * its warning first: a charge already past its fee date (an old debt when the rule is turned on) is warned now and
	 * charged after the full warning period. The warning names the last day to pay; the fee comes the day after.
	 */
	static void run ( PostgresStore store, LocalDate today, String origin ) throws Exception {

		Rule rule = rule(store);
		if ( !rule.active() || rule.amount().signum() == 0 ) return;
		Map<String, Object[]> known = new HashMap<>(); // charge -> status, charge_on
		for ( Object[] r : Sql.rows(store, "select charge, status, charge_on from late_fees where studio_id = {studio}") ) known.put((String) r[0], r);
		for ( Overdue o : overdue(store) ) {
			Object[] row = known.get(o.charge());
			if ( row != null && !"warned".equals(row[1]) ) continue;
			long fee = rule.fee(o.cents());
			if ( fee <= 0 ) continue;
			if ( row == null ) {
				LocalDate feeOn = o.due().plusDays(rule.graceDays()), chargeOn = later(feeOn, today.plusDays(rule.warnDays()));
				if ( !today.isBefore(feeOn.minusDays(rule.warnDays()))
					   && Sql.update(store, "insert into late_fees (studio_id, charge, student_id, due_on, cents, status, charge_on) values ({studio}, ?, ?, ?, ?, 'warned', ?) on conflict do nothing",
					   o.charge(), o.student(), java.sql.Date.valueOf(o.due()), fee, java.sql.Date.valueOf(chargeOn)) == 1 ) warn(store, o, fee, chargeOn, origin);
				continue;
			}
			if ( !today.isAfter(((java.sql.Date) row[2]).toLocalDate()) ) continue;
			// claimed first, so a crash after can't charge twice (it would leave the fee uncharged, never doubled)
			int claimed = Sql.update(store, "update late_fees set status = 'charged', cents = ? where studio_id = {studio} and charge = ? and status = 'warned'", fee, o.charge());
			if ( claimed == 0 ) continue;
			String entry = EntityMapper.get(TuitionEntriesRegistry.class).adjust(o.student(), false, dollars(fee), "Late fee: " + o.what(), BY);
			Sql.update(store, "update late_fees set fee = ? where studio_id = {studio} and charge = ?", entry, o.charge());
		}

	}

	private static LocalDate later ( LocalDate a, LocalDate b ) { return a.isAfter(b) ? a : b; }

	/**
	 * Each student's charges still owed in part, oldest first: payments and credits pay the oldest charges first.
	 * Late fees (the entries this job records) are never charges that get a fee of their own.
	 */
	static List<Overdue> overdue ( PostgresStore store ) throws Exception {

		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		Map<String, List<String>> byStudent = new HashMap<>(); // one pass over the entries, not one per student
		for ( String e : entries.getOrderedIDs() ) byStudent.computeIfAbsent(entries.getFieldValue(e, STUDENT), k -> new ArrayList<>()).add(e);
		List<Overdue> owed = new ArrayList<>();
		for ( var b : byStudent.entrySet() ) {
			List<String> list = new ArrayList<>(b.getValue());
			list.sort(java.util.Comparator.comparing(entries::date)); // stable: entry order within a day, as forStudent
			if ( list.stream().mapToDouble(entries::amount).sum() > -0.005 ) continue;
			long credit = 0; // payments and credits, less voided payments
			for ( String e : list ) if ( entries.amount(e) > 0 || VOID.equals(entries.kind(e)) ) credit += Math.round(entries.amount(e) * 100);
			Map<java.time.YearMonth, Long> checkIns = new java.util.TreeMap<>(); // unpaid drop-ins, a month at a time: one fee per month, not per class
			for ( String e : list ) {
				if ( entries.amount(e) >= 0 || VOID.equals(entries.kind(e)) ) continue;
				long cents = Math.round(-entries.amount(e) * 100), paid = Math.max(0, Math.min(credit, cents));
				credit -= paid;
				if ( cents <= paid || BY.equals(entries.getFieldValue(e, DECIDED_BY)) ) continue;
				if ( CHECK_IN.equals(entries.getFieldValue(e, DECIDED_BY)) ) checkIns.merge(java.time.YearMonth.from(entries.date(e)), cents - paid, Long::sum);
				else owed.add(new Overdue(e, b.getKey(), entries.date(e), cents - paid, kind(entries, e) + " of " + entries.date(e).format(StudentPages.DAY)));
			}
			for ( var m : checkIns.entrySet() )
				owed.add(new Overdue("checkins:" + b.getKey() + ":" + m.getKey(), b.getKey(), m.getKey().atEndOfMonth(), m.getValue(),
					   "Drop-in classes in " + m.getKey().getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + m.getKey().getYear()));
		}
		return owed;

	}

	private static void warn ( PostgresStore store, Overdue o, long fee, LocalDate feeOn, String origin ) throws Exception {

		var s = EntityMapper.get(StudentsRegistryEntity.class).getMapForID(o.student());
		String child = s.get(FIRST_NAME) + " " + s.get(LAST_NAME), studio = EntityMapper.get(ConfigEntity.class).studioName();
		for ( String parent : ParentPages.parents().parentsOf(o.student()) ) {
			String email = ParentPages.parents().getFieldValue(parent, EMAIL);
			if ( ParentPages.parents().isActive(parent) && Mail.isAddress(email) )
				Mail.queue(store, studio, new Mail.Message(email, null, "A late fee is coming on " + feeOn.format(StudentPages.DAY), "Hello,\n\n" + child + "'s " + o.what().substring(0, 1).toLowerCase(Locale.ROOT) + o.what().substring(1)
					   + " still has " + Ledger.money(o.cents()) + " to pay. If it isn't paid by " + feeOn.format(StudentPages.DAY) + ", a late fee of "
					   + Ledger.money(fee) + " is added.\n\nPay or see the details: " + origin + "/parent/children/" + o.student() + "\n\nIf you've already paid, thank you, and please ignore this.\n"),
					   "late-fee-warning:" + o.charge() + ":" + parent);
		}

	}

	// ---- the page ----

	private static void page ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
		PostgresStore store = Uploads.store();
		View view = new View("Late fees", "/tuition");
		if ( store == null ) {
			Web.render(ctx, view.add(View.Block.note(null, "Late fees need the PointeHQ service.", List.of())));
			return;
		}
		Rule rule = rule(store);
		view.add(View.Block.form("The rule", rule.active() ? "On: " + rule.text() + ", " + rule.graceDays() + " days after the due date, with a warning " + rule.warnDays() + " days before."
			   : "Off. A fee comes once per overdue charge, never on another fee; payments pay the oldest charges first.", new View.Inline(PAGE, List.of(
			   new View.Filter("active", "Late fees", rule.active() ? ON : "", List.of(ON), "checks"), new View.Filter("mode", "Fee", "percent".equals(rule.mode()) ? PERCENT : FLAT, List.of(FLAT, PERCENT)),
			   new View.Filter("amount", "Amount (dollars, or percent)", rule.amount().stripTrailingZeros().toPlainString(), null),
			   new View.Filter("grace", "Days after the due date", String.valueOf(rule.graceDays()), null), new View.Filter("warn", "Warn this many days before", String.valueOf(rule.warnDays()), null)), "Save")));
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> rows = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, student_id, due_on, cents, status, reason from late_fees where studio_id = {studio} order by created desc limit 200") ) {
			String status = switch ( (String) r[4] ) {
				case "warned" -> "Warned";
				case "charged" -> "Charged";
				default -> "Waived: " + r[5];
			};
			rows.add(new View.Row(List.of(View.Cell.link(students.getDisplay((String) r[1]), "/students/" + r[1]), View.Cell.of(((java.sql.Date) r[2]).toLocalDate().format(StudentPages.DAY)),
				   View.Cell.of(Ledger.money(((Number) r[3]).longValue())), View.Cell.of(status)),
				   "waived".equals(r[4]) ? List.of() : List.of(View.Action.link("Waive…", PAGE + "/" + r[0] + "/waive"))));
		}
		view.add(View.Block.table("Fees", new View.Table(List.of("Student", "Charge due", "Fee", "Status"), rows, "No late fees yet."), List.of()));
		Web.render(ctx, view);

	}

	/** The waive form (its own page, for the reason). */
	static void waiveForm ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
		Web.render(ctx, new View("Waive a late fee", PAGE).add(View.Block.form(null, "The reason is kept with the fee. A fee already charged is taken back with a credit.",
			   new View.Inline(PAGE + "/" + ctx.pathParam("id") + "/waive", List.of(View.Filter.textarea("reason", "Why", "")), "Waive"))));

	}

	// ---- helpers ----

	static Rule rule ( PostgresStore store ) throws Exception {

		List<Object[]> r = Sql.rows(store, "select active, mode, amount, grace_days, warn_days from late_fee_rules where studio_id = {studio}");
		if ( r.isEmpty() ) return new Rule(false, "flat", BigDecimal.ZERO, 10, 3);
		Object[] x = r.getFirst();
		return new Rule((Boolean) x[0], (String) x[1], (BigDecimal) x[2], ((Number) x[3]).intValue(), ((Number) x[4]).intValue());

	}

	private static String kind ( TuitionEntriesRegistry entries, String e ) {

		String kind = entries.kind(e);
		return CLASS_CHARGE.equals(kind) ? "Tuition" : kind == null ? "Charge" : kind;

	}

	private static String dollars ( long cents ) { return BigDecimal.valueOf(cents, 2).toPlainString(); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static void refuse ( Context ctx, String why ) {

		ctx.status(HttpStatus.BAD_REQUEST);
		Web.render(ctx, new View("Not saved", PAGE).add(View.Block.note(null, why, List.of(View.Action.link("Back", PAGE)))));

	}

}
