package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Tuition by classes a week. The studio bills monthly, quarterly or both (then each student's plan says which), from a
 * table of prices for 1 to 6 or more classes a week, set for a month and a quarter separately; the studio's class price
 * is the drop-in price. Each cycle staff see what everyone owes and charge them all once. At check-in a student on a plan
 * pays nothing while the plan covers it; missed classes aren't taken off, they can be made up later in the same cycle
 * (and reset when it ends); a class beyond what the plan covers so far costs the drop-in price, as does every class for a
 * drop-in student or anyone in no class.
 */
final class TuitionPricing {

	private TuitionPricing () { }

	static final String MONTHLY = "Monthly", QUARTERLY = "Quarterly", DROP_IN = "Drop-in";

	record Settings( String billing, String defaultPlan, int quarterStart ) {

		static final Settings DEFAULT = new Settings("monthly", MONTHLY, 1);

	}

	/** A billing cycle: "M2027-01" (January 2027) or "Q2027-09" (the quarter starting September 2027). */
	record Cycle( String key, String label, LocalDate start, LocalDate end ) { }

	/** One student's tuition for a cycle. */
	record Line( String student, String plan, int perWeek, Long price, double discount, long amount, boolean charged ) { }

	// ---- reading ----

	static Settings settings ( PostgresStore store ) throws Exception {

		List<Object[]> rows = Sql.rows(store, "select billing, default_plan, quarter_start from tuition_settings where studio_id = {studio}");
		return rows.isEmpty() ? Settings.DEFAULT : new Settings((String) rows.getFirst()[0], (String) rows.getFirst()[1], ((Number) rows.getFirst()[2]).intValue());

	}

	/** Prices in cents by classes a week (1-6): { monthly, quarterly }, either null when not set. */
	static Map<Integer, Long[]> prices ( PostgresStore store ) throws Exception {

		Map<Integer, Long[]> prices = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select per_week, monthly, quarterly from tuition_prices where studio_id = {studio}") )
			prices.put(((Number) r[0]).intValue(), new Long[]{ r[1] == null ? null : ((Number) r[1]).longValue(), r[2] == null ? null : ((Number) r[2]).longValue() });
		return prices;

	}

	/** The student's plan, within how the studio bills: their own choice, or the studio's default. */
	static String plan ( Settings s, String student ) throws Exception {

		Object saved = EntityMapper.get(StudentsRegistryEntity.class).getStudent(student).getFieldValue(TUITION_PLAN); // their own file: the registry's copy missed plans saved before it was kept in step
		String own = saved == null ? "" : String.valueOf(saved).strip();
		String plan = List.of(MONTHLY, QUARTERLY, DROP_IN, PunchCards.PLAN).stream().filter(p -> p.equalsIgnoreCase(own)).findFirst().orElse(s.defaultPlan());
		if ( plan.equals(DROP_IN) || plan.equals(PunchCards.PLAN) ) return plan;
		return s.billing().equals("monthly") ? MONTHLY : s.billing().equals("quarterly") ? QUARTERLY : plan;

	}

	/** Classes a week from the student's classes (a class on Monday and Wednesday is two), up to 6. */
	static int perWeek ( PostgresStore store, String student ) throws Exception {

		int n = 0;
		for ( Rosters.SchoolClass c : Rosters.classesOf(store, student) )
			for ( String day : c.days().split("[\\s,]+") ) if ( !day.isBlank() ) n++;
		return Math.min(6, n);

	}

	static Cycle cycle ( Settings s, String plan, LocalDate day ) {

		if ( plan.equals(QUARTERLY) ) {
			int offset = Math.floorMod(day.getMonthValue() - s.quarterStart(), 3);
			YearMonth first = YearMonth.from(day).minusMonths(offset);
			YearMonth last = first.plusMonths(2);
			return new Cycle("Q" + first, month(first) + " to " + month(last), first.atDay(1), last.atEndOfMonth());
		}
		YearMonth m = YearMonth.from(day);
		return new Cycle("M" + m, month(m), m.atDay(1), m.atEndOfMonth());

	}

	private static String month ( YearMonth m ) { return m.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + m.getYear(); }

	/** Classes the plan covers from the cycle's start up to day: classes a week times the weeks begun so far. */
	static int covered ( int perWeek, LocalDate start, LocalDate day ) {

		return perWeek * (int) (ChronoUnit.DAYS.between(start, day) / 7 + 1);

	}

	// ---- check-ins ----

	/** What a check-in costs before the discount (TuitionEntriesRegistry.checkInPrice). */
	static double checkInPrice ( String student, String className, LocalDate day ) throws Exception {

		double dropIn = EntityMapper.get(ConfigEntity.class).classPrice();
		PostgresStore store = Uploads.store();
		if ( store == null ) return dropIn;
		Settings s = settings(store);
		if ( plan(s, student).equals(PunchCards.PLAN) ) return PunchCards.use(store, student, day, className) ? 0 : dropIn; // one punch, or the drop-in price with none left
		if ( prices(store).isEmpty() ) return dropIn; // no price table yet: every check-in costs the class price, as before
		String plan = plan(s, student);
		int perWeek = perWeek(store, student);
		if ( plan.equals(DROP_IN) || perWeek == 0 ) return dropIn;
		Cycle c = cycle(s, plan, day);
		long attended = AttendanceRegistry.visits(c.start(), day, student).stream().filter(v -> !AttendanceRegistry.OPEN_PRACTICE.equals(v.className())).count(); // this one included
		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		Set<String> back = entries.takenBack(student);
		long extras = entries.forStudent(student).stream().filter(e -> entries.isCheckInCharge(e) && !back.contains(e)
			   && !entries.date(e).isBefore(c.start()) && !entries.date(e).isAfter(day)).count(); // classes already paid as extras don't use up the plan
		return attended - extras > covered(perWeek, c.start(), day) ? dropIn : 0;

	}

	// ---- a cycle's charges ----

	/** Everyone billed by this kind of cycle ("Monthly" or "Quarterly"), with what they owe for the cycle holding day. */
	static List<Line> lines ( PostgresStore store, String plan, Cycle c ) throws Exception {

		Settings s = settings(store);
		Map<Integer, Long[]> prices = prices(store);
		Map<String, Long> charged = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select student_id, amount from tuition_charges where studio_id = {studio} and cycle = ?", c.key()) ) charged.put((String) r[0], ((Number) r[1]).longValue());
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<Line> lines = new ArrayList<>();
		for ( String student : Rosters.activeLevels().keySet() ) {
			if ( !plan(s, student).equals(plan) ) continue;
			int n = perWeek(store, student);
			Long[] row = n == 0 ? null : prices.get(n);
			Long price = row == null ? null : row[plan.equals(QUARTERLY) ? 1 : 0];
			double discount = students.getStudent(student).discount();
			long amount = charged.containsKey(student) ? charged.get(student) : price == null ? 0 : Math.round(price * (1 - discount / 100));
			lines.add(new Line(student, plan, n, price, discount, amount, charged.containsKey(student)));
		}
		lines.sort(java.util.Comparator.comparing(l -> students.getDisplay(l.student()).toLowerCase(Locale.ROOT)));
		return lines;

	}

	static void register ( Web.Site site ) {

		site.get("/tuition", TuitionPricing::runPage);
		site.post("/tuition/charge", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			String plan = QUARTERLY.equals(ctx.queryParam("plan")) ? QUARTERLY : MONTHLY;
			Cycle c = cycle(settings(store), plan, "next".equals(ctx.queryParam("which")) ? nextStart(settings(store), plan) : Core.Utilities.Chronos.today());
			TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
			Scholarships.Ready scholarships = Scholarships.ready(store);
			int n = 0;
			for ( Line l : lines(store, plan, c) ) {
				if ( l.charged() || l.amount() <= 0 ) continue;
				// recorded first, so a second press (or a retry) can't charge anyone twice
				if ( Sql.update(store, "insert into tuition_charges (studio_id, student_id, cycle, per_week, amount, charged_by) values ({studio}, ?, ?, ?, ?, ?) on conflict do nothing",
					   l.student(), c.key(), l.perWeek(), l.amount(), SignedIn.adminID()) != 1 ) continue;
				LocalDate day = c.start().isAfter(Core.Utilities.Chronos.today()) ? c.start() : Core.Utilities.Chronos.today();
				entries.chargeTuition(l.student(), day, l.amount() / 100.0,
					   "Tuition, " + c.label() + " (" + l.perWeek() + (l.perWeek() == 1 ? " class" : l.perWeek() == 6 ? " or more classes" : " classes") + " a week)", SignedIn.adminID(), "tuition:" + c.key());
				Scholarships.apply(store, scholarships, l.student(), c, l.amount(), day);
				n++;
			}
			ServerMain.LOG.info("Tuition charged: studio=" + ServerMain.studioKey(ctx) + " cycle=" + c.key() + " students=" + n + " admin=" + SignedIn.adminID());
			ctx.redirect("/tuition?plan=" + plan + ("next".equals(ctx.queryParam("which")) ? "&which=next" : ""));
		});
		site.get("/tuition/pricing", ctx -> pricingPage(ctx, null));
		site.post("/tuition/pricing", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			String billing = form(ctx, "billing"), defaultPlan = form(ctx, "default"), quarter = form(ctx, "quarter");
			Long dropIn = cents(form(ctx, "dropin"));
			Map<Integer, Long[]> prices = new LinkedHashMap<>();
			boolean bad = !List.of("monthly", "quarterly", "both").contains(billing) || !List.of(MONTHLY, QUARTERLY, DROP_IN).contains(defaultPlan) || !quarter.matches("[1-9]|1[0-2]") || dropIn == null;
			for ( int i = 1; i <= 6; i++ ) {
				String m = form(ctx, "m" + i), q = form(ctx, "q" + i);
				Long mc = m.isEmpty() ? null : cents(m), qc = q.isEmpty() ? null : cents(q);
				if ( !m.isEmpty() && mc == null || !q.isEmpty() && qc == null ) bad = true;
				prices.put(i, new Long[]{ mc, qc });
			}
			if ( bad ) {
				ctx.status(422);
				pricingPage(ctx, "Enter prices in dollars (like 120 or 120.50), or leave a box empty.");
				return;
			}
			Sql.update(store, "insert into tuition_settings (studio_id, billing, default_plan, quarter_start) values ({studio}, ?, ?, ?) on conflict (studio_id) do update set "
				   + "billing = excluded.billing, default_plan = excluded.default_plan, quarter_start = excluded.quarter_start", billing, defaultPlan, Integer.parseInt(quarter));
			Sql.update(store, "delete from tuition_prices where studio_id = {studio}");
			for ( var p : prices.entrySet() )
				if ( p.getValue()[0] != null || p.getValue()[1] != null )
					Sql.update(store, "insert into tuition_prices (studio_id, per_week, monthly, quarterly) values ({studio}, ?, ?, ?)", p.getKey(), p.getValue()[0], p.getValue()[1]);
			EntityMapper.get(ConfigEntity.class).setClassPrice(dropIn / 100.0);
			ServerMain.LOG.info("Tuition prices saved: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			ctx.redirect("/tuition");
		});

	}

	private static LocalDate nextStart ( Settings s, String plan ) { return cycle(s, plan, Core.Utilities.Chronos.today()).end().plusDays(1); }

	// ---- pages ----

	private static void runPage ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.render(ctx, new View("Tuition", null).add(View.Block.note(null, "Tuition by classes a week needs the PointeHQ service.", List.of())));
			return;
		}
		Settings s = settings(store);
		Map<Integer, Long[]> prices = prices(store);
		View view = new View("Tuition", null);
		if ( Session.allows(PERM_FINANCES) ) view.aside(View.Block.note("Late fees", "A fee on tuition left unpaid past a grace period, with a warning first.", List.of(View.Action.link("Late fees…", LateFees.PAGE))));
		if ( Session.allows(PERM_FINANCES) ) view.aside(View.Block.note("Scholarships", "Funds and awards that come off each tuition charge, with their contracts.", List.of(View.Action.link("Scholarships…", Scholarships.BASE))));
		if ( prices.isEmpty() ) {
			view.add(View.Block.note("Set your prices first", "Enter what 1 to 6 classes a week cost for a month and for a quarter, and the drop-in price. Until then, every check-in is charged the class price, as before.",
				   List.of(View.Action.link("Set the prices", "/tuition/pricing").asMain())));
			Web.render(ctx, view);
			return;
		}
		List<String> plans = s.billing().equals("both") ? List.of(MONTHLY, QUARTERLY) : List.of(s.billing().equals("quarterly") ? QUARTERLY : MONTHLY);
		String plan = ctx.queryParam("plan") != null && plans.contains(ctx.queryParam("plan")) ? ctx.queryParam("plan") : plans.getFirst();
		boolean next = "next".equals(ctx.queryParam("which"));
		Cycle c = cycle(s, plan, next ? nextStart(s, plan) : Core.Utilities.Chronos.today());
		List<Line> lines = lines(store, plan, c);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> rows = new ArrayList<>();
		long due = 0;
		int toCharge = 0;
		Scholarships.Ready scholarships = Scholarships.ready(store);
		Map<String, Long> taken = Scholarships.taken(store, c);
		for ( Line l : lines ) {
			long off = l.charged() ? taken.getOrDefault(l.student(), 0L) : Scholarships.uses(scholarships, l.student(), c, l.amount()).stream().mapToLong(Scholarships.Use::cents).sum();
			String status = l.charged() ? "Charged" : l.perWeek() == 0 ? "In no classes" : l.price() == null ? "No price for " + l.perWeek() + " a week" : "To charge";
			if ( !l.charged() && l.amount() > 0 ) {
				due += l.amount();
				toCharge++;
			}
			rows.add(new View.Row(List.of(View.Cell.link(students.getDisplay(l.student()), "/students/" + l.student()), View.Cell.of(l.perWeek() == 6 ? "6 or more" : String.valueOf(l.perWeek())),
				   View.Cell.of(l.price() == null ? "" : Ledger.money(l.price())), View.Cell.of(l.discount() == 0 ? "" : trim(l.discount()) + "%"), View.Cell.of(l.amount() == 0 ? "" : Ledger.money(l.amount())),
				   View.Cell.of(off == 0 ? "" : "−" + Ledger.money(off)), new View.Cell(status, null, status.startsWith("No price"))), List.of()));
		}
		List<View.Action> switches = new ArrayList<>();
		for ( String p : plans ) for ( String w : List.of("this", "next") ) {
			boolean here = p.equals(plan) && w.equals(next ? "next" : "this");
			if ( !here ) switches.add(View.Action.link((w.equals("this") ? "This " : "Next ") + (p.equals(QUARTERLY) ? "quarter" : "month"), "/tuition?plan=" + p + (w.equals("next") ? "&which=next" : "")));
		}
		view.add(View.Block.facts((plan.equals(QUARTERLY) ? "Quarter: " : "Month: ") + c.label(), List.of(new View.Fact("Dates", c.start().format(StudentPages.DAY) + " to " + c.end().format(StudentPages.DAY)),
			   new View.Fact("Students on this plan", String.valueOf(lines.size())), new View.Fact("Still to charge", toCharge == 0 ? "Nobody" : toCharge + (toCharge == 1 ? " student, " : " students, ") + Ledger.money(due))),
			   toCharge == 0 ? switches : concat(View.Action.danger("Charge " + toCharge + (toCharge == 1 ? " student " : " students ") + Ledger.money(due), "/tuition/charge?plan=" + plan + (next ? "&which=next" : ""),
				   "Put " + c.label() + "'s tuition on " + toCharge + (toCharge == 1 ? " student's" : " students'") + " balances (" + Ledger.money(due) + " in all)? Each student is charged once for this cycle.").asMain(), switches)));
		view.add(View.Block.table("Students", new View.Table(List.of("Student", "Classes a week", "Price", "Discount", "Amount", "Scholarship", ""), rows, "No students on this plan."),
			   List.of(View.Action.link("Prices and billing", "/tuition/pricing"))));
		view.add(View.Block.note("How check-ins are charged", "A student on a plan pays nothing at check-in while the plan covers it. A missed class isn't taken off: it can be made up at a later class this cycle, and unused make-ups reset when the cycle ends. A class beyond what the plan covers so far costs the drop-in price (" + Web.money(EntityMapper.get(ConfigEntity.class).classPrice()) + "), as does every class for drop-in students.", List.of()));
		Web.render(ctx, view);

	}

	private static List<View.Action> concat ( View.Action first, List<View.Action> rest ) {

		List<View.Action> all = new ArrayList<>(rest);
		all.addFirst(first);
		return all;

	}

	private static void pricingPage ( Context ctx, String problem ) throws Exception {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		Settings s = settings(store);
		Map<Integer, Long[]> prices = prices(store);
		List<String[]> rows = new ArrayList<>();
		for ( int i = 1; i <= 6; i++ ) {
			Long[] p = prices.getOrDefault(i, new Long[2]);
			rows.add(new String[]{ String.valueOf(i), i == 6 ? "6 or more classes" : i + (i == 1 ? " class" : " classes"), p[0] == null ? "" : Payments.dollars(p[0]), p[1] == null ? "" : Payments.dollars(p[1]) });
		}
		List<String[]> months = new ArrayList<>();
		for ( int m = 1; m <= 12; m++ ) months.add(new String[]{ String.valueOf(m), Month.of(m).getDisplayName(TextStyle.FULL, Locale.ENGLISH) });
		Map<String, Object> values = new HashMap<>();
		values.put("frame", Web.frame(ctx));
		values.put("problem", problem);
		values.put("billing", s.billing());
		values.put("defaultPlan", s.defaultPlan());
		values.put("quarterStart", String.valueOf(s.quarterStart()));
		values.put("dropIn", Payments.dollars(Math.round(EntityMapper.get(ConfigEntity.class).classPrice() * 100)));
		values.put("rows", rows);
		values.put("months", months);
		Web.html(ctx, "pricing.jte", values);

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	static Long cents ( String text ) {

		if ( text.isEmpty() ) return 0L;
		try {
			long c = Ledger.cents(text.replace("$", "").replace(",", ""));
			return c < 0 || c > 10_000_000 ? null : c;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static String trim ( double v ) { return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v); }

}
