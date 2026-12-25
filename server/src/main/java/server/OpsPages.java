package server;

import Core.Databases.EntityMapper;
import Core.Databases.Migrations;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The operator's panel at the bare domain (/ops, signed in with OPS_PASSWORD and two-step): how the studios are doing
 * in counts (studios, money, usage, problems, health, weekly charts), never anyone's details (its own outreach contacts are in OutreachPages); studios started by hand
 * for a check or cash payment, with their payments; and a daily summary in Google Chat.
 */
final class OpsPages {

	private OpsPages () { }

	private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH), MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH),
		   DAY = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);
	private static final int WEEKS = 12, MONTHS = 6;
	private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

	// ---- usage: who used a studio this week (counted, never named) ----

	static LocalDate week ( LocalDate day ) { return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }

	/** Notes that who ("a:ADMIN-0001", "p:12") used studio key this week; once per server and week. */
	static void seen ( DataSource database, String key, String who ) {

		if ( database == null || key == null || who == null ) return;
		LocalDate monday = week(Core.Utilities.Chronos.today());
		if ( !SEEN.add(key + "|" + who + "|" + monday) ) return;
		if ( SEEN.size() > 50_000 ) SEEN.clear(); // shortcut: forgets and re-inserts (harmless: on conflict do nothing); fine for thousands of weekly users
		try {
			Accounts.update(database, "insert into active_weeks (studio_id, who, week) select id, ?, ? from studios where subdomain = ? on conflict do nothing", who, monday, key);
		} catch ( SQLException e ) {
			ServerMain.LOG.warning("Couldn't count a visit: " + e.getClass().getSimpleName());
		}

	}

	// ---- the overview ----

	/** The blocks at the top of /ops: tiles with last period's change, then the weekly charts. */
	static List<View.Block> overview ( Web.Site site, LocalDate today ) throws Exception {

		DataSource db = site.studios().database();
		LocalDate monday = week(today), first = monday.minusWeeks(WEEKS - 1);
		List<View.Block> blocks = new ArrayList<>();

		long[] s = longs(db, """
			   select count(*) filter (where status = 'active'), count(*) filter (where status = 'active' and billing = 'ok'),
			          count(*) filter (where status = 'active' and billing = 'free' and paid_until is not null), count(*) filter (where status = 'active' and billing = 'unpaid'),
			          count(*) filter (where status = 'active' and billing = 'free' and paid_until < ?)
			   from studios""", today);
		long[] signups = longs(db, "select count(*) filter (where created >= ?), count(*) filter (where created >= ? and created < ?) from studios where status = 'active'",
			   start(monday), start(monday.minusWeeks(1)), start(monday));
		long[] people = longs(db, """
			   select count(*) filter (where week = ? and who like 'a:%'), count(*) filter (where week = ? and who like 'a:%'),
			          count(*) filter (where week = ? and who like 'p:%'), count(*) filter (where week = ? and who like 'p:%') from active_weeks""",
			   monday, monday.minusWeeks(1), monday, monday.minusWeeks(1));
		long[] money = longs(db, "select coalesce(sum(amount_cents) filter (where paid_on > ?), 0), coalesce(sum(amount_cents) filter (where paid_on > ? and paid_on <= ?), 0) from offline_payments",
			   today.minusDays(30), today.minusDays(60), today.minusDays(30));
		blocks.add(View.Block.facts("Studios and money", List.of(
			   new View.Fact("Studios open", s[0] + " (" + s[1] + " by card, " + s[2] + " by check or cash)"),
			   new View.Fact("Payment missing", (s[3] + s[4]) + (s[3] + s[4] == 0 ? "" : " (" + s[3] + " card, " + s[4] + " past paid-until)")),
			   new View.Fact("New studios this week", s(signups[0]) + change(signups[0], signups[1], "last week")),
			   new View.Fact("Card subscriptions a month (estimate)", Web.money(cardMonthly(site))),
			   new View.Fact("Check and cash, last 30 days", Web.money(money[0] / 100.0) + change(money[0], money[1], "the 30 days before", true))), List.of()));
		long[] problems = longs(db, """
			   select (select count(*) from reports where done is null), (select coalesce(sum(count), 0) from server_errors where last_at > now() - interval '1 day'),
			          (select count(*) from mail_outbox where status = 'failed' and queued > now() - interval '7 days'),
			          (select count(*) from mail_outbox where status = 'queued' and queued < now() - interval '1 hour')""");
		blocks.add(View.Block.facts("Usage and problems", List.of(
			   new View.Fact("Staff signed in this week", s(people[0]) + change(people[0], people[1], "last week")),
			   new View.Fact("Families signed in this week", s(people[2]) + change(people[2], people[3], "last week")),
			   new View.Fact("Open reports", s(problems[0])), new View.Fact("Errors in the last day", s(problems[1])),
			   new View.Fact("Emails failed this week", s(problems[2])), new View.Fact("Emails waiting over an hour", s(problems[3]))), List.of()));

		List<String> weeks = new ArrayList<>();
		for ( int i = 0; i < WEEKS; i++ ) weeks.add(SHORT.format(first.plusWeeks(i)));
		double[] made = new double[WEEKS], staff = new double[WEEKS], families = new double[WEEKS];
		for ( Object[] r : rows(db, "select created from studios where status = 'active' and created >= ?", start(first)) ) {
			int i = index(first, week(((java.sql.Timestamp) r[0]).toInstant().atZone(Core.Utilities.Chronos.zone()).toLocalDate()));
			if ( i >= 0 ) made[i]++;
		}
		for ( Object[] r : rows(db, "select week, count(*) filter (where who like 'a:%'), count(*) filter (where who like 'p:%') from active_weeks where week >= ? group by week", first) ) {
			int i = index(first, ((java.sql.Date) r[0]).toLocalDate());
			if ( i >= 0 ) {
				staff[i] = ((Number) r[1]).doubleValue();
				families[i] = ((Number) r[2]).doubleValue();
			}
		}
		blocks.add(View.Block.chart("New studios a week", null, List.of(), new View.Chart("bars", weeks, List.of(new View.Chart.Series("New studios", list(made))), "count"), List.of()));
		blocks.add(View.Block.chart("People signed in a week", "Each person counts once a week, however often they come back.", List.of(),
			   new View.Chart("line", weeks, List.of(new View.Chart.Series("Staff", list(staff)), new View.Chart.Series("Families", list(families))), "count"), List.of()));

		LocalDate firstMonth = today.withDayOfMonth(1).minusMonths(MONTHS - 1);
		List<String> months = new ArrayList<>();
		double[] paid = new double[MONTHS];
		for ( int i = 0; i < MONTHS; i++ ) months.add(MONTH.format(firstMonth.plusMonths(i)));
		for ( Object[] r : rows(db, "select paid_on, amount_cents from offline_payments where paid_on >= ?", firstMonth) ) {
			LocalDate on = ((java.sql.Date) r[0]).toLocalDate();
			int i = (on.getYear() - firstMonth.getYear()) * 12 + on.getMonthValue() - firstMonth.getMonthValue();
			if ( i >= 0 && i < MONTHS ) paid[i] += ((Number) r[1]).doubleValue();
		}
		blocks.add(View.Block.chart("Check and cash payments a month", "Card payments are in Stripe's dashboard.", List.of(),
			   new View.Chart("bars", months, List.of(new View.Chart.Series("Recorded", list(paid))), "money"), List.of()));
		List<View.Row> lists = new ArrayList<>();
		for ( Object[] r : rows(db, "select s.id, s.name, t.list_sent from studio_setup t join studios s on s.id = t.studio_id where t.list_sent is not null and t.migrated is null order by t.list_sent") )
			lists.add(new View.Row(List.of(View.Cell.link(r[1].toString(), "/ops/studios/" + r[0]), View.Cell.of(DAY.format(((java.sql.Timestamp) r[2]).toInstant().atZone(Core.Utilities.Chronos.zone())))), List.of()));
		if ( !lists.isEmpty() ) blocks.addFirst(View.Block.table("Student lists to move over", new View.Table(List.of("Studio", "Sent"), lists, ""), List.of()));
		return blocks;

	}

	/**
	 * What the card subscriptions bring a month: each studio's price at its billable students, before loyalty discounts.
	 * shortcut: opens every card-paying studio on each look; fine for dozens of studios, keep the count in the studios table past that.
	 */
	private static double cardMonthly ( Web.Site site ) throws Exception {

		double total = 0;
		for ( Object[] r : rows(site.studios().database(), "select subdomain from studios where status = 'active' and billing = 'ok'") ) {
			Studio studio = site.studios().find((String) r[0]);
			if ( studio == null ) continue;
			synchronized ( studio ) {
				total += BillingPages.monthly(studio.run(BillingPages::billableStudents));
			}
		}
		return total;

	}

	private static String s ( long n ) { return String.valueOf(n); }

	private static String change ( long now, long before, String than ) { return change(now, before, than, false); }

	/** " (+3 vs last week)", or the money difference. */
	private static String change ( long now, long before, String than, boolean cents ) {

		long d = now - before;
		String amount = cents ? Web.money(Math.abs(d) / 100.0) : String.valueOf(Math.abs(d));
		return d == 0 ? " (same as " + than + ")" : " (" + (d > 0 ? "+" : "−") + amount + " vs " + than + ")";

	}

	private static int index ( LocalDate first, LocalDate monday ) {

		long i = java.time.temporal.ChronoUnit.WEEKS.between(first, monday);
		return i >= 0 && i < WEEKS ? (int) i : -1;

	}

	private static List<Double> list ( double[] values ) { return java.util.Arrays.stream(values).boxed().toList(); }

	private static java.sql.Timestamp start ( LocalDate day ) { return java.sql.Timestamp.from(day.atStartOfDay(Core.Utilities.Chronos.zone()).toInstant()); }

	// ---- studios ----

	static void register ( Web.Site site ) {

		DataSource db = site.studios().database();
		site.config().routes.get("/ops/studios", ctx -> {
			if ( ReportPages.operator(site, ctx) ) studios(site, ctx);
		});
		site.config().routes.get("/ops/studios/new", ctx -> {
			if ( ReportPages.operator(site, ctx) ) newStudio(ctx, Map.of(), null);
		});
		site.config().routes.post("/ops/studios/new", ctx -> {
			if ( ReportPages.operator(site, ctx) && ServerMain.csrfMatches(ctx) ) create(site, ctx);
		});
		site.config().routes.get("/ops/studios/{id}", ctx -> {
			if ( ReportPages.operator(site, ctx) ) studio(site, ctx, null);
		});
		site.config().routes.get("/ops/studios/{id}/students", ctx -> { // the list a studio sent, for moving its students over
			Long id = ReportPages.operator(site, ctx) ? id(db, ctx) : null;
			if ( id != null && !Setup.sendList(store(site, id), ctx) || id == null && ctx.status() == HttpStatus.OK ) ServerMain.notFound(ctx);
		});
		site.config().routes.post("/ops/studios/{id}/migrated", ctx -> {
			if ( !ReportPages.operator(site, ctx) || !ServerMain.csrfMatches(ctx) ) return;
			Long id = id(db, ctx);
			if ( id == null || !Setup.migrated(store(site, id)) ) ServerMain.notFound(ctx);
			else ctx.redirect("/ops/studios/" + id);
		});
		site.config().routes.post("/ops/studios/{id}/payments", ctx -> {
			if ( !ReportPages.operator(site, ctx) || !ServerMain.csrfMatches(ctx) ) return;
			Long id = id(db, ctx);
			if ( id == null ) {
				ServerMain.notFound(ctx);
				return;
			}
			String problem = record(db, id, ctx);
			if ( problem != null ) {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				studio(site, ctx, problem);
				return;
			}
			ctx.redirect("/ops/studios/" + id);
		});

	}

	private static void studios ( Web.Site site, Context ctx ) throws Exception {

		LocalDate today = Core.Utilities.Chronos.today(), monday = week(today);
		List<View.Row> rows = new ArrayList<>();
		for ( Object[] r : rows(site.studios().database(), """
			   select s.id, s.name, s.subdomain, s.status, s.billing, s.paid_until, s.created,
			          (select count(*) from active_weeks a where a.studio_id = s.id and a.week = ? and a.who like 'a:%'),
			          (select count(*) from active_weeks a where a.studio_id = s.id and a.week = ? and a.who like 'p:%')
			   from studios s order by s.created desc""", monday, monday) )
			rows.add(new View.Row(List.of(View.Cell.link(r[1].toString().isBlank() ? r[2].toString() : r[1].toString(), "/ops/studios/" + r[0]), View.Cell.of(r[2].toString()),
				   View.Cell.of(r[3].toString()), billing((String) r[4], r[5] == null ? null : ((java.sql.Date) r[5]).toLocalDate(), today), View.Cell.of(r[7].toString()),
				   View.Cell.of(r[8].toString()), View.Cell.of(SHORT.format(((java.sql.Timestamp) r[6]).toInstant().atZone(Core.Utilities.Chronos.zone())))), List.of()));
		ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
		Web.render(ctx, new View("Studios", "/ops").add(View.Block.table(null, new View.Table(List.of("Studio", "Address", "Status", "Billing", "Staff this week", "Families this week", "Started"),
			   rows, "No studios yet."), List.of(View.Action.link("Start a studio paid by check or cash", "/ops/studios/new").asMain()))));

	}

	/** How a studio pays, flagged when a payment is missing. */
	private static View.Cell billing ( String billing, LocalDate paidUntil, LocalDate today ) {

		return switch ( billing ) {
			case "ok" -> View.Cell.of("Card");
			case "unpaid" -> new View.Cell("Card payment missing", null, true);
			default -> paidUntil == null ? View.Cell.of("By arrangement") : new View.Cell("Check or cash, paid through " + SHORT.format(paidUntil) + (paidUntil.isBefore(today) ? " (overdue)" : ""),
				   null, paidUntil.isBefore(today));
		};

	}

	private static void newStudio ( Context ctx, Map<String, String> sent, String problem ) {

		ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
		View view = new View("Start a Studio", "/ops/studios");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		Web.render(ctx, view.add(View.Block.form(null, "For a studio that pays by check or cash: it opens now with no card subscription. The director gets a welcome "
			   + "email with a link to choose their username and password (it works once, for " + AccountPages.INVITE_DAYS + " days). Reminders go out 14 and 3 days before "
			   + "the paid-until date; " + Accounts.OFFLINE_GRACE_DAYS + " days after it the studio becomes read-only until the next payment is recorded. Nothing is deleted.",
			   new View.Inline("/ops/studios/new", List.of(new View.Filter("name", "Studio name", sent.getOrDefault("name", ""), null),
				   new View.Filter("subdomain", "Web address (the name before the dot)", sent.getOrDefault("subdomain", ""), null),
				   new View.Filter("address", "Street address", sent.getOrDefault("address", ""), null),
				   new View.Filter("director", "Director's first name", sent.getOrDefault("director", ""), null),
				   new View.Filter("email", "Director's email", sent.getOrDefault("email", ""), null),
				   new View.Filter("lang", "Our emails to them in", sent.getOrDefault("lang", "English"), List.of("English", "Español")),
				   new View.Filter("plan", "Plan", sent.getOrDefault("plan", "Monthly"), List.of("Monthly", "Yearly")),
				   new View.Filter("paid_until", "Paid until", sent.getOrDefault("paid_until", ""), null, "date")), "Start the studio"))));

	}

	private static void create ( Web.Site site, Context ctx ) throws Exception {

		Map<String, String> sent = new HashMap<>();
		for ( String f : List.of("name", "subdomain", "address", "director", "email", "lang", "plan", "paid_until") ) sent.put(f, ctx.formParam(f) == null ? "" : ctx.formParam(f).strip());
		String key = sent.get("subdomain").toLowerCase(Locale.ROOT), email = sent.get("email").toLowerCase(Locale.ROOT);
		LocalDate paidUntil = date(sent.get("paid_until"));
		DataSource db = site.studios().database();
		String problem = sent.get("name").isEmpty() || sent.get("name").length() > 80 ? "Enter the studio's name (up to 80 characters)."
			   : !StudioDirectory.validKey(key) || PublicSite.RESERVED.contains(key) ? "Choose a web address of lowercase letters, digits and hyphens."
			   : Accounts.account(db, key) != null ? key + " is taken. Choose another web address."
			   : sent.get("address").length() > 200 ? "Shorten the address (up to 200 characters)."
			   : sent.get("director").isEmpty() || sent.get("director").length() > 60 ? "Enter the director's first name."
			   : !Mail.isAddress(email) ? "Enter the director's email address."
			   : !List.of("Monthly", "Yearly").contains(sent.get("plan")) ? "Choose a plan."
			   : paidUntil == null || paidUntil.isBefore(Core.Utilities.Chronos.today()) ? "Enter the date the payment covers through (today or later)." : null;
		if ( problem != null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			newStudio(ctx, sent, problem);
			return;
		}
		long id = Importer.newStudio(db, site.studios().keys(), key, email);
		String origin = (site.secure() ? "https://" : "http://") + key + "." + ctx.host().replaceFirst("^www\\.", ""); // the host keeps a dev port; /ops also opens on www
		try {
			File root = new File("/pointehq-studios", key);
			PostgresStore store = new PostgresStore(db, site.studios().keys(), id, root);
			new Studio(root, store).run(() -> {
				Migrations.run();
				EntityMapper.get(ConfigEntity.class).setStudio(sent.get("name"), sent.get("address"));
				Setup.begin(store, sent.get("director"), email, "Español".equals(sent.get("lang")) ? "es" : "en");
				String link = origin + AccountPages.invite(store, email, EntityMapper.get(AdminRolesRegistry.class).topRoleID(), "operator");
				Mail.queue(store, sent.get("name"), new Mail.Message(email, Setup.SUPPORT, "Welcome to PointeHQ, " + sent.get("name"),
					   "Hello " + sent.get("director") + ",\n\n" + sent.get("name") + " is ready on PointeHQ: " + origin + "\n\nChoose your username and password here (the link works once, for "
					   + AccountPages.INVITE_DAYS + " days):\n" + link + "\n\nWhen you first sign in, a few short steps set up your studio: your logo, levels, rooms, teachers, prices and first class.\n\n" + Setup.WHATS_LEFT + "\n\nYour payment covers PointeHQ through " + DAY.format(paidUntil)
					   + ". We'll remind you before then. You can switch to paying by card any time under Settings > Billing; the time you've paid for stays free.\n\n" + Setup.REACH_US), "welcome");
				return null;
			});
			Accounts.update(db, "update studios set status = 'active', name = ?, billing = 'free', paid_until = ?, plan = ? where id = ?",
				   sent.get("name"), paidUntil, sent.get("plan").toLowerCase(Locale.ROOT), id);
		} catch ( Exception e ) {
			Importer.discard(db, site.studios().keys(), id);
			throw e;
		}
		ServerMain.LOG.info("Studio started by the operator: studio=" + key + " id=" + id);
		ctx.redirect("/ops/studios/" + id);

	}

	private static void studio ( Web.Site site, Context ctx, String problem ) throws Exception {

		DataSource db = site.studios().database();
		Long id = id(db, ctx);
		if ( id == null ) {
			ServerMain.notFound(ctx);
			return;
		}
		Object[] s = rows(db, "select name, subdomain, status, billing, paid_until, plan, email, created from studios where id = ?", id).getFirst();
		LocalDate today = Core.Utilities.Chronos.today(), paidUntil = s[4] == null ? null : ((java.sql.Date) s[4]).toLocalDate();
		long[] people = longs(db, "select count(distinct who) filter (where who like 'a:%'), count(distinct who) filter (where who like 'p:%') from active_weeks where studio_id = ? and week > ?",
			   id, week(today).minusWeeks(4));
		ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
		View view = new View(s[0].toString().isBlank() ? s[1].toString() : s[0].toString(), "/ops/studios");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(View.Block.facts(null, List.of(new View.Fact("Address", s[1] + "." + site.baseDomain()), new View.Fact("Status", s[2].toString()),
			   new View.Fact("Billing", billing((String) s[3], paidUntil, today).text()), new View.Fact("Plan", s[5] == null ? "" : View.label(s[5].toString().toUpperCase(Locale.ROOT))),
			   new View.Fact("Billing email", s[6].toString()), new View.Fact("Staff in the last 4 weeks", s(people[0])), new View.Fact("Families in the last 4 weeks", s(people[1])),
			   new View.Fact("Started", DAY.format(((java.sql.Timestamp) s[7]).toInstant().atZone(Core.Utilities.Chronos.zone())))), List.of()));
		View.Block setup = Setup.forOperator(store(site, id), "/ops/studios/" + id);
		if ( setup != null ) view.add(setup);
		List<View.Row> rows = new ArrayList<>();
		for ( Object[] p : rows(db, "select paid_on, amount_cents, method, check_number, recorded_by from offline_payments where studio_id = ? order by paid_on desc, id desc", id) )
			rows.add(new View.Row(List.of(View.Cell.of(DAY.format(((java.sql.Date) p[0]).toLocalDate())), View.Cell.of(Web.money(((Number) p[1]).doubleValue() / 100)),
				   View.Cell.of("check".equals(p[2]) ? "Check" + (p[3] == null ? "" : " " + p[3]) : "Cash"), View.Cell.of(p[4].toString())), List.of()));
		view.add(View.Block.table("Check and cash payments", new View.Table(List.of("Paid", "Amount", "How", "Recorded by"), rows, "None recorded."), List.of()));
		if ( "free".equals(s[3]) ) view.add(View.Block.form("Record a payment", "Moves the paid-until date, which ends any read-only time.", new View.Inline("/ops/studios/" + id + "/payments",
			   List.of(new View.Filter("paid_on", "Paid on", today.toString(), null, "date"), new View.Filter("amount", "Amount", "", null),
				   new View.Filter("method", "How", "Check", List.of("Check", "Cash")), new View.Filter("check_number", "Check number (checks)", "", null),
				   new View.Filter("paid_until", "Now paid until", paidUntil == null ? "" : (paidUntil.isBefore(today) ? today : paidUntil).plusMonths("yearly".equals(s[5]) ? 12 : 1).toString(), null, "date")), "Record")));
		Web.render(ctx, view);

	}

	/** Records a check or cash payment for studio id and moves its paid-until date; a problem to show, or null. */
	private static String record ( DataSource db, long id, Context ctx ) throws Exception {

		LocalDate paidOn = date(ctx.formParam("paid_on")), until = date(ctx.formParam("paid_until")), today = Core.Utilities.Chronos.today();
		String method = "Cash".equals(ctx.formParam("method")) ? "cash" : "Check".equals(ctx.formParam("method")) ? "check" : null;
		String number = ctx.formParam("check_number") == null ? "" : ctx.formParam("check_number").strip();
		Long cents = cents(ctx.formParam("amount"));
		Object[] s = rows(db, "select billing, paid_until from studios where id = ?", id).getFirst();
		LocalDate was = s[1] == null ? null : ((java.sql.Date) s[1]).toLocalDate();
		String problem = !"free".equals(s[0]) ? "This studio pays by card: its payments are in Stripe."
			   : paidOn == null || paidOn.isAfter(today) || paidOn.isBefore(today.minusYears(1)) ? "Enter the day it was paid (within the last year)."
			   : cents == null ? "Enter the amount, like 120 or 120.50."
			   : method == null ? "Choose check or cash."
			   : "check".equals(method) && (number.isEmpty() || number.length() > 40) ? "Enter the check number."
			   : until == null || was != null && until.isBefore(was) || until.isBefore(today) || until.isAfter(today.plusYears(2)) ? "Enter the new paid-until date (not earlier than now, within 2 years)." : null;
		if ( problem != null ) return problem;
		try ( Connection c = db.getConnection() ) {
			c.setAutoCommit(false);
			try ( PreparedStatement q = c.prepareStatement("insert into offline_payments (studio_id, paid_on, amount_cents, method, check_number, recorded_by) values (?, ?, ?, ?, ?, 'operator')");
			      PreparedStatement u = c.prepareStatement("update studios set paid_until = ? where id = ?") ) {
				q.setLong(1, id);
				q.setObject(2, paidOn);
				q.setLong(3, cents);
				q.setString(4, method);
				q.setString(5, "check".equals(method) ? number : null);
				q.executeUpdate();
				u.setObject(1, until);
				u.setLong(2, id);
				u.executeUpdate();
				c.commit();
			} catch ( SQLException e ) {
				c.rollback();
				throw e;
			}
		}
		ServerMain.LOG.info("Offline payment recorded: studio id=" + id + " paid_until=" + until);
		return null;

	}

	private static PostgresStore store ( Web.Site site, long id ) throws SQLException {

		return Setup.store(site.studios().database(), site.studios().keys(), id, (String) rows(site.studios().database(), "select subdomain from studios where id = ?", id).getFirst()[0]);

	}

	private static Long id ( DataSource db, Context ctx ) throws SQLException {

		String id = ctx.pathParam("id");
		return id.matches("\\d{1,18}") && Accounts.exists(db, "select 1 from studios where id = ?", Long.parseLong(id)) ? Long.parseLong(id) : null;

	}

	static LocalDate date ( String text ) {

		try {
			return text == null ? null : LocalDate.parse(text.strip());
		} catch ( java.time.format.DateTimeParseException e ) {
			return null;
		}

	}

	/** "120", "120.5" or "$1,200.50" in cents; null when it isn't a positive amount under a million. */
	static Long cents ( String text ) {

		String t = text == null ? "" : text.strip().replace("$", "").replace(",", "");
		if ( !t.matches("\\d{1,6}(\\.\\d{1,2})?") ) return null;
		long c = new java.math.BigDecimal(t).movePointRight(2).longValueExact();
		return c > 0 ? c : null;

	}

	// ---- the hourly job: reminders and the daily summary ----

	/** Reminders 14 and 3 days before a check-or-cash studio's paid-until date, each once (the outbox's once key). */
	static void remind ( DataSource db, Keys keys, LocalDate today, Function<String, String> origin ) throws Exception {

		for ( Object[] r : rows(db, "select id, subdomain, name, email, paid_until from studios where status = 'active' and billing = 'free' and paid_until between ? and ?", today, today.plusDays(14)) ) {
			LocalDate until = ((java.sql.Date) r[4]).toLocalDate();
			long days = java.time.temporal.ChronoUnit.DAYS.between(today, until);
			String which = days <= 3 ? "3" : "14", name = r[2].toString().isBlank() ? r[1].toString() : r[2].toString();
			if ( !Mail.isAddress(r[3].toString()) ) continue;
			PostgresStore store = new PostgresStore(db, keys, (Long) r[0], new File("/pointehq-studios", r[1].toString()));
			Mail.queue(store, name, new Mail.Message(r[3].toString(), null, "PointeHQ payment due " + DAY.format(until),
				   "Hello,\n\n" + name + "'s PointeHQ payment covers through " + DAY.format(until) + ". Please send the next payment by then.\n\nTo pay by card instead, open "
				   + origin.apply(r[1].toString()) + "/settings/billing and subscribe; the time already paid stays free.\n\nIf the payment hasn't arrived " + Accounts.OFFLINE_GRACE_DAYS
				   + " days after that date, the studio becomes read-only until it does. Nothing is ever deleted.\n\nThank you."), "paid-until-" + which + "-" + until);
		}

	}

	/** Once a day, from 8 in the morning: the counts in Google Chat (studios, money, usage, problems), never anyone's details. */
	static void daily ( DataSource db, java.time.ZonedDateTime now ) throws Exception {

		Alerts alerts = Alerts.current;
		if ( alerts == null || now.getHour() < 8 ) return;
		LocalDate today = now.toLocalDate(), monday = week(today);
		if ( Accounts.update(db, "insert into ops_summaries (day) values (?) on conflict do nothing", today) == 0 ) return;
		long[] s = longs(db, """
			   select count(*) filter (where status = 'active'), count(*) filter (where status = 'active' and billing = 'unpaid'),
			          count(*) filter (where status = 'active' and billing = 'free' and paid_until < ?), count(*) filter (where status = 'active' and created > now() - interval '1 day')
			   from studios""", today);
		long[] u = longs(db, "select count(*) filter (where who like 'a:%'), count(*) filter (where who like 'p:%') from active_weeks where week = ?", monday);
		long[] p = longs(db, """
			   select (select count(*) from reports where done is null), (select coalesce(sum(count), 0) from server_errors where last_at > now() - interval '1 day'),
			          (select count(*) from mail_outbox where status = 'failed' and queued > now() - interval '1 day'),
			          (select coalesce(sum(amount_cents), 0) from offline_payments where recorded > now() - interval '1 day')""");
		alerts.chat("☀️ PointeHQ today: " + s[0] + " studios open (" + s[3] + " new since yesterday; payment missing: " + s[1] + " card, " + s[2] + " check or cash). This week so far: "
			   + u[0] + " staff and " + u[1] + " families signed in. Last day: " + p[1] + " errors, " + p[2] + " failed emails, " + Web.money(p[3] / 100.0)
			   + " recorded by check or cash. Open reports: " + p[0] + ".");

	}

	// ---- small SQL helpers on the shared database ----

	static List<Object[]> rows ( DataSource db, String sql, Object... values ) throws SQLException {

		try ( Connection c = db.getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			for ( int i = 0; i < values.length; i++ ) q.setObject(i + 1, values[i]);
			try ( ResultSet r = q.executeQuery() ) {
				List<Object[]> out = new ArrayList<>();
				int n = r.getMetaData().getColumnCount();
				while ( r.next() ) {
					Object[] row = new Object[n];
					for ( int i = 0; i < n; i++ ) row[i] = r.getObject(i + 1);
					out.add(row);
				}
				return out;
			}
		}

	}

	/** The one row of numbers sql returns. */
	private static long[] longs ( DataSource db, String sql, Object... values ) throws SQLException {

		Object[] row = rows(db, sql, values).getFirst();
		long[] out = new long[row.length];
		for ( int i = 0; i < row.length; i++ ) out[i] = row[i] == null ? 0 : ((Number) row[i]).longValue();
		return out;

	}

}
