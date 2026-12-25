package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.AuditionsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import io.javalin.Javalin;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static Core.Utilities.DataConstants.*;
import static server.ServerSecurityCheck.*;

/**
 * Phase 6 checks, run inside the server security check: parent accounts (each parent reaches only their own children),
 * website embeds, the public site, and with a database: sign-up, Stripe webhooks (signed, safe to receive twice, never
 * undone by an older event), read-only after the grace period, card payments into the right studio only, and studios'
 * own addresses. Stripe itself is a stand-in server that records what PointeHQ asked of it.
 */
final class PlatformCheck {

	private PlatformCheck () { }

	static Path sample;
	private static final String PLATFORM = "whsec_platform_check", CONNECT = "whsec_connect_check";

	/** What the server asked Stripe for: the API path, its form parameters, and the studio's account (Connect) if any. */
	record Call( String path, Map<String, String> params, String account ) { }

	private static final List<Call> CALLS = new CopyOnWriteArrayList<>();

	/** What the stand-in Stripe answers: each subscription's status, whether a studio's account can take charges. */
	private static final Map<String, String> SUBSCRIPTIONS = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Map<String, Long> STARTS = new java.util.concurrent.ConcurrentHashMap<>(); // subscription start dates (epoch seconds); unset: now
	private static final java.util.Set<String> COUPONS = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final Map<String, String> CHECKOUTS = new java.util.concurrent.ConcurrentHashMap<>(); // a Checkout page's status; unset: open
	private static volatile boolean chargesEnabled = false, declines = false; // declines: the stand-in refuses auto-pay charges, as a card can
	private static final java.util.concurrent.atomic.AtomicInteger SESSIONS = new java.util.concurrent.atomic.AtomicInteger();

	static int stripePort;
	static final String OPS_PASSWORD = "ops-check-password-123";
	private static final List<String> CHATS = new CopyOnWriteArrayList<>(); // what the stand-in Google Chat received
	static volatile boolean deletes = true; // false: the stand-in refuses to cancel or delete, as Stripe can

	static Javalin fakeStripe () {

		Javalin fake = Javalin.create(config -> {
			io.javalin.http.Handler record = ctx -> {
				Map<String, String> params = new LinkedHashMap<>();
				ctx.formParamMap().forEach(( k, v ) -> params.put(k, v.getFirst()));
				CALLS.add(new Call(ctx.path(), params, ctx.header("Stripe-Account")));
			};
			config.routes.post("/v1/checkout/sessions", ctx -> {
				record.handle(ctx);
				int n = SESSIONS.incrementAndGet();
				ctx.contentType("application/json").result("{\"id\":\"cs_check_" + n + "\",\"url\":\"https://checkout.stripe.test/pay/" + n + "\"}");
			});
			config.routes.post("/v1/checkout/sessions/{id}/expire", ctx -> {
				record.handle(ctx);
				ctx.contentType("application/json").result("{\"status\":\"expired\"}");
			});
			config.routes.get("/v1/checkout/sessions/{id}", ctx -> ctx.contentType("application/json").result("{\"status\":\"" + CHECKOUTS.getOrDefault(ctx.pathParam("id"), "open") + "\"}"));
			config.routes.post("/v1/billing_portal/sessions", ctx -> {
				record.handle(ctx);
				ctx.contentType("application/json").result("{\"url\":\"https://billing.stripe.test/portal\"}");
			});
			config.routes.post("/v1/accounts", ctx -> {
				record.handle(ctx);
				ctx.contentType("application/json").result("{\"id\":\"acct_check\"}");
			});
			config.routes.post("/v1/customers", ctx -> {
				record.handle(ctx);
				ctx.contentType("application/json").result("{\"id\":\"cus_auto_" + SESSIONS.incrementAndGet() + "\"}");
			});
			config.routes.get("/v1/setup_intents/{id}", ctx -> ctx.contentType("application/json").result("{\"id\":\"" + ctx.pathParam("id")
				   + "\",\"customer\":\"cus_auto\",\"mandate\":null,\"payment_method\":{\"id\":\"pm_auto\",\"type\":\"card\",\"card\":{\"brand\":\"visa\",\"last4\":\"4242\"}}}"));
			config.routes.post("/v1/payment_intents", ctx -> {
				Map<String, String> params = new LinkedHashMap<>();
				ctx.formParamMap().forEach(( k, v ) -> params.put(k, v.getFirst()));
				params.put("(once)", ctx.header("Idempotency-Key"));
				CALLS.add(new Call(ctx.path(), params, ctx.header("Stripe-Account")));
				if ( declines ) ctx.status(402).contentType("application/json").result("{\"error\":{\"type\":\"card_error\",\"code\":\"card_declined\"}}");
				else ctx.contentType("application/json").result("{\"id\":\"pi_auto_" + SESSIONS.incrementAndGet() + "\",\"status\":\"succeeded\"}");
			});
			for ( String step : List.of("capture", "cancel") ) // a card hold charged or let go
				config.routes.post("/v1/payment_intents/{id}/" + step, ctx -> {
					record.handle(ctx);
					ctx.contentType("application/json").result("{\"id\":\"" + ctx.pathParam("id") + "\",\"status\":\"" + (step.equals("capture") ? "succeeded" : "canceled") + "\"}");
				});
			config.routes.post("/v1/refunds", ctx -> {
				Map<String, String> params = new LinkedHashMap<>();
				ctx.formParamMap().forEach(( k, v ) -> params.put(k, v.getFirst()));
				params.put("(once)", ctx.header("Idempotency-Key"));
				CALLS.add(new Call(ctx.path(), params, ctx.header("Stripe-Account")));
				ctx.contentType("application/json").result("{\"id\":\"re_" + SESSIONS.incrementAndGet() + "\",\"status\":\"succeeded\"}");
			});
			config.routes.post("/v1/account_links", ctx -> {
				record.handle(ctx);
				ctx.contentType("application/json").result("{\"url\":\"https://connect.stripe.test/onboard\"}");
			});
			config.routes.get("/v1/subscriptions/{id}", ctx -> ctx.contentType("application/json")
				   .result("{\"id\":\"" + ctx.pathParam("id") + "\",\"start_date\":" + STARTS.getOrDefault(ctx.pathParam("id"), Instant.now().getEpochSecond())
					   + ",\"status\":\"" + SUBSCRIPTIONS.getOrDefault(ctx.pathParam("id"), "active")
					   + "\",\"items\":{\"data\":[{\"id\":\"si_check\",\"quantity\":1}]}}"));
			config.routes.post("/v1/coupons", ctx -> {
				record.handle(ctx);
				if ( COUPONS.add(ctx.formParam("id")) ) ctx.contentType("application/json").result("{\"id\":\"" + ctx.formParam("id") + "\"}");
				else ctx.status(400).contentType("application/json").result("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_already_exists\"}}");
			});
			config.routes.post("/v1/subscriptions/{id}", ctx -> {
				record.handle(ctx);
				ctx.contentType("application/json").result("{}");
			});
			config.routes.get("/v1/accounts/{id}", ctx -> ctx.contentType("application/json").result("{\"charges_enabled\":" + chargesEnabled + "}"));
			config.routes.post("/chat", ctx -> CHATS.add(ctx.body()));
			for ( String deleted : List.of("/v1/subscriptions/{id}", "/v1/customers/{id}") )
				config.routes.delete(deleted, ctx -> {
					record.handle(ctx);
					if ( deletes ) ctx.contentType("application/json").result("{\"id\":\"" + ctx.pathParam("id") + "\",\"status\":\"canceled\"}");
					else ctx.status(500).contentType("application/json").result("{\"error\":{\"type\":\"api_error\"}}");
				});
		}).start(0);
		stripePort = fake.port();
		return fake;

	}

	static Stripe stripe ( int port ) { return new Stripe("sk_test_check", "price_check", "price_campus_check", List.of(PLATFORM, CONNECT), URI.create("http://127.0.0.1:" + port + "/")); }

	static void run ( StudioDirectory studios ) throws Exception {

		parents(studios);
		calendars(studios);
		bookingsPermission(studios);
		navigation(studios);
		numbers(studios);
		embeds(studios);
		publicSite(studios.database() != null);
		if ( studios.database() != null ) withDatabase(studios, studios.database());

	}

	/** Invited parents see their own children only, edit what they may (logged), and nothing else. */
	private static void parents ( StudioDirectory studios ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie();
		String parent = invite("alpha", admin, "STUDENT-0001", "Pat@Example.com", "Pat Lopez", "a-long-password");
		check(parent != null && get("alpha", "/parent", parent).body().contains("Ana Lopez"), "an invited parent signs up from the link and sees their child");
		check(get("alpha", "/parent/children/STUDENT-0001", parent).status() == 200 && get("alpha", "/parent/children/STUDENT-0001", parent).body().contains("class=\"cal-week\""),
			   "a parent sees their child's week, messages and tuition");
		Reply parentMonth = get("alpha", "/parent/children/STUDENT-0001?view=Month&date=11/30/2026", parent);
		check(parentMonth.body().contains("class=\"cal-month\"") && !parentMonth.body().contains("/schedules/classes/") && !parentMonth.body().contains("/print/"),
			   "a parent's calendar switches to a month, and opens nothing of the studio's");
		check(get("alpha", "/parent/children/STUDENT-0002", parent).status() == 404 && get("alpha", "/parent/children/STUDENT-0002/medical", parent).status() == 404
			   && get("alpha", "/parent/children/NOPE", parent).status() == 404, "a parent gets a 404 for any other student");
		check(get("alpha", "/", parent).status() == 302 && get("alpha", "/students/STUDENT-0002", parent).status() == 302 && get("alpha", "/settings", parent).status() == 302,
			   "a parent's session opens no admin page");
		check(get("beta", "/parent", parent).status() == 302, "a parent's session means nothing at another studio");

		Reply medical = submit("alpha", "/parent/children/STUDENT-0001/medical", parent, Map.of("Medical notes", "Peanut allergy"));
		String[] after = studios.find("alpha").run(() -> {
			var ana = EntityMapper.get(StudentsRegistryEntity.class).getStudent("STUDENT-0001");
			return new String[]{ ana.getInfo()[5], String.valueOf((Object) ana.getFieldValue(AUDIT_LOG)) };
		});
		check(medical.status() == 302 && after[0].equals("Peanut allergy") && after[1].contains("Medical notes changed — by parent Pat Lopez"),
			   "a parent's medical note is saved and logged with who changed it");
		check(submit("alpha", "/parent/children/STUDENT-0001/contact", parent, Map.of("Email", "not an email")).status() == 422, "a parent's contact details use the desktop's checks");
		check(post("alpha", "/parent/children/STUDENT-0001/medical", parent, "f0=Sneaky").status() == 403, "a parent's change without the form token is refused");

		Reply login = get("alpha", "/parent/login", null);
		String form = "csrf=" + enc(token(login.body())) + "&email=" + enc("pat@example.com") + "&password=";
		Reply wrong = post("alpha", "/parent/login", login.cookie(), form + "nope"), unknown = post("alpha", "/parent/login", login.cookie(),
			   "csrf=" + enc(token(login.body())) + "&email=nobody%40example.com&password=nope");
		check(wrong.status() == 401 && unknown.status() == 401 && wrong.body().contains("The email or password is incorrect.") && unknown.body().contains("The email or password is incorrect."),
			   "a wrong parent password and an unknown email get the same answer");
		Reply right = post("alpha", "/parent/login", login.cookie(), form + "a-long-password");
		check(right.status() == 302 && !right.cookie().equals(login.cookie()), "a parent signs in with email and password, with a new session ID");

		String teacher = studios.find("alpha").run(() -> { // Students but not Finances: parents see tuition, so no invitations
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			String role = roles.createRole("Teacher");
			roles.editRole(role, "Teacher", Map.of(PERM_STUDENTS, true), false);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			admins.update(admins.createAdmin("teacher", "pw5"), role, true, "", "");
			return null;
		}) == null ? signIn("alpha", "teacher", "pw5").cookie() : null;
		check(get("alpha", "/students/STUDENT-0001", teacher).status() == 200 && get("alpha", "/students/STUDENT-0001/parents", teacher).status() == 403,
			   "a role with Students but not Finances can't invite parents");

		Reply list = get("alpha", "/students/STUDENT-0001/parents", admin);
		Matcher id = Pattern.compile("/students/STUDENT-0001/parents/(PARENT-\\d+)/remove").matcher(list.body());
		check(id.find() && post("alpha", "/students/STUDENT-0001/parents/" + id.group(1) + "/remove", admin, "csrf=" + enc(token(list.body()))).status() == 302
			   && get("alpha", "/parent/children/STUDENT-0001", right.cookie()).status() == 404, "once the studio removes a parent, the child's page is a 404 for them");

	}

	/** The schedule calendars: month, week and day, moving in and out, filtered, opening what can be changed; and printing the same choices. */
	private static void calendars ( StudioDirectory studios ) throws Exception {

		String director = signIn("alpha", "director", "pw").cookie(), teacher = signIn("alpha", "teacher", "pw5").cookie();
		Reply week = get("alpha", "/schedules?date=11/30/2026", director);
		check(week.status() == 200 && week.body().contains("class=\"cal-week\"") && calendar(week).contains("Ballet 1") && calendar(week).contains("Act 1 Party Scene")
			   && week.body().contains("/change?date=11%2F30%2F2026"), "Schedules opens on a week calendar; a class opens its one-day change for that date");
		Reply month = get("alpha", "/schedules?view=Month&date=11/30/2026", director);
		check(month.body().contains("class=\"cal-month\"") && month.body().contains("view=Week&amp;date=11%2F30%2F2026") && month.body().contains("view=Day&amp;date=11%2F30%2F2026"),
			   "the month links each week to its week view and each day to its day view");
		Reply day = get("alpha", "/schedules?view=Day&date=11/30/2026", director);
		check(day.body().contains("<svg class=\"cal-day\"") && calendar(day).contains("Ballet 1") && day.body().contains("view=Week&amp;date=11%2F30%2F2026")
			   && day.body().contains("view=Month&amp;date=11%2F30%2F2026"), "the day view draws each studio's hours, and links back out to its week and month");
		check(!calendar(get("alpha", "/schedules?date=11/30/2026&show=Rehearsals", director)).contains("Ballet 1"), "the calendar shows only the kinds ticked");
		String[] audition = studios.find("alpha").run(() -> {
			var a = EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class);
			String id = a.newestFirst().getFirst();
			return new String[]{ a.name(id), a.date(id).format(java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy")) };
		});
		check(calendar(get("alpha", "/schedules?view=Month&date=" + audition[1], director)).contains("k-auditions"), "auditions show on the calendar on their day");
		Reply theirs = get("alpha", "/schedules?date=11/30/2026", teacher);
		check(theirs.status() == 200 && calendar(theirs).contains("Ballet 1") && !calendar(theirs).contains("/schedules/classes/"), "staff who can't change schedules see the calendar without links to change it");
		check(week.body().contains("/print/schedule?view=Week&amp;date=11%2F30%2F2026") && week.body().contains("chosen=1"), "Print this view carries the same choices to the print page");

		String choice = "/print/schedule?chosen=1&view=Month&date=11%2F30%2F2026&show=Rehearsals";
		Reply print = get("alpha", choice, director);
		Reply pdf = get("alpha", choice.replace("/print/schedule?", "/print/schedule/pdf?"), director);
		check(print.status() == 200 && print.body().contains("What to include") && print.body().contains("value=\"Rehearsals\" checked") && print.body().contains("/print/schedule/pdf?chosen=1")
			   && pdf.status() == 200 && pdf.body().startsWith("%PDF"), "the print page lets you choose the view, date, studio, level, teacher and kinds, and the PDF follows");
		post("alpha", choice.replace("/print/schedule?", "/print/schedule/save?"), director, "csrf=" + enc(token(print.body())));
		Reply saved = get("alpha", "/print/schedule", director);
		check(saved.body().contains("value=\"Rehearsals\" checked") && !saved.body().contains("value=\"Classes\" checked"), "Keep these choices for next time saves them as the preset");
		post("alpha", "/print/schedule/save?chosen=1", director, "csrf=" + enc(token(print.body()))); // back to everything, for the checks after this

	}

	/** The calendar part of a Schedules page (before its lists). */
	private static String calendar ( Reply page ) {

		String body = page.body();
		int from = body.indexOf("class=\"cal\""), to = body.indexOf("<h2>Classes</h2>");
		return from < 0 ? "" : body.substring(from, to > from ? to : body.length());

	}

	/** The web's Bookings pages need the Bookings permission, as on the desktop (not Schedules). */
	private static void bookingsPermission ( StudioDirectory studios ) throws Exception {

		studios.find("alpha").run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			for ( String[] r : new String[][]{ { "Bookings desk", "bookings", "bookingsdesk" }, { "Planner", "schedules", "planner" } } ) {
				String role = roles.createRole(r[0]);
				roles.editRole(role, r[0], Map.of(r[1].equals("bookings") ? PERM_BOOKINGS : PERM_SCHEDULES, true), false);
				admins.update(admins.createAdmin(r[2], "pw-" + r[2]), role, true, "", "");
			}
			return null;
		});
		String desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(), planner = signIn("alpha", "planner", "pw-planner").cookie();
		check(get("alpha", "/bookings", desk).status() == 200 && get("alpha", "/bookings", planner).status() == 403,
			   "the Bookings pages open with the Bookings permission and not with Schedules alone");

	}

	/**
	 * The menu shows only what a role can open (the pages still refuse the rest); Costumes works alone for a seamstress;
	 * quick search finds only what the person can open; with the service, workspaces cut the menu and Today down.
	 */
	private static void navigation ( StudioDirectory studios ) throws Exception {

		String deskRole = studios.find("alpha").run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			if ( !admins.checkForAdmin("seamstress") ) {
				String role = roles.createRole("Seamstress"); // this sample studio predates the ready-made one
				roles.editRole(role, "Seamstress", Map.of(PERM_COSTUMES, true), false);
				admins.update(admins.createAdmin("seamstress", "pw-seamstress"), role, true, "", "");
			}
			return roles.getOrderedIDs().stream().filter(r -> "Bookings desk".equals(roles.getFieldValue(r, NAME))).findFirst().orElse(null);
		});
		String director = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(),
			   seamstress = signIn("alpha", "seamstress", "pw-seamstress").cookie();
		String deskHome = get("alpha", "/", desk).body(), seamHome = get("alpha", "/", seamstress).body();
		check(deskHome.contains("href=\"/bookings\"") && !deskHome.contains("href=\"/tuition\"") && !deskHome.contains("href=\"/auditions\"")
			   && get("alpha", "/tuition", desk).status() == 403 && get("alpha", "/", director).body().contains("href=\"/tuition\""),
			   "the menu leaves out pages a role can't open, and those pages still refuse it");
		check(get("alpha", "/costumes/new-type", seamstress).status() == 200 && get("alpha", "/tickets", seamstress).status() == 403 && get("alpha", "/productions/new", seamstress).status() == 403
			   && seamHome.contains("href=\"/costumes\"") && !seamHome.contains("href=\"/tickets\""), "a role with only Costumes edits costumes and nothing else of the shows");
		check(get("alpha", "/costumes/new-type", director).status() == 200, "Productions & Costumes still includes costumes");
		check(get("alpha", "/search?q=tuition", director).body().contains("\"/tuition\"") && !get("alpha", "/search?q=tuition", desk).body().contains("\"/tuition\"")
			   && get("alpha", "/search?q=lopez", desk).body().contains("/students/STUDENT-0001") && get("alpha", "/search?q=lopez", null).status() == 302,
			   "quick search finds pages only for roles that can open them, and students for any signed-in admin");

		if ( studios.database() == null ) return; // workspaces are kept on the service
		String csrf = "csrf=" + enc(token(get("alpha", "/", director).body()));
		check(post("alpha", "/workspace", director, csrf + "&workspace=Shows").status() == 302, "a person picks a workspace");
		String shows = get("alpha", "/", director).body();
		check(shows.contains("href=\"/costumes\"") && !shows.contains("href=\"/tuition\"") && !shows.contains("Today&#39;s classes") && !shows.contains("Today's classes")
			   && get("alpha", "/tuition", director).status() == 200, "the Shows workspace shows the shows pages, and Today follows it; other pages still open");
		check(post("alpha", "/workspace", director, csrf + "&workspace=Nope").status() == 400, "only the listed workspaces can be picked");
		post("alpha", "/workspace", director, csrf + "&workspace=Everything");
		String deskCsrf = "csrf=" + enc(token(deskHome));
		check(get("alpha", "/settings/roles/" + deskRole + "/workspace", desk).status() == 403 && post("alpha", "/settings/roles/" + deskRole + "/workspace", desk, deskCsrf + "&workspace=Money").status() == 403,
			   "only the top role sets a role's default workspace");
		check(post("alpha", "/settings/roles/" + deskRole + "/workspace", director, csrf + "&workspace=Money").status() == 302 && !get("alpha", "/", desk).body().contains("href=\"/bookings\""),
			   "a role's default workspace shapes its menu");
		post("alpha", "/workspace", desk, deskCsrf + "&workspace=Front+desk");
		check(get("alpha", "/", desk).body().contains("href=\"/bookings\""), "a person's own workspace wins over the role's default");
		post("alpha", "/workspace", desk, deskCsrf + "&workspace=Everything");
		post("alpha", "/settings/roles/" + deskRole + "/workspace", director, csrf + "&workspace=Everything");

	}

	/** Today's number tiles, spreadsheet downloads, the new Stats charts and goals: each shown only to roles that cover it. */
	private static void numbers ( StudioDirectory studios ) throws Exception {

		String director = signIn("alpha", "director", "pw").cookie(), seamstress = signIn("alpha", "seamstress", "pw-seamstress").cookie();
		check(Csv.cell("=HYPERLINK(\"x\")").equals("\"'=HYPERLINK(\"\"x\"\")\"") && Csv.cell("-3").equals("\"-3\"") && Csv.cell("@x").startsWith("\"'@") && Csv.cell("-$20.00").equals("\"-20.00\"") && Csv.cell("−$1,234.50").equals("\"-1234.50\"") && Csv.cell("+$12.00").equals("\"12.00\"") && Csv.cell("$7").equals("\"7\"") && Csv.cell("-1+cmd|x").startsWith("\"'"),
			   "a spreadsheet cell can't start a formula; plain numbers stay numbers");
		Reply stats = get("alpha", "/stats", director);
		Reply sheet = get("alpha", "/stats?csv=1", director);
		check(stats.body().contains("csv=check-ins\"") && get("alpha", "/stats?csv=check-ins", director).body().equals(sheet.body()) && sheet.status() == 200 && sheet.headers().firstValue("Content-Type").orElse("").startsWith("text/csv")
			   && sheet.headers().firstValue("Content-Disposition").orElse("").contains(".csv") && get("alpha", "/stats?csv=99", director).status() == 404
			   && get("alpha", "/stats?csv=1", seamstress).status() == 403, "every table and chart downloads as a spreadsheet (linked by its name, so the link stays put), only for those who may see the page");
		Reply printed = get("alpha", "/print/students/csv", director);
		check(printed.status() == 200 && printed.body().contains("Lopez") && get("alpha", "/print/students/csv", seamstress).status() == 403
			   && get("alpha", "/print/students", director).body().contains("/print/students/csv"), "printable reports download as a spreadsheet too");

		if ( studios.database() == null ) return; // tiles, goals and the new charts read the books and trials on the service
		String home = get("alpha", "/", director).body(), seamHome = get("alpha", "/", seamstress).body();
		check(home.contains("Active students") && home.contains("Income this month") && home.contains("vs the same days last month")
			   && !seamHome.contains("Active students") && !seamHome.contains("Income this month"), "Today's number tiles show only what a role covers, each with its change");
		check(stats.body().contains("Students who came back") && stats.body().contains("Trial classes") && stats.body().contains("Income by source") && stats.body().contains("s owed, by age"),
			   "Stats has retention, the trial funnel, income by source and what's owed by age");
		var alpha = studios.find("alpha");
		long[] ages = alpha.run(() -> Metrics.owedByAge((PostgresStore) alpha.store(), Core.Utilities.Chronos.today()));
		long owed = count(studios.database(), "select coalesce(sum(b), 0) from (select sum(l.cents) b from ledger_lines l join ledger_accounts a on a.id = l.account_id join studios s on s.id = l.studio_id"
			   + " where s.subdomain = 'alpha' and a.family_id is not null group by l.account_id having sum(l.cents) > 0) x");
		check(java.util.Arrays.stream(ages).sum() == owed, "what's owed by age adds up to what families owe");

		String csrf = "csrf=" + enc(token(home)), seamCsrf = "csrf=" + enc(token(seamHome));
		String ends = Core.Utilities.Chronos.today().plusDays(90).toString();
		check(post("alpha", "/goals", seamstress, seamCsrf + "&kind=Active+students&target=500&ends=" + ends).status() == 403
			   && post("alpha", "/goals", director, csrf + "&kind=Class+fill&target=150&ends=" + ends).status() == 422
			   && post("alpha", "/goals", director, csrf + "&kind=Active+students&target=500&ends=2000-01-01").status() == 422
			   && post("alpha", "/goals", director, csrf + "&kind=Tickets+sold&production=Nope&target=5&ends=" + ends).status() == 422, "only the director sets goals, and a goal must make sense");
		check(post("alpha", "/goals", director, csrf + "&kind=Active+students&target=1&ends=" + ends).status() == 422, "a goal's target must be above where the number stands");
		check(post("alpha", "/goals", director, csrf + "&kind=Active+students&target=500&ends=" + ends).status() == 302, "the director sets a goal");
		String goals = get("alpha", "/goals", director).body(), today = get("alpha", "/", director).body();
		check(goals.contains("<meter") && goals.contains("On pace") && today.contains("Goals") && today.contains("500") && !get("alpha", "/", seamstress).body().contains("<meter"),
			   "goals show a progress bar and pace, on Today too, only to roles that cover them");
		alpha.run(() -> {
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			admins.editAdminData(admins.getAdminID("director"), EMAIL, "director@alpha.test");
			return null;
		});
		LocalDate monday = Core.Utilities.Chronos.today().with(java.time.DayOfWeek.MONDAY);
		for ( int i = 0; i < 2; i++ ) alpha.run(() -> Core.Databases.SignedIn.run(null, () -> { WeeklyEmail.send((PostgresStore) alpha.store(), monday, "https://alpha.example"); return null; }));
		String sent = lastMail(studios, studios.database(), "alpha");
		check(count(studios.database(), "select count(*) from mail_outbox where once like 'weekly:%:" + monday + "'") == 1 && sent.contains("Active students:") && sent.contains("Goals:")
			   && sent.contains("on pace") && sent.contains("https://alpha.example/settings/weekly-email") && !sent.contains("Lopez"),
			   "each director gets the weekly email once, with numbers and goals and no one's details");
		check(get("alpha", "/settings", director).body().contains(WeeklyEmail.PATH) && get("alpha", WeeklyEmail.PATH, seamstress).status() == 403
			   && post("alpha", WeeklyEmail.PATH, seamstress, seamCsrf).status() == 403, "only directors manage the weekly email");
		post("alpha", WeeklyEmail.PATH, director, csrf);
		alpha.run(() -> Core.Databases.SignedIn.run(null, () -> { WeeklyEmail.send((PostgresStore) alpha.store(), monday.plusWeeks(1), "https://alpha.example"); return null; }));
		boolean off = get("alpha", WeeklyEmail.PATH, director).body().contains("is off") && count(studios.database(), "select count(*) from mail_outbox where once like 'weekly:%:" + monday.plusWeeks(1) + "'") == 0;
		post("alpha", WeeklyEmail.PATH, director, csrf);
		check(off && get("alpha", WeeklyEmail.PATH, director).body().contains("Every Monday"), "a director turns the weekly email off, and back on");
		Matcher remove = Pattern.compile("/goals/(\\d+)/remove").matcher(goals);
		check(remove.find() && post("alpha", remove.group(0), seamstress, seamCsrf).status() == 403 && post("alpha", remove.group(0), director, csrf).status() == 302
			   && count(studios.database(), "select count(*) from goals") == 0, "only the director removes a goal");

	}

	/** Signs a parent in at the portal; returns the session. */
	private static String signInParent ( String studio, String email, String password ) throws Exception {

		Reply login = get(studio, "/parent/login", null);
		return post(studio, "/parent/login", login.cookie(), "csrf=" + enc(token(login.body())) + "&email=" + enc(email) + "&password=" + enc(password)).cookie();

	}

	/** Invites email as a parent of student, follows the link and signs up; returns the parent's session (null if any step failed). */
	private static String invite ( String studio, String admin, String student, String email, String name, String password ) throws Exception {

		return invite(studio, admin, student, email, name, password, "invite");

	}

	/** As above; how is "invite" (a parent) or "invite-student" (the adult student's own account). */
	private static String invite ( String studio, String admin, String student, String email, String name, String password, String how ) throws Exception {

		Reply page = get(studio, "/students/" + student + "/parents", admin);
		Reply made = post(studio, "/students/" + student + "/parents/" + how, admin, "csrf=" + enc(token(page.body())) + "&email=" + enc(email));
		Matcher link = Pattern.compile("/parent/invite/([A-Za-z0-9_-]{20,})").matcher(made.body());
		if ( !link.find() ) return null;
		String path = "/parent/invite/" + link.group(1), session = get(studio, path, null).cookie();
		check(submit(studio, path, session, Map.of("Your name", name, "Password", "short")).status() == 422, "a parent's password must have at least 10 characters");
		Reply accepted = submit(studio, path, session, Map.of("Your name", name, "Password", password));
		check(get(studio, path, null).status() == 404, "a parent's sign-up link works once");
		return accepted.status() == 302 ? accepted.cookie() : null;

	}

	/** Embeds answer only when turned on, may be framed by any site, set no cookie, and keep bots' requests out. */
	private static void embeds ( StudioDirectory studios ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie();
		check(get("alpha", "/embed/schedule", null).status() == 404 && get("alpha", "/embed/trial", null).status() == 404, "embeds are off until the studio turns them on");
		String token = token(get("alpha", "/settings/embeds", admin).body());
		post("alpha", "/settings/embeds/schedule", admin, "csrf=" + enc(token));
		post("alpha", "/settings/embeds/trial", admin, "csrf=" + enc(token));
		Reply schedule = get("alpha", "/embed/schedule", null);
		check(schedule.status() == 200 && schedule.headers().firstValue("Content-Security-Policy").orElse("").contains("frame-ancestors *")
			   && schedule.headers().firstValue("X-Frame-Options").isEmpty() && schedule.headers().firstValue("Set-Cookie").isEmpty(),
			   "the schedule embed may be framed by any website and sets no cookie");
		check(get("alpha", "/settings/embeds", admin).body().contains("&lt;iframe src="), "the settings page gives the code to paste");

		Reply trialEmbed = get("alpha", "/embed/trial", null);
		check(trialEmbed.status() == 200 && trialEmbed.body().contains("href=\"/trial\"") && trialEmbed.body().contains("target=\"_top\"") && post("alpha", "/embed/trial", null, "name=x").status() >= 400,
			   "the trial embed opens the studio's booking page (the old request form is gone)");
		check(get("alpha", "/students/trials", admin).status() == 200, "earlier trial requests stay readable");
		String desk = signIn("alpha", "desk", "pw3").cookie();
		check(get("alpha", "/settings/embeds", desk).status() == 403 && get("alpha", "/students/trials", desk).status() == 403, "a role without permission can't see embeds or trial requests");

	}

	private static void publicSite ( boolean open ) throws Exception {

		String home = sendTo("localhost", "/", null, HttpRequest.newBuilder().GET()).body();
		check(home.contains("Built with a ballet studio, <span>for dance studios</span>") && home.contains("0 to 100</td><td>$40 a month") && home.contains("data-path=\"/schedules\""), "the bare domain shows the public site");
		check(java.util.stream.Stream.of("kiosk", "schedules", "books", "parents", "shows", "printing").allMatch(s -> home.contains("class=\"screen") && home.contains("data-scene=\"" + s + "\""))
			   && home.contains("class=\"cal-month\"") && home.contains("class=\"cal-week\"") && home.contains("class=\"cal-day\"")
			   && home.contains("Roles and casting") && home.contains("name=\"agree\"") && home.contains("data-demo"), "the home page tours the app's real screens");
		check(home.contains(Showcase.STUDIO) && !home.contains("Ana Lopez") && !home.contains("STUDENT-0001"), "the tour shows only sample data, never a studio's");
		check(!home.contains("class=\"quotes\""), "the testimonials section stays hidden until there's a quote");
		Reply pricing = sendTo("localhost", "/pricing", null, HttpRequest.newBuilder().GET());
		check(pricing.body().contains("0 to 100</td><td>$40 a month") && pricing.body().contains("3,001 or more</td><td>$205 a month"), "the pricing page shows the tiers by student count");
		check(pricing.body().contains("+ $60 a month") && home.contains("+ $60 a month") && pricing.body().contains("<a href=\"/pricing\" aria-current=\"page\">")
			   && !pricing.body().contains("<a href=\"/\" aria-current"), "both price lists show the extra campus, and only the open page's tab is marked");
		check(java.util.stream.Stream.of(home, pricing.body()).allMatch(page -> page.contains("<link rel=\"expect\" href=\"#top\" blocking=\"render\">") && page.contains("id=\"top\"")),
			  "the public pages wait for the bar before painting, so the tab's slide never gets skipped");
		String slide = home.substring(home.indexOf("<style>") + 7, home.indexOf("</style>")), policy = pricing.headers().firstValue("Content-Security-Policy").orElse("");
		check(slide.contains("@view-transition") && policy.contains("frame-ancestors 'none'") && !policy.contains("unsafe-inline")
			   && policy.contains("style-src 'self' 'sha256-" + java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(slide.getBytes(java.nio.charset.StandardCharsets.UTF_8))) + "'")
			   && !get("alpha", "/login", null).headers().firstValue("Content-Security-Policy").orElse("").contains("sha256-"),
			  "the public pages allow their one inline style by its exact text, and studio pages allow none");
		check(java.util.stream.Stream.of("/privacy", "/terms", "/customer-agreement", "/data-processing").allMatch(path -> {
			try {
				Reply page = sendTo("localhost", path, null, HttpRequest.newBuilder().GET());
				return page.status() == 200 && page.body().contains("Draft for legal review") && page.body().contains("General Legal")
					   && page.body().contains("href=\"/customer-agreement\"") && !page.body().contains("<script");
			} catch ( Exception e ) {
				return false;
			}
		}), "the four legal pages are served, marked as drafts, credited, and linked from every public page");
		Instant start = Instant.parse("2026-01-15T00:00:00Z");
		check(BillingPages.loyaltyPercent(start, start) == 0 && BillingPages.loyaltyPercent(start, Instant.parse("2026-03-10T00:00:00Z")) == 0 && BillingPages.loyaltyPercent(start, Instant.parse("2026-04-10T00:00:00Z")) == 2
			   && BillingPages.loyaltyPercent(start, Instant.parse("2026-07-10T00:00:00Z")) == 4 && BillingPages.loyaltyPercent(start, Instant.parse("2031-01-01T00:00:00Z")) == 20
			   && BillingPages.loyaltyPercent(start, Instant.parse("2025-12-01T00:00:00Z")) == 0, "loyalty: 2% per quarter from the renewal that completes it, capped at 20%");
		check(BillingPages.monthly(0) == 40 && BillingPages.monthly(100) == 40 && BillingPages.monthly(101) == 70 && BillingPages.monthly(3000) == 175 && BillingPages.monthly(3001) == 205,
			   "each student count falls in the right tier, edges included");
		check(pricing.status() == 200 && get("alpha", "/pricing", null).status() == 404,
			   "public pages answer only on the bare domain");
		check(sendTo("localhost", "/students", null, HttpRequest.newBuilder().GET()).status() == 404, "the bare domain has no admin pages");
		check(get("alpha", "/login", null).headers().firstValue("Content-Security-Policy").orElse("").contains("form-action 'self' https://checkout.stripe.com https://billing.stripe.com https://connect.stripe.com"),
			   "forms may be redirected to Stripe's own pages, and nowhere else");
		if ( !open ) check(sendTo("localhost", "/signup", null, HttpRequest.newBuilder().GET()).body().contains("Sign-ups aren't open yet."), "without a database, sign-ups are closed");

	}

	/** The lines of an email the Spanish phrase book has no draft for (wording changed in the code but not in words-es.tsv). */
	private static List<String> noSpanish ( String text ) throws Exception {

		List<Pattern> known = new java.util.ArrayList<>();
		for ( String line : new String(PlatformCheck.class.getResourceAsStream("/words-es.tsv").readAllBytes(), StandardCharsets.UTF_8).split("\n") )
			if ( line.contains("\t") ) known.add(Pattern.compile("\\Q" + line.substring(0, line.indexOf('\t')).replaceAll("\\{\\d}", "\\\\E.+\\\\Q") + "\\E"));
		return text.lines().filter(l -> !l.isBlank() && !l.startsWith("http") && known.stream().noneMatch(p -> p.matcher(l).matches())).toList();

	}

	/** Where a reply redirects to, or "". */
	private static String to ( Reply r ) { return r.headers().firstValue("Location").orElse(""); }

	/** Posts a setup step (its fields as "a=1&b=2", already encoded) with the page's own token. */
	private static Reply step ( String session, String path, String fields ) throws Exception {

		return post("gamma", path, session, "csrf=" + enc(token(get("gamma", "/setup/about", session).body())) + (fields.isEmpty() ? "" : "&" + fields));

	}

	private static byte[] png () throws Exception {

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(900, 300, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", out);
		return out.toByteArray();

	}

	/** Signing up, going through setup and looking around before paying: what works, and everything that mustn't. Returns the director's session. */
	private static String setup ( StudioDirectory studios, DataSource database ) throws Exception {

		long before = CALLS.stream().filter(c -> c.path().equals("/v1/checkout/sessions")).count();
		check(signup(null, Map.of("name", "Win at evil.test", "subdomain", "spam", "email", "x@y.test", "username", "x", "password", "a-long-password")).status() == 422 && Accounts.account(database, "spam") == null,
			   "a studio's name can't carry a web address into the emails");
		Reply made = signup(null, Map.of("name", "Gamma Dance", "subdomain", "gamma", "email", "Owner@gamma.test", "username", "owner", "password", "a-long-password"));
		String start = to(made).replaceFirst("^https://gamma\\.localhost:\\d+", "");
		check(made.status() == 303 && start.startsWith("/setup/start?t=") && CALLS.stream().filter(c -> c.path().equals("/v1/checkout/sessions")).count() == before
			   && sendTo("localhost", "/signup", null, HttpRequest.newBuilder().GET()).headers().firstValue("Content-Security-Policy").orElse("").contains("form-action 'self' https://*.localhost:"),
			   "a sign-up goes to setting up the new studio, before any payment");
		Reply in = get("gamma", start, null);
		String session = in.cookie();
		check("/setup".equals(to(in)) && "/setup/about".equals(to(get("gamma", "/setup", session))) && "/login".equals(to(get("gamma", "/setup", get("gamma", start, null).cookie())))
			   && "/login".equals(to(get("gamma", "/setup", get("gamma", "/setup/start?t=guess", null).cookie()))), "the link from sign-up signs the director in, once; a made-up one doesn't");

		// signed out, nothing answers but signing in
		List<String> open = new java.util.ArrayList<>();
		for ( String path : List.of("/", "/students", "/setup/about", "/kiosk", "/trial", "/embed/schedule", "/parent/login", "/tickets", "/staff/invite/x", "/shop", "/calendar/x.ics") )
			if ( !"/login".equals(to(get("gamma", path, null))) ) open.add(path);
		check(open.isEmpty() && post("gamma", "/parent/login", null, "email=a").status() == 403 && post("gamma", "/trial", null, "a=b").status() == 403 && get("gamma", "/login", null).status() == 200
			   && api("gamma", "/kiosk/api/pair", null, "{\"code\":\"x\"}").status() == 402 && api("gamma", "/kiosk/api/today", null).status() == 402,
			   "an unpaid studio has no public pages and no kiosk: " + open);

		// the steps
		check(step(session, "/setup/about", "director=Olga&students=lots&shows=No&company=No&lang=English&uses=").status() == 422
			   && post("gamma", "/setup/about", session, "director=Eve&students=5").status() == 403, "a wrong answer is explained, and a form without its token is refused");
		check("/setup/logo".equals(to(step(session, "/setup/about", "director=Olga&students=150&shows=No&company=No&lang=English&uses=" + enc("Paper & Excel")))), "the first step asks about the studio");
		String token = token(get("gamma", "/setup/logo", session).body());
		Reply bad = upload("gamma", "/setup/logo", session, Map.of("csrf", token), "logo", "logo.png", "<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8)),
			  logo = upload("gamma", "/setup/logo", session, Map.of("csrf", token), "logo", "logo.png", png());
		check(bad.status() == 422 && "/setup/levels".equals(to(logo)) && "image/png".equals(get("gamma", "/logo", null).headers().firstValue("Content-Type").orElse(""))
			   && get("gamma", "/theme.css", null).body().contains("/logo"), "a logo has to be a real picture; it shows on the sign-in page at once");
		String levels = get("gamma", "/setup/levels", session).body();
		check(levels.contains("Level 5") && !levels.contains("Company") && step(session, "/setup/levels", "levels=" + enc("Level 1, many")).status() == 422
			   && "/setup/rooms".equals(to(step(session, "/setup/levels", "levels=" + enc("Pre-Ballet\nLevel 1, 2\n\nLevel 2, 3")))), "levels are suggested from the answers and saved from a list");
		check("/setup/team".equals(to(step(session, "/setup/rooms", "rooms=" + enc("Studio A, 25\nStudio B")))), "rooms are saved from a list");
		check(step(session, "/setup/team", "teachers=" + enc("Ana Diaz, not-an-email") + "&staff=").status() == 422
			   && "/setup/prices".equals(to(step(session, "/setup/team", "teachers=" + enc("Ana Diaz, Ana@gamma.test\nLuz María De la O") + "&staff=" + enc("Kim, kim@gamma.test"))))
			   && count(database, "select count(*) from mail_outbox where studio_id = " + studioID(database, "gamma")) == 0, "teachers and staff are named during setup, and nobody is emailed yet");
		check(step(session, "/setup/prices", "m1=free").status() == 422 && "/setup/class".equals(to(step(session, "/setup/prices", "m1=60&m2=110.50&single=18"))), "prices are set during setup");
		Reply form = get("gamma", "/setup/class", session);
		Reply first = submit("gamma", "/setup/class", session, Map.of("Class Name", "Ballet 1", "Days", "Mon Wed", "Times", "4:30 - 6 PM", "Studio", "Studio A", "Teacher", "Ana Diaz", "Levels", "Level 1"));
		check(form.body().contains("Skip for now") && "/setup/done".equals(to(first)) && "/setup/pay".equals(to(get("gamma", "/setup/done", session))) && get("gamma", "/schedules", session).body().contains("Ballet 1"),
			   "the last step makes the first real class");
		String[] saved = studios.find("gamma").run(() -> new String[]{ String.valueOf(EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class).getAllLevelNames().size()),
			   String.valueOf(EntityMapper.get(Entities.TopLevelEntities.StudiosRegistry.class).getAllStudioNames()), String.valueOf(EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).classPrice()),
			   String.valueOf(TuitionPricing.prices((PostgresStore) studios.find("gamma").store()).get(2)[0]), String.valueOf(EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).getAllTeacherNames()) });
		check(saved[0].equals("3") && saved[1].contains("Studio B") && saved[2].equals("18.0") && saved[3].equals("11050") && saved[4].contains("Luz María De la O"), "what was typed is what's saved: " + String.join(" | ", saved));

		// looking around: open to see, nothing that reaches a family, a student, an inbox or the public
		String price = get("gamma", "/setup/pay", session).body();
		check(price.contains("$" + BillingPages.monthly(150) + " a month") && "/".equals(to(step(session, "/setup/look", ""))), "the price follows the size they told us");
		String today = get("gamma", "/", session).body();
		check(today.contains("Finish and pay") && !today.contains("/productions\"") && get("gamma", "/schedules", session).status() == 200 && get("gamma", "/kiosk", session).body().contains("data-demo=\"Ballet 1\"") && !get("alpha", "/kiosk", null).body().contains("data-demo"),
			   "the director can look around: a bar on top leads to paying, Shows is left out of the menu, and the kiosk is a try-out (a paid studio's never is)");
		List<String> reached = new java.util.ArrayList<>();
		for ( String path : List.of("/students/new", "/settings/new-admin", "/settings/embeds", "/settings/kiosks", "/settings/card-payments", "/settings/billing", "/settings/delete", "/students/families/invite", "/setup/invites", "/setup/students") )
			if ( get("gamma", path, session).status() != 402 ) reached.add(path);
		for ( String path : List.of("/students/new", "/settings/new-admin", "/settings/embeds/trial", "/settings/kiosks", "/settings/card-payments/connect", "/settings/billing/subscribe", "/messages/new", "/students/families/invite",
			   "/setup/invites", "/setup/students", "/masterclasses/new", "/trials/levels", "/tickets", "/volunteers", "/settings/new-levels", "/settings/roles/x/edit", "/schedules/classes/x/substitute", "/anything") )
			if ( step(session, path, "email=x%40y.test&role=Teacher").status() != 402 ) reached.add("POST " + path);
		check(reached.isEmpty() && count(database, "select count(*) from mail_outbox where studio_id = " + studioID(database, "gamma")) == 0,
			   "until it's paid: no students, invites, families, messages, card payments, kiosks or public pages, whatever is posted: " + reached);

		// paying
		Reply pay = step(session, "/setup/pay", "");
		Call checkout = last("/v1/checkout/sessions");
		String id = String.valueOf(studioID(database, "gamma"));
		check(pay.status() == 303 && to(pay).startsWith("https://checkout.stripe.test/") && id.equals(checkout.params().get("client_reference_id")) && id.equals(checkout.params().get("subscription_data[metadata][studio]"))
			   && checkout.params().get("success_url").matches("https://localhost:\\d+/welcome\\?studio=gamma") && "150".equals(checkout.params().get("line_items[0][quantity]")), "paying goes to Stripe Checkout for the size they told us");
		String session1 = Accounts.account(database, "gamma").checkout();
		Reply again = step(session, "/setup/pay", "");
		boolean closed = again.status() == 303 && last("/v1/checkout/sessions/" + session1 + "/expire") != null;
		String session2 = Accounts.account(database, "gamma").checkout();
		CHECKOUTS.put(session2, "complete");
		int so = SESSIONS.get();
		check(closed && step(session, "/setup/pay", "").status() == 409 && SESSIONS.get() == so, "an earlier Checkout is closed before a new one opens, and one already paid is never charged again");
		String failed = event("checkout.session.async_payment_failed", Instant.now().getEpochSecond(), null, "{\"id\":\"" + session2 + "\",\"mode\":\"subscription\",\"client_reference_id\":\"" + id + "\",\"subscription\":\"sub_bounced\"}");
		boolean refused = webhook(failed, "whsec_wrong", Instant.now()).status() == 400 && session2.equals(Accounts.account(database, "gamma").checkout());
		check(refused && webhook(failed, PLATFORM, Instant.now()).status() == 200 && last("/v1/subscriptions/sub_bounced") != null && step(session, "/setup/pay", "").status() == 303,
			   "a first bank payment that fails ends its subscription, and the director can pay again");
		check(welcome("gamma").contains("Setting up"), "the page after paying waits for Stripe's signed event");
		return session;

	}

	/** Once open: invites for the people named in setup, the student list, and inviting every family at once. */
	private static void afterSetup ( StudioDirectory studios, DataSource database, String director ) throws Exception {

		long gamma = studioID(database, "gamma");
		Accounts.update(database, "update studio_setup set finished = null where studio_id = ?", gamma);
		get("gamma", "/setup/pay", director);
		check(get("gamma", "/", director).status() == 200, "a paid studio whose setup was never marked finished still opens");
		String mails = "select count(*) from mail_outbox where studio_id = " + gamma;
		Reply page = get("gamma", "/setup/invites", director);
		long before = count(database, mails);
		Reply unknown = step(director, "/setup/invites", "role0=Queen&role1=Teacher"), sent = step(director, "/setup/invites", "role0=Teacher&role1=" + enc("Not now"));
		check(page.body().contains("ana@gamma.test") && page.body().contains("kim@gamma.test") && unknown.status() == 422 && sent.status() == 302 && count(database, mails) == before + 1
			   && lastMail(studios, database, "gamma").contains("as Teacher") && !get("gamma", "/setup/invites", director).body().contains("ana@gamma.test") && get("gamma", "/setup/invites", director).body().contains("kim@gamma.test"),
			   "the people named during setup are invited after paying, each with a role, or left for later");

		String token = token(get("gamma", "/setup/students", director).body());
		Reply exe = upload("gamma", "/setup/students", director, Map.of("csrf", token), "list", "list.csv", new byte[]{ 'M', 'Z', 0, 1, 2 }),
			  csv = upload("gamma", "/setup/students", director, Map.of("csrf", token), "list", "../list.csv", "Name,Born\nBo Diaz,2015-01-02\n".getBytes(StandardCharsets.UTF_8));
		check(exe.status() == 422 && csv.status() == 302 && get("gamma", "/setup/students", director).body().contains("We have your list")
			   && count(database, "select count(*) from files where studio_id = " + gamma + " and kind = 'students' and position('Bo Diaz'::bytea in sealed) = 0") == 1, "a studio sends its student list, kept encrypted; other kinds of files are refused");
		String teacher = signIn("alpha", "teacher", "pw5").cookie(), alphaDirector = signIn("alpha", "director", "pw").cookie();
		check(get("alpha", "/setup/students", teacher).status() == 403 && get("alpha", "/setup/invites", teacher).status() == 403 && get("alpha", "/setup/prices", teacher).status() == 403
			   && get("alpha", "/settings/logo", teacher).status() == 403 && get("alpha", FamilyInvites.PATH, teacher).status() == 403 && get("alpha", "/setup/students", alphaDirector).status() == 404,
			   "setup is for the top role, a logo for admins, and inviting families takes Students and Finances; studios from before setup have none");

		for ( String[] s : new String[][]{ { "Bo", "Diaz", "Diaz@home.test" }, { "Lia", "Diaz", "diaz@home.test" }, { "Max", "Roe", "roe@home.test" } } )
			check(submit("gamma", "/students/new", director, Map.of("First Name", s[0], "Last Name", s[1], "Level", "Level 1", "Email", s[2], "Phone No.", "801-555-0101", "Date Of Birth", "04/05/2014", "Gender", "Female")).status() == 302, s[0] + " is added once the studio is open");
		Reply families = get("gamma", FamilyInvites.PATH, director);
		long start = count(database, mails);
		Reply all = step(director, FamilyInvites.PATH, ""), twice = step(director, FamilyInvites.PATH, ""), early = step(director, FamilyInvites.PATH + "/remind", "");
		check(families.body().contains("Invite 2 families") && all.status() == 302 && twice.status() == 302 && early.status() == 302 && count(database, mails) == start + 2,
			   "every family is invited at once, one email each even with two children, and never twice in a row");
		studios.find("gamma").run(() -> {
			var parents = EntityMapper.get(Entities.TopLevelEntities.ParentsRegistry.class);
			parents.changeRegisterValue(parents.find("diaz@home.test"), INVITE_EXPIRES, Core.Utilities.Chronos.now().plusDays(3).toString(), true);
			return null;
		});
		check(get("gamma", FamilyInvites.PATH, director).body().contains("Remind 1 family") && step(director, FamilyInvites.PATH + "/remind", "").status() == 302 && count(database, mails) == start + 3,
			   "a family that hasn't joined after two days gets a reminder");
		Matcher link = Pattern.compile("/parent/invite/([A-Za-z0-9_-]{20,})").matcher(lastMail(studios, database, "gamma"));
		String path = link.find() ? "/parent/invite/" + link.group(1) : "/none";
		Reply joined = submit("gamma", path, get("gamma", path, null).cookie(), Map.of("Your name", "Dee Diaz", "Password", "a-long-password"));
		String home = get("gamma", "/parent", joined.cookie()).body();
		check(joined.status() == 302 && home.contains("Bo") && home.contains("Lia") && !home.contains("Max") && get("gamma", FamilyInvites.PATH, director).body().contains("1 of 2"), "one link brings in both children, and the page shows who joined");

	}

	private static void withDatabase ( StudioDirectory studios, DataSource database ) throws Exception {

		String setup = setup(studios, database); // the new studio "gamma", set up and looked around in, not paid yet
		long gamma = studioID(database, "gamma");
		String paid = completed(gamma, "paid", "cus_gamma", "sub_gamma");
		check(webhook(paid, "whsec_wrong", Instant.now()).status() == 400, "a webhook with a wrong signature is refused");
		check(webhook(paid, PLATFORM, Instant.now().minusSeconds(600)).status() == 400, "an old signed webhook (a replay) is refused");
		check("pending".equals(Accounts.account(database, "gamma").status()) && welcome("gamma").contains("Setting up"), "refused webhooks change nothing");
		check(webhook(paid, PLATFORM, Instant.now()).status() == 200 && webhook(paid, PLATFORM, Instant.now()).status() == 200, "a signed webhook is accepted, twice");
		Reply next = get("gamma", "/", setup);
		check(next.status() == 302 && "/login/setup".equals(next.headers().firstValue("Location").orElse("")) && "/login".equals(get("gamma", "/students", next.cookie()).headers().firstValue("Location").orElse("")),
			   "once paid, the browser that signed up has to set up two-step before anything else opens");
		check(lastMail(studios, database, "gamma").startsWith("Hello Olga") && noSpanish(lastMail(studios, database, "gamma")).isEmpty() && count(database, "select count(*) from mail_outbox where studio_id = " + gamma + " and once = 'welcome'") == 1,
			   "the welcome email goes once, with the director's name, however often Stripe tells us");
		Reply owner = signIn("gamma", "owner", "a-long-password");
		check(owner.status() == 302 && get("gamma", "/", owner.cookie()).body().contains("Signed in as owner") && get("gamma", "/", owner.cookie()).body().contains("Invite your teachers and staff") && welcome("gamma").contains("Your studio is ready"),
			   "once paid, the new studio opens and its Today page lists what's left");
		afterSetup(studios, database, owner.cookie());
		check(studios.find("gamma").run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			String role = roles.getRoleID("Seamstress");
			return roles.allows(role, PERM_COSTUMES) && !roles.allows(role, PERM_FINANCES) && !roles.allows(role, PERM_MEDICAL) && !roles.allows(role, PERM_STUDENTS);
		}), "a new studio has a ready-made Seamstress role with Costumes only");
		check(webhook(completed(987654, "paid", "cus_x", "sub_x"), PLATFORM, Instant.now()).status() == 500, "a paid Checkout for a studio that isn't there is refused, so Stripe retries");

		long lambda = Importer.newStudio(database, studios.keys(), "lambda", "");
		Accounts.update(database, "update studios set status = 'pending' where id = ?", lambda);
		webhook(completed(lambda, "unpaid", "cus_l", "sub_l"), PLATFORM, Instant.now());
		boolean waited = "pending".equals(Accounts.account(database, "lambda").status());
		webhook(event("checkout.session.async_payment_succeeded", Instant.now().getEpochSecond(), null, "{\"mode\":\"subscription\",\"payment_status\":\"paid\",\"client_reference_id\":\""
			   + lambda + "\",\"customer\":\"cus_l\",\"subscription\":\"sub_l\"}"), PLATFORM, Instant.now());
		check(waited && "active".equals(Accounts.account(database, "lambda").status()), "a bank debit still clearing doesn't open the studio until it's paid");

		check(signup(null, Map.of("name", "X", "subdomain", "www", "email", "a@b.test", "username", "x", "password", "a-long-password")).status() == 422
			   && signup(null, Map.of("name", "X", "subdomain", "alpha", "email", "a@b.test", "username", "x", "password", "a-long-password")).body().contains("is taken")
			   && signup(null, Map.of("name", "X", "subdomain", "newone", "email", "a@b.test", "username", "x", "password", "short")).status() == 422,
			   "sign-up refuses reserved and taken addresses and short passwords");

		// a studio brought over from the desktop by hand (Importer), then subscribed
		Importer.importStudio(sample, "delta", database, studios.keys(), "pending", "owner@delta.test");
		webhook(completed(studioID(database, "delta"), "paid", "cus_delta", "sub_delta"), PLATFORM, Instant.now());
		check(signIn("delta", "director", "pw").status() == 302, "an imported studio, once paid, signs in with its desktop passwords");
		webhook(event("invoice.upcoming", Instant.now().getEpochSecond(), null, "{\"parent\":{\"subscription_details\":{\"subscription\":\"sub_delta\"}}}"), PLATFORM, Instant.now());
		Call recount = last("/v1/subscriptions/sub_delta");
		check("3".equals(recount.params().get("items[0][quantity]")) && "si_check".equals(recount.params().get("items[0][id]")) && "none".equals(recount.params().get("proration_behavior")),
			   "before a renewal, the subscription is set to the studio's current student count");
		check(recount.params().get("discounts[0][coupon]") == null, "a new subscription has no loyalty discount yet");
		STARTS.put("sub_delta", java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).minusMonths(7).minusDays(2).toEpochSecond());
		for ( int renewal = 0; renewal < 2; renewal++ )
			webhook(event("invoice.upcoming", Instant.now().getEpochSecond(), null, "{\"subscription\":\"sub_delta\"}"), PLATFORM, Instant.now());
		check("loyalty-4".equals(last("/v1/subscriptions/sub_delta").params().get("discounts[0][coupon]")) && "3".equals(last("/v1/subscriptions/sub_delta").params().get("items[0][quantity]"))
			   && "4".equals(last("/v1/coupons").params().get("percent_off")) && CALLS.stream().filter(c -> c.path().equals("/v1/coupons")).count() == 2,
			   "after 7 months the next renewal gets 4% off with the tier kept (the coupon is made once and reused)");
		var delta = studios.find("delta");
		delta.run(() -> {
			PostgresStore store = (PostgresStore) delta.store();
			Locations.campuses(store); // the first, named after the studio
			for ( String name : List.of("North campus", "South campus") ) Sql.update(store, "insert into campuses (studio_id, name) values ({studio}, ?)", name);
			return null;
		});
		webhook(event("invoice.upcoming", Instant.now().getEpochSecond(), null, "{\"subscription\":\"sub_delta\"}"), PLATFORM, Instant.now());
		check("price_campus_check".equals(last("/v1/subscriptions/sub_delta").params().get("items[1][price]")) && "2".equals(last("/v1/subscriptions/sub_delta").params().get("items[1][quantity]")),
			   "before a renewal, each campus past the first is added to the bill");

		// a sign-up never paid: three reminders at most, then deleted, but never when its Checkout may have been paid
		signup(null, Map.of("name", "Kappa", "subdomain", "kappa", "email", "k@k.test", "username", "k", "password", "a-long-password"));
		check(signup(null, Map.of("name", "Kappa", "subdomain", "kappa", "email", "k@k.test", "username", "k", "password", "a-long-password")).body().contains("sign in at kappa.localhost/login"),
			   "signing up again for the same address points to signing in");
		long kappa = studioID(database, "kappa");
		Accounts.update(database, "update studios set checkout_session = 'cs_kappa' where id = ?", kappa);
		for ( int day : new int[]{ 0, 1, 1, 2, 8, 9, 26, 27 } ) Setup.hourly(studios, stripe(stripePort), Instant.now().plus(java.time.Duration.ofDays(day)).plusSeconds(60), k -> "http://" + k);
		check(count(database, "select count(*) from mail_outbox where studio_id = " + kappa) == 3 && lastMail(studios, database, "kappa").contains("http://kappa/setup") && noSpanish(lastMail(studios, database, "kappa")).isEmpty(),
			   "an unpaid sign-up gets reminders after 1, 7 and 25 days, once each, with the link back");
		CHECKOUTS.put("cs_kappa", "complete");
		Setup.hourly(studios, stripe(stripePort), Instant.now().plus(java.time.Duration.ofDays(31)), k -> "http://" + k);
		boolean stays = Accounts.account(database, "kappa") != null && "active".equals(Accounts.account(database, "gamma").status());
		CHECKOUTS.put("cs_kappa", "open");
		Setup.hourly(studios, stripe(stripePort), Instant.now().plus(java.time.Duration.ofDays(31)), k -> "http://" + k);
		check(stays && Accounts.account(database, "kappa") == null && get("kappa", "/login", null).status() == 404 && last("/v1/checkout/sessions/cs_kappa/expire") != null,
			   "after 30 days an unpaid sign-up is deleted with its Checkout closed first; one that may have been paid stays, and open studios aren't touched");
		for ( String key : List.of("iota", "mu", "nu") ) // the 3rd to 5th sign-ups from this address
			signup(null, Map.of("name", "E", "subdomain", key, "email", "e@e.test", "username", "x", "password", "a-long-password"));
		check(signup(null, Map.of("name", "E", "subdomain", "theta", "email", "e@e.test", "username", "x", "password", "a-long-password")).body().contains("Too many sign-ups"),
			   "sign-ups are limited per address");

		// billing: Stripe's current state decides, whatever order events arrive in
		String session = owner.cookie();
		SUBSCRIPTIONS.put("sub_gamma", "past_due");
		webhook(subscription("customer.subscription.updated", "sub_gamma", gamma), PLATFORM, Instant.now());
		check(get("gamma", "/", session).body().contains("didn't go through"), "an unpaid studio's admins see when to pay by");
		Accounts.update(database, "update studios set unpaid_since = now() - interval '15 days' where id = ?", gamma);
		Reply refused = submit("gamma", "/settings/new-level", session, Map.of("Level Name", "Level 9", "Recommended Hours to be Promoted", "40", "Required Classes Per Week", "2"));
		check(refused.status() == 402 && get("gamma", "/students", session).status() == 200 && signIn("gamma", "owner", "a-long-password").status() == 302,
			   "past the grace period, changes are refused while pages and sign-in still work");
		check(api("gamma", "/kiosk/api/checkin", null, "{}").status() == 402, "past the grace period, kiosk check-ins are paused (kept on the kiosk)");
		Reply manage = post("gamma", "/settings/billing/manage", session, "csrf=" + enc(token(get("gamma", "/settings/billing", session).body())));
		check(manage.status() == 303 && last("/v1/billing_portal/sessions").params().get("customer").equals("cus_gamma"), "billing can still be fixed while read-only");
		SUBSCRIPTIONS.put("sub_gamma", "active");
		webhook(subscription("customer.subscription.updated", "sub_gamma", gamma), PLATFORM, Instant.now());
		check(!Accounts.standing(database, "gamma", Instant.now()).readOnly() && "ok".equals(Accounts.account(database, "gamma").billing()), "paying turns saving back on");
		webhook(subscription("customer.subscription.updated", "sub_gamma", gamma), PLATFORM, Instant.now()); // a late "past_due" event: Stripe says active now
		check("ok".equals(Accounts.account(database, "gamma").billing()), "an event arriving late doesn't undo the current state");

		// cancelled, then subscribing again; a paid-up studio can't start a second subscription
		SUBSCRIPTIONS.put("sub_gamma", "canceled");
		webhook(subscription("customer.subscription.deleted", "sub_gamma", gamma), PLATFORM, Instant.now());
		Reply billing = get("gamma", "/settings/billing", session);
		Reply resubscribe = post("gamma", "/settings/billing/subscribe", session, "csrf=" + enc(token(billing.body())));
		check("unpaid".equals(Accounts.account(database, "gamma").billing()) && billing.body().contains("Subscribe") && resubscribe.status() == 303
			   && "cus_gamma".equals(last("/v1/checkout/sessions").params().get("customer")), "a cancelled studio can subscribe again, as the same customer");
		webhook(completed(gamma, "paid", "cus_gamma", "sub_gamma2"), PLATFORM, Instant.now());
		webhook(subscription("customer.subscription.deleted", "sub_gamma", gamma), PLATFORM, Instant.now()); // the old one again
		int sessions = SESSIONS.get();
		Reply twice = post("gamma", "/settings/billing/subscribe", session, "csrf=" + enc(token(get("gamma", "/settings/billing", session).body())));
		check("ok".equals(Accounts.account(database, "gamma").billing()) && "sub_gamma2".equals(Accounts.account(database, "gamma").subscription())
			   && twice.status() == 302 && SESSIONS.get() == sessions, "the new subscription counts, the old one's events are ignored, and a second one can't be started");
		String alphaAdmin = signIn("alpha", "director", "pw").cookie();
		Reply subscribe = post("alpha", "/settings/billing/subscribe", alphaAdmin, "csrf=" + enc(token(get("alpha", "/settings/billing", alphaAdmin).body())));
		int alphaStudents = studios.find("alpha").run(BillingPages::billableStudents);
		check(subscribe.status() == 303 && last("/v1/checkout/sessions").params().get("client_reference_id").equals(String.valueOf(studioID(database, "alpha")))
			   && String.valueOf(alphaStudents).equals(last("/v1/checkout/sessions").params().get("line_items[0][quantity]")),
			   "a studio without a subscription can subscribe from Settings > Billing");

		// card payments (at delta, whose sample student Ana owes $25): the studio's own Stripe account, a parent pays, the signed event records it once
		String deltaAdmin = signIn("delta", "director", "pw").cookie(), ana = "STUDENT-0001";
		Reply connect = post("delta", "/settings/card-payments/connect", deltaAdmin, "csrf=" + enc(token(get("delta", "/settings/card-payments", deltaAdmin).body())));
		check(connect.status() == 303 && "acct_check".equals(Accounts.account(database, "delta").connected()), "a studio connects its own Stripe account");
		check(get("delta", "/settings/card-payments", deltaAdmin).body().contains("Open your Stripe payouts"), "once connected, the page says payouts go to the bank account set in Stripe");
		String parent = invite("delta", deltaAdmin, ana, "rosa@delta.test", "Rosa Lopez", "another-long-password");
		boolean noButton = !get("delta", "/parent/children/" + ana, parent).body().contains("by card");
		String token = token(get("delta", "/settings/card-payments", deltaAdmin).body());
		boolean notReady = post("delta", "/settings/card-payments/on", deltaAdmin, "csrf=" + enc(token)).body().contains("hasn't finished");
		chargesEnabled = true;
		post("delta", "/settings/card-payments/on", deltaAdmin, "csrf=" + enc(token));
		Reply page = get("delta", "/parent/children/" + ana, parent);
		check(noButton && notReady && page.body().contains("Pay $25.00 by card"), "parents see a Pay button only once the studio's Stripe account can take charges and it's turned on");
		Reply pay = post("delta", "/parent/children/" + ana + "/pay", parent, "csrf=" + enc(token(page.body())));
		Call charge = last("/v1/checkout/sessions");
		check(pay.status() == 303 && "acct_check".equals(charge.account()) && "2500".equals(charge.params().get("line_items[0][price_data][unit_amount]"))
			   && ana.equals(charge.params().get("metadata[student]")), "paying goes to Stripe Checkout on the studio's own account for the amount owed");
		post("delta", "/settings/card-payments/off", deltaAdmin, "csrf=" + enc(token)); // turned off after the parent paid: the payment still counts
		long now = Instant.now().getEpochSecond();
		String card = event("checkout.session.completed", now, "acct_check", "{\"id\":\"cs_card_1\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"amount_total\":2500,"
			   + "\"metadata\":{\"studio\":\"delta\",\"student\":\"" + ana + "\"}}");
		webhook(card, CONNECT, Instant.now());
		webhook(card, CONNECT, Instant.now());
		check(balance(studios, ana) == 0, "a card payment is recorded once, however often Stripe sends it");
		webhook(event("checkout.session.completed", now, "acct_someone_else", "{\"id\":\"cs_card_2\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"amount_total\":9900,"
			   + "\"metadata\":{\"studio\":\"delta\",\"student\":\"" + ana + "\"}}"), CONNECT, Instant.now());
		check(balance(studios, ana) == 0, "a payment from another Stripe account can't land in this studio's tuition");
		bankAndAutopay(studios, database, deltaAdmin, parent, ana);

		// a studio's own address
		Accounts.update(database, "update studios set custom_domain = 'portal.gamma.test' where id = ?", gamma);
		check(sendTo("portal.gamma.test", "/login", null, HttpRequest.newBuilder().GET()).body().contains("Gamma Dance")
			   && sendTo("portal.unknown.test", "/login", null, HttpRequest.newBuilder().GET()).status() == 404, "a studio is served at its own address, and unknown addresses get a 404");

		pilot(studios, database);
		twoStep(database);
		formsAndDocuments(studios, database);
		familiesAndBooks();
		rostersOnTheWeb(studios);
		recitalWizard(studios, database);
		volunteers(studios, database);
		showAuditions(studios, database);
		intensives(studios, database);
		ticketing(studios, database);
		trials(studios, database);
		masterclasses(studios, database);
		messages(studios, database);
		substitutes(studios, database);
		locations(studios, database);
		waitlists(studios, database);
		lateFees(studios, database);
		calendarFeed(studios);
		yearStatements(studios, database);
		teenLogins(studios, database);
		covers(studios, database);
		costumeDetails(studios, database);
		productionCostumes(studios, database);
		fittings(studios, database);
		studentLog(studios);
		medicalLeave(studios);
		absences(studios);
		missedClasses(studios);
		injuries(studios, database);
		termsAndStrikes(studios, database);
		punchCards(studios, database);
		reportCards(database);
		meetings(studios, database);
		lessons(studios, database); // after injuries, which makes the teacher login
		sales(studios, database);
		payroll(studios, database); // after lessons: the coach's lessons are paid
		spanish(studios, database);
		qaFixes();
		rollCall(studios);
		messageReports(studios, database);
		setupEdits(studios, database);
		studentEdits(studios, database);
		classEdits(studios, database);
		showEdits(studios, database);
		moneyEdits(database);
		zoneAndCurrency(studios, database);
		copying(studios, database);
		birthdays(studios, database);
		accountsByEmail(studios, database);
		tuitionByClasses(studios, database);
		scholarshipsAndHours(studios, database);
		stats();
		deletion(studios, database, gamma, session);
	}

	/**
	 * Forms and medical documents at alpha: real file types only, signed once per version by a parent (or the adult
	 * student), receipts with fingerprints, a chain that shows tampering, and medical documents only for staff allowed.
	 */
	private static void formsAndDocuments ( StudioDirectory studios, DataSource database ) throws Exception {

		String director = signIn("alpha", "director", "pw").cookie(), teacher = signIn("alpha", "teacher", "pw5").cookie();
		studios.find("alpha").run(() -> { // Bea (STUDENT-0002) dances Clara; Cara (STUDENT-0003) is an adult
			var productions = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class);
			productions.getProduction("Nutcracker").addCast("Cast A");
			productions.updateStudentRoles("STUDENT-0002", "Nutcracker", "Clara", new String[]{ "Cast A" });
			EntityMapper.get(StudentsRegistryEntity.class).changeRegisterValue("STUDENT-0003", DATE_OF_BIRTH, "2000-01-01", false);
			return null;
		});
		byte[] v1 = "%PDF-1.4 PointeHQ waiver v1".getBytes(StandardCharsets.US_ASCII), v2 = "%PDF-1.4 PointeHQ waiver v2".getBytes(StandardCharsets.US_ASCII);
		String csrf = token(get("alpha", "/students/forms/new", director).body());

		Reply fake = upload("alpha", "/students/forms/new", director, Map.of("csrf", csrf, "title", "Waiver", "needed", "Every student"), "pdf", "waiver.pdf", "<html><script>alert(1)</script>".getBytes());
		check(fake.status() == 422 && count(database, "select count(*) from files where kind = 'form'") == 0, "a file that isn't really a PDF is refused, whatever its name");
		Reply made = upload("alpha", "/students/forms/new", director, Map.of("csrf", csrf, "title", "Waiver", "needed", "Every student"), "pdf", "waiver.pdf", v1);
		upload("alpha", "/students/forms/new", director, Map.of("csrf", csrf, "title", "Nutcracker consent", "needed", "Cast of Nutcracker"), "pdf", "consent.pdf", v1);
		String waiver = made.headers().firstValue("Location").orElse("").replace("/students/forms/", ""), consent = "FORM-0002";
		check(made.status() == 302 && waiver.equals("FORM-0001") && get("alpha", "/students/forms", teacher).body().contains("Nutcracker consent"),
			   "the studio adds forms as PDFs, for every student or a production's cast");
		check(count(database, "select count(*) from files where position(convert_to('waiver', 'UTF8') in sealed) > 0") == 0, "uploaded files are stored encrypted");

		String lee = invite("alpha", director, "STUDENT-0001", "lee@alpha.test", "Lee Lopez", "a-long-password-2");
		String child = "/parent/children/STUDENT-0001";
		Reply page = get("alpha", child, lee);
		check(page.body().contains("Waiver") && page.body().contains("To sign") && !page.body().contains("Nutcracker consent")
			   && get("alpha", child + "/forms/" + consent, lee).status() == 404, "a parent sees the forms their child must sign, not another cast's");
		String parentCsrf = "csrf=" + enc(token(page.body()));
		check(post("alpha", child + "/forms/" + waiver, lee, parentCsrf + "&name=Lee+Lopez").status() == 422 && post("alpha", child + "/forms/" + waiver, lee, parentCsrf + "&name=X&agree=on").status() == 422
			   && post("alpha", child + "/forms/" + waiver, lee, parentCsrf + "&name=" + enc("Lee 2") + "&agree=on").status() == 422,
			   "signing needs a typed first and last name and the box ticked");
		Reply signed = post("alpha", child + "/forms/" + waiver, lee, parentCsrf + "&name=Lee+Lopez&agree=on");
		String receiptPath = signed.headers().firstValue("Location").orElse("");
		Reply receipt = get("alpha", receiptPath, lee);
		check(signed.status() == 302 && receipt.body().contains(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(v1)))
			   && receipt.body().contains("Lee Lopez, as a parent or guardian") && get("alpha", child + "/form-files/" + count(database, "select min(id) from files where kind = 'form'"), lee).body().contains("waiver v1"),
			   "a parent signs with their typed name and gets a receipt with the PDF and its fingerprint");
		check(post("alpha", "/parent/children/STUDENT-0002/forms/" + waiver, lee, parentCsrf + "&name=Lee+Lopez&agree=on").status() == 404
			   && get("alpha", receiptPath.replace("STUDENT-0001", "STUDENT-0002"), lee).status() == 404, "a parent can't sign or see receipts for someone else's child");
		Reply status = get("alpha", "/students/forms/" + waiver, director);
		check(status.body().contains("Signed by Lee Lopez") && status.body().contains("Not signed") && get("alpha", "/students/forms/" + waiver + "/check", director).body().contains("All 1 signature records are intact"),
			   "the studio sees who has signed and who hasn't, and that the records are intact");

		upload("alpha", "/students/forms/" + waiver + "/replace", director, Map.of("csrf", csrf), "pdf", "waiver-2.pdf", v2);
		check(get("alpha", child, lee).body().contains("To sign") && get("alpha", "/students/forms/" + waiver, director).body().contains("version 2"),
			   "a new version of a form must be signed again");
		post("alpha", child + "/forms/" + waiver, lee, parentCsrf + "&name=Lee+Lopez&agree=on");

		String cara = invite("alpha", director, "STUDENT-0003", "cara@alpha.test", "Cara Diaz", "a-long-password-3", "invite-student");
		Reply own = post("alpha", "/parent/children/STUDENT-0003/forms/" + waiver, cara, "csrf=" + enc(token(get("alpha", "/parent", cara).body())) + "&name=Cara+Diaz&agree=on");
		check(cara != null && own.status() == 302 && get("alpha", own.headers().firstValue("Location").orElse(""), cara).body().contains("Cara Diaz, as the student")
			   && post("alpha", "/students/STUDENT-0001/parents/invite-student", director, "csrf=" + enc(csrf) + "&email=ana%40alpha.test").status() == 404,
			   "an adult student has their own account and signs for themself; a minor can't be invited as their own account");

		boolean refused;
		try {
			execute(database, "update signatures set student_id = 'STUDENT-0002'");
			refused = false;
		} catch ( java.sql.SQLException e ) {
			refused = true;
		}
		check(refused && DatabaseCheck.count(database, "select count(*) from signatures") == 3, "the database refuses to change a signature");
		execute(database, "alter table signatures disable trigger signatures_kept; update signatures set student_id = 'STUDENT-0002' where id = (select min(id) from signatures); "
			   + "alter table signatures enable trigger signatures_kept");
		check(get("alpha", "/students/forms/" + waiver + "/check", director).body().contains("1 of 3 signature records don't match"), "a record changed behind the app's back no longer matches its fingerprint");
		execute(database, "alter table signatures disable trigger signatures_kept; update signatures set hash = repeat('a', 64) where id = (select min(id) from signatures); "
			   + "alter table signatures enable trigger signatures_kept");
		check(get("alpha", "/students/forms/" + waiver + "/check", director).body().contains("2 of 3 signature records don't match"), "giving it a new fingerprint to hide that breaks the next record's link");

		// medical documents
		byte[] photo = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 'n', 'o', 't', 'e' };
		String medical = child + "/medical-documents";
		Reply up = upload("alpha", medical, lee, Map.of("csrf", token(get("alpha", medical, lee).body())), "document", "doctor's note.jpg", photo);
		Reply bad = upload("alpha", medical, lee, Map.of("csrf", token(get("alpha", medical, lee).body())), "document", "note.jpg", "just text".getBytes());
		Reply staffPage = get("alpha", "/students/STUDENT-0001/medical-documents", director);
		Matcher file = Pattern.compile("/students/STUDENT-0001/medical-documents/(\\d+)\"").matcher(staffPage.body());
		check(up.status() == 302 && bad.status() == 422 && staffPage.body().contains("doctor_s note.jpg") && staffPage.body().contains("Lee Lopez (parent)") && file.find(),
			   "a parent uploads a medical document (photos and PDFs only) and staff allowed see it");
		Reply download = get("alpha", "/students/STUDENT-0001/medical-documents/" + file.group(1), director);
		check(download.status() == 200 && download.headers().firstValue("Content-Type").orElse("").startsWith("image/jpeg")
			   && download.headers().firstValue("Content-Disposition").orElse("").startsWith("attachment") && download.headers().firstValue("Content-Security-Policy").orElse("").contains("sandbox"),
			   "medical documents are sent only as downloads, with the type found in the file");
		check(get("alpha", "/students/STUDENT-0001/medical-documents", teacher).status() == 403 && get("alpha", "/students/STUDENT-0001/medical-documents/" + file.group(1), teacher).status() == 403
			   && get("alpha", "/students/STUDENT-0002/medical-documents/" + file.group(1), director).status() == 404
			   && get("alpha", "/parent/children/STUDENT-0002/medical-documents/" + file.group(1), lee).status() == 404,
			   "staff without the Medical documents permission, other students' pages and other parents can't open it");
		post("alpha", "/students/STUDENT-0001/medical-documents/" + file.group(1) + "/remove", director, "csrf=" + enc(token(staffPage.body())));
		check(!get("alpha", "/students/STUDENT-0001/medical-documents", director).body().contains("doctor_s note.jpg"), "staff allowed can remove a medical document");

	}

	/** The pilot: reports from staff and parents, server errors counted and sent to Chat without personal data, and the operator's page. */
	private static void pilot ( StudioDirectory studios, DataSource database ) throws Exception {

		Alerts.installForCheck(database, URI.create("http://127.0.0.1:" + stripePort + "/chat"));
		String director = signIn("alpha", "director", "pw").cookie();
		check(get("alpha", "/report", null).status() == 302 && get("alpha", "/", director).body().contains("href=\"/report\">Report a problem"), "every signed-in page links to Report a problem; signed out it asks you to sign in");
		Reply form = get("alpha", "/report?from=/students/STUDENT-0001", director);
		int chats = CHATS.size();
		Reply sent = post("alpha", "/report?from=/students/STUDENT-0001", director, "csrf=" + enc(token(form.body())) + "&kind=A+problem&message=" + enc("The tuition page shows Ana Lopez twice"));
		check(sent.status() == 200 && sent.body().contains("Sent.") && count(database, "select count(*) from reports where role = 'admin' and page = '/students/STUDENT-0001'") == 1
			   && count(database, "select count(*) from reports where position(convert_to('Lopez', 'UTF8') in message) > 0") == 0, "staff send a report from the page they're on; its text is stored encrypted");
		check(waitFor(() -> CHATS.size() > chats) && CHATS.getLast().contains("alpha") && CHATS.getLast().contains("/students/ID") && CHATS.getLast().contains("/ops")
			   && !CHATS.getLast().contains("Lopez"), "Google Chat is told a report came in (studio, page, role), never what it says");
		post("alpha", "/report?from=//evil.example/x", director, "csrf=" + enc(token(form.body())) + "&kind=An+idea&message=Offsite");
		Reply bad = post("alpha", "/report?from=javascript:alert(1)", director, "csrf=" + enc(token(form.body())) + "&kind=An+idea&message=Dark+mode");
		check(bad.status() == 200 && count(database, "select count(*) from reports where kind = 'idea' and page = ''") == 2, "a page that isn't a path on this site (or points to another site) isn't kept");

		check(get("alpha", "/ops", null).status() == 404, "the operator's page doesn't exist on a studio's address");
		Reply login = sendTo("localhost", "/ops", null, HttpRequest.newBuilder().GET());
		String opsToken = token(login.body());
		Reply wrong = sendTo("localhost", "/ops/login", login.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("csrf=" + enc(opsToken) + "&password=guess"))
			   .header("Content-Type", "application/x-www-form-urlencoded"));
		Reply right = sendTo("localhost", "/ops/login", login.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("csrf=" + enc(opsToken) + "&password=" + enc(OPS_PASSWORD)))
			   .header("Content-Type", "application/x-www-form-urlencoded"));
		Reply halfway = sendTo("localhost", "/ops", right.cookie(), HttpRequest.newBuilder().GET());
		Reply setup = sendTo("localhost", "/ops/setup", right.cookie(), HttpRequest.newBuilder().GET());
		String opsSecret = setupKey(setup.body());
		Reply opsIn = sendTo("localhost", "/ops/setup", setup.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("csrf=" + enc(token(setup.body())) + "&code=" + freshCode(opsSecret, 0)))
			   .header("Content-Type", "application/x-www-form-urlencoded"));
		Reply ops = sendTo("localhost", "/ops", opsIn.cookie(), HttpRequest.newBuilder().GET());
		check(login.body().contains("Operator Sign-in") && wrong.status() == 401 && right.status() == 302 && "/ops/setup".equals(right.headers().firstValue("Location").orElse(""))
			   && !halfway.body().contains("Ana Lopez") && opsSecret != null && opsIn.status() == 200 && opsIn.body().contains("backup codes") && !opsIn.cookie().equals(right.cookie())
			   && count(database, "select count(*) from operator_two_step") == 1
			   && ops.body().contains("The tuition page shows Ana Lopez twice") && ops.body().contains("problem from admin"),
			   "the operator signs in with the password, then sets up two-step, and only then reads reports, opened with each studio's key");
		Reply login2 = sendTo("localhost", "/ops", null, HttpRequest.newBuilder().GET());
		Reply again = sendTo("localhost", "/ops/login", login2.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("csrf=" + enc(token(login2.body())) + "&password=" + enc(OPS_PASSWORD)))
			   .header("Content-Type", "application/x-www-form-urlencoded"));
		Reply codePage = sendTo("localhost", "/ops/code", again.cookie(), HttpRequest.newBuilder().GET());
		Reply opsAgain = sendTo("localhost", "/ops/code", codePage.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("csrf=" + enc(token(codePage.body())) + "&code=" + freshCode(opsSecret, 1)))
			   .header("Content-Type", "application/x-www-form-urlencoded"));
		check("/ops/code".equals(again.headers().firstValue("Location").orElse("")) && sendTo("localhost", "/ops/setup", again.cookie(), HttpRequest.newBuilder().GET()).status() == 302
			   && opsAgain.status() == 302 && sendTo("localhost", "/ops", opsAgain.cookie(), HttpRequest.newBuilder().GET()).body().contains("Ana Lopez"),
			   "once set up, the operator signs in with a code (and can't set two-step up again over it)");
		Matcher done = Pattern.compile("action=\"(/ops/reports/\\d+/done)\"").matcher(ops.body());
		check(done.find() && sendTo("localhost", done.group(1), opsIn.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString("csrf=" + enc(token(ops.body()))))
			   .header("Content-Type", "application/x-www-form-urlencoded")).status() == 302 && count(database, "select count(*) from reports where done is not null") == 1
			   && sendTo("localhost", done.group(1), null, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(""))).status() == 403, "the operator closes a report; nobody else can");
		operatorPanel(studios, database, opsAgain.cookie());
		outreach(database, opsAgain.cookie());
		revenue(opsAgain.cookie());
		operator = opsAgain.cookie(); // for the Spanish check, later

		int before = CHATS.size();
		for ( int i = 0; i < 2; i++ ) ServerMain.LOG.severe("Check: deliberate failure for STUDENT-0001 after " + (40 + i) + " tries");
		check(waitFor(() -> { try { return count(database, "select coalesce(max(count), 0) from server_errors where what = 'Check: deliberate failure for ID after N tries'") == 2
				   && CHATS.stream().skip(before).anyMatch(c -> c.contains("deliberate failure")); } catch ( Exception e ) { return false; } }) // the Chat post is sent in the background
			   && CHATS.stream().skip(before).filter(c -> c.contains("deliberate failure")).count() == 1 && CHATS.stream().noneMatch(c -> c.contains("STUDENT-0001")),
			   "a server error is counted once per kind (IDs and numbers blanked) and sent to Chat once, not for every repeat");

	}

	/** Two-step sign-in for staff: the password alone signs nobody in; codes and backup codes work once; a remembered browser skips it; only the top role resets it. */
	private static void twoStep ( DataSource database ) throws Exception {

		String director = signIn("alpha", "director", "pw").cookie(), teacher = signIn("alpha", "teacher", "pw5").cookie();
		check(director != null && teacher != null && count(database, "select count(*) from two_step") >= 2
			   && count(database, "select count(*) from two_step where position(convert_to('" + TWO_STEP.get("alpha|teacher") + "', 'UTF8') in secret) > 0") == 0
			   && count(database, "select count(*) from two_step_devices") >= 2, "staff set up two-step on their first sign-in; the secret is stored encrypted");

		Reply page = get("alpha", "/login", null);
		Reply password = post("alpha", "/login", page.cookie(), form(token(page.body()), "teacher", "pw5"));
		Reply codePage = get("alpha", "/login/code", password.cookie());
		check("/login/code".equals(password.headers().firstValue("Location").orElse("")) && get("alpha", "/students", password.cookie()).status() != 200
			   && get("alpha", "/", password.cookie()).status() == 302, "the right password alone signs nobody in: the code comes first");
		String secret = TWO_STEP.get("alpha|teacher");
		Reply wrong = post("alpha", "/login/code", codePage.cookie(), "csrf=" + enc(token(codePage.body())) + "&code=" + TwoStep.code(secret, TwoStep.step(Instant.now().getEpochSecond()) - 20));
		Reply backup = post("alpha", "/login/code", codePage.cookie(), "csrf=" + enc(token(codePage.body())) + "&code=" + BACKUPS.get("alpha|teacher"));
		check(wrong.status() == 401 && backup.status() == 302 && get("alpha", "/students", backup.cookie()).status() == 200, "an old code is refused; a backup code signs in");
		page = get("alpha", "/login", null);
		password = post("alpha", "/login", page.cookie(), form(token(page.body()), "teacher", "pw5"));
		codePage = get("alpha", "/login/code", password.cookie());
		check(post("alpha", "/login/code", codePage.cookie(), "csrf=" + enc(token(codePage.body())) + "&code=" + BACKUPS.get("alpha|teacher")).status() == 401, "a backup code works only once");

		check("/".equals(signIn("alpha", "teacher", "pw5").headers().firstValue("Location").orElse("")), "a remembered browser skips the code");
		page = get("alpha", "/login", null);
		Reply borrowed = sendTo("alpha.localhost", "/login", null, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(form(token(page.body()), "director", "pw")))
			   .header("Content-Type", "application/x-www-form-urlencoded").header("Cookie", "pointehq_session=" + page.cookie() + "; pointehq_device=" + DEVICES.get("alpha|teacher")));
		check("/login/code".equals(borrowed.headers().firstValue("Location").orElse("")), "one person's remembered browser doesn't skip another's code");

		Matcher row = Pattern.compile("<tr>(?:(?!</tr>)[\\s\\S])*?>teacher</td>(?:(?!</tr>)[\\s\\S])*?/settings/admins/([^/\"]+)/two-step/reset").matcher(get("alpha", "/settings", director).body());
		check(row.find(), "the director sees Reset two-step for a staff member who has it");
		String reset = "/settings/admins/" + row.group(1) + "/two-step/reset", settings = get("alpha", "/settings", teacher).body();
		check(post("alpha", reset, teacher, "csrf=" + enc(token(settings))).status() == 403 && count(database, "select count(*) from two_step where admin_id = '" + row.group(1) + "'") == 1
			   && !settings.contains("/two-step/reset"), "only the top role can reset someone's two-step");
		check(post("alpha", reset, director, "csrf=" + enc(token(get("alpha", "/settings", director).body()))).status() == 302
			   && count(database, "select count(*) from two_step where admin_id = '" + row.group(1) + "'") == 0
			   && count(database, "select count(*) from two_step_devices where admin_id = '" + row.group(1) + "'") == 0, "the director resets a lost phone's two-step, and its remembered browsers are forgotten");
		check("/login/setup".equals(signIn("alpha", "teacher", "pw5").headers().firstValue("Location").orElse("")), "after a reset, the next sign-in sets two-step up again");

		DEVICES.remove("alpha|teacher");
		page = get("alpha", "/login", null);
		password = post("alpha", "/login", page.cookie(), form(token(page.body()), "teacher", "pw5"));
		codePage = get("alpha", "/login/code", password.cookie());
		String code = freshCode(TWO_STEP.get("alpha|teacher"), 1);
		Reply first = post("alpha", "/login/code", codePage.cookie(), "csrf=" + enc(token(codePage.body())) + "&remember=yes&code=" + code);
		first.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("pointehq_device=")).findFirst()
			   .ifPresent(c -> DEVICES.put("alpha|teacher", c.substring("pointehq_device=".length(), c.indexOf(';')))); // later checks sign in without a code again
		page = get("alpha", "/login", null);
		password = post("alpha", "/login", page.cookie(), form(token(page.body()), "teacher", "pw5"));
		codePage = get("alpha", "/login/code", password.cookie());
		check(first.status() == 302 && post("alpha", "/login/code", codePage.cookie(), "csrf=" + enc(token(codePage.body())) + "&code=" + code).status() == 401,
			   "an authenticator code signs in once; the same code can't be used again");

	}

	private static Reply ops ( String path, String session, String body ) throws Exception {

		HttpRequest.Builder request = body == null ? HttpRequest.newBuilder().GET()
			   : HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(body)).header("Content-Type", "application/x-www-form-urlencoded");
		return sendTo("localhost", path, session, request);

	}

	/**
	 * The operator's panel: counts only; a studio started by hand for a check or cash payment (welcome email, invite,
	 * payments, reminders once, read-only after the grace, card later with the paid time free); visits counted; the daily
	 * summary in Chat once, without anyone's details.
	 */
	private static void operatorPanel ( StudioDirectory studios, DataSource database, String operator ) throws Exception {

		Reply overview = ops("/ops", operator, null);
		check(overview.status() == 200 && overview.body().contains("Studios and money") && overview.body().contains("People signed in a week") && !overview.body().contains("Ana Lopez</td>"),
			   "the operator's overview shows counts and weekly charts");
		check(ops("/ops/studios", null, null).status() == 302 && ops("/ops/studios/new", null, "csrf=x&name=Hack").status() == 403 && get("alpha", "/ops/studios", null).status() == 404,
			   "only the signed-in operator opens the studios pages, and only on the bare domain");
		String csrf = "csrf=" + enc(token(overview.body()));
		LocalDate today = Core.Utilities.Chronos.today();
		String form = csrf + "&name=Epsilon+Dance&address=1+Main+St&director=Eve&email=eve%40epsilon.test&plan=Monthly&paid_until=" + today.plusDays(50);
		check(ops("/ops/studios/new", operator, form.replace("Epsilon+Dance", "") + "&subdomain=epsilon").status() == 422
			   && ops("/ops/studios/new", operator, form + "&subdomain=alpha").status() == 422, "a studio needs a name and a free web address");
		Reply made = ops("/ops/studios/new", operator, form + "&subdomain=epsilon");
		Accounts.Account epsilon = Accounts.account(database, "epsilon");
		String welcome = lastMail(studios, database, "epsilon");
		Matcher invite = Pattern.compile("/staff/invite/([A-Za-z0-9_-]{43})").matcher(welcome);
		check(made.status() == 302 && epsilon != null && "active".equals(epsilon.status()) && "free".equals(epsilon.billing()) && today.plusDays(50).equals(epsilon.paidUntil())
			   && welcome.contains("Hello Eve") && noSpanish(welcome).isEmpty() && invite.find(), "the operator starts a studio paid by check or cash; the director gets a welcome email with an invite");
		Reply joined = open("epsilon", "/staff/invite/" + invite.group(1), Map.of("Username", "eve", "First name", "Eve", "Last name", "Stone", "Password", "a-long-eve-password"));
		String eve = signIn("epsilon", "eve", "a-long-eve-password").cookie();
		check(joined.status() == 302 && get("epsilon", "/settings", eve).body().contains("Add a role"), "the director joins from the welcome email with the top role");
		Reply first = get("epsilon", "/", eve);
		check("/setup".equals(first.headers().firstValue("Location").orElse("")) && get("epsilon", "/setup/about", eve).body().contains("value=\"Eve\"") && get("epsilon", "/students/new", eve).status() == 200
			   && "/".equals(get("epsilon", "/setup/pay", eve).headers().firstValue("Location").orElse("")), "a studio the operator started gets the setup steps too, with nothing locked and no payment");
		Reply end = post("epsilon", "/setup/skip?step=class", eve, "csrf=" + enc(token(get("epsilon", "/setup/about", eve).body())));
		check("/".equals(end.headers().firstValue("Location").orElse("")) && get("epsilon", "/", eve).body().contains("Getting started"), "after the last step, Today lists what was skipped");
		check(count(database, "select count(*) from active_weeks a join studios s on s.id = a.studio_id where s.subdomain = 'epsilon' and a.who like 'a:%'") == 1,
			   "a visit is counted once a week, by ID, never by name");

		String lists = "/ops/studios/" + studioID(database, "gamma");
		Reply sent = ops(lists, operator, null), file = ops(lists + "/students", operator, null);
		check(overview.body().contains("Student lists to move over") && sent.body().contains("Download their list") && file.status() == 200 && file.body().contains("Bo Diaz")
			   && ops(lists + "/students", null, null).status() == 302 && get("gamma", lists + "/students", null).status() == 404, "the operator, and nobody else, sees and downloads the student list a studio sent");
		boolean guarded = ops(lists + "/migrated", null, "csrf=x").status() != 302 && ops(lists + "/migrated", operator, "csrf=wrong").status() == 403;
		check(guarded && ops(lists + "/migrated", operator, csrf).status() == 302 && count(database, "select count(*) from files where kind = 'students'") == 0
			   && ops(lists + "/students", operator, null).status() == 404 && !ops("/ops", operator, null).body().contains("Student lists to move over"),
			   "marking the students as moved over deletes the uploaded list");

		String page = "/ops/studios/" + epsilon.id();
		Reply studio = ops(page, operator, null);
		String pay = "csrf=" + enc(token(studio.body())) + "&paid_on=" + today + "&amount=120&method=Check&paid_until=" + today.plusDays(80);
		check(studio.status() == 200 && ops(page + "/payments", operator, pay).status() == 422 && ops(page + "/payments", operator, pay + "&check_number=1001").status() == 302
			   && today.plusDays(80).equals(Accounts.account(database, "epsilon").paidUntil()) && count(database, "select count(*) from offline_payments where amount_cents = 12000 and check_number = '1001'") == 1,
			   "a check payment needs its number; recording it moves paid-until");
		check(ops(page + "/payments", null, pay + "&check_number=1002").status() == 403, "nobody else records payments");
		check(ops(page + "/payments", operator, pay.replace("paid_until=" + today.plusDays(80), "paid_until=" + today.minusDays(1)) + "&check_number=1003").status() == 422
			   && count(database, "select count(*) from offline_payments where check_number = '1003'") == 0, "a payment can't set paid-until in the past (the studio would stay read-only)");

		Accounts.update(database, "update studios set paid_until = ? where id = ?", today.plusDays(10), epsilon.id());
		OpsPages.remind(database, studios.keys(), today, k -> "http://" + k);
		OpsPages.remind(database, studios.keys(), today, k -> "http://" + k);
		Accounts.update(database, "update studios set paid_until = ? where id = ?", today.plusDays(2), epsilon.id());
		OpsPages.remind(database, studios.keys(), today, k -> "http://" + k);
		check(count(database, "select count(*) from mail_outbox where studio_id = " + epsilon.id() + " and once like 'paid-until-14-%'") == 1
			   && count(database, "select count(*) from mail_outbox where studio_id = " + epsilon.id() + " and once like 'paid-until-3-%'") == 1, "reminders go 14 and 3 days ahead, once each");

		Accounts.update(database, "update studios set paid_until = ? where id = ?", today.minusDays(3), epsilon.id());
		Accounts.Standing grace = Accounts.standing(database, "epsilon", Instant.now());
		Accounts.update(database, "update studios set paid_until = ? where id = ?", today.minusDays(8), epsilon.id());
		Accounts.Standing late = Accounts.standing(database, "epsilon", Instant.now());
		Reply refused = post("epsilon", "/workspace", eve, "csrf=" + enc(token(get("epsilon", "/", eve).body())) + "&workspace=Money");
		check(!grace.readOnly() && grace.notice() != null && late.readOnly() && refused.status() == 402 && get("epsilon", "/students", eve).status() == 200,
			   "past paid-until there's a 7-day grace, then the studio is read-only (nothing is deleted)");
		Accounts.update(database, "update studios set paid_until = ? where id = ?", today.plusDays(50), epsilon.id());
		Reply card = post("epsilon", "/settings/billing/subscribe", eve, "csrf=" + enc(token(get("epsilon", "/settings/billing", eve).body())));
		check(card.status() == 303 && String.valueOf(today.plusDays(51).atStartOfDay(Core.Utilities.Chronos.zone()).toEpochSecond())
			   .equals(last("/v1/checkout/sessions").params().get("subscription_data[trial_end]")), "moving to card keeps the paid time free");

		int chats = CHATS.size();
		java.time.ZonedDateTime morning = java.time.ZonedDateTime.now(Core.Utilities.Chronos.zone()).withHour(9);
		OpsPages.daily(database, morning.withHour(6));
		OpsPages.daily(database, morning);
		OpsPages.daily(database, morning);
		check(waitFor(() -> CHATS.size() == chats + 1) && CHATS.getLast().contains("PointeHQ today") && !CHATS.getLast().contains("Lopez") && !CHATS.getLast().contains("@"),
			   "the daily summary goes to Chat once a day, from 8 in the morning, with counts only");

	}

	/** The outreach list: only the operator's; one click per step, counted once; the sheet brought in without touching studios already there. */
	private static void outreach ( DataSource database, String operator ) throws Exception {

		String panel = OutreachPages.PANEL, csrf = "csrf=" + enc(token(ops(panel, operator, null).body()));
		check(ops(panel, null, null).status() == 302 && ops(panel + "/new", null, "csrf=x&name=Hack").status() == 403 && get("alpha", panel, null).status() == 404 && get("alpha", RevenuePages.PANEL, null).status() == 404
			   && ops(RevenuePages.PANEL, null, null).status() == 302 && sendTo("localhost", panel + "/import", null, multipart(Map.of("csrf", "x"), "sheet", "s.csv", "Studio,Status\nHack,Sent".getBytes(StandardCharsets.UTF_8))).status() == 403
			   && ops(panel + "/new", operator, "name=Hack").status() == 403 && count(database, "select count(*) from prospects") == 0, "only the signed-in operator, on the bare domain, with the form token, opens or changes outreach");

		String form = csrf + "&name=Swan+%3Cb%3EStudio&location=Provo%2C+UT&email=hi%40swan.test&stage=To+contact&follow_ups=0";
		check(ops(panel + "/new", operator, form).status() == 302 && ops(panel + "/new", operator, form.replace("Swan", "SWAN")).status() == 422 && ops(panel + "/new", operator, form.replace("Provo", "Orem").replace("follow_ups=0", "follow_ups=-1")).status() == 422
			   && ops(panel + "/new", operator, form.replace("Provo", "Orem").replace("To+contact", "Best+friend")).status() == 422 && count(database, "select count(*) from prospects") == 1
			   && ops(panel, operator, null).body().contains("Swan &lt;b&gt;Studio"), "a studio is added once (same name and place), with a real stage, and shown escaped");
		long id = count(database, "select id from prospects");
		String at = panel + "/" + id + "/";
		ops(at + "closed", operator, csrf);
		ops(at + "followed-up?was=0", operator, csrf);
		check(count(database, "select count(*) from prospects where stage = 'To contact' and follow_ups = 0") == 1, "a studio can't be closed or followed up before it's emailed");
		Reply emailed = ops(at + "emailed?stage=To+contact&q=swan", operator, csrf);
		for ( int i = 0; i < 2; i++ ) ops(at + "followed-up?was=0", operator, csrf);
		ops(at + "followed-up?was=1", operator, csrf);
		check(emailed.headers().firstValue("Location").orElse("").equals(panel + "?stage=To+contact&q=swan") && ops(at + "sold", operator, csrf).status() == 404 && ops(at + "replied", null, csrf).status() == 403
			   && count(database, "select count(*) from prospects where stage = 'Emailed' and follow_ups = 2 and emailed_on is not null and last_contact is not null") == 1, "one click marks an email or a follow-up, dated; a double click counts once, and the filter stays");
		ops(at + "replied", operator, csrf);
		ops(at + "closed", operator, csrf);
		check(count(database, "select count(*) from prospects where stage = 'Closed' and replied_on is not null and closed_on is not null") == 1, "a reply, then a close, each with its day");

		String sheet = "\uFEFFStudio,Website,Status,Send date,Contact,Email / route,Location,What they use now,Subject,Email,Flags\r\n"
			   + "swan <b>studio,,Sent,,,,\"provo, ut\",,,,\r\n"
			   + "\"Barre, \"\"The\"\" Studio\",barre.test,Follow-up 2 sent,,Ana,ana@barre.test,\"Reno, NV\",Jackrabbit,Hi,\"Dear Ana,\r\nline two\",Two campuses\r\n"
			   + "Held Ballet,,Hold,,,,\"Tampa, FL\",,,,Ask first\r\nSkipped Ballet,,Skip,,,,,,,,\r\n\r\nNo Ballet,,Not interested,,,,Boise,,,,\r\n";
		Reply in = sendTo("localhost", panel + "/import", operator, multipart(Map.of("csrf", token(ops(panel, operator, null).body())), "sheet", "Outreach.csv", sheet.getBytes(StandardCharsets.UTF_8)));
		check(in.status() == 200 && in.body().contains("Added 3 studios. 1 already on the list, 1 marked Skip.") && count(database, "select count(*) from prospects where stage = 'Closed'") == 1
			   && count(database, "select count(*) from prospects where name = 'Barre, \"The\" Studio' and stage = 'Emailed' and follow_ups = 2 and email = 'ana@barre.test' and location = 'Reno, NV' and notes = 'Two campuses'") == 1
			   && count(database, "select count(*) from prospects where name = 'Held Ballet' and stage = 'To contact' and notes = 'Hold: Ask first'") == 1, "the sheet comes in with its statuses; studios already listed stay as they are, and Hold stays visible");
		Reply wrong = sendTo("localhost", panel + "/import", operator, multipart(Map.of("csrf", token(ops(panel, operator, null).body())), "sheet", "x.csv", "a,b\n1,2".getBytes(StandardCharsets.UTF_8)));
		long no = count(database, "select id from prospects where name = 'No Ballet'");
		ops(panel + "/" + no + "/followed-up?was=0", operator, csrf);
		check(wrong.status() == 422 && count(database, "select follow_ups from prospects where id = " + no) == 0 && !ops(panel + "?stage=Not+interested", operator, null).body().contains("Followed up"),
			   "another file is refused, and someone not interested gets no more follow-ups");
		check(ops(panel + "?q=ANA%40barre", operator, null).body().contains("Barre, ") && !ops(panel + "?q=ANA%40barre", operator, null).body().contains("Held Ballet") && ops(panel + "/" + no, operator, form.replace("Swan", "Barre2") + "x").status() == 422
			   && ops(panel + "/" + no, operator, form.replace("Swan", "Renamed")).status() == 302 && count(database, "select count(*) from prospects where id = " + no + " and name like 'Renamed%' and stage = 'To contact'") == 1
			   && ops(panel + "/" + no + "/remove", operator, csrf).status() == 302 && ops(panel + "/" + no, operator, null).status() == 404, "studios are searched, edited and removed");

	}

	/** The revenue calculator against sums worked out by hand. */
	private static void revenue ( String operator ) throws Exception {

		check(RevenuePages.blended(1) == 40 && RevenuePages.blended(125) == 58 && RevenuePages.blended(175) == 70 && RevenuePages.blended(200) == 73.75 && RevenuePages.blended(3000) == 190 && RevenuePages.blended(20000) == 205,
			   "the mixed price runs between the plans' prices and never past the first or last");
		RevenuePages.Year all = RevenuePages.year(10, 175, 0, true, true, 2.9, 0.30), list = RevenuePages.year(10, 175, 2, false, false, 0, 0), none = RevenuePages.year(0, 175, 0, true, true, 2.9, 0.30);
		check(near(all.list(), 8400) && near(all.discounts(), 1092) && near(all.fees(), 247.93) && near(all.kept(), 7060.07) && near(all.firstMonth(), 608.73) && near(all.laterMonth(), 540.76)
			   && near(list.kept(), 9840) && near(none.kept(), 0), "ten studios of 175: 10% off growing 2% a quarter, then 2.9% and 30 cents a payment");
		Reply page = ops(RevenuePages.PANEL + "?closed=10&students=175&campuses=0&percent=2.9&fixed=0.30&off=Founding+10%25+off&off=Loyalty+discount&off=Card+fees", operator, null);
		check(page.status() == 200 && page.body().contains("$7,060.07") && ops(RevenuePages.PANEL + "?closed=10&students=175&campuses=0&percent=2.9&fixed=0.30", operator, null).body().contains("$8,400.00")
			   && !ops(RevenuePages.PANEL + "?closed=%3Cb%3E&students=-4", operator, null).body().contains("First 12 months"), "the calculator's page shows them, takes off only what's ticked, and refuses nonsense");

	}

	private static boolean near ( double a, double b ) { return Math.abs(a - b) < 0.006; }

	private static boolean waitFor ( java.util.function.BooleanSupplier done ) throws InterruptedException {

		for ( int i = 0; i < 50 && !done.getAsBoolean(); i++ ) Thread.sleep(100);
		return done.getAsBoolean();

	}

	/** Families (who's billed together) and the books (the studio's other money), at alpha. */
	private static void familiesAndBooks () throws Exception {

		String director = signIn("alpha", "director", "pw").cookie(), teacher = signIn("alpha", "teacher", "pw5").cookie();
		check(get("alpha", "/students/families", teacher).status() == 403 && get("alpha", "/books", teacher).status() == 403,
			   "families and the books need the Finances permission");
		String lee = invite("alpha", director, "STUDENT-0002", "lee@alpha.test", "Lee Lopez", "a-long-password-2"); // Lee now has Ana and Bea
		Reply families = get("alpha", "/students/families", director);
		Matcher join = Pattern.compile("action=\"(/students/families/\\d+/add\\?student=STUDENT-000[12])\"").matcher(families.body());
		check(families.status() == 200 && families.body().contains("Suggested: same parent") && join.find(), "students with the same parent in different families are suggested together");
		Reply joined = post("alpha", join.group(1), director, "csrf=" + enc(token(families.body())));
		Reply after = get("alpha", "/students/families", director);
		check(joined.status() == 302 && after.body().contains("Ana Lopez, Bea Zamora") && !after.body().contains("Suggested: same parent"),
			   "after putting them together the family lists both and the suggestion is gone");
		check(get("alpha", "/parent", lee).body().contains("Family balance"), "a parent sees the family's one balance");

		String csrf = "csrf=" + enc(token(get("alpha", "/books", director).body()));
		Reply out = post("alpha", "/books/out", director, csrf + "&date=12%2F01%2F2026&amount=1500&from=Bank&to=Rent&note=December+rent");
		Reply books = get("alpha", "/books", director);
		check(out.status() == 302 && books.body().contains("December rent") && books.body().contains("$1,500.00"), "money out is recorded against an expense account and shows in the books");
		check(post("alpha", "/books/out", director, csrf + "&date=12%2F01%2F2026&amount=-5&from=Bank&to=Rent&note=x").status() == 422
			   && post("alpha", "/books/out", director, csrf + "&date=12%2F01%2F2026&amount=5&from=Rent&to=Rent&note=x").status() == 422
			   && post("alpha", "/books/out", director, csrf + "&date=" + enc(LocalDate.now().plusYears(2).format(StudentPages.DAY)) + "&amount=5&from=Bank&to=Rent&note=x").status() == 422,
			   "a negative amount, a wrong account or a date years ahead (a typo) is refused");
		Matcher undo = Pattern.compile("action=\"(/books/entries/[0-9a-f-]{36}/reverse)\"").matcher(books.body());
		check(undo.find() && post("alpha", undo.group(1), director, csrf).status() == 302 && get("alpha", "/books", director).body().contains("(undone)")
			   && post("alpha", undo.group(1), director, csrf).status() == 422, "an entry is undone once, by an opposite entry, and stays in the books");
		check(!get("alpha", "/books", director).body().contains("/reverse\"") || !Pattern.compile("Class[^<]*</td><td>[^<]*</td><td class=\"rowactions\"").matcher(books.body()).find(),
			   "tuition entries can't be undone from the books (they're voided or adjusted on the student's page)");

	}

	private static Reply upload ( String studio, String path, String session, Map<String, String> fields, String field, String filename, byte[] content ) throws Exception {

		return send(studio, path, session, multipart(fields, field, filename, content));

	}

	private static HttpRequest.Builder multipart ( Map<String, String> fields, String field, String filename, byte[] content ) throws Exception {

		String boundary = "----pointehq" + System.nanoTime();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		for ( var f : fields.entrySet() )
			body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey() + "\"\r\n\r\n" + f.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field + "\"; filename=\"" + filename + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(content);
		body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
		return HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).header("Content-Type", "multipart/form-data; boundary=" + boundary);

	}

	private static void execute ( DataSource database, String sql ) throws Exception {

		try ( Connection c = database.getConnection() ) { c.createStatement().execute(sql); }

	}

	private static long count ( DataSource database, String sql ) throws Exception { return DatabaseCheck.count(database, sql); }

	/** Deleting gamma: top role only, its data downloadable, the subscription cancelled at once, 30 days read-only (can be undone), then key and data gone. */
	/** Bank payments and auto-pay at delta: settings, the fee on top, pending then voided when it bounces, the agreement, the monthly run, one retry, turning it off. */
	private static void bankAndAutopay ( StudioDirectory studios, DataSource database, String admin, String parent, String ana ) throws Exception {

		post("delta", "/settings/card-payments/on", admin, "csrf=" + enc(token(get("delta", "/settings/card-payments", admin).body())));
		Reply settings = get("delta", "/settings/card-payments", admin);
		String csrf = "csrf=" + enc(token(settings.body()));
		String save = csrf + "&bank=On&card_fee=Studio+pays&bank_fee=Family+pays&returned_fee=15&autopay=On&card_autopay=Allowed&day=";
		check(settings.body().contains("Bank payments and auto-pay") && post("delta", "/settings/payments", parent, csrf + "&day=10").status() == 403
			   && post("delta", "/settings/payments", admin, save + "29").status() == 400 && post("delta", "/settings/payments", admin, save.replace("returned_fee=15", "returned_fee=-1") + "10").status() == 400,
			   "payment settings need an admin, a day from 1 to 28 and a fee of $0 or more");
		check(post("delta", "/settings/payments", admin, save + "10").status() == 302, "an admin turns on bank payments and auto-pay");

		// a bank payment: the family pays the fee on top; it counts at once (pending), and bouncing voids it and adds the returned-payment fee
		studios.find("delta").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).adjust(ana, false, "40", "Check charge", "check"));
		long fee = Payments.fee(Payments.BANK, 4000);
		Reply child = get("delta", "/parent/children/" + ana, parent);
		check(child.body().contains("Pay $40.00 by bank account (+" + Ledger.money(fee) + " fee)") && child.body().contains("Pay $40.00 by card</button>"),
			   "parents can pay by bank, with the fee on top when the family pays it, and by card with no fee when the studio pays it");
		check(post("delta", "/parent/children/" + ana + "/pay?by=bank", parent, "csrf=" + enc(token(child.body()))).status() == 303, "paying by bank goes to Stripe");
		Call bank = last("/v1/checkout/sessions");
		check("us_bank_account".equals(bank.params().get("payment_method_types[0]")) && "4000".equals(bank.params().get("line_items[0][price_data][unit_amount]"))
			   && String.valueOf(fee).equals(bank.params().get("line_items[1][price_data][unit_amount]")) && "4000".equals(bank.params().get("metadata[tuition]")),
			   "a bank payment asks Stripe for the tuition plus a separate processing fee line");
		long now = Instant.now().getEpochSecond();
		String started = event("checkout.session.completed", now, "acct_check", "{\"id\":\"cs_bank_1\",\"mode\":\"payment\",\"payment_status\":\"unpaid\",\"amount_total\":"
			   + (4000 + fee) + ",\"metadata\":{\"studio\":\"delta\",\"student\":\"" + ana + "\",\"method\":\"bank\",\"tuition\":\"4000\"}}");
		webhook(started, CONNECT, Instant.now());
		webhook(started, CONNECT, Instant.now());
		check(balance(studios, ana) == 0 && get("delta", "/parent/children/" + ana, parent).body().contains("(pending)"), "a bank payment counts as soon as it starts, once, marked pending");
		webhook(event("checkout.session.async_payment_failed", now, "acct_check", "{\"id\":\"cs_bank_1\",\"mode\":\"payment\",\"metadata\":{\"studio\":\"delta\",\"method\":\"bank\"}}"), CONNECT, Instant.now());
		check(Math.abs(balance(studios, ana) + 55) < 0.005 && !get("delta", "/parent/children/" + ana, parent).body().contains("(pending)")
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'bounce:cs_bank_1'") == 1,
			   "a bounced bank payment is voided, the returned-payment fee added, and the studio emailed");
		webhook(event("checkout.session.completed", now, "acct_check", "{\"id\":\"cs_bank_2\",\"mode\":\"payment\",\"payment_status\":\"unpaid\",\"amount_total\":5500,"
			   + "\"metadata\":{\"studio\":\"delta\",\"student\":\"" + ana + "\",\"method\":\"bank\",\"tuition\":\"5500\"}}"), CONNECT, Instant.now());
		webhook(event("checkout.session.async_payment_succeeded", now, "acct_check", "{\"id\":\"cs_bank_2\",\"mode\":\"payment\",\"metadata\":{\"studio\":\"delta\",\"method\":\"bank\"}}"), CONNECT, Instant.now());
		check(balance(studios, ana) == 0 && DatabaseCheck.count(database, "select count(*) from stripe_payments where stripe_id = 'cs_bank_2' and status = 'paid'") == 1,
			   "a bank payment that clears is no longer pending");

		// auto-pay: the agreement, Stripe's page, the saved card
		Reply home = get("delta", "/parent", parent);
		Matcher link = Pattern.compile("/parent/families/(\\d+)/autopay").matcher(home.body());
		if ( !link.find() ) {
			check(false, "a parent sees Set up auto-pay once the studio offers it");
			return;
		}
		String family = link.group(1), path = "/parent/families/" + family + "/autopay";
		check(get("delta", "/parent/families/" + (Long.parseLong(family) + 999) + "/autopay", parent).status() == 404, "a parent can't set up auto-pay for another family");
		String page = get("delta", path, parent).body(), pcsrf = "csrf=" + enc(token(page));
		check(page.contains("I authorize ") && page.contains(" to charge my card, through Stripe") && post("delta", path, parent, pcsrf + "&method=Card&name=Rosa+Lopez").status() == 422,
			   "auto-pay shows the exact agreement and needs the box ticked");
		Reply agreed = post("delta", path, parent, pcsrf + "&method=Card&name=Rosa+Lopez&agree=on");
		Call setup = last("/v1/checkout/sessions");
		check(agreed.status() == 303 && "setup".equals(setup.params().get("mode")) && "card".equals(setup.params().get("payment_method_types[0]")) && "acct_check".equals(setup.account())
			   && setup.params().get("customer").startsWith("cus_auto_"), "agreeing goes to Stripe's page to save the card, in the studio's own account");
		check(DatabaseCheck.count(database, "select count(*) from autopay_authorizations where position(convert_to('Rosa Lopez', 'UTF8') in typed_name) > 0") == 0
			   && DatabaseCheck.count(database, "select count(*) from autopay_authorizations") == 1, "the agreement is kept, the typed name encrypted");
		try {
			execute(database, "update autopay_authorizations set wording = 'changed'");
			check(false, "an auto-pay agreement can't be changed");
		} catch ( Exception refused ) {
			check(true, "an auto-pay agreement can't be changed");
		}
		String saved = event("checkout.session.completed", now, "acct_check", "{\"id\":\"cs_setup_1\",\"mode\":\"setup\",\"setup_intent\":\"seti_check_1\",\"metadata\":{\"studio\":\"delta\","
			   + "\"family\":\"" + family + "\",\"parent\":\"" + setup.params().get("metadata[parent]") + "\",\"method\":\"card\",\"authorization\":\"" + setup.params().get("metadata[authorization]") + "\"}}");
		webhook(saved, CONNECT, Instant.now());
		webhook(saved, CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from autopays where ended is null and label = 'Visa ending 4242'") == 1 && get("delta", "/parent", parent).body().contains("On: Visa ending 4242"),
			   "once Stripe saves the card, auto-pay is on (once, however often Stripe says so)");

		// the monthly run: next month, so the agreement is older than the notice
		Stripe stripe = stripe(stripePort);
		java.util.function.Function<String, String> origin = k -> "http://" + k + ".localhost";
		LocalDate due = LocalDate.now().plusMonths(1).withDayOfMonth(10);
		studios.find("delta").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).adjust(ana, false, "30", "Check charge", "check"));
		Autopay.run(studios, stripe, due.minusDays(4), origin);
		long before = DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'autopay-notice:%'");
		Autopay.run(studios, stripe, due.minusDays(3), origin);
		Autopay.run(studios, stripe, due.minusDays(3), origin);
		check(before == 0 && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'autopay-notice:%'") == 1, "the parent is emailed once, 3 days before the charge");
		Autopay.run(studios, stripe, due, origin);
		Call charge = last("/v1/payment_intents");
		Autopay.run(studios, stripe, due, origin);
		check(charge != null && "3000".equals(charge.params().get("amount")) && "pm_auto".equals(charge.params().get("payment_method")) && "true".equals(charge.params().get("off_session"))
			   && "acct_check".equals(charge.account()) && charge.params().get("(once)").endsWith("-1") && balance(studios, ana) == 0
			   && CALLS.stream().filter(c -> c.path().equals("/v1/payment_intents")).count() == 1, "on the day, the family's balance is charged once to the saved card and recorded");

		LocalDate next = due.plusMonths(1);
		studios.find("delta").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).adjust(ana, false, "20", "Check charge", "check"));
		declines = true;
		Autopay.run(studios, stripe, next, origin);
		Autopay.run(studios, stripe, next.plusDays(1), origin);
		long tries = CALLS.stream().filter(c -> c.path().equals("/v1/payment_intents")).count();
		Autopay.run(studios, stripe, next.plusDays(3), origin);
		declines = false;
		check(tries == 2 && CALLS.stream().filter(c -> c.path().equals("/v1/payment_intents")).count() == 3
			   && DatabaseCheck.count(database, "select count(*) from autopay_runs where status = 'failed'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'autopay-failed%'") == 2, "a declined charge is tried once more 3 days later, then the parent and the studio are emailed");

		check(post("delta", "/students/families/" + family + "/autopay/off", parent, pcsrf).status() == 403, "a parent can't use the studio's turn-off");
		long mails = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		check(post("delta", path + "/off", parent, pcsrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from autopays where ended is null") == 0
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox") == mails + 1 && get("delta", "/parent", parent).body().contains("Set up auto-pay"),
			   "a parent turns auto-pay off in one step, and the studio is emailed");

	}

	/** The recital wizard at alpha: who may change it, pieces and roles, a quick change too tight until the order changes, pins, overrides, N, printouts. */
	private static void recitalWizard ( StudioDirectory studios, DataSource database ) throws Exception {

		studios.find("alpha").run(() -> {
			var productions = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class);
			productions.createProduction("Spring Recital", "06/01/2027");
			var p = productions.getProduction("Spring Recital");
			for ( String role : List.of("Clara", "Snow", "Mouse") ) p.addRole(role);
			p.addCast("Cast A");
			p.addStudentToRole("STUDENT-0001", "Clara", new String[]{ "Cast A" });
			p.addStudentToRole("STUDENT-0001", "Snow", new String[]{ "Cast A" });
			p.addStudentToRole("STUDENT-0002", "Mouse", new String[]{ "Cast A" });
			return null;
		});
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String base = "/productions/Spring%20Recital/show", csrf = "csrf=" + enc(token(get("alpha", base, admin).body()));
		check(get("alpha", base, null).status() == 302 && get("alpha", base, desk).status() == 200 && post("alpha", base + "/pieces", desk, "csrf=" + enc(token(get("alpha", base, desk).body())) + "&name=X").status() == 403,
			   "the show needs signing in to see and the Productions permission to change");
		check(post("alpha", base + "/pieces", admin, csrf + "&name=&kind=Dance+or+scene&long=No").status() == 400, "a piece needs a name");
		for ( String[] piece : new String[][]{ { "Party", "No" }, { "Snow Scene", "No" }, { "Interlude", "Yes" }, { "Finale", "No" } } )
			post("alpha", base + "/pieces", admin, csrf + "&name=" + enc(piece[0]) + "&kind=Dance+or+scene&long=" + piece[1]);
		Map<String, Long> id = new LinkedHashMap<>();
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select name, id from show_pieces where production = 'Spring Recital' order by position") ) {
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) id.put(r.getString(1), r.getLong(2));
			}
		}
		post("alpha", base + "/pieces/" + id.get("Party") + "/roles", admin, csrf + "&role=Clara");
		post("alpha", base + "/pieces/" + id.get("Snow Scene") + "/roles", admin, csrf + "&role=Snow");
		post("alpha", base + "/pieces/" + id.get("Snow Scene") + "/roles", admin, csrf + "&role=Mouse");
		post("alpha", base + "/pieces/" + id.get("Finale") + "/roles", admin, csrf + "&new=Bow");
		check(id.size() == 4 && get("alpha", base, admin).body().contains("Clara") && studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class)
			   .getProduction("Spring Recital").roleExists("Bow")), "pieces are added in order with their roles; a new role is made in the production");
		check(post("alpha", base + "/pieces/" + id.get("Party") + "/roles", admin, csrf + "&role=Nobody").status() == 400, "only the production's roles go in a piece");

		Reply tight = get("alpha", base + "/menu", admin);
		check(tight.body().contains("Too tight") && tight.body().contains("Party · Clara") && get("alpha", base + "/order", admin).body().contains("very tight"),
			   "a dancer in back-to-back pieces in different costumes is a quick change too tight, shown on the order and the show menu");
		String reordered = csrf + "&order=" + id.get("Party") + "&order=" + id.get("Interlude") + "&order=" + id.get("Snow Scene") + "&order=" + id.get("Finale");
		post("alpha", base + "/order", admin, reordered);
		check(!get("alpha", base + "/menu", admin).body().contains("Too tight") && get("alpha", base + "/print/changes", admin).body().contains("Long piece between"),
			   "a piece long enough for a change between makes it fine, still on the quick-change list for volunteers");
		post("alpha", base + "/order", admin, csrf + "&pin=" + id.get("Finale"));
		post("alpha", base + "/order", admin, csrf + "&order=" + id.get("Finale") + "&order=" + id.get("Party") + "&order=" + id.get("Snow Scene") + "&order=" + id.get("Interlude"));
		check(DatabaseCheck.count(database, "select position from show_pieces where id = " + id.get("Finale")) == 3
			   && DatabaseCheck.count(database, "select position from show_pieces where id = " + id.get("Snow Scene")) == 1, "a pinned piece keeps its place when the others are dragged around it");
		String query = "?student=STUDENT-0001&from=" + id.get("Party") + "&to=" + id.get("Snow Scene");
		check(get("alpha", base + "/menu", admin).body().contains("Too tight") && post("alpha", base + "/override" + query, desk, csrf).status() == 403
			   && post("alpha", base + "/override" + query, admin, csrf).status() == 302 && get("alpha", base + "/menu", admin).body().contains("Overridden")
			   && get("alpha", base + "/print/changes", admin).body().contains("Overridden: help needed"), "the director can override a tight change; it's kept and still on the list");
		post("alpha", base + "/override" + query + "&do=undo", admin, csrf);
		check(get("alpha", base + "/menu", admin).body().contains("Too tight"), "an override can be undone");
		String[] same = studios.find("alpha").run(() -> { // one costume for both roles: nothing to change into
			var costumes = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getCostumeAssignments();
			return new String[]{ costumes.assign("Clara", "STUDENT-0001", "COSTUME-SAME", ""), costumes.assign("Snow", "STUDENT-0001", "COSTUME-SAME", "") };
		});
		boolean calm = !get("alpha", base + "/menu", admin).body().contains("Too tight");
		studios.find("alpha").run(() -> {
			var costumes = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getCostumeAssignments();
			for ( String a : same ) costumes.unassign(a);
			return null;
		});
		check(calm && get("alpha", base + "/menu", admin).body().contains("Too tight"), "the same costume in both pieces needs no change, so no warning");
		check(post("alpha", base + "/gap", admin, csrf + "&gap=99").status() == 400 && post("alpha", base + "/gap", admin, csrf + "&gap=0").status() == 302
			   && !get("alpha", base + "/menu", admin).body().contains("Too tight"), "N is from 0 to 20; with N at 0 nothing is tight");
		post("alpha", base + "/gap", admin, csrf + "&gap=2");
		Reply program = get("alpha", base + "/print/program", admin), chain = get("alpha", base + "/print/chain", admin);
		check(program.status() == 200 && program.body().contains("Clara") && program.body().contains("Mouse") && chain.status() == 200 && chain.body().contains("into Snow costume")
			   && get("alpha", base + "/print/nonsense", admin).status() == 404, "the program and the backstage chain print, the chain saying who changes into what");
		check(post("alpha", base + "/pieces/" + id.get("Interlude") + "/remove", admin, csrf).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from show_pieces where production = 'Spring Recital'") == 3, "a piece can be taken out of the show");
		check(get("alpha", "/productions/Spring%20Recital/show/pieces/999999", admin).status() == 404 && get("alpha", "/productions/Nope/show", admin).status() == 404,
			   "an unknown piece or production is not found");

	}

	/** Volunteers at alpha: the public sign-up and its emailed link, approval, a training, jobs and shifts, check-in, family hours and their fee, reminders. */
	private static void volunteers ( StudioDirectory studios, DataSource database ) throws Exception {

		long alpha = studioID(database, "alpha");
		studios.find("alpha").run(() -> {
			EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").addPerformance("Saturday", LocalDate.now().plusDays(1).atTime(19, 0));
			return null;
		});
		Reply page = get("alpha", "/volunteer", null);
		String session = page.cookie(), csrf = "csrf=" + enc(token(page.body()));
		check(page.status() == 200 && page.body().contains("Volunteer with") && post("alpha", "/volunteer", session, csrf + "&name=Jo&email=not-an-email").status() == 400,
			   "anyone can open the volunteer sign-up; it needs a real email address");
		long mails = DatabaseCheck.count(database, "select count(*) from mail_outbox where studio_id = " + alpha);
		Reply signed = post("alpha", "/volunteer", session, csrf + "&name=Jo+Helper&email=jo%40helper.test&phone=555-0100&for=Ana");
		String jo = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.ParentsRegistry.class).find("jo@helper.test"));
		check(signed.body().contains("Check your email") && jo != null && !studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.ParentsRegistry.class).isActive(jo))
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where studio_id = " + alpha) == mails + 1
			   && DatabaseCheck.count(database, "select count(*) from volunteers where status = 'pending' and position(convert_to('555-0100', 'UTF8') in phone) = 0") == 1,
			   "signing up makes an account that waits for its emailed link, and a pending volunteer with the phone encrypted");
		String link = null;
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select message from mail_outbox where studio_id = ? order by id desc limit 1") ) {
			q.setLong(1, alpha);
			try ( ResultSet r = q.executeQuery() ) {
				if ( r.next() ) {
					Matcher m = Pattern.compile("/parent/invite/([A-Za-z0-9_-]{20,})").matcher(new String(Keys.open(studios.keys().of(alpha), r.getBytes(1), alpha + ":mail"), StandardCharsets.UTF_8));
					if ( m.find() ) link = "/parent/invite/" + m.group(1);
				}
			}
		}
		String linkSession = link == null ? null : get("alpha", link, null).cookie();
		Reply accepted = link == null ? null : submit("alpha", link, linkSession, Map.of("Your name", "Jo Helper", "Password", "jo-long-password"));
		String volunteer = accepted == null ? null : accepted.cookie();
		check(volunteer != null && get("alpha", "/parent/volunteer", volunteer).body().contains("Waiting for approval"), "the emailed link sets a password, and the volunteer sees they're waiting for approval");
		post("alpha", "/volunteer", session, csrf + "&name=Again&email=jo%40helper.test");
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where studio_id = " + alpha) == mails + 2
			   && studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.ParentsRegistry.class).isActive(jo)), "signing up with an email that has an account sends a sign-in reminder and changes nothing");

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(), teacher = signIn("alpha", "teacher", "pw5").cookie();
		String acsrf = "csrf=" + enc(token(get("alpha", "/volunteers", admin).body()));
		check(get("alpha", "/volunteers", admin).status() == 200 && get("alpha", "/volunteers", desk).status() == 403 && get("alpha", "/volunteers", volunteer).status() == 302,
			   "managing volunteers needs the Productions permission");
		check(post("alpha", "/volunteers/trainings", admin, acsrf + "&name=Rules&kind=Read+or+watch&for=Every+show&link=ftp%3A%2F%2Fx").status() == 400, "a read-or-watch training needs an https link");
		post("alpha", "/volunteers/trainings", admin, acsrf + "&name=Backstage+rules&kind=Read+or+watch&for=Every+show&link=" + enc("https://example.com/rules"));
		long training = DatabaseCheck.count(database, "select id from trainings where name = 'Backstage rules'");
		String show = "/productions/Spring%20Recital/volunteers";
		post("alpha", show + "/usual", admin, acsrf);
		post("alpha", show + "/jobs", admin, acsrf + "&job=Usher&needed=1&hours=2");
		long usher = DatabaseCheck.count(database, "select id from volunteer_jobs where name = 'Usher'");
		check(DatabaseCheck.count(database, "select count(*) from volunteer_jobs where production = 'Spring Recital'") == 4 && post("alpha", show + "/jobs", admin, acsrf + "&job=X&needed=0&hours=2").status() == 400,
			   "a show gets the usual jobs (costume changer, seamstress, chaperone) and its own, each with people per performance and hours");
		String vcsrf = "csrf=" + enc(token(get("alpha", "/parent/volunteer", volunteer).body())), shift = "/parent/volunteer/shifts?job=" + usher + "&performance=Saturday";
		check(post("alpha", shift, volunteer, vcsrf).status() == 409, "a volunteer waiting for approval can't sign up for shifts");
		post("alpha", "/volunteers/people/" + jo + "/approve", admin, acsrf);
		check(post("alpha", shift, volunteer, vcsrf).status() == 409 && get("alpha", "/parent/volunteer", volunteer).body().contains("Training to finish: Backstage rules"),
			   "an approved volunteer still finishes the show's trainings first");
		post("alpha", "/parent/volunteer/trainings/" + training + "/confirm", volunteer, vcsrf);
		check(post("alpha", shift, volunteer, vcsrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from volunteer_shifts where job_id = " + usher) == 1,
			   "approved and trained, the volunteer signs up for a shift");
		check(post("alpha", "/volunteers/people/" + jo + "/check", teacher, "csrf=" + enc(token(get("alpha", "/students", teacher).body())) + "&on=01/04/2026").status() == 403
			   && post("alpha", "/volunteers/people/" + jo + "/check", admin, acsrf + "&on=12/31/2999").status() == 400
			   && post("alpha", "/volunteers/people/" + jo + "/check", admin, acsrf + "&on=" + LocalDate.now().format(StudentPages.DAY)).status() == 302
			   && get("alpha", "/volunteers/people/" + jo, admin).body().contains("Checked " + LocalDate.now().format(StudentPages.DAY)), "the top role records a background check; a date in the future is refused");

		String family = studios.find("alpha").run(() -> FamilyPages.name(Families.find((PostgresStore) studios.find("alpha").store(), Families.of((PostgresStore) studios.find("alpha").store(), "STUDENT-0001"))));
		post("alpha", "/volunteers/people/" + jo + "/family", admin, acsrf + "&family=" + enc(family));
		String dcsrf = "csrf=" + enc(token(get("alpha", "/students", desk).body()));
		check(post("alpha", show + "/checkin?job=" + usher + "&performance=Saturday&account=" + jo, desk, dcsrf).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from volunteer_shifts where checked_in is not null") == 1, "anyone running the event can check a volunteer in");
		post("alpha", show + "/requirement", admin, acsrf + "&hours=4&fee=10");
		PostgresStore alphaStore = (PostgresStore) studios.find("alpha").store();
		long anaFamily = Families.of(alphaStore, "STUDENT-0001"), before = Families.owes(alphaStore, anaFamily);
		check(get("alpha", show, admin).body().contains("2 of 4"), "a family's checked-in hours count toward the show's requirement");
		post("alpha", show + "/charge", admin, acsrf);
		post("alpha", show + "/charge", admin, acsrf);
		check(Families.owes(alphaStore, anaFamily) == before + 2000, "the fee for missing hours (2 hours at $10) is added to the family once, only when staff choose");

		Volunteers.remind(studios, LocalDate.now(), k -> "http://" + k + ".localhost");
		Volunteers.remind(studios, LocalDate.now(), k -> "http://" + k + ".localhost");
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'shift-reminder:%'") == 1, "volunteers get one reminder the day before their shift");

		// backstage: the venue's dressing rooms, who's where, the live page, and what volunteers see
		String back = "/productions/Spring%20Recital/backstage", planner = signIn("alpha", "planner", "pw-planner").cookie();
		check(get("alpha", back, null).status() == 302 && get("alpha", back + "/rooms", admin).body().contains("Set the show's venue first")
			   && post("alpha", back + "/rooms", admin, acsrf + "&room=Room+A&capacity=1").status() == 400, "dressing rooms come with the show's venue, so it's set first");
		post("alpha", show + "/venue", admin, acsrf + "&venue=&new=Capitol+Theatre");
		check(post("alpha", back + "/rooms", desk, dcsrf + "&room=X").status() == 403 && post("alpha", back + "/rooms", admin, acsrf + "&room=Room+A&capacity=1").status() == 302,
			   "adding dressing rooms needs the Productions permission");
		String dancers = get("alpha", back + "/rooms", admin).body();
		for ( String student : List.of("STUDENT-0001", "STUDENT-0002") ) {
			Matcher label = Pattern.compile("value=\"([^\"]* · " + student + ")\"").matcher(dancers);
			if ( label.find() ) post("alpha", back + "/assign?kind=dancer", admin, acsrf + "&person=" + enc(label.group(1).replace("&#39;", "'")) + "&room=Room+A");
		}
		Matcher jo2 = Pattern.compile("value=\"([^\"]* · " + jo + ")\"").matcher(dancers);
		if ( jo2.find() ) post("alpha", back + "/assign?kind=volunteer", admin, acsrf + "&person=" + enc(jo2.group(1)) + "&room=" + enc(BackstagePages.GENERAL));
		String rooms = get("alpha", back + "/rooms", admin).body();
		check(rooms.contains("Over capacity") && rooms.contains("2 of 1") && rooms.contains(BackstagePages.GENERAL) && rooms.contains("Jo Helper"),
			   "a room with more dancers than recommended is flagged; volunteers can be in general backstage without counting");
		Reply live = get("alpha", back + "?for=Saturday", admin);
		check(live.body().contains("On stage now") && live.body().contains("1. Party") && live.body().contains("Medical notes") && live.body().contains("555-0100"),
			   "the live page shows what's on stage, the volunteers' phones and, for staff allowed medical notes, those too");
		check(post("alpha", back + "/now?for=Saturday&move=next", desk, dcsrf).status() == 302 && get("alpha", back + "?for=Saturday", admin).body().contains("On stage now</dt><dd>2. Snow Scene"),
			   "anyone running backstage moves the show along to the next piece");
		check(!get("alpha", back + "?for=Saturday", planner).body().contains("Medical notes"), "staff without the Medical permission don't see medical notes backstage");
		Reply theirs = get("alpha", "/parent/volunteer/backstage?production=Spring%20Recital&performance=Saturday", volunteer);
		check(theirs.status() == 200 && theirs.body().contains("Lineup") && !theirs.body().contains("Emergency contacts") && !theirs.body().contains("555-0100")
			   && get("alpha", "/parent/volunteer/backstage?production=Spring%20Recital&performance=Nope", volunteer).status() == 404,
			   "a volunteer on shift sees the lineup and rooms, without phones, contacts or medical notes, and only for their performance");

	}

	/** Show auditions at alpha: set-up, sign-ups and numbers (students, walk-ins, outside, a paid fee), judging with weights, callbacks, casting after review, publishing. */
	private static void showAuditions ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/auditions/shows", admin).body())), base = "/auditions/shows";
		check(get("alpha", base, admin).status() == 200 && get("alpha", base, desk).status() == 403, "show auditions need the Auditions permission");
		Reply made = post("alpha", base, admin, csrf + "&name=Spring+auditions&production=Spring+Recital&date=01%2F15%2F2027&details=Studio+A%2C+10+AM");
		String page = made.headers().firstValue("Location").orElse("");
		long id = page.matches(".*/\\d+") ? Long.parseLong(page.substring(page.lastIndexOf('/') + 1)) : -1;
		check(made.status() == 302 && id > 0, "a show audition is created for a show");
		page = base + "/" + id;
		post("alpha", page + "/settings", admin, csrf + "&open=Open&outside=Yes&fee=15&judges=" + enc("Ms. Ruiz, Mr. Okafor") + "&details=" + enc("Studio A, 10 AM"));
		check(post("alpha", page + "/roles", admin, csrf + "&role=Nobody&spots=1").status() == 400 && post("alpha", page + "/roles", admin, csrf + "&role=Clara&spots=1&weights=Bogus%3D2").status() == 400,
			   "only the show's roles, with weights for the rubric's own categories");
		post("alpha", page + "/roles", admin, csrf + "&role=Clara&spots=1&weights=Performance%3D2");
		post("alpha", page + "/roles", admin, csrf + "&role=Snow&spots=2&weights=");

		String parent = invite("alpha", admin, "STUDENT-0001", "audrey@parent.test", "Audrey Parent", "audrey-long-password");
		Reply portal = get("alpha", "/parent/auditions", parent);
		String ana = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay("STUDENT-0001"));
		String pcsrf = "csrf=" + enc(token(portal.body()));
		check(portal.body().contains("Sign up for Spring auditions") && post("alpha", "/parent/auditions/" + id, parent, pcsrf + "&child=" + enc(ana) + "&roles=Clara&roles=Snow").status() == 302
			   && post("alpha", "/parent/auditions/" + id, parent, pcsrf + "&child=" + enc(ana) + "&roles=Clara").status() == 400, "a parent signs their child up for roles, once");
		String bea = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay("STUDENT-0002"));
		post("alpha", page + "/dancers", admin, csrf + "&student=" + enc(bea + " · STUDENT-0002") + "&roles=Clara");
		check(post("alpha", page + "/join", get("alpha", page + "/join", null).cookie(), "csrf=" + enc(token(get("alpha", page + "/join", null).body())) + "&name=X&email=x%40y.test&roles=Snow").status() >= 400,
			   "with a fee and no card payments, outside sign-ups are refused (asked to contact the studio)");
		post("alpha", page + "/settings", admin, csrf + "&open=Open&outside=Yes&fee=0&judges=" + enc("Ms. Ruiz, Mr. Okafor") + "&details=" + enc("Studio A, 10 AM"));
		Reply join = get("alpha", page + "/join", null);
		Reply joined = post("alpha", page + "/join", join.cookie(), "csrf=" + enc(token(join.body())) + "&name=Lila+Moon&email=lila%40moon.test&phone=555-0199&roles=Snow");
		check(join.status() == 200 && joined.body().contains("is number 3") && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'audition-number:%'") == 1
			   && DatabaseCheck.count(database, "select count(*) from auditioners where position(convert_to('Lila', 'UTF8') in name) > 0") == 0,
			   "an outside dancer signs up on the public link, gets the next number by email, and their details are encrypted");

		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		long unpaid = studios.find("alpha").run(() -> ShowAuditions.signUp(store, id, null, null, "Remy Paid", "remy@paid.test", null, null, List.of("Snow"), false));
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha' where subdomain = ?", "alpha");
		String fee = event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"cs_aud_1\",\"mode\":\"payment\",\"payment_status\":\"paid\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"audition\",\"audition\":\"" + id + "\",\"dancer\":\"" + unpaid + "\"}}");
		long before = DatabaseCheck.count(database, "select count(*) from auditioners where number is null");
		webhook(fee, CONNECT, Instant.now());
		webhook(fee, CONNECT, Instant.now());
		check(before == 1 && DatabaseCheck.count(database, "select number from auditioners where id = " + unpaid) == 4, "an outside dancer's number comes once their fee is paid, once");
		Accounts.update(database, "update studios set stripe_account = null where subdomain = ?", "alpha");
		check(get("alpha", page + "/numbers", admin).body().contains("#3") && get("alpha", page + "/numbers", admin).body().contains("Lila Moon"), "the numbers print for the door");

		long anaId = DatabaseCheck.count(database, "select id from auditioners where audition_id = " + id + " and student_id = 'STUDENT-0001'");
		long beaId = DatabaseCheck.count(database, "select id from auditioners where audition_id = " + id + " and student_id = 'STUDENT-0002'");
		String ruiz = "?judge=" + enc("Ms. Ruiz") + "&round=1";
		check(post("alpha", page + "/judge/" + anaId + ruiz, admin, csrf + "&c0=11&c1=5").status() == 400, "a mark can't be above the category's top mark");
		post("alpha", page + "/judge/" + anaId + ruiz, admin, csrf + "&c0=5&c1=9");
		post("alpha", page + "/judge/" + beaId + ruiz, admin, csrf + "&c0=9&c1=6");
		Reply roles = get("alpha", page + "/roles", admin);
		int clara = roles.body().indexOf("Clara (1 needed)"), first = roles.body().indexOf(ana, clara), second = roles.body().indexOf(bea, clara);
		check(clara > 0 && first > 0 && first < second && roles.body().indexOf("Recommended (auditions)", clara) < second,
			   "with Performance weighted double for Clara, the stronger performer is ranked first and recommended (unweighted, the other would lead)");

		String anaLabel = "#1 " + ana + " · " + anaId, beaLabel = "#2 " + bea + " · " + beaId;
		post("alpha", page + "/callbacks", admin, csrf + "&role=Clara&dancer=" + enc(anaLabel) + "&slot=" + enc("Sat 2 PM"));
		check(get("alpha", page + "/judge?judge=" + enc("Ms. Ruiz") + "&round=2", admin).body().contains(ana) && !get("alpha", page + "/judge?judge=" + enc("Ms. Ruiz") + "&round=2", admin).body().contains("Lila"),
			   "callbacks are a second round with only the dancers called back");
		check(!get("alpha", "/parent/auditions", parent).body().contains("Callback: Clara"), "callbacks stay hidden until published");
		post("alpha", page + "/callbacks/publish", admin, csrf);
		check(get("alpha", "/parent/auditions", parent).body().contains("Callback: Clara at Sat 2 PM"), "the published callback list shows in the parent portal with its time");

		Reply review = post("alpha", page + "/cast", admin, csrf + "&role=Clara&dancer=" + enc(beaLabel) + "&casts=" + enc("Cast A"));
		boolean notYet = !studios.find("alpha").run(() -> java.util.Arrays.asList(EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getStudentsByRole("Clara")).contains("STUDENT-0002"));
		post("alpha", page + "/cast?role=Clara&dancer=" + beaId + "&casts=" + enc("Cast A") + "&confirm=1", admin, csrf);
		boolean cast = studios.find("alpha").run(() -> java.util.Arrays.asList(EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getStudentsByRole("Clara")).contains("STUDENT-0002"));
		check(review.body().contains("Cast them") && notYet && cast, "casting from the audition asks to confirm first, then casts the dancer in the show (not only the recommended ones)");
		long lila = DatabaseCheck.count(database, "select id from auditioners where audition_id = " + id + " and number = 3");
		check(post("alpha", page + "/cast?role=Snow&dancer=" + lila + "&casts=" + enc("Cast A") + "&confirm=1", admin, csrf).status() == 400, "an outside dancer is added as a student before being cast");
		check(!get("alpha", "/parent/auditions", parent).body().contains("Cast: ") && post("alpha", page + "/publish", admin, csrf).status() == 302
			   && get("alpha", "/parent/auditions", parent).body().contains("Cast: Clara"), "the cast list shows in the portal once published");
		post("alpha", page + "/settings", admin, csrf + "&open=Closed&outside=Yes&fee=0&judges=" + enc("Ms. Ruiz") + "&details=x");
		check(get("alpha", page + "/join", null).status() == 404 && get("alpha", base, parent).status() == 302, "closed sign-ups close the public link; parents can't open the studio's audition pages");

	}

	/** Summer intensives: set-up, the public application, judging, decisions with letters, the student and charge on acceptance, the portal. */
	private static void intensives ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/intensives", admin).body()));
		check(get("alpha", "/intensives", admin).status() == 200 && get("alpha", "/intensives", desk).status() == 403, "intensives need the Auditions permission");
		String dates = "&by=" + enc("Video or in person") + "&price=1200&deposit=200&details=" + enc("June 1, Studio A");
		check(post("alpha", "/intensives", admin, csrf + "&name=Summer&starts=07%2F10%2F2027&ends=07%2F01%2F2027&fee=0" + dates).status() == 400, "an intensive can't end before it starts");
		Reply made = post("alpha", "/intensives", admin, csrf + "&name=Summer+intensive&starts=07%2F01%2F2027&ends=07%2F21%2F2027&fee=0" + dates);
		String page = made.headers().firstValue("Location").orElse("");
		check(made.status() == 302 && page.matches("/intensives/\\d+"), "an intensive is created");
		long id = Long.parseLong(page.substring(page.lastIndexOf('/') + 1));
		long audition = DatabaseCheck.count(database, "select audition_id from intensives where id = " + id);
		check(!get("alpha", "/auditions/shows", admin).body().contains("Summer intensive auditions"), "an intensive's audition stays off the show auditions list");

		check(post("alpha", page + "/levels", admin, csrf + "&level=Advanced&price=&capacity=0").status() == 400, "a level's places are a whole number above 0");
		post("alpha", page + "/levels", admin, csrf + "&level=Advanced&price=900&capacity=1");
		post("alpha", page + "/levels", admin, csrf + "&level=Intermediate&price=&capacity=");
		check(post("alpha", page + "/sessions", admin, csrf + "&day=07%2F01%2F2027&time=9+AM&level=Nowhere&title=Class").status() == 400, "a session is for one of the intensive's levels, or every level");
		post("alpha", page + "/sessions", admin, csrf + "&day=07%2F01%2F2027&time=9+AM&level=Advanced&title=Pointe+variations");
		post("alpha", page + "/sessions", admin, csrf + "&day=07%2F02%2F2027&time=1+PM&level=Intermediate&title=Jazz+basics");
		post("alpha", page + "/sessions", admin, csrf + "&day=07%2F03%2F2027&time=10+AM&level=" + enc("Every level") + "&title=Welcome+assembly");

		String apply = page + "/apply";
		Reply form = get("alpha", apply, null);
		String acsrf = "csrf=" + enc(token(form.body())), person = "&last=Vale&birth=04%2F03%2F2012&parent=" + enc("Ida Vale") + "&email=nora%40apply.test&phone=555-0101&experience=Six+years";
		check(form.status() == 200 && post("alpha", apply, form.cookie(), acsrf + "&first=Nora" + person + "&how=Video&video=" + enc("not a link")).status() == 400,
			   "a video application needs an https link");
		Reply sent = post("alpha", apply, form.cookie(), acsrf + "&first=Nora" + person + "&how=" + enc("In person"));
		post("alpha", apply, form.cookie(), acsrf + "&first=Otto&last=Reyes&birth=09%2F09%2F2011&parent=&email=otto%40apply.test&phone=&experience=&how=Video&video=" + enc("https://video.test/otto"));
		check(sent.status() == 200 && sent.body().contains("Thank you") && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'intensive-received:" + id + ":%'") == 2
			   && DatabaseCheck.count(database, "select count(*) from intensive_applications where position(convert_to('Nora', 'UTF8') in first_name) > 0") == 0,
			   "dancers apply on the public link, are numbered and emailed, and their details are encrypted");

		long nora = DatabaseCheck.count(database, "select id from auditioners where audition_id = " + audition + " and number = 1");
		long otto = DatabaseCheck.count(database, "select id from auditioners where audition_id = " + audition + " and number = 2");
		String judging = "/auditions/shows/" + audition;
		post("alpha", judging + "/settings", admin, csrf + "&open=Open&outside=Yes&fee=0&judges=" + enc("Ms. Ruiz") + "&details=x");
		post("alpha", judging + "/judge/" + nora + "?judge=" + enc("Ms. Ruiz") + "&round=1", admin, csrf + "&c0=9&c1=9");
		post("alpha", judging + "/judge/" + otto + "?judge=" + enc("Ms. Ruiz") + "&round=1", admin, csrf + "&c0=6&c1=5");
		String overview = get("alpha", page, admin).body();
		int noraRow = overview.indexOf("Nora Vale"), ottoRow = overview.indexOf("Otto Reyes");
		check(noraRow > 0 && overview.indexOf("Advanced", noraRow) < ottoRow && overview.indexOf("Intermediate", ottoRow) > 0 && overview.contains("https://video.test/otto"),
			   "the best score is suggested for the first (most advanced) level up to its places; the next one goes to the next level");

		check(post("alpha", page + "/decide", admin, csrf + "&who=" + enc("#1 Nora Vale") + "&decision=Accept&level=Nowhere").status() == 400, "accepting needs one of the intensive's levels");
		long mails = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		post("alpha", page + "/decide", admin, csrf + "&who=" + enc("#1 Nora Vale") + "&decision=Accept&level=Advanced");
		post("alpha", page + "/decide", admin, csrf + "&who=" + enc("#1 Nora Vale") + "&decision=Accept&level=Advanced");
		String student = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).findID("Nora Vale", "2012-04-03"));
		double balance = student == null ? 0 : studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance(student));
		check(student != null && balance == -900 && get("alpha", "/students/" + student, admin).body().contains("Intensive") && DatabaseCheck.count(database, "select count(*) from mail_outbox") == mails + 2,
			   "accepting makes the dancer a student (status Intensive), charges the level's price once, and emails the letter");
		post("alpha", page + "/decide", admin, csrf + "&who=" + enc("#2 Otto Reyes") + "&decision=Decline");
		Reply letter = get("alpha", page + "/applications/" + otto + "/letter", admin);
		check(letter.status() == 200 && letter.body().startsWith("%PDF") && get("alpha", page + "/applications/" + otto + "/letter", desk).status() == 403, "the decision letter downloads as a PDF, for Auditions only");

		String parent = invite("alpha", admin, student, "nora@apply.test", "Ida Vale", "ida-long-password");
		String portal = parent == null ? "" : get("alpha", "/parent/intensives", parent).body();
		check(portal.contains("Pointe variations") && portal.contains("Welcome assembly") && !portal.contains("Jazz basics"), "the parent portal shows the dancer's level's sessions and those for every level");
		check(get("alpha", page, parent).status() == 302, "parents can't open the studio's intensive pages");

		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		long unpaid = studios.find("alpha").run(() -> {
			long d = ShowAuditions.signUp(store, audition, null, null, "Pia Fee", "pia@apply.test", null, "https://video.test/pia", List.of(), false);
			Sql.update(store, "insert into intensive_applications (auditioner_id, studio_id, intensive_id, first_name, last_name, birth, how) values (?, {studio}, ?, ?, ?, ?, 'video')", d, id,
				   ShowAuditions.sealed(store, "Pia", "applicant"), ShowAuditions.sealed(store, "Fee", "applicant"), ShowAuditions.sealed(store, "2010-01-01", "applicant"));
			return d;
		});
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha' where subdomain = ?", "alpha");
		String fee = event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"cs_int_1\",\"mode\":\"payment\",\"payment_status\":\"paid\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"intensive\",\"intensive\":\"" + id + "\",\"dancer\":\"" + unpaid + "\"}}");
		webhook(fee, CONNECT, Instant.now());
		webhook(fee, CONNECT, Instant.now());
		Accounts.update(database, "update studios set stripe_account = null where subdomain = ?", "alpha");
		check(DatabaseCheck.count(database, "select number from auditioners where id = " + unpaid) == 3 && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'intensive-received:" + id + ":" + unpaid + "'") == 1,
			   "a paid application fee numbers the application and acknowledges it, once");

		post("alpha", page + "/settings", admin, csrf + "&open=Closed&details=x");
		check(get("alpha", apply, null).status() == 404, "a closed intensive's application link is gone");

	}

	/** Ticketing: set-up, holds and capacity, payment and booking, QR check-in, seats, the door list, refunds, comps, performers' free tickets. */
	private static void ticketing ( StudioDirectory studios, DataSource database ) throws Exception {

		studios.find("alpha").run(() -> {
			EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").addPerformance("Sunday", LocalDate.now().plusDays(10).atTime(14, 0));
			return null;
		});
		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/tickets", admin).body()));
		check(get("alpha", "/tickets", admin).status() == 200 && get("alpha", "/tickets", desk).status() == 403, "ticketing needs the Productions permission");
		check(post("alpha", "/tickets", admin, csrf + "&production=Nope").status() == 400, "tickets are for one of the studio's shows");
		Reply made = post("alpha", "/tickets", admin, csrf + "&production=" + enc("Spring Recital"));
		String page = made.headers().firstValue("Location").orElse("");
		check(made.status() == 302 && page.matches("/tickets/\\d+"), "ticketing is turned on for a show");
		long event = Long.parseLong(page.substring(page.lastIndexOf('/') + 1));
		String settings = "&open=" + enc("On sale") + "&fee=" + enc("The buyer (a service fee)") + "&tickets=" + enc("QR codes from PointeHQ") + "&refund_fee=2&comps=2&details=" + enc("Riverside Theater, doors at 6:30");
		check(post("alpha", page + "/settings", admin, csrf + settings + "&refund_hours=soon").status() == 400, "refunds close a whole number of hours before the show");
		post("alpha", page + "/settings", admin, csrf + settings + "&refund_hours=48");
		check(post("alpha", page + "/capacity", admin, csrf + "&performance=Nope&capacity=3").status() == 400, "seats are set for the show's own performances");
		post("alpha", page + "/capacity", admin, csrf + "&performance=Saturday&capacity=3");
		post("alpha", page + "/capacity", admin, csrf + "&performance=Sunday&capacity=50");
		post("alpha", page + "/types", admin, csrf + "&name=Adult&performance=" + enc("Every performance") + "&price=20&who=Anyone");
		post("alpha", page + "/types", admin, csrf + "&name=Child&performance=Sunday&price=10&who=Anyone");
		post("alpha", page + "/types", admin, csrf + "&name=Comp&performance=" + enc("Every performance") + "&price=0&who=" + enc("Staff only (comps)"));
		long adult = DatabaseCheck.count(database, "select id from ticket_types where event_id = " + event + " and name = 'Adult'");
		long child = DatabaseCheck.count(database, "select id from ticket_types where event_id = " + event + " and name = 'Child'");

		String buy = page + "/buy";
		Reply shop = get("alpha", buy, null);
		String bcsrf = "csrf=" + enc(token(shop.body())), buyer = "&name=" + enc("Rosa Diaz") + "&email=rosa%40buyer.test&phone=555-0144";
		check(shop.status() == 200 && shop.body().contains("Adult") && !shop.body().contains("Comp (") && post("alpha", buy, shop.cookie(), bcsrf + "&performance=Saturday&q" + adult + "=1" + buyer).status() == 400,
			   "anyone can open the ticket page (staff-only comps aren't sold); paying needs the studio's card payments");
		boolean cardsWere = DatabaseCheck.count(database, "select card_payments::int from studios where subdomain = 'alpha'") == 1;
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha', card_payments = true where subdomain = ?", "alpha");
		check(post("alpha", buy, shop.cookie(), bcsrf + "&performance=Saturday&q" + child + "=1" + buyer).status() == 400, "a ticket type for one performance can't be bought for another");
		check(post("alpha", buy, shop.cookie(), bcsrf + "&performance=Saturday&q" + adult + "=4" + buyer).status() == 400, "no more tickets than seats");
		Reply checkout = post("alpha", buy, shop.cookie(), bcsrf + "&performance=Saturday&q" + adult + "=2" + buyer + "&seats=" + enc("2 together, on the aisle"));
		Call session = last("/v1/checkout/sessions");
		long fee = Payments.fee(Payments.CARD, 4000), first = Long.parseLong(session.params().getOrDefault("metadata[order]", "0"));
		check(checkout.status() == 303 && "2000".equals(session.params().get("line_items[0][price_data][unit_amount]")) && "2".equals(session.params().get("line_items[0][quantity]"))
			   && String.valueOf(fee).equals(session.params().get("line_items[1][price_data][unit_amount]")) && "tickets".equals(session.params().get("metadata[kind]")) && "acct_alpha".equals(session.account()),
			   "buying goes to Checkout on the studio's own account, with the buyer's service fee added");
		check(get("alpha", buy, null).body().contains("1 seats left") && post("alpha", buy, shop.cookie(), bcsrf + "&performance=Saturday&q" + adult + "=2" + buyer).status() == 400,
			   "seats in Checkout are held, so the performance can't be oversold");

		String sid = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from ticket_orders where studio_id = {studio} and id = ?", first).getFirst()[0]);
		String paid = event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid + "\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_tix_1\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"tickets\",\"order\":\"" + first + "\"}}");
		webhook(paid, CONNECT, Instant.now());
		webhook(paid, CONNECT, Instant.now());
		long booked = studios.find("alpha").run(() -> Ledger.balance(store, Ledger.account(store, "tickets")));
		check(DatabaseCheck.count(database, "select count(*) from ticket_orders where id = " + first + " and status = 'paid'") == 1 && booked == -(4000 + fee)
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'tickets:" + first + "'") == 1
			   && DatabaseCheck.count(database, "select count(*) from ticket_orders where position(convert_to('Rosa', 'UTF8') in name) > 0") == 0,
			   "a paid Checkout marks the order paid once, books it as Recital tickets, emails the tickets, and keeps the buyer's details encrypted");

		String code = studios.find("alpha").run(() -> (String) Sql.rows(store, "select code from tickets where studio_id = {studio} and order_id = ? order by id", first).getFirst()[0]);
		String door = "/tickets/check/" + code;
		check(get("alpha", door, desk).status() == 403 && get("alpha", door, null).status() == 302, "checking tickets in needs a signed-in staff member with Productions");
		check(get("alpha", door, admin).body().contains("Valid ticket") && post("alpha", door, admin, csrf).body().contains("Admitted") && post("alpha", door, admin, csrf).body().contains("Already used")
			   && get("alpha", "/tickets/check/" + "x".repeat(24), admin).body().contains("Not a valid ticket"), "a ticket's QR link admits it once; a second scan or a made-up code is refused");
		check(io.nayuki.qrcodegen.QrCode.encodeText("https://alpha.pointehq.com" + door, io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM).size <= 41, "a check-in link fits a QR code small enough to scan from a phone");

		String order = page + "/orders/" + first;
		long mails = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		check(get("alpha", order, admin).body().contains("2 together, on the aisle") && post("alpha", order + "/reply", admin, csrf + "&reply=" + enc("Row C, seats 4 and 5")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox") == mails + 1, "the buyer's seat request shows on the order, and the answer is emailed");
		Reply list = get("alpha", page + "/door?performance=Saturday", admin);
		check(list.status() == 200 && list.body().startsWith("%PDF") && get("alpha", page + "/door?performance=Saturday", desk).status() == 403, "the door list prints as a PDF, for Productions");
		check(post("alpha", order + "/refund", desk, csrf).status() == 403 && post("alpha", order + "/refund", admin, csrf).status() == 400, "refunds need Finances, and close the set hours before the show");

		Reply sunday = post("alpha", buy, shop.cookie(), bcsrf + "&performance=Sunday&q" + child + "=1" + buyer);
		long second = Long.parseLong(last("/v1/checkout/sessions").params().getOrDefault("metadata[order]", "0"));
		String sid2 = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from ticket_orders where studio_id = {studio} and id = ?", second).getFirst()[0]);
		webhook(event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid2 + "\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_tix_2\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"tickets\",\"order\":\"" + second + "\"}}"), CONNECT, Instant.now());
		long total2 = 1000 + Payments.fee(Payments.CARD, 1000);
		check(sunday.status() == 303 && post("alpha", page + "/orders/" + second + "/refund", admin, csrf).status() == 302 && "pi_tix_2".equals(last("/v1/refunds").params().get("payment_intent"))
			   && String.valueOf(total2 - 200).equals(last("/v1/refunds").params().get("amount")) && DatabaseCheck.count(database, "select count(*) from ticket_orders where id = " + second + " and status = 'refunded'") == 1
			   && studios.find("alpha").run(() -> Ledger.balance(store, Ledger.account(store, "tickets"))) == -(4000 + fee) - 200,
			   "a refund goes back to the card on the studio's account, less the refund fee, and comes off Recital tickets");
		String refundedCode = studios.find("alpha").run(() -> (String) Sql.rows(store, "select code from tickets where studio_id = {studio} and order_id = ?", second).getFirst()[0]);
		check(get("alpha", "/tickets/check/" + refundedCode, admin).body().contains("Not valid: refunded"), "a refunded ticket is refused at the door");

		post("alpha", page + "/comps", admin, csrf + "&performance=Sunday&type=Comp&count=2&name=" + enc("Ms. Ruiz") + "&email=ruiz%40guest.test");
		check(DatabaseCheck.count(database, "select count(*) from ticket_orders where kind = 'comp' and status = 'paid' and subtotal = 0") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once in (select 'tickets:' || id from ticket_orders where kind = 'comp')") == 1, "staff give comp tickets, emailed like any others");

		String family = invite("alpha", admin, "STUDENT-0002", "bea.parent@parent.test", "Bea Parent", "bea-long-password");
		String portal = family == null ? "" : get("alpha", "/parent/tickets", family).body();
		String pcsrf = "csrf=" + enc(token(portal));
		check(portal.contains("Free tickets for") && post("alpha", "/parent/tickets/" + event, family, pcsrf + "&performance=Sunday").status() == 302
			   && post("alpha", "/parent/tickets/" + event, family, pcsrf + "&performance=Sunday").status() == 404
			   && DatabaseCheck.count(database, "select count(*) from tickets t join ticket_orders o on o.id = t.order_id where o.kind = 'performer'") == 2,
			   "a performer's family claims the show's free tickets once, in the portal");

		post("alpha", buy, shop.cookie(), bcsrf + "&performance=Sunday&q" + adult + "=1" + buyer);
		long third = Long.parseLong(last("/v1/checkout/sessions").params().getOrDefault("metadata[order]", "0"));
		String sid3 = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from ticket_orders where studio_id = {studio} and id = ?", third).getFirst()[0]);
		webhook(event("checkout.session.expired", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid3 + "\",\"metadata\":{\"studio\":\"alpha\",\"kind\":\"tickets\",\"order\":\"" + third + "\"}}"),
			   CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from ticket_orders where id = " + third + " and status = 'cancelled'") == 1, "an abandoned Checkout gives its held seats back");
		Accounts.update(database, "update studios set stripe_account = null, card_payments = " + cardsWere + " where subdomain = ?", "alpha");

		post("alpha", page + "/settings", admin, csrf + settings.replace(enc("On sale"), enc("Not on sale")) + "&refund_hours=48");
		check(get("alpha", buy, null).status() == 404 && get("alpha", page, family).status() == 302, "a show not on sale has no ticket page; parents can't open the studio's ticket pages");

	}

	/** Tuition by classes a week: the price table, cycles, the preview and Charge everyone (once), plans, and check-ins (drop-ins and extras pay, make-ups don't). */
	private static void tuitionByClasses ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/tuition", admin).body()));
		check(get("alpha", "/tuition", admin).body().contains("Set your prices first") && get("alpha", "/tuition", desk).status() == 403 && get("alpha", "/tuition/pricing", desk).status() == 403,
			   "tuition needs Finances, and asks for the prices first");
		StringBuilder prices = new StringBuilder("&billing=both&default=Monthly&quarter=9&dropin=20");
		long[] monthly = { 60, 110, 150, 180, 200, 220 }, quarterly = { 170, 310, 420, 500, 560, 600 };
		for ( int i = 1; i <= 6; i++ ) prices.append("&m").append(i).append("=").append(monthly[i - 1]).append("&q").append(i).append("=").append(quarterly[i - 1]);
		check(post("alpha", "/tuition/pricing", admin, csrf + prices.toString().replace("&m3=150", "&m3=lots")).status() == 422, "prices must be amounts in dollars");
		check(post("alpha", "/tuition/pricing", admin, csrf + prices).status() == 302 && get("alpha", "/tuition/pricing", admin).body().contains("value=\"150.00\""), "the studio saves its table of prices");

		TuitionPricing.Settings september = new TuitionPricing.Settings("both", "Monthly", 9);
		TuitionPricing.Cycle winter = TuitionPricing.cycle(september, "Quarterly", LocalDate.of(2027, 1, 15)), january = TuitionPricing.cycle(september, "Monthly", LocalDate.of(2027, 1, 15));
		LocalDate first = LocalDate.of(2027, 1, 1);
		check(winter.key().equals("Q2026-12") && winter.start().equals(LocalDate.of(2026, 12, 1)) && winter.end().equals(LocalDate.of(2027, 2, 28)) && january.key().equals("M2027-01")
			   && TuitionPricing.covered(2, first, first.plusDays(6)) == 2 && TuitionPricing.covered(2, first, first.plusDays(7)) == 4,
			   "quarters follow the studio's season, months the calendar, and a plan covers its classes a week for each week begun");

		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		Reply run = get("alpha", "/tuition?plan=Monthly", admin);
		String ana = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay("STUDENT-0001"));
		int anaWeek = studios.find("alpha").run(() -> TuitionPricing.perWeek(store, "STUDENT-0001"));
		double anaDiscount = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getStudent("STUDENT-0001").discount());
		long anaAmount = Math.round(monthly[anaWeek - 1] * 100 * (1 - anaDiscount / 100));
		check(run.body().contains(ana) && run.body().contains("Charge "), "the month's preview lists each student with their price, and one button charges them all");
		double before = studios.find("alpha").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance("STUDENT-0001"));
		post("alpha", "/tuition/charge?plan=Monthly", admin, csrf);
		post("alpha", "/tuition/charge?plan=Monthly", admin, csrf);
		double after = studios.find("alpha").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance("STUDENT-0001"));
		check(Math.round((before - after) * 100) == anaAmount && post("alpha", "/tuition/charge?plan=Monthly", desk, csrf).status() == 403,
			   "Charge everyone puts each student's tuition on their balance once, at the price for their classes a week less their discount");

		// a student in one class a week: the first check-in of a week is covered, a second is an extra at the drop-in price
		String cleo = "STUDENT-0003";
		List<Rosters.SchoolClass> mine = studios.find("alpha").run(() -> Rosters.classesOf(store, cleo));
		Rosters.SchoolClass keep = mine.stream().filter(c -> c.days().strip().split("[\\s,]+").length == 1).findFirst().orElse(null);
		check(keep != null, "the sample has a class that meets once a week");
		if ( keep == null ) return;
		studios.find("alpha").run(() -> { for ( Rosters.SchoolClass c : mine ) if ( c != keep ) Rosters.enroll(store, c, cleo, false); return null; });
		LocalDate day = LocalDate.now().plusMonths(2).withDayOfMonth(1);
		double[] charged = studios.find("alpha").run(() -> {
			TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
			double start = entries.balance(cleo);
			AttendanceRegistry.checkIn(cleo, keep.name(), day.atTime(10, 0));
			double afterFirst = entries.balance(cleo);
			AttendanceRegistry.checkIn(cleo, keep.name(), day.atTime(16, 0));
			double afterSecond = entries.balance(cleo);
			AttendanceRegistry.checkIn(cleo, keep.name(), day.plusDays(8).atTime(10, 0)); // the next week begins: covered again (the miss in between is a make-up)
			return new double[]{ start - afterFirst, afterFirst - afterSecond, afterSecond - entries.balance(cleo) };
		});
		double cleoDiscount = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getStudent(cleo).discount());
		check(charged[0] == 0 && Math.round(charged[1] * 100) == Math.round(2000 * (1 - cleoDiscount / 100)) && charged[2] == 0,
			   "a check-in the plan covers costs nothing, an extra one costs the drop-in price, and the next week is covered again");
		studios.find("alpha").run(() -> {
			EntityMapper.get(StudentsRegistryEntity.class).getStudent("STUDENT-0002").saveField(TUITION_PLAN, "Drop-in", false);
			return null;
		});
		double dropIn = studios.find("alpha").run(() -> TuitionPricing.checkInPrice("STUDENT-0002", keep.name(), day));
		check(dropIn == 20, "a drop-in student pays the drop-in price for every class");
		studios.find("alpha").run(() -> {
			for ( Rosters.SchoolClass c : mine ) if ( c != keep ) Rosters.enroll(store, c, cleo, true);
			EntityMapper.get(StudentsRegistryEntity.class).getStudent("STUDENT-0002").saveField(TUITION_PLAN, "-1", false);
			return null;
		});

	}

	/**
	 * Scholarships come off the tuition run (once, as their own credit on the books) after their contract is signed,
	 * within the fund's budget unless the director confirms; volunteer hours logged in the portal wait for a teacher of the
	 * family's student or staff; shortfalls are decided once; families short are reminded once.
	 */
	private static void scholarshipsAndHours ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		PostgresStore store = (PostgresStore) alpha.store();
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", Scholarships.BASE, admin).body())), deskCsrf = "csrf=" + enc(token(get("alpha", "/", desk).body()));
		LocalDate today = LocalDate.now(), year = today.plusYears(1);
		check(get("alpha", Scholarships.BASE, desk).status() == 403 && post("alpha", Scholarships.BASE, desk, deskCsrf + "&name=X").status() == 403, "scholarships are for staff with Finances");
		String fund = "&name=Merit&starts=" + today + "&ends=" + year + "&budget=100&contract=" + enc("No contract");
		check(post("alpha", Scholarships.BASE, admin, csrf + fund.replace("&ends=" + year, "&ends=" + today.minusDays(1))).status() == 422, "a fund's end can't come before its start");
		String merit = post("alpha", Scholarships.BASE, admin, csrf + fund).headers().firstValue("Location").orElse("");
		check(merit.matches(Scholarships.BASE + "/\\d+"), "the studio adds a fund with its budget");
		String award = "&student=" + enc("x · STUDENT-0001") + "&kind=" + enc("Percent off each tuition charge") + "&value=50&cap=&starts=" + today + "&ends=" + year + "&hours=10&reason=" + enc("Strong year");
		check(post("alpha", merit + "/awards", admin, csrf + award).status() == 409 && post("alpha", merit + "/awards", admin, csrf + award + "&over=on").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from scholarship_awards where student_id = 'STUDENT-0001' and position(convert_to('Strong year', 'UTF8') in reason) > 0") == 0,
			   "an award past the fund's budget needs the director to confirm it, and its reason is stored sealed");

		TuitionPricing.Cycle next = alpha.run(() -> TuitionPricing.cycle(TuitionPricing.settings(store), "Monthly", today.withDayOfMonth(1).plusMonths(1)));
		long amount = alpha.run(() -> TuitionPricing.lines(store, "Monthly", next).stream().filter(l -> l.student().equals("STUDENT-0001")).findFirst().orElseThrow().amount());
		double before = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance("STUDENT-0001"));
		String tcsrf = "csrf=" + enc(token(get("alpha", "/tuition", admin).body()));
		post("alpha", "/tuition/charge?plan=Monthly&which=next", admin, tcsrf);
		post("alpha", "/tuition/charge?plan=Monthly&which=next", admin, tcsrf);
		double after = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance("STUDENT-0001"));
		long off = Math.round(amount * 0.5), given = alpha.run(() -> Math.abs(Ledger.balance(store, Ledger.account(store, "scholarships"))));
		check(amount > 0 && Math.round((before - after) * 100) == amount - off && given == off && alpha.run(() -> Scholarships.taken(store, next)).get("STUDENT-0001") == off,
			   "the tuition run takes the scholarship off once, after the discount, as its own credit to Scholarships given");

		String form = alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.FormsRegistry.class).add("Scholarship contract", "0", Scholarships.AUDIENCE));
		String need = post("alpha", Scholarships.BASE, admin, csrf + fund.replace("Merit", "Need").replace(enc("No contract"), enc("Scholarship contract"))).headers().firstValue("Location").orElse("");
		post("alpha", need + "/awards", admin, csrf + award.replace("STUDENT-0001", "STUDENT-0002").replace("value=50", "value=10") + "&over=on");
		long needAward = DatabaseCheck.count(database, "select id from scholarship_awards where student_id = 'STUDENT-0002'");
		boolean waits = alpha.run(() -> !Scholarships.ready(store).awards().containsKey("STUDENT-0002") && FormPages.needing(form).contains("STUDENT-0002") && !FormPages.needing(form).contains("STUDENT-0001"));
		post("alpha", need + "/awards/" + needAward + "/paper", admin, csrf);
		check(waits && alpha.run(() -> Scholarships.ready(store).awards().containsKey("STUDENT-0002")),
			   "an award waits for its contract (asked only of that family), and counts once signed (here, on paper)");
		alpha.run(() -> { EntityMapper.get(Entities.TopLevelEntities.FormsRegistry.class).setActive(form, false); return null; });

		// volunteer hours
		String hcsrf = "csrf=" + enc(token(get("alpha", VolunteerHours.BASE, admin).body()));
		String period = "&name=" + enc("School year") + "&starts=" + today.minusMonths(1) + "&ends=" + today.plusDays(10) + "&hours=4&fee=10";
		check(post("alpha", VolunteerHours.BASE + "/periods", admin, hcsrf + period).status() == 302 && post("alpha", VolunteerHours.BASE + "/periods", admin, hcsrf + period).status() == 409,
			   "the studio sets the hours each family owes, once per name");
		String hal = invite("alpha", admin, "STUDENT-0001", "hal@hours.test", "Hal Hours", "hal-long-password"), pcsrf = "csrf=" + enc(token(get("alpha", VolunteerHours.PORTAL, hal).body()));
		String log = "&on=" + today + "&hours=3&what=" + enc("Front desk at the open house");
		check(post("alpha", VolunteerHours.PORTAL, hal, pcsrf + "&who=" + enc("x · STUDENT-0001") + log).status() == 302
			   && post("alpha", VolunteerHours.PORTAL, hal, pcsrf + "&who=" + enc("x · STUDENT-0003") + log).status() == 422
			   && post("alpha", VolunteerHours.PORTAL, hal, pcsrf + "&who=" + enc("x · STUDENT-0001") + log.replace("hours=3", "hours=30")).status() == 422
			   && post("alpha", VolunteerHours.PORTAL, hal, pcsrf + "&who=" + enc("x · STUDENT-0001") + log.replace("on=" + today, "on=" + today.plusDays(1))).status() == 422,
			   "a parent logs hours for their own child only, within limits");
		check(DatabaseCheck.count(database, "select count(*) from volunteer_hour_logs where status = 'pending' and position(convert_to('Front desk', 'UTF8') in what) > 0") == 0
			   && ParentPages.teenMay(VolunteerHours.PORTAL, "STUDENT-0001") && !ParentPages.teenMay("/parent/volunteer", "STUDENT-0001"), "what was done is stored sealed, and a teen's own login can log hours");
		long logId = DatabaseCheck.count(database, "select max(id) from volunteer_hour_logs where student_id = 'STUDENT-0001'");
		// the desk account, linked to a teacher of STUDENT-0001's class, may confirm that family's hours and log for that student, not others
		String deskId = alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getAdminID("bookingsdesk"));
		String[] teacherAndOther = alpha.run(() -> {
			var teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
			for ( Rosters.SchoolClass c : Rosters.classesOf(store, "STUDENT-0001") )
				for ( String t : teachers.getOrderedIDs() ) {
					if ( !Entities.TopLevelEntities.SchedulesRegistry.teachers(c.teacher()).stream().anyMatch(n -> n.equals(t) || n.equalsIgnoreCase(teachers.getFieldValue(t, FIRST_NAME) + " " + teachers.getFieldValue(t, LAST_NAME))) ) continue;
					java.util.Set<String> taught = new java.util.HashSet<>();
					for ( Rosters.SchoolClass k : Rosters.classes().values() )
						if ( Entities.TopLevelEntities.SchedulesRegistry.teachers(k.teacher()).stream().anyMatch(n -> n.equals(t) || n.equalsIgnoreCase(teachers.getFieldValue(t, FIRST_NAME) + " " + teachers.getFieldValue(t, LAST_NAME))) )
							taught.addAll(Rosters.roster(k, Rosters.activeLevels(), Rosters.changes(store)));
					String other = Rosters.activeLevels().keySet().stream().filter(s -> !taught.contains(s)).findFirst().orElse(null);
					return new String[]{ t, other };
				}
			return new String[]{ null, null };
		});
		check(teacherAndOther[0] != null, "the sample's STUDENT-0001 has a teacher");
		List<String> linked = alpha.run(() -> {
			var teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
			List<String> was = teachers.getOrderedIDs().stream().filter(t -> deskId.equals(teachers.getFieldValue(t, LINKED_ADMIN))).toList();
			for ( String t : was ) teachers.editTeacherData(t, LINKED_ADMIN, "");
			return was;
		});
		check(post("alpha", VolunteerHours.BASE + "/logs/" + logId + "/confirm", desk, deskCsrf).status() == 403 && get("alpha", VolunteerHours.BASE, desk).status() == 403,
			   "someone neither in Productions nor a teacher can't confirm hours");
		if ( teacherAndOther[0] != null ) {
			alpha.run(() -> { EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).editTeacherData(teacherAndOther[0], LINKED_ADMIN, deskId); return null; });
			String staffLog = "&on=" + today + "&hours=2&what=" + enc("Cleaning the studio");
			check(get("alpha", VolunteerHours.BASE, desk).status() == 200 && post("alpha", VolunteerHours.BASE + "/logs", desk, deskCsrf + "&student=" + enc("x · STUDENT-0001") + staffLog).status() == 302
				   && (teacherAndOther[1] == null || post("alpha", VolunteerHours.BASE + "/logs", desk, deskCsrf + "&student=" + enc("x · " + teacherAndOther[1]) + staffLog).status() == 422)
				   && post("alpha", VolunteerHours.BASE + "/logs/" + logId + "/confirm", desk, deskCsrf).status() == 302
				   && DatabaseCheck.count(database, "select count(*) from volunteer_hour_logs where student_id = 'STUDENT-0001' and status = 'confirmed'") == 2,
				   "a teacher confirms hours for the families of students they teach, and logs hours for those students only");
			alpha.run(() -> { EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).editTeacherData(teacherAndOther[0], LINKED_ADMIN, ""); return null; });
		}
		alpha.run(() -> { for ( String t : linked ) EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).editTeacherData(t, LINKED_ADMIN, deskId); return null; });

		// reminders: Ana's family owes 4 + 10 (her award) = 14, has 5; the period ends in 10 days
		VolunteerHours.Period open = alpha.run(() -> VolunteerHours.periods(store).getFirst());
		long family = alpha.run(() -> Families.of(store, "STUDENT-0001"));
		double[] worked = alpha.run(() -> VolunteerHours.hours(store, open).get(family));
		String mail = "select count(*) from mail_outbox where once like 'hours-reminder:" + open.id() + ":" + family + ":30:%'";
		alpha.run(() -> { VolunteerHours.remind(store, today, "http://alpha.localhost"); VolunteerHours.remind(store, today, "http://alpha.localhost"); return null; });
		check(worked != null && worked[0] >= 5 && alpha.run(() -> VolunteerHours.extra(store, open)).get(family) == 10 && DatabaseCheck.count(database, mail) >= 1
			   && DatabaseCheck.count(database, mail) == DatabaseCheck.count(database, "select count(distinct once) from mail_outbox where once like 'hours-reminder:" + open.id() + ":" + family + ":30:%'"),
			   "a family's hours count its confirmed logs, it owes its scholarship's extra hours, and a family short is reminded once");

		// after a requirement ends: charge once, or pause the family's scholarships
		String ended = "&name=" + enc("Last term") + "&starts=" + today.minusMonths(3) + "&ends=" + today.minusDays(40) + "&hours=6&fee=10";
		post("alpha", VolunteerHours.BASE + "/periods", admin, hcsrf + ended);
		long last = DatabaseCheck.count(database, "select id from volunteer_periods where name = 'Last term'");
		String decide = VolunteerHours.BASE + "/periods/" + last + "/families/" + family;
		String first = alpha.run(() -> Families.find(store, family).students().getFirst());
		double owedBefore = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(first));
		check(post("alpha", decide + "/charge", desk, deskCsrf).status() == 403 && post("alpha", VolunteerHours.BASE + "/periods/" + DatabaseCheck.count(database, "select id from volunteer_periods where name = 'School year'") + "/families/" + family + "/excuse", admin, hcsrf).status() == 404,
			   "only Productions decides, and only after the requirement ends");
		post("alpha", decide + "/charge", admin, hcsrf);
		post("alpha", decide + "/charge", admin, hcsrf);
		double owedAfter = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(first));
		check(DatabaseCheck.count(database, "select count(*) from volunteer_hour_outcomes where period_id = " + last) == 1 && Math.round((owedBefore - owedAfter) * 100) == 6000
			   && get("alpha", VolunteerHours.BASE + "/periods/" + last, admin).body().contains("Charged $60.00"), "a family short of an ended requirement is charged its missing hours, once");
		execute(database, "delete from volunteer_hour_outcomes where period_id = " + last);
		post("alpha", decide + "/pause", admin, hcsrf);
		check(DatabaseCheck.count(database, "select count(*) from scholarship_awards where student_id = 'STUDENT-0001' and status = 'paused'") == 1,
			   "or its scholarships are paused instead");

	}

	/** Metrics over time: who sees which charts, every chart by week, month and year, the columns each period has, and names drawn safely. */
	private static void stats () throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		check(get("alpha", "/stats", desk).status() == 403, "the Stats page needs a role that may see at least one of its charts");
		boolean every = true;
		for ( String by : List.of("week", "month", "year") ) {
			String page = get("alpha", "/stats?by=" + by + "&at=2026-12-07", admin).body();
			for ( String chart : List.of("Check-ins", "Busiest days and hours", "Compliance by level", "Late arrivals", "New students and trials", "Tuition charged and paid", "What families owe", "Tickets and masterclasses") )
				every &= page.contains(chart);
			every &= page.contains("class=\"chart-svg\"") && page.contains("Show as a table");
		}
		check(every && get("alpha", "/stats?by=decade&at=nonsense", admin).status() == 200, "every chart shows by week, month and year (anything else falls back to this month)");
		check(get("alpha", "/students/STUDENT-0001?by=year", admin).body().contains("Compliance score") && get("alpha", "/students/STUDENT-0001", desk).status() == 200
			   && !get("alpha", "/students/STUDENT-0001", desk).body().contains("Compliance score"), "a student's page charts their attendance, for roles with Attendance");
		StatsPages.Period december = new StatsPages.Period("month", LocalDate.of(2026, 12, 7));
		check(december.buckets().size() == 5 && december.labels().getFirst().equals("Dec 1–6") && december.labels().getLast().equals("Dec 28–31")
			   && new StatsPages.Period("year", LocalDate.of(2026, 5, 1)).buckets().size() == 12 && new StatsPages.Period("week", LocalDate.of(2026, 12, 9)).labels().getFirst().equals("Mon 7"),
			   "a month reads by its weeks (clipped to the month), a year by its months, a week by its days");
		check(Charts.nice(13) == 20 && Charts.nice(3) == 4 && Charts.nice(480) == 500, "the axis tops out at the next round number");
		String svg = Charts.svg(new View.Chart("grid", List.of("Jan"), List.of(new View.Chart.Series("<b onclick=x>Level</b>", List.of(1.0))), "count"));
		check(!svg.contains("<b") && svg.contains("&lt;b onclick=x&gt;"), "names drawn in a chart are escaped");

	}

	/** A signed-out form submitted as a browser does: with the session cookie its page set (the form token is tied to it). */
	private static Reply open ( String studio, String path, Map<String, String> values ) throws Exception {

		return submit(studio, path, get(studio, path, null).cookie(), values);

	}

	/** The text of the newest email waiting for studio, opened with its key (only the email carries a link's secret). */
	private static String lastMail ( StudioDirectory studios, DataSource database, String studio ) throws Exception {

		long id = studioID(database, studio);
		try ( java.sql.Connection c = database.getConnection(); java.sql.PreparedStatement q = c.prepareStatement("select message from mail_outbox where studio_id = ? and message is not null order by id desc limit 1") ) {
			q.setLong(1, id);
			try ( java.sql.ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) return "";
				return new com.fasterxml.jackson.databind.ObjectMapper().readTree(Keys.open(studios.keys().of(id), r.getBytes(1), id + ":mail")).path("text").asText();
			}
		}

	}

	/** Admins by email invite, and Forgot your password for staff and parents: links that work once, expire, and never say whether an account exists. */
	private static void accountsByEmail ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String role = studios.find("alpha").run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			for ( String r : roles.getAllRoles() ) if ( !roles.isTopRole(roles.getRoleID(r)) ) return r;
			return null;
		});
		String csrf = "csrf=" + enc(token(get("alpha", "/settings", admin).body()));
		check(role != null && get("alpha", "/settings", admin).body().contains("Add an admin") && get("alpha", "/settings/new-admin", desk).status() == 403
			   && post("alpha", "/settings/new-admin", desk, csrf + "&email=x%40y.test").status() == 403, "only roles with the Admins permission can invite an admin");
		check(post("alpha", "/settings/new-admin", admin, csrf + "&email=not-an-email&role=" + enc(String.valueOf(role))).status() == 422, "an invite needs an email address");
		Reply invited = post("alpha", "/settings/new-admin", admin, csrf + "&email=" + enc("Coach@Studio.test") + "&role=" + enc(String.valueOf(role)));
		Matcher link = Pattern.compile("/staff/invite/([A-Za-z0-9_-]{43})").matcher(invited.body());
		check(invited.status() == 200 && link.find() && lastMail(studios, database, "alpha").contains("/staff/invite/" + link.group(1)), "the invite is emailed, and its link is shown once");
		String page = "/staff/invite/" + link.group(1);
		Map<String, String> coach = new java.util.HashMap<>(Map.of("Username", "coach.lee", "First Name", "Lee", "Last Name", "Coach", "Password", "a-long-coach-password"));
		Map<String, String> shortPassword = new java.util.HashMap<>(coach), spaced = new java.util.HashMap<>(coach), taken = new java.util.HashMap<>(coach);
		shortPassword.put("Password", "short");
		spaced.put("Username", "coach lee");
		taken.put("Username", "director");
		check(open("alpha", page, shortPassword).status() == 422 && open("alpha", page, spaced).status() == 422 && open("alpha", page, taken).status() == 422,
			   "the invited person picks a one-word username nobody has and a password of 10 characters or more");
		Reply joined = open("alpha", page, coach);
		Reply in = signIn("alpha", "coach.lee", "a-long-coach-password");
		String saved = studios.find("alpha").run(() -> AccountPages.adminByEmail("coach@studio.test"));
		check(joined.status() == 302 && joined.headers().firstValue("Location").orElse("").equals("/login?joined=1") && get("alpha", "/login?joined=1", null).body().contains("Your account is ready")
			   && in.status() == 302 && get("alpha", "/", in.cookie()).body().contains("Signed in as coach.lee") && saved != null, "they join with the invited role and email, and sign in");
		check(get("alpha", page, null).status() == 404 && post("alpha", "/settings/new-admin", admin, csrf + "&email=coach%40studio.test&role=" + enc(String.valueOf(role))).status() == 422,
			   "an invite link works once, and an email already used by an admin can't be invited again");

		check(get("alpha", "/login", null).body().contains("href=\"/forgot\"") && get("alpha", "/parent/login", null).body().contains("href=\"/parent/forgot\""),
			   "both sign-in pages offer Forgot your password");
		long resets = DatabaseCheck.count(database, "select count(*) from account_links where kind = 'admin-reset'");
		Reply unknown = open("alpha", "/forgot", Map.of("Username or email", "nobody-here"));
		Reply asked = open("alpha", "/forgot", Map.of("Username or email", "coach@studio.test"));
		check(unknown.status() == 302 && asked.status() == 302 && unknown.headers().firstValue("Location").equals(asked.headers().firstValue("Location"))
			   && DatabaseCheck.count(database, "select count(*) from account_links where kind = 'admin-reset'") == resets + 1, "asking for a reset answers the same whether or not the account exists");
		Matcher reset = Pattern.compile("/reset/([A-Za-z0-9_-]{43})").matcher(lastMail(studios, database, "alpha"));
		check(reset.find() && get("alpha", "/forgot?sent=1", null).body().contains("we've emailed a link"), "the reset link is emailed (and never shown on the page)");
		String resetPage = "/reset/" + reset.group(1);
		check(open("alpha", resetPage, Map.of("New password", "short")).status() == 422, "a new password needs 10 characters or more");
		Reply changed = open("alpha", resetPage, Map.of("New password", "a-new-coach-password"));
		check(changed.status() == 302 && signIn("alpha", "coach.lee", "a-new-coach-password").status() == 302 && signIn("alpha", "coach.lee", "a-long-coach-password").status() != 302
			   && get("alpha", resetPage, null).status() == 404, "the reset changes the password once; the old one stops working");
		check(post("alpha", "/forgot", null, "csrf=x&f0=coach.lee").status() == 403 || post("alpha", "/forgot", null, "csrf=x&f0=coach.lee").status() == 400, "the reset form needs its form token");

		String parent = invite("alpha", admin, "STUDENT-0003", "reset.parent@parent.test", "Rae Parent", "rae-long-password");
		Reply parentAsked = open("alpha", "/parent/forgot", Map.of("Email", "reset.parent@parent.test"));
		Matcher parentLink = Pattern.compile("/parent/invite/([A-Za-z0-9_-]{20,})").matcher(lastMail(studios, database, "alpha"));
		check(parent != null && parentAsked.status() == 302 && parentLink.find(), "a parent's reset emails their account's sign-in link");
		Reply parentChanged = open("alpha", "/parent/invite/" + parentLink.group(1), Map.of("Your name", "Rae Parent", "Password", "rae-new-password"));
		Reply loginPage = get("alpha", "/parent/login", null);
		Reply parentIn = post("alpha", "/parent/login", loginPage.cookie(), "csrf=" + enc(token(loginPage.body())) + "&email=reset.parent%40parent.test&password=rae-new-password");
		check(parentChanged.status() == 302 && parentIn.status() == 302, "the parent chooses a new password from that link and signs in with it");

	}

	/** Birthdays: the rule (February 29 kept on the 28th), the roster's mark on the day, and the Monday email to each teacher, once. */
	private static void birthdays ( StudioDirectory studios, DataSource database ) throws Exception {

		check(Core.Utilities.Chronos.isBirthday(LocalDate.of(2016, 2, 29), LocalDate.of(2027, 2, 28)) && !Core.Utilities.Chronos.isBirthday(LocalDate.of(2016, 2, 29), LocalDate.of(2028, 2, 28))
			   && Core.Utilities.Chronos.isBirthday(LocalDate.of(2016, 2, 29), LocalDate.of(2028, 2, 29)) && Core.Utilities.Chronos.isBirthday(LocalDate.of(2018, 12, 6), LocalDate.of(2026, 12, 6))
			   && !Core.Utilities.Chronos.isBirthday(LocalDate.of(2027, 12, 6), LocalDate.of(2026, 12, 6)), "a birthday falls on its day, a February 29 one on the 28th in other years");
		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		String admin = signIn("alpha", "director", "pw").cookie();
		Object born = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getFieldValue("STUDENT-0001", DATE_OF_BIRTH));
		studios.find("alpha").run(() -> {
			EntityMapper.get(StudentsRegistryEntity.class).changeRegisterValue("STUDENT-0001", DATE_OF_BIRTH, LocalDate.now().minusYears(9).toString(), false);
			return null;
		});
		String[] picked = studios.find("alpha").run(() -> {
			List<Rosters.SchoolClass> mine = Rosters.classesOf(store, "STUDENT-0001");
			if ( mine.isEmpty() ) return null;
			Rosters.SchoolClass c = mine.getFirst();
			var teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
			for ( String id : teachers.getOrderedIDs() )
				if ( id.equals(c.teacher()) || (teachers.getFieldValue(id, FIRST_NAME) + " " + teachers.getFieldValue(id, LAST_NAME)).equalsIgnoreCase(c.teacher().strip()) )
					teachers.editTeacherData(id, EMAIL, "teacher.birthdays@studio.test");
			return new String[]{ c.id(), Rosters.teacherEmail(c.teacher()) };
		});
		check(picked != null && picked[1] != null, "the sample has a class for Ana with a teacher on file");
		if ( picked == null || picked[1] == null ) return;
		check(get("alpha", "/schedules/classes/" + picked[0] + "/roster", admin).body().contains("Birthday today"), "the roster marks a student's birthday on the day");
		LocalDate monday = LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
		Map<String, List<String>> lists = studios.find("alpha").run(() -> Birthdays.lists(store, monday));
		check(lists.getOrDefault(picked[1], List.of()).stream().anyMatch(l -> l.contains("turning 9")), "each teacher's week lists the birthdays in their classes, with the age they turn");
		Birthdays.weekly(studios, monday.plusDays(1));
		long tuesday = DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'birthdays:%'");
		Birthdays.weekly(studios, monday);
		Birthdays.weekly(studios, monday);
		check(tuesday == 0 && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'birthdays:" + picked[1] + ":" + monday + "'") == 1, "the birthday email goes out on Mondays, once per teacher and week");
		studios.find("alpha").run(() -> {
			EntityMapper.get(StudentsRegistryEntity.class).changeRegisterValue("STUDENT-0001", DATE_OF_BIRTH, String.valueOf(born), false);
			return null;
		});

	}

	/** Copying: a production (roles, running order, rehearsals by weeks; no cast), an audition's rubric, a show audition for another show, and a new season. */
	private static void copying ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/productions", admin).body())), from = "/productions/Spring%20Recital";
		LocalDate opening = LocalDate.now().plusDays(1), rehearsal = opening.with(java.time.DayOfWeek.MONDAY).minusWeeks(2).with(java.time.DayOfWeek.WEDNESDAY);
		studios.find("alpha").run(() -> {
			EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").addRehearsal("Act 1 run", rehearsal.toString(), "4:00 PM", "5:00 PM", "Studio A", "", new String[]{ "Clara" });
			return null;
		});
		LocalDate newOpening = opening.plusWeeks(52).plusDays(3);
		check(get("alpha", from + "/copy", desk).status() == 403 && post("alpha", from + "/copy", admin, csrf + "&name=" + enc("Spring Recital") + "&opening=" + enc(newOpening.format(StudentPages.DAY))).status() == 400,
			   "copying a production needs Productions, and a name not already used");
		Reply copied = post("alpha", from + "/copy", admin, csrf + "&name=" + enc("Spring Recital 2027") + "&opening=" + enc(newOpening.format(StudentPages.DAY)));
		Object[] result = studios.find("alpha").run(() -> {
			var all = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class);
			var old = all.getProduction("Spring Recital");
			var copy = all.getProduction("Spring Recital 2027");
			boolean uncast = copy.getAllRoles().stream().allMatch(r -> copy.getStudentsByRole(r).length == 0);
			var r = copy.getRehearsalsRegistry();
			LocalDate day = r.getOrderedIDs().isEmpty() ? null : LocalDate.parse(r.getMapForID(r.getOrderedIDs().getFirst()).get(DATE));
			return new Object[]{ copy.getAllRoles().equals(old.getAllRoles()), uncast, copy.getAllPerformances().isEmpty() && copy.getAllCasts().isEmpty(), day,
				   copy.getCostumeAssignments().getOrderedIDs().isEmpty() };
		});
		LocalDate moved = (LocalDate) result[3];
		check(copied.status() == 302 && (boolean) result[0] && (boolean) result[1] && (boolean) result[2] && (boolean) result[4], "the copy has the same roles, uncast, with no casts, performances or costumes");
		check(moved != null && moved.getDayOfWeek() == java.time.DayOfWeek.WEDNESDAY && java.time.temporal.ChronoUnit.WEEKS.between(moved.with(java.time.DayOfWeek.MONDAY), newOpening.with(java.time.DayOfWeek.MONDAY)) == 2,
			   "a rehearsal two weeks before opening, on a Wednesday, is copied to the Wednesday two weeks before the new opening: " + moved);
		check(CopyPages.moved(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 19), LocalDate.of(2027, 12, 18)).equals(LocalDate.of(2027, 12, 2))
			   && CopyPages.moved(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 19), LocalDate.of(2027, 12, 18)).equals(LocalDate.of(2027, 12, 20)), "rehearsals before and after opening keep their week and weekday");
		check(DatabaseCheck.count(database, "select count(*) from show_pieces where production = 'Spring Recital 2027'") == DatabaseCheck.count(database, "select count(*) from show_pieces where production = 'Spring Recital'")
			   && DatabaseCheck.count(database, "select count(*) from show_pieces where production = 'Spring Recital'") > 0
			   && DatabaseCheck.count(database, "select count(*) from piece_roles p join show_pieces s on s.id = p.piece_id where s.production = 'Spring Recital 2027'")
			   == DatabaseCheck.count(database, "select count(*) from piece_roles p join show_pieces s on s.id = p.piece_id where s.production = 'Spring Recital'"), "the show's running order and its pieces' roles are copied");

		String audition = studios.find("alpha").run(() -> {
			AuditionsRegistry a = EntityMapper.get(AuditionsRegistry.class);
			String id = a.createAudition("Company auditions", "01/10/2027", "Ms. Ruiz, Mr. Okafor");
			a.saveCategory(id, null, "Turns", "10");
			a.saveBand(id, "Turns", -1, "8", "10", "Clean doubles");
			return id;
		});
		Reply auditionCopy = post("alpha", "/auditions/" + audition + "/copy", admin, csrf + "&name=" + enc("Company auditions 2028") + "&date=01%2F10%2F2028");
		String copyId = auditionCopy.headers().firstValue("Location").orElse("").replace("/auditions/", "");
		boolean sameRubric = studios.find("alpha").run(() -> {
			AuditionsRegistry a = EntityMapper.get(AuditionsRegistry.class);
			return a.getOrderedIDs().contains(copyId) && a.rubric(copyId).equals(a.rubric(audition)) && a.judges(copyId).equals(a.judges(audition));
		});
		check(auditionCopy.status() == 302 && sameRubric && get("alpha", "/auditions/" + audition + "/copy", desk).status() == 403, "an audition is copied with its judges and rubric (Auditions only)");

		long show = DatabaseCheck.count(database, "select id from show_auditions where name = 'Spring auditions'");
		Reply showCopy = post("alpha", "/auditions/shows/" + show + "/copy", admin, csrf + "&name=" + enc("Spring auditions 2027") + "&production=" + enc("Spring Recital 2027") + "&date=");
		long newShow = DatabaseCheck.count(database, "select id from show_auditions where name = 'Spring auditions 2027'");
		check(showCopy.status() == 302 && DatabaseCheck.count(database, "select count(*) from show_auditions a, show_auditions b where a.id = " + show + " and b.id = " + newShow
			   + " and a.rubric = b.rubric and a.judges = b.judges") == 1 && DatabaseCheck.count(database, "select count(*) from audition_roles where audition_id = " + newShow)
			   == DatabaseCheck.count(database, "select count(*) from audition_roles where audition_id = " + show) && DatabaseCheck.count(database, "select count(*) from auditioners where audition_id = " + newShow) == 0,
			   "a show audition is copied for another show with its rubric, judges and role weights, and no dancers");

		int running = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class).getActiveClassIDs().size());
		LocalDate last = LocalDate.now().plusDays(60), first = last.plusDays(10);
		check(post("alpha", "/schedules/new-season", admin, csrf + "&last=" + enc(first.format(StudentPages.DAY)) + "&first=" + enc(last.format(StudentPages.DAY))).status() == 400
			   && post("alpha", "/schedules/new-season", desk, csrf + "&last=x&first=y").status() == 403, "a new season starts after the old one ends, and needs Schedules");
		post("alpha", "/schedules/new-season", admin, csrf + "&last=" + enc(last.format(StudentPages.DAY)) + "&first=" + enc(first.format(StudentPages.DAY)));
		int[] after = studios.find("alpha").run(() -> {
			var schedules = EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class);
			int ending = (int) schedules.getOrderedIDs().stream().filter(id -> last.toString().equals(String.valueOf((Object) schedules.getFieldValue(id, END_DATE)))).count();
			int inBreak = (int) schedules.getWeeklyClassesOn(last.plusDays(5)).size();
			return new int[]{ schedules.getActiveClassIDs().size(), ending, inBreak };
		});
		check(running > 0 && after[0] == running && after[1] == running && after[2] == 0, "a new season continues every running class from its first day, with no classes in the break");

	}

	/** Masterclasses: guest teachers, set-up, student sign-ups on the balance, outside dancers by card, the cap and waitlist, the guest's fee, the embed. */
	/** Parent links are emailed; each studio has its own time zone ("today") and currency, locked once money is on record. */
	private static void zoneAndCurrency ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie();
		long mailBefore = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		String parents = get("alpha", "/students/STUDENT-0003/parents", admin).body();
		Reply link = post("alpha", "/students/STUDENT-0003/parents/invite", admin, "csrf=" + enc(token(parents)) + "&email=" + enc("gran@alpha.test"));
		check(link.body().contains("Sign-in link emailed") && link.body().contains("/parent/invite/") && DatabaseCheck.count(database, "select count(*) from mail_outbox") == mailBefore + 1,
			   "a parent sign-in link is emailed by the studio and still shown once");

		long beta = DatabaseCheck.count(database, "select id from studios where subdomain = 'beta'");
		LocalDate server = LocalDate.now();
		String far = LocalDate.now(java.time.ZoneId.of("Pacific/Kiritimati")).equals(server) ? "Pacific/Pago_Pago" : "Pacific/Kiritimati"; // one of the two is always another day
		LocalDate there = LocalDate.now(java.time.ZoneId.of(far));
		DatabaseCheck.count(database, "with z as (update studios set time_zone = '" + far + "' where id = " + beta + " returning 1) select count(*) from z");
		Zones.forget(beta);
		LocalDate[] seen = studios.find("beta").run(() -> new LocalDate[]{ Core.Utilities.Chronos.today(),
			   ((java.sql.Date) Sql.rows((PostgresStore) studios.find("beta").store(), "select current_date").getFirst()[0]).toLocalDate() });
		String betaAdmin = signIn("beta", "director", "pw").cookie();
		check(!there.equals(server) && seen[0].equals(there) && seen[1].equals(there) && get("beta", "/settings/locale", betaAdmin).body().contains(there.format(StudentPages.DAY))
			   && studios.find("alpha").run(Core.Utilities.Chronos::today).equals(server), "a studio in another time zone has its own today, in the code and the database, and other studios keep theirs");
		String csrf = "csrf=" + enc(token(get("beta", "/settings/locale", betaAdmin).body()));
		check(post("beta", "/settings/locale", betaAdmin, csrf + "&zone=" + enc("Europe/London") + "&currency=" + enc("US dollar (USD)")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from studios where id = " + beta + " and time_zone = 'Europe/London'") == 1
			   && post("beta", "/settings/locale", betaAdmin, csrf + "&zone=" + enc("Mars/Olympus") + "&currency=" + enc("US dollar (USD)")).status() == 400, "the studio sets its time zone from the list");
		check(post("beta", "/settings/locale", betaAdmin, csrf + "&zone=" + enc("Europe/London") + "&currency=" + enc("Euro (EUR)")).status() == 400,
			   "the currency can't change once money is on record");
		DatabaseCheck.count(database, "with z as (update studios set currency = 'eur' where id = " + beta + " returning 1) select count(*) from z");
		Zones.forget(beta);
		boolean bank = studios.find("beta").run(() -> Payments.settings(database, beta).bank());
		String tuition = get("beta", "/students/STUDENT-0001/tuition", betaAdmin).body();
		check(tuition.contains("€") && !tuition.contains("$") && !bank, "amounts show in the studio's currency and style, and bank payments are off outside US dollars");
		DatabaseCheck.count(database, "with z as (update studios set currency = 'usd', time_zone = null where id = " + beta + " returning 1) select count(*) from z");
		Zones.forget(beta);

	}

	/** Money: a books account is renamed (not to another account's name). */
	private static void moneyEdits ( DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), csrf = "csrf=" + enc(token(get("alpha", "/books", admin).body()));
		post("alpha", "/books/accounts", admin, csrf + "&name=" + enc("Studio supplies") + "&kind=expense");
		long id = DatabaseCheck.count(database, "select max(id) from ledger_accounts where name = 'Studio supplies'");
		String taken = DatabaseCheck.count(database, "select count(*) from ledger_accounts where name = 'Bank'") > 0 ? "Bank" : "Studio supplies 2";
		if ( taken.equals("Studio supplies 2") ) post("alpha", "/books/accounts", admin, csrf + "&name=" + enc(taken) + "&kind=expense");
		check(post("alpha", "/books/accounts/" + id, admin, csrf + "&name=" + enc("Barre and floor supplies")).status() == 302 && get("alpha", "/books/accounts/" + id, admin).body().contains("Barre and floor supplies")
			   && post("alpha", "/books/accounts/" + id, admin, csrf + "&name=" + enc(taken)).status() != 302, "a books account is renamed, but not to another account's name");

	}

	/** Shows: production date, roles, casts and performances, empty productions deleted, costumes, auditions, and archiving events. */
	private static void showEdits ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		studios.find("alpha").run(() -> {
			var productions = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class);
			productions.createProduction("Spare Show", "06/01/2027");
			var p = productions.getProduction("Spare Show");
			p.addRole("Clara");
			p.addCast("Cast A");
			p.addPerformance("Matinee", java.time.LocalDateTime.of(2027, 6, 1, 14, 0));
			return null;
		});
		String show = "/productions/Spare%20Show", csrf = "csrf=" + enc(token(get("alpha", show, admin).body()));
		check(post("alpha", show + "/delete", admin, csrf).status() == 400 && post("alpha", show + "/roles/remove?role=Clara", desk, "csrf=" + enc(token(get("alpha", "/", desk).body()))).status() == 403,
			   "a production with roles can't be deleted, and changing it needs Productions");
		check(post("alpha", show + "/roles/rename?role=Clara", admin, csrf + "&name=" + enc("Clara Stahlbaum")).status() == 302 && get("alpha", show, admin).body().contains("Clara Stahlbaum")
			   && post("alpha", show + "/date", admin, csrf + "&date=" + enc("06/08/2027")).status() == 302, "a role is renamed and the production's date changes");
		check(post("alpha", show + "/roles/remove?role=" + enc("Clara Stahlbaum"), admin, csrf).status() == 302 && post("alpha", show + "/casts/remove?cast=" + enc("Cast A"), admin, csrf).status() == 302
			   && post("alpha", show + "/performances/remove?performance=Matinee", admin, csrf).status() == 302, "roles, casts and performances are removed");
		check(post("alpha", show + "/delete", admin, csrf).status() == 302 && get("alpha", show, admin).status() == 404, "an empty production is deleted");

		String type = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.PieceTypesRegistry.class).createType("Tutu test"));
		check(post("alpha", "/costumes/types/" + type + "/remove", admin, csrf).status() == 302 && !get("alpha", "/costumes", admin).body().contains("Tutu test")
			   && post("alpha", "/costumes/NO-SUCH/remove", admin, csrf).status() == 404, "an unused piece type is removed; an unknown costume isn't found");
		String audition = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class).createAudition("Spare audition", "07/01/2027", "Ms. Lind"));
		check(post("alpha", "/auditions/" + audition + "/delete", admin, csrf).status() == 302 && get("alpha", "/auditions/" + audition, admin).status() == 404, "an audition nobody is in is deleted");

		long sold = DatabaseCheck.count(database, "select max(event_id) from ticket_orders");
		check(post("alpha", "/tickets/" + sold + "/delete", admin, csrf).status() == 400 && post("alpha", "/tickets/" + sold + "/archive", admin, csrf).status() == 302
			   && get("alpha", "/tickets?archived=1", admin).body().contains("/tickets/" + sold + "\"") && !get("alpha", "/tickets", admin).body().contains("/tickets/" + sold + "\"")
			   && post("alpha", "/tickets/" + sold + "/unarchive", admin, csrf).status() == 302 && get("alpha", "/tickets", admin).body().contains("/tickets/" + sold + "\""),
			   "a ticketed show with orders is archived instead of deleted, and can be restored");
		long type1 = DatabaseCheck.count(database, "select max(id) from ticket_types where event_id = " + sold);
		check(post("alpha", "/tickets/" + sold + "/types/" + type1, admin, csrf + "&name=" + enc("Adult (renamed)") + "&price=21").status() == 302
			   && DatabaseCheck.count(database, "select price from ticket_types where id = " + type1) == 2100, "a ticket type's name and price are edited");
		long applied = DatabaseCheck.count(database, "select max(i.id) from intensives i where exists (select 1 from auditioners a where a.audition_id = i.audition_id)");
		check(post("alpha", "/intensives/" + applied + "/delete", admin, csrf).status() == 400 && post("alpha", "/intensives/" + applied + "/archive", admin, csrf).status() == 302
			   && get("alpha", "/intensives?archived=1", admin).body().contains("/intensives/" + applied + "\""), "an intensive with applications is archived");
		post("alpha", "/intensives", admin, csrf + "&name=" + enc("Spare intensive") + "&starts=" + enc("07/06/2027") + "&ends=" + enc("07/10/2027") + "&by=" + enc("Video or in person") + "&fee=0&price=0&deposit=0&details=");
		long spare = DatabaseCheck.count(database, "select max(id) from intensives where name = 'Spare intensive'");
		check(post("alpha", "/intensives/" + spare + "/delete", admin, csrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from intensives where id = " + spare) == 0, "an intensive nobody applied to is deleted");
		long tried = DatabaseCheck.count(database, "select max(s.id) from show_auditions s where s.production is not null and exists (select 1 from auditioners a where a.audition_id = s.id)");
		check(post("alpha", "/auditions/shows/" + tried + "/delete", admin, csrf).status() == 400 && post("alpha", "/auditions/shows/" + tried + "/archive", admin, csrf).status() == 302,
			   "a show audition with dancers is archived instead of deleted");

	}

	/** Classes: edit a class and a one-off, staff bookings, masterclass details, delete or archive, guests, meeting slots. */
	private static void classEdits ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String[] c = studios.find("alpha").run(() -> {
			var sc = EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class);
			String id = sc.getActiveClassIDs().getFirst();
			var m = sc.getMapForID(id);
			return new String[]{ id, m.get(NAME), m.get(LOCATION), m.get(TEACHER), m.get(DAYS_OF_THE_WEEK), m.get(LEVEL) == null ? "" : String.join(", ", m.get(LEVEL).split("\\|")) };
		});
		check(get("alpha", "/schedules/classes/" + c[0] + "/edit", desk).status() == 403, "editing a class needs Schedules");
		Reply edited = submit("alpha", "/schedules/classes/" + c[0] + "/edit", admin, Map.of("Days", c[4], "Times", "7:00 - 7:45 AM", "Studio", c[2], "Teacher", c[3], "Levels", c[5]));
		String newStart = studios.find("alpha").run(() -> { var sc = EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class);
			return sc.getActiveClassIDs().stream().map(sc::getMapForID).filter(m -> c[1].equals(m.get(NAME))).map(m -> m.get(START_TIME)).findFirst().orElse(""); });
		check(edited.status() == 302 && newStart.startsWith("07:00"), "a class's times are edited from today on (" + edited.status() + ", " + newStart + ") "
			   + Pattern.compile("class=\"error\"[^>]*>([^<]*)").matcher(edited.body()).results().map(m -> m.group(1)).toList() + " " + java.util.Arrays.toString(c));

		String day = LocalDate.now().plusDays(20).format(StudentPages.DAY);
		submit("alpha", "/schedules/one-off", admin, Map.of("Class Name", "Jazz workshop", "Date", day, "Times", "8:00 - 9:00 AM", "Studio", c[2], "Teacher", c[3], "Levels", c[5]));
		Matcher oneOff = Pattern.compile("/schedules/changes/([A-Z0-9-]+)/edit").matcher(get("alpha", "/schedules", admin).body());
		check(oneOff.find() && submit("alpha", "/schedules/changes/" + oneOff.group(1) + "/edit", admin, Map.of("Class Name", "Jazz workshop", "Date", day, "Times", "8:30 - 9:30 AM", "Studio", c[2],
			   "Teacher", c[3], "Levels", c[5])).status() == 302 && get("alpha", "/schedules", admin).body().contains("8:30"), "a one-off class is edited");
		check(post("alpha", "/schedules/rehearsals/remove?row=x", desk, "csrf=" + enc(token(get("alpha", "/", desk).body()))).status() == 403, "removing a rehearsal needs Schedules");

		Matcher student = Pattern.compile("<option value=\"([^\"]*STUDENT-0001)\"").matcher(get("alpha", "/bookings/new", desk).body());
		boolean found = student.find();
		Reply booked = found ? submit("alpha", "/bookings/new", desk, Map.of("Student", student.group(1).replace("&amp;", "&"), "Studio", c[2], "Date", LocalDate.now().plusDays(25).format(StudentPages.DAY),
			   "Time", "6:00 - 6:30 AM")) : null;
		check(found && booked.status() == 302 && get("alpha", "/bookings", desk).body().contains("6:00"), "staff with Bookings book a studio for a student, approved at once ("
			   + (booked == null ? "no option" : booked.status() + " " + Pattern.compile("class=\"error\"[^>]*>([^<]*)").matcher(booked.body()).results().map(m -> m.group(1)).toList()) + ")");

		String csrf = "csrf=" + enc(token(get("alpha", "/masterclasses", admin).body())), soon = LocalDate.now().plusDays(10).format(StudentPages.DAY);
		Reply made = post("alpha", "/masterclasses", admin, csrf + "&title=" + enc("Spare class") + "&day=" + enc(soon) + "&starts=" + enc("1:00 PM") + "&ends=" + enc("2:00 PM") + "&room=" + enc("No room")
			   + "&price=10&capacity=&guest=" + enc("No guest teacher") + "&fee=0");
		String spare = made.headers().firstValue("Location").orElse("");
		check(post("alpha", spare + "/details", admin, csrf + "&title=" + enc("Spare class, renamed") + "&day=" + enc(soon) + "&starts=" + enc("1:30 PM") + "&ends=" + enc("2:30 PM") + "&room=" + enc("No room")
			   + "&price=12&capacity=5&guest=" + enc("No guest teacher") + "&fee=0").status() == 302 && get("alpha", spare, admin).body().contains("Spare class, renamed"), "a masterclass's details are edited");
		check(post("alpha", spare + "/delete", admin, csrf).status() == 302 && get("alpha", spare, admin).status() == 404, "a masterclass nobody signed up for is deleted");
		long mara = DatabaseCheck.count(database, "select max(id) from masterclasses where title = 'Pointe with Mara'");
		check(post("alpha", "/masterclasses/" + mara + "/delete", admin, csrf).status() == 400 && post("alpha", "/masterclasses/" + mara + "/archive", admin, csrf).status() == 302
			   && !get("alpha", "/masterclasses", admin).body().contains("Pointe with Mara") && get("alpha", "/masterclasses?archived=1", admin).body().contains("Pointe with Mara"),
			   "a masterclass with sign-ups is archived instead of deleted, and kept in the archive");
		long guest = DatabaseCheck.count(database, "select max(id) from guest_teachers where name = 'Mara Lind'");
		post("alpha", "/masterclasses/guests", admin, csrf + "&name=" + enc("Temp Guest") + "&email=&bio=");
		long temp = DatabaseCheck.count(database, "select max(id) from guest_teachers where name = 'Temp Guest'");
		check(post("alpha", "/masterclasses/guests/" + guest + "/remove", admin, csrf).status() == 400 && post("alpha", "/masterclasses/guests/" + temp + "/remove", admin, csrf).status() == 302
			   && !get("alpha", "/masterclasses/guests", admin).body().contains("Temp Guest"), "a guest teacher is removed unless they teach a masterclass");

		String coach = signIn("alpha", "coach", "pw-coach").cookie();
		long slot = DatabaseCheck.count(database, "select max(id) from meeting_slots where account is null and starts > now()");
		check(post("alpha", "/meetings/slots/" + slot + "/edit", coach, "csrf=" + enc(token(get("alpha", "/meetings", coach).body())) + "&mode=Video&link=" + enc("https://meet.example/cora") + "&room=").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from meeting_slots where id = " + slot + " and mode = 'video'") == 1, "a meeting slot is edited");

	}

	/** Students and families: delete a mistaken student (archive one with history), split a family, edit and undo records. */
	private static void studentEdits ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), csrf = "csrf=" + enc(token(get("alpha", "/students", admin).body()));
		String typo = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).addStudent(Map.of(FIRST_NAME, "Typo", LAST_NAME, "Entry", DATE_OF_BIRTH, "2012-05-05")));
		Reply gone = post("alpha", "/students/" + typo + "/remove", admin, csrf);
		check(gone.body().contains("were deleted") && get("alpha", "/students/" + typo, admin).status() == 404, "a student with nothing on record is deleted");
		Reply kept = post("alpha", "/students/STUDENT-0002/remove", admin, csrf);
		boolean listed = studios.find("alpha").run(() -> Rosters.activeLevels().containsKey("STUDENT-0002"));
		boolean inactive = studios.find("alpha").run(() -> "INACTIVE".equals(String.valueOf((Object) EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent("STUDENT-0002").getFieldValue(ACTIVITY_STATUS))));
		check(!listed, "an archived student leaves rosters and the billed count");
		check(kept.body().contains("archived") && inactive && get("alpha", "/students/STUDENT-0002", admin).status() == 200, "a student with history is archived (marked Inactive) instead, with everything kept");
		studios.find("alpha").run(() -> { EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent("STUDENT-0002").saveField(ACTIVITY_STATUS, "ACTIVE", false); return null; });

		long family = studios.find("alpha").run(() -> Families.of((PostgresStore) studios.find("alpha").store(), "STUDENT-0001"));
		post("alpha", "/students/families/" + family + "/add?student=STUDENT-0002", admin, csrf);
		check(post("alpha", "/students/families/" + family + "/remove?student=STUDENT-0002", admin, csrf).status() == 302
			   && studios.find("alpha").run(() -> Families.of((PostgresStore) studios.find("alpha").store(), "STUDENT-0002")) != family, "a student is taken out of a family into one of their own");

		String attendance = "/students/STUDENT-0002/attendance", day = LocalDate.now().plusDays(90).format(StudentPages.DAY);
		post("alpha", "/students/STUDENT-0002/absences", admin, csrf + "&first=" + enc(day) + "&last=" + enc(day) + "&reason=" + enc("Dentist"));
		Matcher absence = Pattern.compile("/students/STUDENT-0002/absences/(\\d+)\"").matcher(get("alpha", attendance, admin).body());
		check(absence.find() && post("alpha", "/students/STUDENT-0002/absences/" + absence.group(1), admin, csrf + "&first=" + enc(day) + "&last=" + enc(day) + "&reason=" + enc("Orthodontist")).status() == 302
			   && get("alpha", attendance, admin).body().contains("Orthodontist"), "an excused absence is edited");

		String injuries = "/students/STUDENT-0002/injuries";
		post("alpha", injuries, admin, csrf + "&area=Wrist&started=" + enc(LocalDate.now().format(StudentPages.DAY)) + "&back=&what=" + enc("Typed on the wrong student") + "&modifications=x");
		Matcher injury = Pattern.compile(injuries + "/(\\d+)/remove").matcher(get("alpha", injuries, admin).body());
		check(injury.find() && post("alpha", injuries + "/" + injury.group(1) + "/remove", admin, csrf).status() == 302 && !get("alpha", injuries, admin).body().contains("wrong student"), "a mistaken injury record is deleted");

		String vera = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).findID("Vera Visitor", "2010-01-02"));
		long used = DatabaseCheck.count(database, "select max(id) from punch_cards where student = '" + vera + "' and used > 0");
		String tuition = get("alpha", "/students/" + vera + "/tuition", admin).body();
		check(post("alpha", "/students/" + vera + "/punch-cards/" + used + "/undo", admin, csrf).status() == 400, "a used punch card's sale can't be undone");
		Matcher label = Pattern.compile("value=\"(One class[^\"]*)\"").matcher(tuition);
		double before = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance(vera));
		check(label.find(), "a punch card is on sale");
		post("alpha", "/students/" + vera + "/punch-cards", admin, csrf + "&card=" + enc(label.group(1).replace("&amp;", "&")));
		long fresh = DatabaseCheck.count(database, "select max(id) from punch_cards where student = '" + vera + "'");
		check(post("alpha", "/students/" + vera + "/punch-cards/" + fresh + "/undo", admin, csrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from punch_cards where id = " + fresh) == 0
			   && Math.abs(studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance(vera)) - before) < 0.005, "an unused punch card's sale is undone and its price credited back");

		long term = DatabaseCheck.count(database, "select max(id) from terms where name = 'Fall test'");
		String abby = signInParent("alpha", "abby@alpha.test", "abby-long-password");
		check(post("alpha", "/report-cards/" + term + "/STUDENT-0002/unpublish", admin, csrf).status() == 302 && get("alpha", "/parent/children/STUDENT-0002/report-cards/" + term, abby).status() == 404,
			   "a published report card is taken back from the family");

	}

	/** Settings edits and removals: refused while in use, done when not; terms, punch card types and skills can be edited. */
	private static void setupEdits ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String[] made = studios.find("alpha").run(() -> new String[]{ EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class).createLevel("Level Z test", 2, 2),
			   EntityMapper.get(Entities.TopLevelEntities.StudiosRegistry.class).createStudio("Studio Z"), EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).createTeacher("Tess", "Old"),
			   EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class).getLevelID("Level 1") });
		String csrf = "csrf=" + enc(token(get("alpha", "/settings", admin).body()));
		check(post("alpha", "/settings/levels/" + made[3] + "/remove?name=" + enc("Level 1"), admin, csrf).status() == 400
			   && post("alpha", "/settings/levels/" + made[0] + "/remove?name=" + enc("Level Z test"), desk, "csrf=" + enc(token(get("alpha", "/", desk).body()))).status() == 403,
			   "a level with students can't be removed, and removing needs Schedules");
		check(post("alpha", "/settings/levels/" + made[0] + "/up?name=" + enc("Level Z test"), admin, csrf).status() == 302
			   && post("alpha", "/settings/levels/" + made[0] + "/remove?name=" + enc("Not this level"), admin, csrf).status() == 400, "a button whose level no longer matches (a page opened before a change) is refused");
		String moved = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class).getLevelID("Level Z test"));
		check(post("alpha", "/settings/levels/" + moved + "/remove?name=" + enc("Level Z test"), admin, csrf).status() == 302 && !get("alpha", "/settings", admin).body().contains("Level Z test"),
			   "an unused level moves and is removed");
		check(post("alpha", "/settings/studios/" + made[1] + "/remove", admin, csrf).status() == 302 && !get("alpha", "/settings", admin).body().contains("Studio Z"), "an unused studio is removed");
		check(post("alpha", "/settings/teachers/" + made[2], admin, csrf + "&first=Tess&last=New&email=" + enc("tess@studio.test")).status() == 302 && get("alpha", "/settings", admin).body().contains("Tess New")
			   && post("alpha", "/settings/teachers/" + made[2], admin, csrf + "&first=&last=x&email=").status() == 400, "a teacher's name and email are edited");
		check(post("alpha", "/settings/teachers/" + made[2] + "/remove", admin, csrf).status() == 302 && !get("alpha", "/settings", admin).body().contains("Tess New"), "a teacher with no running classes is removed");
		String self = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getAdminID("director")),
			   planner = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getAdminID("planner")),
			   teacherRole = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).roleOf(EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getAdminID("teacher")));
		check(post("alpha", "/settings/admins/" + self + "/remove", admin, csrf).status() == 400 && post("alpha", "/settings/admins/" + planner + "/remove", admin, csrf).status() == 302
			   && signIn("alpha", "planner", "pw-planner").status() != 302, "an admin is removed (never yourself) and can't sign in again");
		check(post("alpha", "/settings/roles/" + teacherRole + "/remove", admin, csrf).status() == 400, "a role someone has can't be removed");
		String ranks = "csrf=" + enc(token(get("alpha", "/settings/ranks", admin).body()));
		check(post("alpha", "/settings/ranks", admin, ranks + "&name=Soloist").status() == 302 && get("alpha", "/settings/ranks", admin).body().contains("Soloist"), "company ranks are listed and added");
		Matcher rank = Pattern.compile("/settings/ranks/([A-Z0-9-]+)/remove\\?name=Soloist").matcher(get("alpha", "/settings/ranks", admin).body());
		String last = rank.find() ? rank.group(1) : null;
		check(last != null && post("alpha", "/settings/ranks/" + last + "/remove?name=Soloist", admin, ranks).status() == 302 && !get("alpha", "/settings/ranks", admin).body().contains("Soloist"), "a rank nobody holds is removed");
		long term = DatabaseCheck.count(database, "select max(id) from terms where name = 'Fall test'");
		String terms = "csrf=" + enc(token(get("alpha", "/settings/terms", admin).body())), today = LocalDate.now().format(StudentPages.DAY);
		check(post("alpha", "/settings/terms/" + term, admin, terms + "&name=" + enc("Fall test") + "&first=" + enc(LocalDate.now().minusDays(40).format(StudentPages.DAY)) + "&last=" + enc(LocalDate.now().plusDays(70).format(StudentPages.DAY))).status() == 302
			   && post("alpha", "/settings/terms/" + term, admin, terms + "&name=x&first=" + enc(today) + "&last=soon").status() == 400, "a term's name and dates are edited");
		long type = DatabaseCheck.count(database, "select max(id) from punch_card_types where name = 'Ten classes'");
		check(post("alpha", "/tuition/punch-cards/" + type, admin, terms + "&name=" + enc("Ten classes") + "&classes=10&price=140&days=60").status() == 302
			   && DatabaseCheck.count(database, "select price from punch_card_types where id = " + type) == 14000, "a punch card type's price is edited (cards already sold keep theirs)");
		String skills = "/report-cards/skills?level=" + enc("Level 1");
		check(post("alpha", "/report-cards/skills/up?level=" + enc("Level 1") + "&skill=Musicality", admin, terms).status() == 302
			   && post("alpha", "/report-cards/skills/rename?level=" + enc("Level 1") + "&skill=Musicality", admin, terms + "&name=Musicianship").status() == 302
			   && get("alpha", skills, admin).body().indexOf("Musicianship") < get("alpha", skills, admin).body().indexOf("Turnout")
			   && DatabaseCheck.count(database, "select count(*) from report_grades where skill = 'Musicianship'") == 1, "report card skills move and are renamed, grades included");

	}

	/** Reporting messages: families report staff messages, staff report families', the director reviews and can pause an account. */
	private static void messageReports ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String nia = signInParent("alpha", "nia@alpha.test", "nia-long-password"), page = get("alpha", "/parent/messages", nia).body();
		String account = studios.find("alpha").run(() -> ParentPages.parents().find("nia@alpha.test")), omar = studios.find("alpha").run(() -> ParentPages.parents().find("omar@alpha.test"));
		long niaReply = DatabaseCheck.count(database, "select max(id) from messages where not from_staff and account = '" + account + "'");
		long omarMessage = DatabaseCheck.count(database, "select max(id) from messages where from_staff and account = '" + omar + "'");
		Matcher link = Pattern.compile("/parent/messages/report/(\\d+)").matcher(page);
		String csrf = "csrf=" + enc(token(page));
		check(link.find() && get("alpha", "/parent/messages/report/" + link.group(1), nia).status() == 200
			   && post("alpha", "/parent/messages/report/" + link.group(1), nia, csrf + "&reason=" + enc("This felt unkind")).status() == 302
			   && get("alpha", "/parent/messages", nia).body().contains("Reported"), "a family reports a staff message, which shows as reported");
		check(post("alpha", "/parent/messages/report/" + niaReply, nia, csrf + "&reason=x").status() == 404 && post("alpha", "/parent/messages/report/" + omarMessage, nia, csrf + "&reason=x").status() == 404,
			   "a family can only report the studio's messages in its own conversation");
		String acsrf = "csrf=" + enc(token(get("alpha", "/messages/" + account, admin).body()));
		check(post("alpha", "/messages/" + account + "/report/" + niaReply, admin, acsrf + "&reason=" + enc("Rude language")).status() == 302
			   && post("alpha", "/messages/" + account + "/report/" + niaReply, desk, "csrf=" + enc(token(get("alpha", "/", desk).body())) + "&reason=x").status() == 403,
			   "staff with Messages report a family's message; others can't");
		check(get("alpha", "/", admin).body().contains("2 reported messages to review") && get("alpha", "/messages/reports", admin).body().contains("Rude language")
			   && get("alpha", "/messages/reports", coach).status() == 403, "reports go to the director (top role) only");
		check(DatabaseCheck.count(database, "select count(*) from message_reports where position(convert_to('unkind', 'UTF8') in reason) > 0") == 0, "report reasons are sealed");
		Matcher review = Pattern.compile("/messages/reports/(\\d+)\"").matcher(get("alpha", "/messages/reports", admin).body());
		while ( review.find() ) post("alpha", "/messages/reports/" + review.group(1), admin, acsrf + "&note=" + enc("Talked with both"));
		check(!get("alpha", "/", admin).body().contains("reported message"), "the director marks reports reviewed");
		check(post("alpha", "/messages/" + account + "/pause", admin, acsrf + "&reason=" + enc("Repeated abuse")).status() == 302 && get("alpha", "/parent/messages", nia).body().contains("Messaging with the studio is paused")
			   && post("alpha", "/parent/messages", nia, csrf + "&body=" + enc("Hello?")).status() == 403, "the director pauses an account: the family reads but can't send");
		check(post("alpha", "/messages/" + account + "/resume", admin, acsrf).status() == 302 && post("alpha", "/parent/messages", nia, csrf + "&body=" + enc("Thanks")).status() == 302, "resuming lets the family write again");

	}

	/** Meetings: teachers open slots, families book one for their child, either side cancels up to a day before, with emails. */
	private static void meetings ( StudioDirectory studios, DataSource database ) throws Exception {

		String coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		LocalDate day = LocalDate.now().plusDays(3);
		String csrf = "csrf=" + enc(token(get("alpha", "/meetings", coach).body())), open = csrf + "&first=" + enc(day.format(StudentPages.DAY)) + "&from=" + enc("4:00 PM") + "&to=" + enc("5:00 PM")
			   + "&minutes=15&mode=" + enc("In person") + "&room=" + enc("No room");
		check(get("alpha", "/meetings", desk).status() == 403 && post("alpha", "/meetings/slots", coach, open).status() == 302 && post("alpha", "/meetings/slots", coach, open).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from meeting_slots where account is null") == 4, "a teacher opens slots (opening the same times again adds nothing); others can't");
		String abby = signInParent("alpha", "abby@alpha.test", "abby-long-password"), nia = signInParent("alpha", "nia@alpha.test", "nia-long-password");
		Matcher book = Pattern.compile("/parent/meetings/(\\d+)\"").matcher(get("alpha", "/parent/meetings", abby).body());
		check(book.find() && get("alpha", "/parent/meetings", abby).body().contains("Cora Lind"), "families see the teachers' open times");
		String slot = "/parent/meetings/" + book.group(1), abbyCsrf = "csrf=" + enc(token(get("alpha", slot, abby).body())), niaCsrf = "csrf=" + enc(token(get("alpha", slot, nia).body()));
		check(post("alpha", slot, abby, abbyCsrf + "&student=" + enc("x · STUDENT-0001") + "&note=x").status() == 404
			   && post("alpha", slot, abby, abbyCsrf + "&student=" + enc("x · STUDENT-0002") + "&note=" + enc("Talk about pointe readiness")).status() == 302
			   && post("alpha", slot, nia, niaCsrf + "&student=" + enc("x · STUDENT-0001")).status() == 409, "a family books a time for its own child, and nobody else can take it");
		check(get("alpha", "/meetings", coach).body().contains("Talk about pointe readiness") && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'meeting:" + book.group(1) + ":booked%'") >= 1,
			   "the teacher sees the booking and its note, and the family is emailed");
		studios.find("alpha").run(() -> { Meetings.remind(studios, day.minusDays(1), key -> "https://" + key + ".test"); return null; });
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'meeting:" + book.group(1) + ":reminder:%'") >= 1, "the day before, both are reminded");
		check(post("alpha", slot + "/cancel", abby, abbyCsrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from meeting_slots where id = " + book.group(1) + " and account is null") == 1,
			   "the family cancels, and the time opens again");
		post("alpha", slot, abby, abbyCsrf + "&student=" + enc("x · STUDENT-0002"));
		DatabaseCheck.count(database, "with soon as (update meeting_slots set starts = now() + interval '2 hours' where id = " + book.group(1) + " returning 1) select count(*) from soon");
		check(post("alpha", slot + "/cancel", abby, abbyCsrf).status() == 400 && post("alpha", "/meetings/slots/" + book.group(1) + "/cancel", coach, csrf).status() == 400,
			   "within 24 hours neither side can cancel");

	}

	/** Report cards: skills per level, teachers write, Students publish a level, families read it and get a PDF and one email. */
	private static void reportCards ( DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		long term = DatabaseCheck.count(database, "select max(id) from terms where name = 'Fall test'");
		String skills = "/report-cards/skills?level=" + enc("Level 1"), csrf = "csrf=" + enc(token(get("alpha", skills, admin).body()));
		post("alpha", skills, admin, csrf + "&skill=Turnout");
		post("alpha", skills, admin, csrf + "&skill=Musicality");
		check(get("alpha", "/report-cards", desk).status() == 403 && get("alpha", "/report-cards", coach).body().contains("Bea") && get("alpha", skills, coach).status() == 403,
			   "report cards: teacher roles write them, only Students lists the skills, and others can't open them");
		String card = "/report-cards/" + term + "/STUDENT-0002", coachCsrf = "csrf=" + enc(token(get("alpha", card, coach).body()));
		check(post("alpha", card, coach, coachCsrf + "&g0=4&g1=5&recommendation=" + enc("Level 1") + "&comment=" + enc("Lovely progress on pirouettes")).status() == 302
			   && get("alpha", "/report-cards?level=" + enc("Level 1"), coach).body().contains("Draft"), "a teacher writes a report card, still a draft");
		String abby = signInParent("alpha", "abby@alpha.test", "abby-long-password"), portal = "/parent/children/STUDENT-0002/report-cards/" + term;
		check(get("alpha", portal, abby).status() == 404 && post("alpha", "/report-cards/" + term + "/publish?level=" + enc("Level 1"), coach, coachCsrf).status() == 403,
			   "families don't see a draft, and only Students publishes");
		check(post("alpha", "/report-cards/" + term + "/publish?level=" + enc("Level 1"), admin, csrf).status() == 302, "staff publish a level");
		String read = get("alpha", portal, abby).body();
		check(read.contains("Lovely progress on pirouettes") && read.contains("4 of 5") && read.contains("Compliance") && get("alpha", portal + "?as=pdf", abby).body().startsWith("%PDF")
			   && get("alpha", "/report-cards/" + term + "/print?level=" + enc("Level 1"), admin).body().startsWith("%PDF"), "the family reads the published card with its attendance, and downloads it as a PDF; staff print the level");
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'report:%'") >= 1 && DatabaseCheck.count(database, "select count(*) from promotion_reviews where student_id = 'STUDENT-0002'") == 1
			   && DatabaseCheck.count(database, "select count(*) from report_cards where position(convert_to('pirouettes', 'UTF8') in comment) > 0") == 0,
			   "publishing emails the family and puts a recommended student up for promotion review; the comment is sealed");
		String child = get("alpha", "/parent/children/STUDENT-0002", abby).body(), level = get("alpha", "/report-cards?level=" + enc("Level 1") + "&term=" + term, coach).body();
		check(child.contains("Classes taken") && child.contains("Report card progress") && child.contains("90%"), "the family sees charts of the dancer's classes and report card progress");
		String chart = level.contains("Skills in Level 1") ? level.substring(level.indexOf("Skills in Level 1")) : "";
		check(chart.indexOf("Turnout") >= 0 && chart.indexOf("Turnout") < chart.indexOf("Musicality"), "teachers see each skill's average for the level, weakest first");

	}

	/** Punch cards: card types, a short-stay dancer, a card sold to the balance, one punch per check-in, the drop-in price after. */
	private static void punchCards ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/tuition/punch-cards", admin).body()));
		check(get("alpha", "/tuition/punch-cards", desk).status() == 403 && post("alpha", "/tuition/punch-cards", admin, csrf + "&name=" + enc("Ten classes") + "&classes=10&price=150&days=60").status() == 302
			   && post("alpha", "/tuition/punch-cards", admin, csrf + "&name=" + enc("One class") + "&classes=1&price=20&days=30").status() == 302
			   && post("alpha", "/tuition/punch-cards", admin, csrf + "&name=x&classes=0&price=5&days=10").status() == 400, "Finances set up punch cards (with real numbers)");
		Reply added = post("alpha", "/students/short-stay", admin, csrf + "&first=Vera&last=Visitor&born=" + enc("01/02/2010") + "&level=" + enc("Level 1") + "&contact=" + enc("Ines Visitor") + "&phone=" + enc("801-555-0199"));
		Matcher id = Pattern.compile("/students/(STUDENT-\\d+)/tuition").matcher(added.headers().firstValue("Location").orElse(""));
		check(added.status() == 302 && id.find() && post("alpha", "/students/short-stay", admin, csrf + "&first=Vera&last=Visitor&born=" + enc("01/02/2010") + "&level=" + enc("Level 1")
			   + "&contact=x&phone=" + enc("801-555-0199")).status() == 400, "a short-stay dancer is added with just the essentials, once");
		String vera = id.group(1);
		java.util.function.Supplier<Double> checkIn = () -> { try { return studios.find("alpha").run(() -> TuitionPricing.checkInPrice(vera, "Ballet 1", LocalDate.now())); } catch ( Exception e ) { throw new RuntimeException(e); } };
		double dropIn = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).classPrice());
		check(checkIn.get() == dropIn && get("alpha", "/", admin).body().contains("1 punch card used up"), "on the punch-card plan with no card, a check-in costs the drop-in price and Today says so");
		String tuition = get("alpha", "/students/" + vera + "/tuition", admin).body();
		Matcher label = Pattern.compile("value=\"(One class[^\"]*)\"").matcher(tuition);
		check(label.find() && post("alpha", "/students/" + vera + "/punch-cards", admin, "csrf=" + enc(token(tuition)) + "&card=" + enc(label.group(1).replace("&amp;", "&"))).status() == 302
			   && Math.abs(studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance(vera)) + 20) < 0.005
			   && !get("alpha", "/", admin).body().contains("punch card used up"), "a card sold on the tuition page is charged to the family");
		check(checkIn.get() == 0 && checkIn.get() == dropIn && get("alpha", "/students/" + vera + "/tuition", admin).body().contains("1 of 1 used"), "each check-in uses one punch; with none left it costs the drop-in price");
		long card = DatabaseCheck.count(database, "select max(id) from punch_cards where student = '" + vera + "'");
		check(post("alpha", "/students/" + vera + "/punch-cards/" + card + "/extend?days=30", admin, "csrf=" + enc(token(tuition))).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from punch_cards where id = " + card + " and expires >= current_date + 30") == 1, "staff can extend a card");

	}

	/** Terms set in Settings; strikes count per term, flag the student at the limit, and families see them with their reasons. */
	private static void termsAndStrikes ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy");
		String csrf = "csrf=" + enc(token(get("alpha", "/settings/terms", admin).body())), from = LocalDate.now().minusDays(30).format(f), to = LocalDate.now().plusDays(60).format(f);
		check(get("alpha", "/settings/terms", desk).status() == 403 && post("alpha", "/settings/terms", admin, csrf + "&name=" + enc("Fall test") + "&first=" + enc(from) + "&last=" + enc(to)).status() == 302
			   && post("alpha", "/settings/terms", admin, csrf + "&name=" + enc("Overlap") + "&first=" + enc(to) + "&last=" + enc(to)).status() == 400
			   && post("alpha", "/settings/terms", admin, csrf + "&name=" + enc("fall TEST") + "&first=" + enc("01/01/2030") + "&last=" + enc("02/01/2030")).status() == 400,
			   "terms are set in Settings, and can't overlap or share a name");
		post("alpha", "/settings/strikes", admin, csrf + "&threshold=2&reasons=" + enc("Late, Missing dress code, No-show"));
		String page = "/students/STUDENT-0002/strikes", coachCsrf = "csrf=" + enc(token(get("alpha", page, coach).body()));
		check(post("alpha", page, desk, "csrf=" + enc(token(get("alpha", "/", desk).body())) + "&reason=Late").status() == 403
			   && post("alpha", page, coach, coachCsrf + "&reason=Late&note=" + enc("Third time this month")).status() == 302
			   && post("alpha", page, coach, coachCsrf + "&reason=" + enc("Not a reason")).status() == 400, "a teacher gives a strike with one of the studio's reasons; others can't");
		String abby = signInParent("alpha", "abby@alpha.test", "abby-long-password"), portal = get("alpha", "/parent/children/STUDENT-0002", abby).body();
		check(portal.contains("Strikes this term") && portal.contains("Late") && !portal.contains("Third time this month"), "the family sees the strike and its reason, not the staff note");
		post("alpha", page, coach, coachCsrf + "&reason=" + enc("No-show"));
		check(get("alpha", "/students/STUDENT-0002", admin).body().contains("Strikes: at the limit") && get("alpha", "/", admin).body().contains("1 student at the strike limit")
			   && get("alpha", "/students/strikes", admin).body().contains("Fall test"), "at the limit the student is flagged on their profile and on Today");
		Matcher remove = Pattern.compile(page + "/(\\d+)/remove").matcher(get("alpha", page, admin).body());
		check(remove.find() && get("alpha", page + "/" + remove.group(1) + "/remove", coach).status() == 403
			   && post("alpha", page + "/" + remove.group(1) + "/remove", admin, csrf + "&why=" + enc("Excused by the director")).status() == 302
			   && get("alpha", "/students/STUDENT-0002/log", admin).body().contains("Excused by the director") && !get("alpha", "/", admin).body().contains("strike limit"),
			   "staff with Students remove a strike with a reason that stays in the log");
		DatabaseCheck.count(database, "with moved as (update strikes set given_at = now() - interval '200 days' where student = 'STUDENT-0002' and removed_at is null returning 1) select count(*) from moved");
		check(!get("alpha", "/students/STUDENT-0002", admin).body().contains("Strikes: at the limit") && get("alpha", "/students/STUDENT-0002", admin).body().contains("None this term"),
			   "strikes from before the term don't count: each term starts at zero");

	}

	/** Injuries: the Injuries permission records them; teacher roles read them on the profile and roster; nobody else sees them. */
	private static void injuries ( StudioDirectory studios, DataSource database ) throws Exception {

		String classId = studios.find("alpha").run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			String pt = roles.createRole("Physical therapist"), coach = roles.createRole("Class teacher"), door = roles.createRole("Door");
			roles.editRole(pt, "Physical therapist", Map.of(PERM_INJURIES, true), false);
			roles.editRole(coach, "Class teacher", Map.of(PERM_ATTENDANCE, true), true);
			roles.editRole(door, "Door", Map.of(PERM_ATTENDANCE, true), false);
			admins.update(admins.createAdmin("door", "pw-door"), door, true, "", "");
			admins.update(admins.createAdmin("pt", "pw-pt"), pt, true, "", "");
			admins.update(admins.createAdmin("coach", "pw-coach"), coach, true, "Cora", "Lind");
			List<Rosters.SchoolClass> mine = Rosters.classesOf((PostgresStore) studios.find("alpha").store(), "STUDENT-0001");
			return mine.isEmpty() ? null : mine.getFirst().id();
		});
		String pt = signIn("alpha", "pt", "pw-pt").cookie(), coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String page = "/students/STUDENT-0001/injuries", csrf = "csrf=" + enc(token(get("alpha", page, pt).body()));
		check(get("alpha", "/students/injuries", desk).status() == 403 && get("alpha", "/students/injuries", coach).status() == 200
			   && post("alpha", page, coach, "csrf=" + enc(token(get("alpha", page, coach).body())) + "&area=x").status() == 403,
			   "injuries: teacher roles read them, only the Injuries permission records them, and others can't see them");
		String today = LocalDate.now().format(StudentPages.DAY);
		check(post("alpha", page, pt, csrf + "&area=" + enc("Left ankle") + "&started=" + enc(today) + "&back=&what=" + enc("Rolled it landing a jump") + "&modifications=" + enc("No jumps, barre only")).status() == 302
			   && post("alpha", page, pt, csrf + "&area=x&started=soon&what=x&modifications=x").status() == 400, "the Injuries permission records an injury (with a real date)");
		check(get("alpha", "/students/STUDENT-0001", coach).body().contains("No jumps, barre only") && !get("alpha", "/students/STUDENT-0001", desk).body().contains("No jumps")
			   && get("alpha", "/students/injuries", coach).body().contains("Left ankle"), "teachers see the modifications on the profile and the Injuries list; others don't");
		if ( classId != null ) {
			String roster = get("alpha", "/schedules/classes/" + classId + "/roster", coach).body();
			check(roster.contains("On modifications") && roster.contains("No jumps, barre only"), "the class roster tags the student and lists the modifications");
			String door = signIn("alpha", "door", "pw-door").cookie(), called = "", hidden = "";
			for ( int back = 0; back <= 7 && called.isEmpty(); back++ ) {
				String roll = "/roll-call/" + LocalDate.now().minusDays(back) + "/" + classId;
				if ( get("alpha", roll, coach).status() != 200 ) continue; // it didn't meet that day
				called = get("alpha", roll, coach).body();
				hidden = get("alpha", roll, door).body();
			}
			check(called.contains("Left ankle: No jumps, barre only") && hidden.contains("STUDENT-0001") && !hidden.contains("No jumps"),
				   "roll call shows the modifications on the student's row to teachers, not to others who take attendance");
		}
		check(DatabaseCheck.count(database, "select count(*) from injuries where position(convert_to('barre only', 'UTF8') in modifications) > 0") == 0, "injury details are sealed in the database");
		Matcher edit = Pattern.compile(page + "/(\\d+)/edit").matcher(get("alpha", page, pt).body());
		check(edit.find(), "the injury can be edited");
		post("alpha", page + "/" + edit.group(1), pt, csrf + "&area=" + enc("Left ankle") + "&started=" + enc(today) + "&back=&what=" + enc("Rolled it") + "&modifications=" + enc("Barre and floor work only"));
		check(get("alpha", "/students/STUDENT-0001", coach).body().contains("Barre and floor work only"), "an edit shows at once");
		check(post("alpha", page + "/" + edit.group(1) + "/clear", pt, csrf).status() == 302 && !get("alpha", "/students/injuries", coach).body().contains("Left ankle")
			   && !get("alpha", "/students/STUDENT-0001", coach).body().contains("Barre and floor"), "once cleared, teachers stop seeing the modifications");

	}

	/** Missed classes: required but not taken, week by week, from the day a student joined, never days still ahead. */
	private static void missedClasses ( StudioDirectory studios ) throws Exception {

		double[] m = studios.find("alpha").run(() -> {
			var none = List.<Entities.TopLevelEntities.AttendanceRegistry.Visit>of(); // Bea (Level 1: two classes a week) joined January 1, 2024
			return new double[]{ Entities.TopLevelEntities.AttendanceRegistry.missedOverRange(LocalDate.of(2024, 3, 4), LocalDate.of(2024, 3, 10), "STUDENT-0002", none),
				   Entities.TopLevelEntities.AttendanceRegistry.missedOverRange(LocalDate.of(2024, 3, 4), LocalDate.of(2024, 3, 17), "STUDENT-0002", none),
				   Entities.TopLevelEntities.AttendanceRegistry.missedOverRange(LocalDate.of(2023, 12, 4), LocalDate.of(2023, 12, 10), "STUDENT-0002", none),
				   Entities.TopLevelEntities.AttendanceRegistry.missedOverRange(LocalDate.now().plusDays(1), LocalDate.now().plusDays(30), "STUDENT-0002", none),
				   Entities.TopLevelEntities.AttendanceRegistry.getComplianceScoreOverRange(LocalDate.of(2023, 12, 4), LocalDate.of(2023, 12, 10), "STUDENT-0002", none) };
		});
		check(Math.abs(m[0] - 2) < 1e-9 && Math.abs(m[1] - 4) < 1e-9, "a week with no classes misses what the level requires, and two weeks miss twice that (" + m[0] + ", " + m[1] + ")");
		check(m[2] == 0 && m[4] == 100 && m[3] == 0, "weeks before a student joined, and days still ahead, aren't missed (and don't lower compliance) (" + m[2] + ", " + m[3] + ", " + m[4] + ")");
		String stats = get("alpha", "/stats?by=year&at=2024-06-01", signIn("alpha", "director", "pw").cookie()).body();
		check(stats.contains("Missed classes") && stats.contains("Most missed this year"), "the Stats page shows missed classes by level and who missed the most");

	}

	/** Excused absences: families ask, staff with Attendance decide; approved days don't count against compliance. */
	private static void absences ( StudioDirectory studios ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		check(get("alpha", "/students/absences", admin).status() == 200 && get("alpha", "/students/absences", desk).status() == 403, "excused absences need the Attendance permission");
		String abby = invite("alpha", admin, "STUDENT-0002", "abby@alpha.test", "Abby Ruiz", "abby-long-password");
		LocalDate from = LocalDate.now().plusDays(40), to = from.plusDays(13);
		String day = "MM/dd/yyyy", portal = "/parent/children/STUDENT-0002/absences", pcsrf = "csrf=" + enc(token(get("alpha", portal, abby).body()));
		java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern(day);
		check(post("alpha", portal, abby, pcsrf + "&first=" + enc(from.format(f)) + "&last=" + enc(to.format(f)) + "&reason=" + enc("Family wedding")).status() == 302
			   && post("alpha", "/parent/children/STUDENT-0001/absences", abby, pcsrf + "&first=" + enc(from.format(f)) + "&last=" + enc(to.format(f)) + "&reason=x").status() == 404
			   && post("alpha", portal, abby, pcsrf + "&first=" + enc(to.format(f)) + "&last=" + enc(from.format(f)) + "&reason=x").status() == 400,
			   "a family asks to excuse its own child's absence (not another family's), with real dates");
		java.util.function.Supplier<Double> score = () -> { try { return studios.find("alpha").run(() -> Entities.TopLevelEntities.AttendanceRegistry.getComplianceScoreOverRange(from, to, "STUDENT-0002")); } catch ( Exception e ) { throw new RuntimeException(e); } };
		double asked = score.get();
		String list = get("alpha", "/students/absences", admin).body();
		check(asked == 0 && list.contains("Family wedding") && get("alpha", "/", admin).body().contains("1 absence request to decide"), "a request waits for staff and changes nothing yet");
		Matcher approve = Pattern.compile("/students/absences/(\\d+)/approve").matcher(list);
		check(approve.find() && post("alpha", "/students/absences/" + approve.group(1) + "/approve", admin, "csrf=" + enc(token(list))).status() == 302 && score.get() == 100
			   && get("alpha", portal, abby).body().contains("Excused"), "once approved, those days don't count against compliance, and the family sees it's excused");
		String attendance = get("alpha", "/students/STUDENT-0002/attendance", admin).body();
		check(post("alpha", "/students/STUDENT-0002/absences", admin, "csrf=" + enc(token(attendance)) + "&first=" + enc(to.plusDays(1).format(f)) + "&last=" + enc(to.plusDays(1).format(f)) + "&reason=" + enc("Recital rest day")).status() == 302
			   && get("alpha", portal, abby).body().contains("Recital rest day"), "staff excuse a day themselves from the attendance page");
		Matcher remove = Pattern.compile("/students/STUDENT-0002/absences/(\\d+)/remove").matcher(get("alpha", "/students/STUDENT-0002/attendance", admin).body());
		while ( remove.find() ) post("alpha", "/students/STUDENT-0002/absences/" + remove.group(1) + "/remove", admin, "csrf=" + enc(token(attendance)));
		check(score.get() == 0 && !get("alpha", portal, abby).body().contains("Family wedding"), "removing an absence makes those days count again");

	}

	/** Days on medical leave aren't required, so leave doesn't lower the compliance score. */
	private static void medicalLeave ( StudioDirectory studios ) throws Exception {

		LocalDate from = LocalDate.now().plusDays(10), to = from.plusDays(27); // weeks with no check-ins yet
		double[] scores = studios.find("alpha").run(() -> {
			var bea = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent("STUDENT-0002");
			double before = Entities.TopLevelEntities.AttendanceRegistry.getComplianceScoreOverRange(from, to, "STUDENT-0002");
			String leave = "PROFILEDATA " + from.minusDays(3) + ": Status Changed to MEDICAL LEAVE", back = "PROFILEDATA " + from.plusDays(14) + ": Status Changed to ACTIVE";
			bea.addLog(leave);
			double onLeave = Entities.TopLevelEntities.AttendanceRegistry.getComplianceScoreOverRange(from, to, "STUDENT-0002");
			bea.addLog(back);
			double half = Entities.TopLevelEntities.AttendanceRegistry.getComplianceScoreOverRange(from, to, "STUDENT-0002");
			bea.removeRecord(back);
			bea.removeRecord(leave);
			return new double[]{ before, onLeave, half };
		});
		check(scores[0] == 0 && scores[1] == 100 && scores[2] == 0, "medical leave days aren't required: on leave the whole time scores 100%, and the weeks after leave count again ("
			   + scores[0] + ", " + scores[1] + ", " + scores[2] + ")");

	}

	/** The student log: notes carry their author and time; only the author deletes one, for 24 hours; Students permission. */
	private static void studentLog ( StudioDirectory studios ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(), log = "/students/STUDENT-0001/log";
		check(get("alpha", log, desk).status() == 403 && post("alpha", "/students/STUDENT-0001/notes", desk, "csrf=" + enc(token(get("alpha", "/", desk).body())) + "&note=x").status() == 403,
			   "the student log needs the Students permission");
		String csrf = "csrf=" + enc(token(get("alpha", log, admin).body()));
		check(post("alpha", "/students/STUDENT-0001/notes", admin, csrf + "&note=" + enc("Strong turns today.\nWork on spotting.")).status() == 302, "a teacher adds a note");
		String page = get("alpha", log, admin).body();
		check(page.contains("Strong turns today. Work on spotting. (director)") && get("alpha", "/students/STUDENT-0001", admin).body().contains("Strong turns today."),
			   "a note shows on the log and the profile's Teacher notes with who wrote it, as one line");
		studios.find("alpha").run(() -> { // an older note of the director's, and a fresh one by someone else
			var ana = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent("STUDENT-0001");
			ana.addLog("ADMINNOTE " + LocalDateTime.now().minusHours(30).withSecond(0).withNano(0) + ": Old note - director");
			ana.addLog("ADMINNOTE " + LocalDateTime.now().withSecond(0).withNano(0) + ": Someone else's note - mara");
			return null;
		});
		page = get("alpha", log, admin).body();
		Matcher delete = Pattern.compile("/students/STUDENT-0001/notes/([0-9a-f]{16})/delete").matcher(page);
		List<String> deletable = new ArrayList<>();
		while ( delete.find() ) deletable.add(delete.group(1));
		check(deletable.size() == 1, "only the author's own notes from the last 24 hours can be deleted");
		String others = studios.find("alpha").run(() -> java.util.Arrays.stream(EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent("STUDENT-0001").getAllRecords())
			   .map(StudentLog.Entry::of).filter(e -> e.body().startsWith("Someone else") || e.body().startsWith("Old note")).map(StudentLog.Entry::id).toList()).getFirst();
		check(post("alpha", "/students/STUDENT-0001/notes/" + others + "/delete", admin, csrf).status() == 403, "someone else's note, or an old one, can't be deleted");
		check(post("alpha", "/students/STUDENT-0001/notes/" + deletable.getFirst() + "/delete", admin, csrf).status() == 302 && !get("alpha", log, admin).body().contains("Strong turns today.")
			   && get("alpha", log, admin).body().contains("Old note"), "the author deletes their fresh note, and the rest of the log stays");

	}

	/** Messages: staff with Messages write to levels or one family; each account sees only its own conversation. */
	private static void messages ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		check(get("alpha", "/messages", admin).status() == 200 && get("alpha", "/messages", desk).status() == 403 && get("alpha", "/messages/new", desk).status() == 403,
			   "messages need the Messages permission (the top role has it)");
		String level = studios.find("alpha").run(() -> Rosters.activeLevels().get("STUDENT-0001"));
		String nia = invite("alpha", admin, "STUDENT-0001", "nia@alpha.test", "Nia Moss", "nia-long-password"), omar = invite("alpha", admin, "STUDENT-0002", "omar@alpha.test", "Omar Ruiz", "omar-long-password");
		String niaID = studios.find("alpha").run(() -> ParentPages.parents().find("nia@alpha.test")), omarID = studios.find("alpha").run(() -> ParentPages.parents().find("omar@alpha.test"));
		String csrf = "csrf=" + enc(token(get("alpha", "/messages/new", admin).body()));
		Reply sent = post("alpha", "/messages/levels", admin, csrf + "&levels=" + enc(level) + "&body=" + enc("Recital photos are on Friday.\nWear the blue leotard."));
		post("alpha", "/messages/student", admin, csrf + "&student=" + enc("x · STUDENT-0001") + "&body=" + enc("And bring water."));
		post("alpha", "/messages/student", admin, csrf + "&student=" + enc("x · STUDENT-0002") + "&body=" + enc("Omar, your costume is ready."));
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where once in (select 'message:' || id from messages where account = '" + niaID + "')") == 1,
			   "a family is emailed once that a message is waiting, not again while it's unread");
		String niaSees = get("alpha", "/parent/messages", nia).body(), omarSees = get("alpha", "/parent/messages", omar).body();
		check(sent.status() == 302 && niaSees.contains("Recital photos are on Friday.") && omarSees.contains("Recital photos are on Friday."), "a message to a level reaches every family in it");
		check(niaSees.contains("And bring water.") && !niaSees.contains("your costume") && omarSees.contains("your costume") && !omarSees.contains("bring water"), "a message to one student reaches only that family");
		check(DatabaseCheck.count(database, "select count(*) from messages where position(convert_to('Recital photos', 'UTF8') in body) > 0") == 0, "message text is sealed in the database");
		check(post("alpha", "/messages/levels", admin, csrf + "&levels=" + enc("No such level") + "&body=" + enc("Nobody")).status() == 400
			   && post("alpha", "/messages/levels", admin, csrf + "&levels=" + enc(level) + "&body=" + enc("x".repeat(4001))).status() == 400,
			   "a message needs one of the studio's levels and at most 4,000 characters");

		String portal = token(get("alpha", "/parent/messages", nia).body());
		check(post("alpha", "/parent/messages", nia, "csrf=" + enc(portal) + "&body=" + enc("Thank you! Is the dress rehearsal at 5?")).status() == 302
			   && get("alpha", "/messages", admin).body().contains("New reply") && get("alpha", "/", admin).body().contains("1 family message to answer"),
			   "a family's reply shows on staff's Messages and Today as waiting");
		Reply thread = get("alpha", "/messages/" + niaID, admin);
		check(thread.body().contains("Is the dress rehearsal at 5?") && !get("alpha", "/messages", admin).body().contains("New reply") && !get("alpha", "/", admin).body().contains("family message to answer"),
			   "opening the conversation marks the reply read");
		check(!get("alpha", "/parent/messages", omar).body().contains("dress rehearsal") && post("alpha", "/messages/" + niaID, omar, "csrf=" + enc(portal) + "&body=x").status() == 403
			   && get("alpha", "/messages/" + niaID, desk).status() == 403 && get("alpha", "/messages/PARENT-99999", admin).status() == 404,
			   "a family sees only its own conversation and can't use staff's pages; unknown accounts aren't found");
		check(!get("beta", "/messages/" + niaID, signIn("beta", "director", "pw").cookie()).body().contains("dress rehearsal"), "another studio can't see this studio's conversations");
		check(post("alpha", "/messages/" + omarID, admin, "csrf=" + enc(token(thread.body())) + "&body=" + enc("Hi Omar")).status() == 302 && get("alpha", "/parent", omar).body().contains("You have a new message")
			   && get("alpha", "/parent/messages", omar).body().contains("Hi Omar") && !get("alpha", "/parent", omar).body().contains("You have a new message"), "staff can write to one account, and the family's home page says it's waiting");

		// a class, everyone with a closure notice, all staff; a teacher writes only to their own classes
		var alpha = studios.find("alpha");
		String[] classes = alpha.run(() -> {
			var levels = Rosters.activeLevels();
			var changes = Rosters.changes((PostgresStore) alpha.store());
			String niaClass = null, other = null;
			for ( Rosters.SchoolClass c : Rosters.classes().values() ) {
				boolean hers = Rosters.roster(c, levels, changes).contains("STUDENT-0001");
				if ( hers && niaClass == null && !Entities.TopLevelEntities.SchedulesRegistry.teachers(c.teacher()).isEmpty() ) niaClass = c.name();
				else if ( !hers && other == null ) other = c.name();
			}
			return new String[]{ niaClass, other };
		});
		String fresh = "csrf=" + enc(token(get("alpha", "/messages/new", admin).body()));
		check(post("alpha", "/messages/class", admin, fresh + "&class=" + enc(classes[0]) + "&body=" + enc("Class photo day next week.")).status() == 302
			   && get("alpha", "/parent/messages", nia).body().contains("Class photo day") && post("alpha", "/messages/class", admin, fresh + "&class=" + enc("No such class") + "&body=x").status() == 400,
			   "a message to a class reaches its families; an unknown class is refused");
		LocalDate last = Core.Utilities.Chronos.today().plusDays(2);
		check(post("alpha", "/messages/everyone", admin, fresh + "&body=" + enc("Snow day: we're closed.") + "&closure=on&notice=" + enc("Closed today for snow") + "&until=" + last.plusDays(100)).status() == 400,
			   "a closure notice shows for at most 90 days");
		check(post("alpha", "/messages/everyone", admin, fresh + "&body=" + enc("Snow day: we're closed.") + "&closure=on&notice=" + enc("Closed today for snow") + "&until=" + last).status() == 302
			   && get("alpha", "/parent/messages", omar).body().contains("Snow day") && get("alpha", "/parent", nia).body().contains("Closed today for snow")
			   && get("alpha", "/kiosk", null).body().contains("Closed today for snow"), "a message to everyone reaches every family; a closure shows in the portal and on the kiosk");
		Matcher end = Pattern.compile("/messages/closures/(\\d+)/end").matcher(get("alpha", "/messages/new", admin).body());
		check(end.find() && post("alpha", end.group(0), admin, fresh).status() == 302 && !get("alpha", "/kiosk", null).body().contains("Closed today for snow"), "staff end a closure notice early");
		long staffBefore = DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'staff:%'");
		check(post("alpha", "/messages/staff", admin, fresh + "&body=" + enc("Staff meeting at 9.")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'staff:%'") > staffBefore, "a message to all staff is emailed to each staff member with an email");

		alpha.run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			if ( !admins.checkForAdmin("teachmsg") ) {
				String role = roles.createRole("Messaging teacher");
				roles.editRole(role, "Messaging teacher", Map.of(PERM_MESSAGES, true), true);
				String[] name = Rosters.classes().get(classes[0]).teacher().split("\\|")[0].strip().split(" ", 2);
				String id = admins.createAdmin("teachmsg", "pw-teachmsg");
				admins.update(id, role, true, name[0], name.length > 1 ? name[1] : "Teacher");
				admins.syncTeacher(id);
			}
			return null;
		});
		String teacher = signIn("alpha", "teachmsg", "pw-teachmsg").cookie();
		String teacherCsrf = "csrf=" + enc(token(get("alpha", "/messages/new", teacher).body()));
		check(get("alpha", "/messages/new", teacher).body().contains("To one of your classes") && !get("alpha", "/messages/new", teacher).body().contains("To every family")
			   && post("alpha", "/messages/class", teacher, teacherCsrf + "&class=" + enc(classes[0]) + "&body=" + enc("See you Tuesday.")).status() == 302
			   && (classes[1] == null || post("alpha", "/messages/class", teacher, teacherCsrf + "&class=" + enc(classes[1]) + "&body=x").status() == 400)
			   && post("alpha", "/messages/everyone", teacher, teacherCsrf + "&body=x").status() == 403 && post("alpha", "/messages/levels", teacher, teacherCsrf + "&levels=" + enc(level) + "&body=x").status() == 403
			   && post("alpha", "/messages/staff", teacher, teacherCsrf + "&body=x").status() == 403, "a teacher writes only to their own classes");
		String[] accounts = alpha.run(() -> { // a family with a dancer in the teacher's classes, and one without
			String me = Rosters.classes().get(classes[0]).teacher().split("\\|")[0].strip();
			var levels = Rosters.activeLevels();
			var changes = Rosters.changes((PostgresStore) alpha.store());
			java.util.Set<String> inside = new java.util.HashSet<>();
			for ( Rosters.SchoolClass c : Rosters.classes().values() )
				if ( Entities.TopLevelEntities.SchedulesRegistry.teachers(c.teacher()).stream().anyMatch(me::equalsIgnoreCase) )
					for ( String st : Rosters.roster(c, levels, changes) ) inside.addAll(ParentPages.parents().parentsOf(st));
			String outside = ParentPages.parents().getOrderedIDs().stream().filter(a -> !inside.contains(a)).findFirst().orElse(null);
			return new String[]{ inside.stream().findFirst().orElse(null), outside };
		});
		check(accounts[1] != null && get("alpha", "/messages/" + accounts[1], teacher).status() == 403
			   && post("alpha", "/messages/" + accounts[1], teacher, teacherCsrf + "&body=" + enc("Hello")).status() == 403
			   && (accounts[0] == null || get("alpha", "/messages/" + accounts[0], teacher).status() == 200) && get("alpha", "/messages/" + accounts[1], admin).status() == 200,
			   "a teacher can't open or write to the thread of a family outside their classes");

	}

	private static void substitutes ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		// a class with a teacher, and the next day it meets
		String[] found = alpha.run(() -> {
			var schedules = EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class);
			for ( int d = 1; d < 15; d++ ) {
				LocalDate day = Core.Utilities.Chronos.today().plusDays(d);
				for ( var c : schedules.getClassesOn(day) ) {
					Rosters.SchoolClass sc = Rosters.classes().get(c.get(NAME));
					if ( sc != null && !Entities.TopLevelEntities.SchedulesRegistry.teachers(c.get(TEACHER)).isEmpty() )
						return new String[]{ sc.name(), sc.id(), day.toString(), c.get(TEACHER), c.get(START_TIME), c.get(END_TIME) };
				}
			}
			return null;
		});
		check(found != null, "the seeded studio has a class with a teacher in the next two weeks");
		if ( found == null ) return;
		String name = found[0], page = "/schedules/classes/" + found[1] + "/substitute", day = found[2];
		LocalDate date = LocalDate.parse(day);

		// several teachers: stored joined, every one checked for clashes, unknown ones refused
		alpha.run(() -> {
			var teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
			if ( !teachers.getAllTeacherNames().contains("Sub Stitute") ) {
				String id = teachers.createTeacher("Sub", "Stitute");
				teachers.editTeacherData(id, EMAIL, "sub@alpha.test");
			}
			if ( !teachers.getAllTeacherNames().contains("Cara Cover") ) teachers.createTeacher("Cara", "Cover"); // a second free substitute
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			if ( !admins.checkForAdmin("subteach") ) {
				String role = roles.createRole("Plain teacher");
				roles.editRole(role, "Plain teacher", Map.of(), true);
				String id = admins.createAdmin("subteach", "pw-subteach");
				admins.update(id, role, true, "Sub", "Stitute");
				admins.syncTeacher(id);
			}
			return null;
		});
		String first = Entities.TopLevelEntities.SchedulesRegistry.teachers(found[3]).getFirst();
		check(alpha.run(() -> SchedulePages.teachersOf(Map.of("Teacher", "Sub Stitute", "Also teaching", " " + first.toLowerCase() + ", sub stitute"))).equals("Sub Stitute|" + first),
			   "a second teacher is matched to the studio's list and stored once, after the first");
		boolean unknown = false;
		try {
			alpha.run(() -> SchedulePages.teachersOf(Map.of("Teacher", "Sub Stitute", "Also teaching", "Nobody Here")));
		} catch ( Exception e ) {
			unknown = true;
		}
		check(unknown, "an unknown second teacher is refused");
		check(alpha.run(() -> Core.Utilities.ConflictChecker.teacherBusy(date, Core.Utilities.Chronos.getStandardizedTime(found[4]), Core.Utilities.Chronos.getStandardizedTime(found[5]), "Sub Stitute|" + first, null)) != null
			   && alpha.run(() -> Core.Utilities.ConflictChecker.teacherBusy(date, Core.Utilities.Chronos.getStandardizedTime(found[4]), Core.Utilities.Chronos.getStandardizedTime(found[5]), "Sub Stitute", null)) == null,
			   "a clash is found when any one of several teachers is already teaching");

		// asking a substitute
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(), sub = signIn("alpha", "subteach", "pw-subteach").cookie();
		Reply pool = get("alpha", page + "?date=" + day, admin);
		String csrf = "csrf=" + enc(token(pool.body()));
		check(pool.status() == 200 && pool.body().contains("Sub Stitute") && get("alpha", page + "?date=" + day, desk).status() == 403
			   && post("alpha", page + "?date=" + day + "&teacher=" + enc("Sub Stitute"), desk, csrf).status() == 403, "only staff with Schedules find and ask a substitute");
		check(post("alpha", page + "?date=" + day + "&teacher=" + enc(first), admin, csrf).status() == 422, "the class's own teacher, or a busy one, can't be asked to sub");
		check(post("alpha", page + "?date=" + day + "&teacher=" + enc("Sub Stitute"), admin, csrf).status() == 302
			   && alpha.run(() -> {
				   var changes = EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class);
				   String change = changes.changeFor(name, date);
				   return change != null && "Sub Stitute".equals(changes.text(change, TEACHER));
			   }), "asking a substitute changes the class's teacher for that day (families see it like any change)");
		long id = DatabaseCheck.count(database, "select max(id) from substitutes where teacher = 'Sub Stitute'");
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'sub:" + id + "'") == 1, "the substitute is emailed");
		String mine = get("alpha", SubstitutePages.BASE, sub).body();
		check(mine.contains("re asked to sub") && mine.contains(name) && get("alpha", "/", sub).body().contains("asked to substitute"), "the substitute sees it under Substitutes and on Today");
		String teacher = signIn("alpha", "teachmsg", "pw-teachmsg").cookie(), subCsrf = "csrf=" + enc(token(mine));
		check(post("alpha", SubstitutePages.BASE + "/" + id + "/decline", teacher, "csrf=" + enc(token(get("alpha", "/messages/new", teacher).body())) + "&reason=" + enc("Not me")).status() == 404
			   && !get("beta", SubstitutePages.BASE, signIn("beta", "director", "pw").cookie()).body().contains("Sub Stitute"), "only the substitute can decline, and another studio doesn't see it");
		check(post("alpha", SubstitutePages.BASE + "/" + id + "/decline", sub, subCsrf + "&reason=+").status() == 422, "declining needs a reason");
		check(post("alpha", SubstitutePages.BASE + "/" + id + "/decline", sub, subCsrf + "&reason=" + enc("I'm out of town")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from substitutes where id = " + id + " and status = 'declined'") == 1
			   && alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class).changeFor(name, date)) == null,
			   "a decline puts the class back to its usual teacher");
		check(get("alpha", SubstitutePages.BASE, admin).body().contains("out of town") && get("alpha", "/", admin).body().contains("declined substitute"),
			   "staff with Schedules see the decline and its reason, on Substitutes and Today");

		// asked again, then someone else asked before the first answers: the usual teacher stays the usual one
		check(post("alpha", page + "?date=" + day + "&teacher=" + enc("Sub Stitute"), admin, csrf).status() == 302, "a substitute is asked again");
		long again = DatabaseCheck.count(database, "select max(id) from substitutes where teacher = 'Sub Stitute'");
		String poolNow = get("alpha", page + "?date=" + day, admin).body();
		String second = "Cara Cover";
		check(!poolNow.contains("teacher=" + enc(first)) && poolNow.contains(second), "while a substitute is asked, the usual teacher isn't offered as a substitute for their own class");
		check(post("alpha", page + "?date=" + day + "&teacher=" + enc(second), admin, csrf).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from substitutes where id = " + again + " and status = 'replaced'") == 1
			   && DatabaseCheck.count(database, "select count(*) from substitutes where teacher = '" + second.replace("'", "''") + "' and status = 'asked' and usual = '" + found[3].replace("'", "''") + "'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'sub-replaced:" + again + "'") <= 1,
			   "asking a second substitute keeps the class's usual teacher, and the first is told they're not needed");
		alpha.run(() -> { // the class back as it was
			var changes = EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class);
			String change = changes.changeFor(name, date);
			if ( change != null ) changes.remove(change);
			Sql.update((PostgresStore) alpha.store(), "update substitutes set status = 'replaced' where studio_id = {studio} and status = 'asked'");
			return null;
		});

	}

	private static void locations ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		PostgresStore store = (PostgresStore) alpha.store();
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		Reply page = get("alpha", Locations.PAGE, admin);
		long alphaID = studioID(database, "alpha");
		check(page.status() == 200 && get("alpha", Locations.PAGE, desk).status() == 403 && DatabaseCheck.count(database, "select count(*) from campuses where studio_id = " + alphaID) == 1,
			   "campuses and locations are for Schedules or Admins staff; the first campus is made on its own");
		String csrf = "csrf=" + enc(token(page.body())), deskCsrf = "csrf=" + enc(token(get("alpha", "/", desk).body()));
		String home = alpha.run(() -> Locations.campuses(store).getFirst().name());
		check(post("alpha", Locations.PAGE + "/campuses", desk, deskCsrf + "&name=" + enc("East campus")).status() == 403
			   && post("alpha", Locations.PAGE + "/campuses", admin, csrf + "&name=" + enc("East campus")).status() == 302
			   && post("alpha", Locations.PAGE + "/campuses", admin, csrf + "&name=" + enc("east CAMPUS")).status() == 400, "only Admins add a campus (it's on the bill), and names don't repeat");

		// a class with a teacher, the day it next meets, and another studio free just after it
		String[] found = alpha.run(() -> {
			var schedules = EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class);
			for ( int d = 1; d < 15; d++ ) {
				LocalDate day = Core.Utilities.Chronos.today().plusDays(d);
				for ( var c : schedules.getClassesOn(day) ) {
					if ( Entities.TopLevelEntities.SchedulesRegistry.teachers(c.get(TEACHER)).isEmpty() ) continue;
					java.time.LocalTime end = Core.Utilities.Chronos.getStandardizedTime(c.get(END_TIME)), from = end.plusMinutes(10), to = end.plusMinutes(25);
					if ( to.isBefore(end) || Core.Utilities.ConflictChecker.teacherBusy(day, from, to, c.get(TEACHER), c.get(NAME)) != null ) continue;
					for ( String room : Locations.rooms() )
						if ( !room.equals(c.get(LOCATION)) && Core.Utilities.ConflictChecker.studioClash(day, from, to, room, null) == null )
							return new String[]{ c.get(NAME), day.format(StudentPages.DAY), c.get(TEACHER).split("\\|")[0], room, Entities.TopLevelEntities.SchedulesRegistry.displayTime(Core.Utilities.Chronos.standardizeTime(from)),
								   Entities.TopLevelEntities.SchedulesRegistry.displayTime(Core.Utilities.Chronos.standardizeTime(to)), EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class).getAllLevelNames().getFirst(), c.get(LOCATION) };
				}
			}
			return null;
		});
		check(found != null, "the seeded studio has a class with a free studio just after it");
		if ( found == null ) return;
		String room = found[3];
		check(post("alpha", Locations.PAGE + "/rooms", admin, csrf + "&room=" + enc(room) + "&campus=" + enc("East campus")).status() == 302
			   && post("alpha", Locations.PAGE + "/rooms", admin, csrf + "&room=" + enc("No such room") + "&campus=" + enc("East campus")).status() == 400, "a studio (room) is moved to a campus");
		check(post("alpha", Locations.PAGE + "/places", admin, csrf + "&kind=meeting&name=" + enc("Lobby") + "&campus=" + enc(Locations.OUTSIDE)).status() == 400
			   && post("alpha", Locations.PAGE + "/places", admin, csrf + "&kind=storage&name=" + enc("Rented unit") + "&campus=" + enc(Locations.OUTSIDE)).status() == 302
			   && post("alpha", Locations.PAGE + "/places", admin, csrf + "&kind=meeting&name=" + enc("Lobby") + "&campus=" + enc("East campus")).status() == 302
			   && get("alpha", "/meetings", admin).body().contains("Lobby"), "storage can be outside a campus; a meeting area is in one, and meetings can use it");
		check(post("alpha", Locations.PAGE + "/travel", admin, csrf + "&from=" + enc(home) + "&to=" + enc("East campus") + "&minutes=700").status() == 400
			   && post("alpha", Locations.PAGE + "/travel", admin, csrf + "&from=" + enc(home) + "&to=" + enc("East campus") + "&minutes=30").status() == 302
			   && get("alpha", Locations.PAGE, admin).body().contains("30 min"), "travel time is set once per pair of campuses");

		Reply saved = submit("alpha", "/schedules/one-off", admin, Map.of("Class Name", "Campus hop", "Date", found[1], "Times", found[4] + " - " + found[5], "Studio", room, "Teacher", found[2], "Levels", found[6]));
		String warned = get("alpha", "/schedules", admin).body();
		check(saved.status() == 302 && warned.contains("Heads up") && warned.contains("10 minutes between this and " + found[0]) && !get("alpha", "/schedules", admin).body().contains("Heads up"),
			   "a teacher with too little time to get to another campus is warned about once, after saving (it's still saved)");
		List<String> east = alpha.run(() -> Reports.PdfSchedule.slots(new java.util.HashMap<>(Map.of("view", Reports.PdfSchedule.DAY, "date", found[1], "campus", "East campus"))).stream().map(Reports.PdfSchedule.Slot::name).toList());
		List<String> main = alpha.run(() -> Reports.PdfSchedule.slots(new java.util.HashMap<>(Map.of("view", Reports.PdfSchedule.DAY, "date", found[1], "campus", home))).stream().map(Reports.PdfSchedule.Slot::name).toList());
		check(east.contains("Campus hop") && !east.contains(found[0]) && main.contains(found[0]) && !main.contains("Campus hop"), "schedules and printouts are filtered by campus");

		// a kiosk at East shows only East's classes
		String code = alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.KioskRegistry.class).startPairing("Campus kiosk", "check"));
		String key = field(api("alpha", "/kiosk/api/pair", null, "{\"code\":\"" + code + "\"}").body(), "key"), kiosk = key.substring(0, key.indexOf('.'));
		List<String> elsewhere = alpha.run(() -> {
			var rooms = Locations.roomCampus(store);
			long east2 = Locations.campuses(store).stream().filter(c -> c.name().equals("East campus")).findFirst().orElseThrow().id();
			return EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class).getClassesOn(Core.Utilities.Chronos.today()).stream()
				   .filter(c -> rooms.get(String.valueOf(c.get(LOCATION)).toLowerCase(java.util.Locale.ROOT)) != east2).map(c -> c.get(NAME)).toList();
		});
		boolean allShown = elsewhere.stream().allMatch(api("alpha", "/kiosk/api/today", key).body()::contains);
		String kiosks = get("alpha", "/settings/kiosks", admin).body();
		check(post("alpha", "/settings/kiosks/campus", admin, "csrf=" + enc(token(kiosks)) + "&kiosk=" + enc("Campus kiosk · " + kiosk) + "&campus=" + enc("East campus")).status() == 302
			   && allShown && elsewhere.stream().noneMatch(api("alpha", "/kiosk/api/today", key).body()::contains), "a kiosk at one campus shows only that campus's classes");

		long eastID = DatabaseCheck.count(database, "select id from campuses where studio_id = " + alphaID + " and name = 'East campus'");
		check(post("alpha", Locations.PAGE + "/campuses/" + eastID + "/remove", admin, csrf).status() == 400, "a campus with studios, meeting areas or kiosks in it isn't removed");
		alpha.run(() -> {
			var changes = EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class);
			for ( String id : changes.on(Core.Utilities.Chronos.getStandardizedDate(found[1])) ) if ( "Campus hop".equals(changes.text(id, NAME)) ) changes.remove(id);
			for ( String sql : List.of("delete from room_campuses where studio_id = {studio}", "delete from kiosk_campuses where studio_id = {studio}", "delete from locations where studio_id = {studio} and kind = 'meeting'") )
				Sql.update(store, sql);
			return null;
		});
		check(post("alpha", Locations.PAGE + "/campuses/" + eastID + "/remove", admin, csrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from travel_times where studio_id = " + alphaID) == 0
			   && post("alpha", Locations.PAGE + "/campuses/" + DatabaseCheck.count(database, "select min(id) from campuses where studio_id = " + alphaID) + "/remove", admin, csrf).status() == 400,
			   "an empty campus is removed with its travel times; the last campus stays");

	}

	private static void waitlists ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		PostgresStore store = (PostgresStore) alpha.store();
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		// a class with three or more dancers: two are taken out (child and other), the rest fill it (made full below)
		String[] found = alpha.run(() -> {
			var levels = Rosters.activeLevels();
			var changes = Rosters.changes(store);
			for ( Rosters.SchoolClass c : Rosters.classes().values() ) {
				List<String> roster = Rosters.roster(c, levels, changes);
				if ( roster.size() < 3 ) continue;
				Rosters.enroll(store, c, roster.get(0), false);
				Rosters.enroll(store, c, roster.get(1), false);
				return new String[]{ c.id(), c.name(), String.valueOf(roster.size() - 2), roster.get(0), roster.get(1) };
			}
			return null;
		});
		check(found != null, "the seeded studio has a class with three or more dancers");
		if ( found == null ) return;
		String child = found[3], other = found[4];
		String roster = "/schedules/classes/" + found[0] + "/roster", csrf = "csrf=" + enc(token(get("alpha", roster, admin).body()));
		check(post("alpha", "/schedules/classes/" + found[0] + "/limit", admin, csrf + "&limit=" + found[2]).status() == 302, "a class is made full");

		String family = invite("alpha", admin, child, "wait@alpha.test", "Wren Park", "wren-long-password"), stranger = invite("alpha", admin, other, "other@alpha.test", "Otto Vale", "otto-long-password");
		String page = "/parent/children/" + child, portal = "csrf=" + enc(token(get("alpha", page, family).body()));
		check(get("alpha", page, family).body().contains("Join the waitlist") && post("alpha", page + "/waitlist?class=" + found[0], stranger, "csrf=" + enc(token(get("alpha", "/parent", stranger).body()))).status() == 404,
			   "a family sees full classes their child can wait for; another family can't add them");
		check(post("alpha", page + "/waitlist?class=" + found[0], family, portal).status() == 302 && get("alpha", page, family).body().contains("number 1 on the list"),
			   "a family joins a full class's waitlist from the portal, free");
		String deskCsrf = "csrf=" + enc(token(get("alpha", "/", desk).body()));
		check(post("alpha", "/schedules/classes/" + found[0] + "/waitlist?student=" + other, desk, deskCsrf).status() == 403
			   && post("alpha", "/schedules/classes/" + found[0] + "/waitlist?student=" + other, admin, csrf).status() == 302
			   && post("alpha", "/schedules/classes/" + found[0] + "/waitlist?student=" + other, admin, csrf).status() == 400
			   && get("alpha", roster, admin).body().contains("Waitlist"), "staff with Students add a dancer to a waitlist, once");

		// a spot opens: the first waiting is offered it and emailed
		check(post("alpha", "/schedules/classes/" + found[0] + "/limit", admin, csrf + "&limit=" + (Integer.parseInt(found[2]) + 1)).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from waitlist where student_id = '" + child + "' and status = 'offered'") == 1
			   && DatabaseCheck.count(database, "select count(*) from waitlist where student_id = '" + other + "' and status = 'waiting'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'waitlist:%'") >= 1 && get("alpha", page, family).body().contains("Take the spot"),
			   "when a spot opens the first on the list is offered it, by email and in the portal");
		Sql.update(store, "update waitlist set offered_at = now() - interval '49 hours' where studio_id = " + store.studio() + " and student_id = ?", child);
		alpha.run(() -> {
			Waitlists.tick(store, "http://alpha.localhost");
			return null;
		});
		check(DatabaseCheck.count(database, "select count(*) from waitlist where student_id = '" + child + "' and status = 'expired'") == 1
			   && DatabaseCheck.count(database, "select count(*) from waitlist where student_id = '" + other + "' and status = 'offered'") == 1, "after 48 hours without an answer the spot goes to the next");

		// staff skip the order; the family takes the spot
		check(post("alpha", page + "/waitlist?class=" + found[0], family, portal).status() == 302, "a family can ask again after an offer lapsed");
		long entry = DatabaseCheck.count(database, "select id from waitlist where student_id = '" + child + "' and status = 'waiting'");
		check(post("alpha", page + "/waitlist/" + entry + "/yes", family, portal).status() == 404, "a spot can only be taken once it's offered");
		check(post("alpha", "/schedules/classes/" + found[0] + "/waitlist/" + entry + "/offer", admin, csrf).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from waitlist where id = " + entry + " and status = 'offered'") == 1, "staff can offer a spot out of order");
		check(post("alpha", page + "/waitlist/" + entry + "/yes", stranger, "csrf=" + enc(token(get("alpha", "/parent", stranger).body()))).status() == 404
			   && post("alpha", page + "/waitlist/" + entry + "/yes", family, portal).status() == 302
			   && alpha.run(() -> Rosters.classesOf(store, child).stream().anyMatch(c -> c.name().equals(found[1]))), "the family takes the spot and the child is in the class; nobody else can answer for them");

		alpha.run(() -> { // put the class back as it was
			Rosters.enroll(store, Rosters.classes().get(found[1]), child, true);
			Rosters.enroll(store, Rosters.classes().get(found[1]), other, true);
			Rosters.limit(store, Rosters.CLASS, found[1], null);
			Sql.update(store, "update waitlist set status = 'removed' where studio_id = {studio} and status in ('waiting', 'offered')");
			return null;
		});

	}

	private static void teenLogins ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		String admin = signIn("alpha", "director", "pw").cookie();
		LocalDate today = Core.Utilities.Chronos.today();
		String[] kids = alpha.run(() -> { // the last two students: one 15, one 10; birth dates put back after
			var students = EntityMapper.get(StudentsRegistryEntity.class);
			List<String> all = students.getOrderedIDs();
			String teen = all.get(all.size() - 1), young = all.get(all.size() - 2);
			String[] was = { teen, young, String.valueOf((Object) students.getFieldValue(teen, DATE_OF_BIRTH)), String.valueOf((Object) students.getFieldValue(young, DATE_OF_BIRTH)) };
			students.changeRegisterValue(teen, DATE_OF_BIRTH, today.minusYears(15).toString(), false);
			students.changeRegisterValue(young, DATE_OF_BIRTH, today.minusYears(10).toString(), false);
			return was;
		});
		String teen = kids[0], young = kids[1], mine = "/parent/children/" + teen;
		String parent = invite("alpha", admin, teen, "teenparent@alpha.test", "Mona Lake", "mona-long-password"), other = invite("alpha", admin, young, "youngparent@alpha.test", "Ray Pine", "ray-long-password");
		String csrf = "csrf=" + enc(token(get("alpha", mine, parent).body()));
		check(get("alpha", mine, parent).body().contains("own login") && !get("alpha", "/parent/children/" + young, other).body().contains("own login")
			   && post("alpha", "/parent/children/" + young + "/login", other, "csrf=" + enc(token(get("alpha", "/parent", other).body())) + "&login=kid.one&password=" + enc("kid-long-password")).status() == 404,
			   "a parent can make a login for a child of 13 or older, never a younger one");
		check(post("alpha", mine + "/login", parent, csrf + "&login=" + enc("x") + "&password=" + enc("teen-long-password")).status() == 422
			   && post("alpha", mine + "/login", parent, csrf + "&login=" + enc("Teen.Dancer") + "&password=" + enc("teen-long-password")).status() == 302
			   && post("alpha", mine + "/login", parent, csrf + "&login=" + enc("teen.dancer2") + "&password=" + enc("teen-long-password")).status() == 422,
			   "the login is a username (or the teen's email) and a password, one per child");
		check(alpha.run(() -> ParentPages.parents().parentsOf(teen).stream().noneMatch(ParentPages.parents()::isStudentLogin) && ParentPages.parents().resetLink("teen.dancer") == null),
			   "a teen's login never counts as a parent, and only the parent resets its password");

		String me = signInParent("alpha", "teen.dancer", "teen-long-password"), meCsrf = "csrf=" + enc(token(get("alpha", mine, me).body()));
		Reply home = get("alpha", "/parent", me), page = get("alpha", mine, me);
		check(home.status() == 302 && home.headers().firstValue("Location").orElse("").endsWith(mine) && page.status() == 200 && page.body().contains("Attendance, last 90 days")
			   && !page.body().contains("Tuition") && !page.body().contains("Medical") && get("alpha", "/parent/calendar", me).status() == 200, "the teen signs in to their own schedule, attendance and report cards");
		check(get("alpha", "/parent/messages", me).status() == 404 && get("alpha", mine + "/medical-documents", me).status() == 404 && get("alpha", "/parent/tickets", me).status() == 404
			   && get("alpha", "/parent/families/1/autopay", me).status() == 404 && post("alpha", mine + "/pay", me, meCsrf).status() == 404
			   && post("alpha", mine + "/login", me, meCsrf + "&login=again&password=" + enc("teen-long-password")).status() == 404, "a teen's login can't reach money, medical documents, messages or anything else");

		// forms a parent and the teen both sign, or the teen alone
		String fcsrf = token(get("alpha", "/students/forms/new", admin).body());
		byte[] pdf = "%PDF-1.4 PointeHQ trip contract".getBytes(StandardCharsets.US_ASCII);
		String both = upload("alpha", "/students/forms/new", admin, Map.of("csrf", fcsrf, "title", "Trip contract", "needed", "Every student", "signers", "A parent and the student"), "pdf", "trip.pdf", pdf)
			   .headers().firstValue("Location").orElse("").replace("/students/forms/", "");
		String alone = upload("alpha", "/students/forms/new", admin, Map.of("csrf", fcsrf, "title", "Code of conduct", "needed", "Every student", "signers", "The student"), "pdf", "conduct.pdf", pdf)
			   .headers().firstValue("Location").orElse("").replace("/students/forms/", "");
		Reply first = post("alpha", mine + "/forms/" + both, parent, csrf + "&name=Mona+Lake&agree=on");
		check(first.headers().firstValue("Location").orElse("").endsWith("/forms/" + both) && get("alpha", mine + "/forms/" + both, parent).body().contains("Now ")
			   && get("alpha", "/students/forms/" + both, admin).body().contains("Waiting for"), "after the parent signs, the form waits for the student, who can sign on the parent's device");
		check(get("alpha", mine, me).body().contains("Trip contract") && !get("alpha", mine, me).body().contains("Waiver")
			   && post("alpha", mine + "/forms/FORM-0001", me, meCsrf + "&name=Teen&agree=on").status() == 404, "a teen sees only forms that need their own signature");
		Reply second = post("alpha", mine + "/forms/" + both, me, meCsrf + "&name=Teen+Dancer&agree=on");
		check(second.status() == 302 && get("alpha", second.headers().firstValue("Location").orElse(""), me).body().contains("Teen Dancer, as the student")
			   && get("alpha", "/students/forms/" + both, admin).body().contains("Signed by Mona Lake and Teen Dancer")
			   && post("alpha", mine + "/forms/" + both, me, meCsrf + "&name=Teen+Dancer&agree=on").status() == 302 && alpha.run(() -> Signatures.forForm(Uploads.store(), both).size()) == 2,
			   "the teen signs from their own login; each signature keeps its own name and receipt, and signing twice adds nothing");
		Reply handed = post("alpha", mine + "/forms/" + alone, parent, csrf + "&name=Teen+Dancer&agree=on");
		check(get("alpha", handed.headers().firstValue("Location").orElse(""), parent).body().contains("Teen Dancer, as the student")
			   && alpha.run(() -> Signatures.forForm(Uploads.store(), alone).getFirst().signerKind()).equals("student"), "a form only the student signs is signed by them, on the parent's device too");
		alpha.run(() -> { var f = EntityMapper.get(Entities.TopLevelEntities.FormsRegistry.class); f.setActive(both, false); f.setActive(alone, false); return null; });

		check(post("alpha", mine + "/login/password", parent, csrf + "&password=" + enc("new-teen-password")).status() == 302 && signInParent("alpha", "teen.dancer", "new-teen-password") != null
			   && get("alpha", "/parent", signInParent("alpha", "teen.dancer", "teen-long-password")).status() == 302 && get("alpha", "/parent", signInParent("alpha", "teen.dancer", "teen-long-password")).headers().firstValue("Location").orElse("").contains("login"),
			   "the parent sets a new password; the old one stops working");
		check(post("alpha", mine + "/login/remove", parent, csrf).status() == 302 && get("alpha", mine, me).status() == 302, "the parent removes the login and the teen is signed out");

		seasons(studios, database, admin, teen, parent, csrf, young, other);

		alpha.run(() -> {
			var students = EntityMapper.get(StudentsRegistryEntity.class);
			students.changeRegisterValue(teen, DATE_OF_BIRTH, "null".equals(kids[2]) ? "" : kids[2], false);
			students.changeRegisterValue(young, DATE_OF_BIRTH, "null".equals(kids[3]) ? "" : kids[3], false);
			return null;
		});

	}

	private static void covers ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		String admin = signIn("alpha", "director", "pw").cookie(), base = "/productions/Spring%20Recital/covers";
		LocalDate day = Core.Utilities.Chronos.today().plusDays(30);
		long mail = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		String clara = alpha.run(() -> {
			var p = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital");
			if ( p.getStudentsByRole("Clara").length == 0 ) p.addStudentToRole("STUDENT-0002", "Clara", new String[0]);
			p.addRehearsal("Clara call", day.toString(), "4:00 PM", "5:00 PM", "Studio A", "", new String[]{ "Clara" });
			return p.getStudentsByRole("Clara")[0];
		});
		String csrf = "csrf=" + enc(token(get("alpha", base, admin).body())), a = "STUDENT-0001".equals(clara) ? "STUDENT-0003" : "STUDENT-0001", b = "STUDENT-0004";
		check(get("alpha", base, null).status() != 200 && post("alpha", base, admin, csrf + "&role=Clara&dancer=NOBODY").status() == 400, "only staff with Productions keep covers, of real dancers");
		post("alpha", base, admin, csrf + "&role=Clara&dancer=" + a);
		post("alpha", base, admin, csrf + "&role=Clara&dancer=" + b);
		check(post("alpha", base, admin, csrf + "&role=Clara&dancer=" + a).status() == 400 && alpha.run(() -> Covers.of(Uploads.store(), "Spring Recital", "Clara")).equals(List.of(a, b)),
			   "covers are kept per role in order, each once");
		post("alpha", base + "/up?role=Clara&student=" + b, admin, csrf);
		Reply page = get("alpha", base, admin);
		check(alpha.run(() -> Covers.of(Uploads.store(), "Spring Recital", "Clara")).equals(List.of(b, a)) && page.body().contains("No costume for this role"),
			   "staff reorder covers, and a cover with no costume for the role is flagged");

		check(post("alpha", base + "/used", admin, csrf + "&performance=Saturday&role=Clara&replaced=" + a + "&cover=" + b).status() == 400
			   && post("alpha", base + "/used", admin, csrf + "&performance=Saturday&role=Clara&replaced=" + clara + "&cover=" + b).status() == 302
			   && post("alpha", base + "/used", admin, csrf + "&performance=Saturday&role=Clara&replaced=" + clara + "&cover=" + a).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from cover_uses where performance = 'Saturday' and cover = '" + a + "'") == 1
			   && DatabaseCheck.count(database, "select count(*) from cover_uses") == 1, "staff record per performance who was replaced and by which cover (one entry each)");

		String row = alpha.run(() -> java.util.Arrays.stream(EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getAllUpcomingRehearsals())
			   .filter(r -> r.contains("Clara call")).findFirst().orElse(""));
		String calls = get("alpha", "/schedules/rehearsals/calls?row=" + enc(row), admin).body();
		String coverName = alpha.run(() -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay(b));
		check(calls.contains(coverName) && calls.contains("Cover") && DatabaseCheck.count(database, "select count(*) from mail_outbox") == mail,
			   "covers are on the rehearsal's call list, marked as cover, and their families get no email");

		post("alpha", "/productions/Spring%20Recital/roles/rename?role=Clara", admin, csrf + "&name=Clara2");
		check(alpha.run(() -> Covers.of(Uploads.store(), "Spring Recital", "Clara2")).size() == 2, "renaming a role keeps its covers");
		post("alpha", "/productions/Spring%20Recital/roles/rename?role=Clara2", admin, csrf + "&name=Clara");
		alpha.run(() -> {
			Sql.update(Uploads.store(), "delete from cover_uses where studio_id = {studio}");
			Sql.update(Uploads.store(), "delete from covers where studio_id = {studio}");
			var p = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class);
			p.removeRehearsal(row);
			return null;
		});

	}

	private static void costumeDetails ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		String admin = signIn("alpha", "director", "pw").cookie(), seam = signIn("alpha", "seamstress", "pw-seamstress").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.CostumesRegistry.class).createCostume("T-12", Map.of(NAME, "Snow tutu", TYPE, "Tutu", WAIST, "24")));
		String piece = "/costumes/T-12", csrf = "csrf=" + enc(token(get("alpha", piece, admin).body())), scsrf = "csrf=" + enc(token(get("alpha", piece, seam).body()));
		LocalDate today = Core.Utilities.Chronos.today();

		check(post("alpha", piece + "/colors", seam, scsrf + "&newColor=Navy&newMaterial=Tulle").status() == 302 && post("alpha", piece + "/colors", admin, csrf + "&color=Navy&material=Tulle").status() == 400
			   && post("alpha", piece + "/colors", desk, "csrf=" + enc(token(get("alpha", "/", desk).body())) + "&color=Navy&material=Tulle").status() == 403,
			   "a piece gets color + material pairs (each once), added to the studio's lists from the picker, by staff with Costumes");
		check(post("alpha", piece + "/details", admin, csrf + "&description=" + enc("Skirt and bodice") + "&condition=Worn&newBallet=Giselle&damage=30&tags=" + enc("snow, act 2")).status() == 302
			   && get("alpha", "/costumes?color=Navy&tag=snow&ballet=Giselle&condition=Worn", admin).body().contains("Snow tutu")
			   && !get("alpha", "/costumes?material=Velvet", admin).body().contains("Snow tutu"), "pieces have a description, condition, original ballet and tags, and the inventory filters by them");
		post("alpha", "/costumes/sets", admin, csrf + "&name=Snowflake");
		check(post("alpha", piece + "/sets", admin, csrf + "&set=Snowflake").status() == 302 && get("alpha", "/costumes?set=Snowflake", admin).body().contains("Snow tutu"),
			   "pieces go into sets, and the inventory finds a set's pieces");

		check(get("alpha", piece + "/duplicate?count=3", admin).body().contains("T-13\nT-14\nT-15") || get("alpha", piece + "/duplicate?count=3", admin).body().contains("T-13\r\nT-14"), "copies get IDs suggested in sequence");
		Reply copies = post("alpha", piece + "/duplicate", admin, csrf + "&ids=" + enc("T-13\nT-14"));
		check(copies.status() == 302 && get("alpha", "/costumes/T-13", admin).body().contains("Navy") && get("alpha", "/costumes?set=Snowflake", admin).body().contains("T-14")
			   && post("alpha", piece + "/duplicate", admin, csrf + "&ids=T-12").status() == 400, "duplicating copies the piece and its details under new, unused IDs");

		check(post("alpha", piece + "/alterations", seam, scsrf + "&what=" + enc("Let out the waist") + "&measurement=Waist&value=25&by=Rosa").status() == 302
			   && Double.valueOf(25).equals(alpha.run(() -> (Object) EntityMapper.get(Entities.TopLevelEntities.CostumesRegistry.class).getFieldValue("T-12", WAIST)))
			   && get("alpha", piece, admin).body().contains("Waist: 24 → 25"), "an alteration that changes a measurement updates the piece and keeps the old number");

		check(post("alpha", piece + "/checkouts", admin, csrf + "&dancer=STUDENT-0001&due=" + today.plusDays(7)).status() == 302
			   && post("alpha", piece + "/checkouts", admin, csrf + "&name=Somebody&due=" + today.plusDays(7)).status() == 400
			   && post("alpha", piece + "/rentals", admin, csrf + "&direction=" + enc("Rented out to") + "&party=" + enc("City Ballet") + "&cost=50&starts=" + today.plusDays(1) + "&due=" + today.plusDays(3)).status() == 400,
			   "a piece checked out can't go out again or be rented out until it's back");
		long open = DatabaseCheck.count(database, "select id from costume_checkouts where piece = 'T-12' and returned_on is null");
		check(post("alpha", piece + "/checkouts/" + open + "/return", admin, csrf + "&condition=" + enc("Needs repair") + "&damage=30").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from costume_checkouts where piece = 'T-12' and damage_cents = 3000 and damage_entry is not null") == 1
			   && DatabaseCheck.count(database, "select count(*) from costume_pieces where piece = 'T-12' and condition = 'Needs repair'") == 1,
			   "checking a piece back in records its condition, and damage raises a fee on the dancer's family account");
		check(post("alpha", piece + "/rentals", admin, csrf + "&direction=" + enc("Rented out to") + "&party=" + enc("City Ballet") + "&cost=50&starts=" + today.plusDays(20) + "&due=" + today.plusDays(25)).status() == 302
			   && post("alpha", piece + "/checkouts", admin, csrf + "&name=Somebody&due=" + today.plusDays(30)).status() == 400
			   && post("alpha", piece + "/checkouts", admin, csrf + "&name=Somebody&due=" + today.plusDays(10)).status() == 302, "rented-out dates block check-outs that reach them");
		check(post("alpha", "/costumes/T-12/remove", admin, csrf).status() == 400 && DatabaseCheck.count(database, "select count(*) from costume_checkouts where piece = 'T-12' and returned_on is null") == 1,
			   "a piece that's checked out can't be removed, so the record of who has it stays");

		check(post("alpha", "/costumes/T-14/remove", admin, csrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from costume_colors where piece = 'T-14'") == 0,
			   "removing a piece forgets its details");
		alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).adjust("STUDENT-0001", true, "30.00", "check", "check"));

	}

	private static void productionCostumes ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		String admin = signIn("alpha", "director", "pw").cookie(), seam = signIn("alpha", "seamstress", "pw-seamstress").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String show = "/productions/Spring%20Recital", base = show + "/costumes";
		String[] people = alpha.run(() -> {
			var costumes = EntityMapper.get(Entities.TopLevelEntities.CostumesRegistry.class);
			for ( String id : List.of("B-1", "B-2", "B-3") ) costumes.createCostume(id, Map.of(NAME, "Clara piece " + id, TYPE, "Tutu", WAIST, "23"));
			var p = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital");
			String clara = p.getStudentsByRole("Clara")[0], students = EntityMapper.get(StudentsRegistryEntity.class).getDisplay("STUDENT-0004");
			if ( p.getAllCasts().isEmpty() ) p.addCast("Cast A");
			return new String[]{ clara, students + " · STUDENT-0004", p.getAllCasts().getFirst() };
		});
		String clara = people[0], csrf = "csrf=" + enc(token(get("alpha", "/costumes/B-1", admin).body())), scsrf = "csrf=" + enc(token(get("alpha", "/costumes/B-1", seam).body()));
		post("alpha", "/costumes/sets", admin, csrf + "&name=" + enc("Clara set"));
		post("alpha", "/costumes/B-1/sets", admin, csrf + "&set=" + enc("Clara set"));
		post("alpha", "/costumes/B-2/sets", admin, csrf + "&set=" + enc("Clara set"));
		post("alpha", "/costumes/B-3/details", admin, csrf + "&description=&condition=Retired&damage=&tags=");

		check(get("alpha", base, seam).status() == 200 && get("alpha", show + "/measurements", seam).status() == 200 && get("alpha", base, desk).status() == 403
			   , "a seamstress sees a production's costumes and its dancers' measurements; staff without Costumes don't");
		check(post("alpha", base, seam, scsrf + "&role=Clara&dancer=" + clara + "&set=" + enc("Clara set")).status() == 302
			   && alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getCostumeAssignments().forStudent("Clara", clara).size()) == 2,
			   "a whole set is assigned to a dancer in one go");
		check(post("alpha", base, seam, scsrf + "&role=Clara&dancer=" + clara + "&piece=B-3").status() == 400 && post("alpha", base, seam, scsrf + "&role=Clara&dancer=STUDENT-0099&piece=B-1").status() == 400
			   && !get("alpha", base, seam).body().contains("Clara piece B-3"), "retired pieces aren't offered or assigned, and only the role's dancers and covers get costumes");
		check(get("alpha", base + "?fit=" + clara, seam).body().contains("Clara piece B-1") || get("alpha", base + "?fit=" + clara, seam).body().contains("Can&#39;t compare"), "the best fits for a dancer are suggested from their measurements");
		String one = alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getCostumeAssignments().forStudent("Clara", clara).getFirst());
		check(post("alpha", base + "/" + enc(one) + "/remove", seam, scsrf).status() == 302
			   && alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getCostumeAssignments().forStudent("Clara", clara).size()) == 1,
			   "a piece is taken off a dancer");

		String pcsrf = "csrf=" + enc(token(get("alpha", show, admin).body()));
		check(post("alpha", show + "/fee", seam, scsrf + "&amount=40").status() == 403 && post("alpha", show + "/fee", admin, pcsrf + "&amount=40").status() == 302
			   && post("alpha", show + "/fee", admin, pcsrf + "&role=Clara&amount=55").status() == 302, "staff with Productions set the production fee, for everyone and per role");
		check(submit("alpha", show + "/casting", admin, Map.of("Role", "Clara", "Dancer", people[1], "Casts", people[2])).status() == 302, "the dancer is cast");
		alpha.run(() -> { ProductionCostumes.charge("Spring Recital", "STUDENT-0004"); return null; });
		check(DatabaseCheck.count(database, "select cents from production_fee_charges where student_id = 'STUDENT-0004' and production = 'Spring Recital'") == 5500
			   && DatabaseCheck.count(database, "select count(*) from production_fee_charges where student_id = 'STUDENT-0004'") == 1, "casting a dancer charges their family the production fee once (the role's amount)");

		alpha.run(() -> {
			EntityMapper.get(TuitionEntriesRegistry.class).adjust("STUDENT-0004", true, "55.00", "check", "check");
			EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").takeOffRole("STUDENT-0004", "Clara");
			Sql.update(Uploads.store(), "delete from production_fees where studio_id = {studio}");
			return null;
		});

	}

	private static void lessons ( StudioDirectory studios, DataSource database ) throws Exception {

		studios.find("alpha").run(() -> { // so the teacher is emailed requests
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			admins.editAdminData(admins.getAdminID("coach"), EMAIL, "cora@alpha.test");
			return null;
		});
		String coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(), admin = signIn("alpha", "director", "pw").cookie();
		String abby = signInParent("alpha", "abby@alpha.test", "abby-long-password");
		String csrf = "csrf=" + enc(token(get("alpha", "/lessons", coach).body())), family = "csrf=" + enc(token(get("alpha", "/parent", abby).body()));
		LocalDate day = LocalDate.now().plusDays(20);
		String date = day.toString(), ask = family + "&dancers=" + enc("x · STUDENT-0002") + "&teacher=" + enc("Cora Lind") + "&minutes=" + enc("60 minutes") + "&day=" + date + "&starts=" + enc("6:00 AM");
		check(get("alpha", "/lessons", desk).status() == 403 && post("alpha", "/lessons/rates", coach, csrf + "&rate30=40.00&rate45=&rate60=70.00").status() == 302
			   && post("alpha", "/lessons/blocks", coach, csrf + "&weekday=&day=" + date + "&from=" + enc("6:00 AM") + "&to=" + enc("7:00 AM")).status() == 302
			   && get("alpha", "/parent/lessons", abby).body().contains("Cora Lind: 30 min $40.00, 60 min $70.00"), "a teacher sets their rates and a time they're not available; families see the prices");

		check(post("alpha", "/parent/lessons", abby, ask.replace("STUDENT-0002", "STUDENT-0001")).status() == 400 && post("alpha", "/parent/lessons", abby, ask).body().contains("has something else then")
			   && DatabaseCheck.count(database, "select count(*) from lesson_requests") == 0, "a family asks only for its own dancers, and is warned when the teacher isn't available");
		check(post("alpha", "/parent/lessons", abby, ask + "&confirm=1").status() == 302 && DatabaseCheck.count(database, "select count(*) from lesson_requests where status = 'pending'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'lesson-request:%'") == 1, "the warning doesn't stop the request, and the teacher is emailed");
		long first = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		double before = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002"));
		check(post("alpha", "/lessons/requests/" + first + "/accept", desk, csrf).status() == 403 && post("alpha", "/lessons/requests/" + first + "/accept", coach, csrf + "&reply=" + enc("See you then")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from lessons where request_id = " + first + " and room <> ''") == 1
			   && studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002")) == before - 70,
			   "the teacher accepts: a studio is assigned and the lesson is charged to the family");
		String day2 = day.format(StudentPages.DAY);
		check(get("alpha", "/schedules?view=Day&date=" + enc(day2), admin).body().contains("Private lesson: ") && get("alpha", "/students/STUDENT-0002", admin).body().contains("Private lessons")
			   && get("alpha", "/parent/children/STUDENT-0002?view=Day&date=" + enc(day2), abby).body().contains("Private lesson"), "the lesson shows on the schedule, the dancer's profile and the family's calendar");
		long lesson = DatabaseCheck.count(database, "select max(id) from lessons");
		check(post("alpha", "/parent/lessons/lesson/" + lesson + "/cancel", abby, family).status() == 302
			   && studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002")) == before,
			   "cancelling more than 24 hours ahead credits it back");

		String any = family + "&dancers=" + enc("x · STUDENT-0002") + "&teacher=" + enc("Any teacher") + "&minutes=" + enc("30 minutes") + "&day=" + date + "&starts=" + enc("8:00 AM")
			   + "&until=" + day.plusWeeks(2) + "&confirm=1";
		post("alpha", "/parent/lessons", abby, any);
		long series = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		check(post("alpha", "/lessons/requests/" + series + "/accept", coach, csrf).status() == 302 && post("alpha", "/lessons/requests/" + series + "/accept", coach, csrf).status() == 400
			   && DatabaseCheck.count(database, "select count(*) from lessons where request_id = " + series) == 3, "any teacher with a rate takes it, once; a weekly series makes each lesson");
		post("alpha", "/parent/lessons", abby, any.replace("8:00 AM", "9:00 AM"));
		long declined = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		check(post("alpha", "/lessons/requests/" + declined + "/decline", coach, csrf + "&reply=" + enc("Try Fridays")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from lesson_requests where id = " + declined + " and status = 'pending'") == 1
			   && !get("alpha", "/lessons", coach).body().contains("/lessons/requests/" + declined + "\""), "declining an any-teacher request leaves it for the others");
		DatabaseCheck.count(database, "with old as (update lesson_requests set created = now() - interval '49 hours' where id = " + declined + " returning 1) select count(*) from old");
		Lessons.hourly(studios, null);
		check(DatabaseCheck.count(database, "select count(*) from lesson_requests where id = " + declined + " and status = 'expired'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'lesson:" + declined + ":expired'") == 1, "an unanswered request expires after 48 hours, and the family is told");

		boolean cardsWere = DatabaseCheck.count(database, "select card_payments::int from studios where subdomain = 'alpha'") == 1;
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha', card_payments = true where subdomain = ?", "alpha");
		check(post("alpha", "/lessons/settings", coach, csrf + "&pay=card").status() == 403 && post("alpha", "/lessons/settings", admin, "csrf=" + enc(token(get("alpha", "/lessons", admin).body())) + "&pay=" + enc("Paid by card when it's booked")).status() == 302,
			   "only staff with Finances choose card holds");
		Reply hold = post("alpha", "/parent/lessons", abby, ask.replace(enc("6:00 AM"), enc("10:00 AM")) + "&confirm=1");
		Call session = last("/v1/checkout/sessions");
		long carded = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		check(hold.status() == 303 && "manual".equals(session.params().get("payment_intent_data[capture_method]")) && "7000".equals(session.params().get("line_items[0][price_data][unit_amount]"))
			   && DatabaseCheck.count(database, "select count(*) from lesson_requests where id = " + carded + " and status = 'holding'") == 1, "a single lesson is held on the card first");
		String sid = DatabaseCheck.value(database, "select stripe_session from lesson_requests where id = " + carded);
		webhook(event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid + "\",\"mode\":\"payment\",\"payment_status\":\"unpaid\",\"payment_intent\":\"pi_lesson_1\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"lesson\",\"request\":\"" + carded + "\"}}"), CONNECT, Instant.now());
		double cardBefore = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002"));
		check(DatabaseCheck.count(database, "select count(*) from lesson_requests where id = " + carded + " and status = 'pending'") == 1
			   && post("alpha", "/lessons/requests/" + carded + "/accept", coach, csrf).status() == 302 && "7000".equals(last("/v1/payment_intents/pi_lesson_1/capture").params().get("amount_to_capture"))
			   && studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002")) == cardBefore,
			   "once held, the teacher sees it; accepting charges the card, and the account stays even");
		post("alpha", "/parent/lessons", abby, ask.replace(enc("6:00 AM"), enc("11:00 AM")) + "&confirm=1");
		long released = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		webhook(event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + DatabaseCheck.value(database, "select stripe_session from lesson_requests where id = " + released)
			   + "\",\"mode\":\"payment\",\"payment_status\":\"unpaid\",\"payment_intent\":\"pi_lesson_2\",\"metadata\":{\"studio\":\"alpha\",\"kind\":\"lesson\",\"request\":\"" + released + "\"}}"), CONNECT, Instant.now());
		check(post("alpha", "/lessons/requests/" + released + "/decline", coach, csrf + "&reply=" + enc("Away that week")).status() == 302
			   && last("/v1/payment_intents/pi_lesson_2/cancel").path().endsWith("/cancel") && CALLS.stream().anyMatch(c -> c.path().equals("/v1/payment_intents/pi_lesson_2/cancel")),
			   "declining releases the card hold");
		post("alpha", "/parent/lessons", abby, ask.replace(enc("6:00 AM"), enc("12:00 PM")) + "&confirm=1");
		long lapsed = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		webhook(event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + DatabaseCheck.value(database, "select stripe_session from lesson_requests where id = " + lapsed)
			   + "\",\"mode\":\"payment\",\"payment_status\":\"unpaid\",\"payment_intent\":\"pi_lesson_3\",\"metadata\":{\"studio\":\"alpha\",\"kind\":\"lesson\",\"request\":\"" + lapsed + "\"}}"), CONNECT, Instant.now());
		DatabaseCheck.count(database, "with old as (update lesson_requests set created = now() - interval '49 hours' where id = " + lapsed + " returning 1) select count(*) from old");
		Lessons.hourly(studios, stripe(stripePort));
		check(CALLS.stream().anyMatch(c -> c.path().equals("/v1/payment_intents/pi_lesson_3/cancel")), "an expired request lets the card hold go");
		post("alpha", "/parent/lessons", abby, ask.replace(enc("6:00 AM"), enc("1:00 PM")) + "&confirm=1");
		long early = DatabaseCheck.count(database, "select max(id) from lesson_requests");
		post("alpha", "/parent/lessons/" + early + "/cancel", abby, family);
		webhook(event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + DatabaseCheck.value(database, "select stripe_session from lesson_requests where id = " + early)
			   + "\",\"mode\":\"payment\",\"payment_status\":\"unpaid\",\"payment_intent\":\"pi_lesson_4\",\"metadata\":{\"studio\":\"alpha\",\"kind\":\"lesson\",\"request\":\"" + early + "\"}}"), CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from lesson_requests where id = " + early + " and status = 'cancelled'") == 1
			   && CALLS.stream().anyMatch(c -> c.path().equals("/v1/payment_intents/pi_lesson_4/cancel")), "a request cancelled before the card hold arrives lets the hold go when it does");
		check(post("alpha", "/parent/lessons", abby, ask.replace(enc("6:00 AM"), enc("11:30 PM")) + "&confirm=1").status() == 400, "a lesson can't run past midnight");
		Accounts.update(database, "update studios set stripe_account = null, card_payments = " + cardsWere + " where subdomain = ?", "alpha");

	}

	private static void sales ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/sales/items", admin).body()));
		java.util.function.Function<String, Long> ledger = code -> { try { return DatabaseCheck.count(database, "select coalesce(sum(l.cents), 0) from ledger_lines l join ledger_accounts a on a.id = l.account_id "
			   + "where a.code = '" + code + "' and a.studio_id = (select id from studios where subdomain = 'alpha')"); } catch ( Exception e ) { throw new IllegalStateException(e); } };
		check(get("alpha", "/sales", desk).status() == 403 && get("alpha", "/sales/items", desk).status() == 403 && post("alpha", "/sales/settings", desk, csrf + "&rate=5").status() == 403,
			   "the register, items and tax need the Sales (and Finances) permission");
		for ( String place : List.of("Sales shelf", "Sales closet") )
			post("alpha", Locations.PAGE + "/places", admin, csrf + "&kind=storage&name=" + enc(place) + "&campus=" + enc(Locations.OUTSIDE));
		long shelf = DatabaseCheck.count(database, "select id from locations where name = 'Sales shelf'"), closet = DatabaseCheck.count(database, "select id from locations where name = 'Sales closet'");
		check(post("alpha", "/sales/settings", admin, csrf + "&rate=8.25").status() == 302
			   && post("alpha", "/sales/items", admin, csrf + "&name=Leotard&barcode=LEO-1&price=30.00&taxable=Taxed&low=2").status() == 302
			   && post("alpha", "/sales/items", admin, csrf + "&name=Tights&barcode=&price=12&taxable=" + enc("Not taxed") + "&low=").status() == 302
			   && post("alpha", "/sales/items", admin, csrf + "&name=leotard&barcode=&price=1&taxable=Taxed&low=").status() == 400
			   && post("alpha", "/sales/items", admin, csrf + "&name=Shoes&barcode=" + enc("<b>") + "&price=1&taxable=Taxed&low=").status() == 400, "items need a unique name, a price and a plain barcode");
		long leotard = DatabaseCheck.count(database, "select id from sale_items where name = 'Leotard'");
		check(post("alpha", "/sales/stock/received", admin, csrf + "&item=Leotard&place=" + enc("Sales shelf") + "&count=5").status() == 302
			   && post("alpha", "/sales/stock/move", admin, csrf + "&item=Leotard&from=" + enc("Sales shelf") + "&to=" + enc("Sales closet") + "&count=2").status() == 302
			   && DatabaseCheck.count(database, "select count from sale_stock where item_id = " + leotard + " and location_id = " + shelf) == 3
			   && DatabaseCheck.count(database, "select count from sale_stock where item_id = " + leotard + " and location_id = " + closet) == 2
			   && DatabaseCheck.count(database, "select count(*) from stock_moves where item_id = " + leotard) == 3, "stock is received and moved per location, and every change is logged");

		String at = "&at=" + shelf;
		check(post("alpha", "/sales/cart", admin, csrf + at + "&code=LEO-1").status() == 302 && post("alpha", "/sales/cart", admin, csrf + at + "&code=leo-1").status() == 302
			   && post("alpha", "/sales/cart", admin, csrf + at + "&code=tigh").status() == 302
			   && get("alpha", "/sales?at=" + shelf, admin).body().contains("$76.95"), "a scanned barcode (either case) or part of a name adds to the cart; tax is added on taxed items only");
		check(post("alpha", "/sales/cart", admin, csrf + at + "&code=nothing").status() == 302 && get("alpha", "/sales?at=" + shelf, admin).body().contains("or scanned as")
			   && !get("alpha", "/sales?at=" + shelf, admin).body().contains("or scanned as"), "a scan that finds nothing says so once on the register page (a refresh doesn't send it again)");
		check(post("alpha", "/sales/checkout", admin, csrf + "&buyer=walk-in&method=account").status() == 400, "a walk-in can't be charged to an account");
		double before = alphaBalance(studios);
		check(post("alpha", "/sales/checkout", admin, csrf + "&buyer=STUDENT-0002&method=account").status() == 302 && alphaBalance(studios) == before - 76.95
			   && DatabaseCheck.count(database, "select count from sale_stock where item_id = " + leotard + " and location_id = " + shelf) == 1
			   && ledger.apply("sales") == -7200 && ledger.apply("sales_tax") == -495
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'sale:%'") == 1, "charged to the family's account: stock comes off, Books gets the sale and the tax, a receipt is emailed");
		long first = DatabaseCheck.count(database, "select max(id) from sales");
		check(get("alpha", "/sales/" + first + "/receipt", admin).body().contains("2 × Leotard") && !get("beta", "/sales/" + first + "/receipt", signIn("beta", "director", "pw").cookie()).body().contains("Leotard"),
			   "the receipt page lists the items; another studio can't open the sale");
		long cash = ledger.apply("cash");
		post("alpha", "/sales/cart", admin, csrf + at + "&item=" + DatabaseCheck.count(database, "select id from sale_items where name = 'Tights'"));
		check(post("alpha", "/sales/checkout", admin, csrf + "&buyer=walk-in&name=" + enc("Visitor") + "&method=cash").status() == 302 && ledger.apply("cash") == cash + 1200, "a walk-in pays cash, recorded");
		check(post("alpha", "/sales/" + first + "/refund", desk, csrf).status() == 403 && post("alpha", "/sales/" + first + "/refund", admin, csrf).status() == 302 && alphaBalance(studios) == before
			   && DatabaseCheck.count(database, "select count from sale_stock where item_id = " + leotard + " and location_id = " + shelf) == 3 && ledger.apply("sales") == -1200 && ledger.apply("sales_tax") == 0
			   && post("alpha", "/sales/" + first + "/refund", admin, csrf).status() == 400 && post("alpha", "/sales/" + first + "/refund", admin, csrf).body().contains("already refunded"), "a refund credits the account back, returns the stock and reverses Books, once");

		boolean cardsWere = DatabaseCheck.count(database, "select card_payments::int from studios where subdomain = 'alpha'") == 1;
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha', card_payments = true where subdomain = ?", "alpha");
		post("alpha", "/sales/cart", admin, csrf + at + "&code=LEO-1");
		Reply away = post("alpha", "/sales/checkout", admin, csrf + "&buyer=walk-in&email=" + enc("guest@example.test") + "&method=stripe");
		Call session = last("/v1/checkout/sessions");
		long carded = DatabaseCheck.count(database, "select max(id) from sales");
		check(away.status() == 303 && "3000".equals(session.params().get("line_items[0][price_data][unit_amount]")) && "248".equals(session.params().get("line_items[1][price_data][unit_amount]"))
			   && "sale".equals(session.params().get("metadata[kind]")) && DatabaseCheck.count(database, "select count(*) from sales where id = " + carded + " and status = 'pending'") == 1,
			   "a card at Stripe on the desk computer: the items and the tax go to Stripe's page");
		String sid = DatabaseCheck.value(database, "select stripe_session from sales where id = " + carded);
		String paid = event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid + "\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_sale_1\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"sale\",\"sale\":\"" + carded + "\"}}");
		webhook(paid, CONNECT, Instant.now());
		webhook(paid, CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from sales where id = " + carded + " and status = 'paid' and payment_intent = 'pi_sale_1'") == 1
			   && DatabaseCheck.count(database, "select count from sale_stock where item_id = " + leotard + " and location_id = " + shelf) == 2, "Stripe's event marks it paid and takes the stock off, once");
		check(post("alpha", "/sales/" + carded + "/refund", admin, csrf).status() == 302 && "pi_sale_1".equals(last("/v1/refunds").params().get("payment_intent")), "a card sale is refunded at Stripe");

		post("alpha", "/sales/cart", admin, csrf + at + "&code=LEO-1");
		check(post("alpha", "/sales/checkout", admin, csrf + "&buyer=STUDENT-0002&method=" + enc("saved card")).body().contains("no card saved"), "the saved card needs a card saved for auto-pay");
		long family = studios.find("alpha").run(() -> Families.of((PostgresStore) studios.find("alpha").store(), "STUDENT-0002"));
		execute(database, "insert into autopay_authorizations (studio_id, family_id, parent_id, method, typed_name, wording) values ((select id from studios where subdomain = 'alpha'), " + family
			   + ", 'check', 'card', '\\x00', 'check')");
		execute(database, "insert into autopays (studio_id, family_id, parent_id, customer, payment_method, method, label, authorization_id) values ((select id from studios where subdomain = 'alpha'), " + family
			   + ", 'check', 'cus_sale', 'pm_sale', 'card', 'Visa ending 4242', (select max(id) from autopay_authorizations))");
		check(post("alpha", "/sales/checkout", admin, csrf + "&buyer=STUDENT-0002&method=" + enc("saved card")).status() == 302 && "pm_sale".equals(last("/v1/payment_intents").params().get("payment_method"))
			   && "3248".equals(last("/v1/payment_intents").params().get("amount")) && DatabaseCheck.count(database, "select count(*) from sales where status = 'paid' and method = 'saved card'") == 1,
			   "the family's saved card is charged off-session");
		execute(database, "update autopays set ended = now(), ended_by = 'check' where customer = 'cus_sale'");
		Accounts.update(database, "update studios set stripe_account = null, card_payments = " + cardsWere + " where subdomain = ?", "alpha");

		check(post("alpha", "/sales/stock/count?at=" + shelf, admin, csrf + "&count-" + leotard + "=10").status() == 302
			   && DatabaseCheck.count(database, "select count from sale_stock where item_id = " + leotard + " and location_id = " + shelf) == 10
			   && DatabaseCheck.count(database, "select count(*) from stock_moves where reason = 'counted'") == 1, "a stock count posts the difference in one go");
		check(post("alpha", Locations.PAGE + "/places/" + shelf + "/remove", admin, csrf).status() != 302 && DatabaseCheck.count(database, "select count(*) from locations where id = " + shelf) == 1,
			   "a location with stock or sales can't be removed");
		check(get("alpha", "/sales/report", admin).body().contains("Best sellers") && get("alpha", "/sales/report?item=Leotard", admin).body().contains("Leotard")
			   && get("alpha", "/sales/report", desk).status() == 403, "the sales report, by item and location, for Sales or Finances");

	}

	private static String operator;

	private static Reply ops ( String path, String form ) throws Exception {

		return sendTo("localhost", path, operator, form == null ? HttpRequest.newBuilder().GET()
			   : HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(form)).header("Content-Type", "application/x-www-form-urlencoded"));

	}

	/** Fixes from the integration test of 2026-12-23. */
	private static void qaFixes () throws Exception {

		String staff = signIn("alpha", "director", "pw").cookie();
		Reply lost = get("alpha", "/no-such-page", staff), anon = get("alpha", "/no-such-page", null), nowhere = sendTo("nosuchstudio.localhost", "/", null, HttpRequest.newBuilder().GET());
		check(lost.status() == 404 && lost.body().contains("Page not found") && lost.body().contains("/logout") && anon.status() == 404 && nowhere.status() == 404
			   && anon.body().equals(nowhere.body()) && anon.body().contains("Page not found") && !nowhere.body().contains("alpha"),
			   "a missing page is a real page (with the menu when signed in); a missing page and an unknown studio look the same to anyone else");
		try ( java.net.Socket raw = new java.net.Socket("127.0.0.1", port) ) {
			raw.getOutputStream().write("GET / HTTP/1.1\r\nHost: alpha.localhost\r\nthis is not a header\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
			raw.setSoTimeout(5000);
			StringBuilder answer = new StringBuilder();
			byte[] chunk = new byte[1024];
			try {
				for ( int n; !answer.toString().contains("\r\n\r\n") && (n = raw.getInputStream().read(chunk)) > 0; ) answer.append(new String(chunk, 0, n, StandardCharsets.US_ASCII));
			} catch ( java.net.SocketTimeoutException e ) { /* checked below */ }
			check(answer.toString().startsWith("HTTP/1.1 400") && answer.toString().contains("X-Content-Type-Options: nosniff") && answer.toString().contains("Content-Security-Policy:"), "even a request too broken to read gets the safety headers");
		}

		check(Core.Utilities.FieldRules.timeRange("6 - 4:30 PM") == null && Core.Utilities.FieldRules.timeRange("5 - 5 PM") == null
			   && Core.Utilities.FieldRules.timeRange("4:30 - 6 PM") != null, "a class has to end after it starts");
		String admin = signIn("alpha", "director", "pw").cookie(), csrf = "csrf=" + enc(token(get("alpha", "/books", admin).body()));
		check(post("alpha", "/books/accounts", admin, csrf + "&kind=expense&name=" + enc("Check Rent")).status() == 302
			   && post("alpha", "/books/accounts", admin, csrf + "&kind=expense&name=" + enc("check rent")).status() == 422, "two Books accounts can't share a name (the money forms pick by name)");
		String profile = get("alpha", "/students/STUDENT-0001/profile", admin).body(), pcsrf = "csrf=" + enc(token(profile)), sent = pcsrf;
		java.util.regex.Matcher shown = java.util.regex.Pattern.compile("name=\"(f\\d)\" value=\"([^\"]*)\"").matcher(profile);
		while ( shown.find() ) sent += "&" + shown.group(1) + "=" + enc(shown.group(1).equals("f3") ? "801-555-0199" : shown.group(2).replace("&#39;", "'").replace("&#34;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&"));
		check(profile.contains("<option value=\"Female\"") && profile.contains("placeholder=\"MM/DD/YYYY\"") && profile.matches("(?s).*value=\"\\d\\d/\\d\\d/\\d{4}\".*")
			   && post("alpha", "/students/STUDENT-0001/profile", admin, sent + "&f5=Female").status() == 302 && get("alpha", "/students/STUDENT-0001", admin).body().contains("801-555-0199")
			   && post("alpha", "/students/STUDENT-0001/profile", admin, sent.replace("801-555-0199", "12") + "&f5=Female").status() != 302,
			   "a student's profile edits the phone (checked), offers gender as a choice and shows the birth date as MM/DD/YYYY");

	}

	private static void plan ( Core.Databases.Studio studio, String student, String plan ) throws Exception {

		studio.run(() -> { EntityMapper.get(StudentsRegistryEntity.class).getStudent(student).saveField(TUITION_PLAN, plan == null ? "-1" : plan, false); return null; });

	}

	private static long rollCard ( Core.Databases.Studio studio, PostgresStore store, String student ) throws Exception {

		return studio.run(() -> Sql.one(store, "select used::bigint from punch_cards where studio_id = {studio} and student = ? and name = 'Roll card'", student));

	}

	private static void rollCall ( StudioDirectory studios ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		check(get("alpha", "/roll-call?day=" + LocalDate.now().plusDays(1), admin).status() == 404 && get("alpha", "/roll-call?day=" + LocalDate.now().minusDays(8), admin).status() == 404,
			   "roll call is for the last week, never ahead");
		String page = null;
		for ( int back = 0; back <= 7 && page == null; back++ ) {
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("href=\"(/roll-call/\\d{4}-\\d\\d-\\d\\d/[A-Za-z0-9-]+)\"").matcher(get("alpha", "/roll-call?day=" + LocalDate.now().minusDays(back), admin).body());
			if ( m.find() ) page = m.group(1);
		}
		check(page != null, "roll call lists the classes that met in the last week");
		if ( page == null ) return;
		String body = get("alpha", page, admin).body(), csrf = "csrf=" + enc(token(body));
		java.util.regex.Matcher here = java.util.regex.Pattern.compile("action=\"(" + java.util.regex.Pattern.quote(page) + "/(STUDENT-\\d+)/here)\"").matcher(body);
		check(here.find(), "a class's roll call lists its students");
		String student = here.group(2), url = here.group(1);
		double before = studios.find("alpha").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student));
		LocalDate onDay = LocalDate.parse(page.split("/")[2]);
		int visits = studios.find("alpha").run(() -> AttendanceRegistry.visits(onDay, onDay, student).size());
		check(get("alpha", page, desk).status() == 404 && post("alpha", url, desk, "csrf=" + enc(token(get("alpha", "/", desk).body()))).status() == 404, "only Attendance or the class's own teacher takes roll call");
		check(post("alpha", url, admin, csrf).status() == 302 && get("alpha", page, admin).body().contains(page + "/" + student + "/away")
			   && post("alpha", url, admin, csrf).status() == 302 && studios.find("alpha").run(() -> AttendanceRegistry.visits(onDay, onDay, student).size()) == visits + 1,
			   "marking a student here saves one visit (marking twice doesn't double it)");
		check(post("alpha", page + "/" + student + "/away", admin, csrf).status() == 302 && !get("alpha", page, admin).body().contains(page + "/" + student + "/away")
			   && studios.find("alpha").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student)) == before, "taking it back removes the visit and gives any class charge back");

		// marked by mistake more than once: every charge and punch comes back, whatever the student's plan
		var alpha = studios.find("alpha");
		String cell = page + "/" + student + "/", className = alpha.run(() -> Rosters.byId(url.split("/")[3]).name());
		java.util.function.Supplier<Double> balance = () -> { try { return alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student)); } catch ( Exception e ) { throw new RuntimeException(e); } };
		String ownPlan = alpha.run(() -> EntityMapper.get(StudentsRegistryEntity.class).getStudent(student).getFieldValue(TUITION_PLAN));
		double ownPrice = alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).classPrice());
		alpha.run(() -> { EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).setClassPrice(20); return null; });
		String planPage = "/students/" + student + "/plan";
		check(post("alpha", planPage, admin, csrf + "&f0=" + enc("Drop-in") + "&f1=0").status() == 302 && alpha.run(() -> TuitionPricing.plan(TuitionPricing.settings(Uploads.store()), student)).equals(TuitionPricing.DROP_IN)
			   && alpha.run(() -> TuitionPricing.checkInPrice(student, className, onDay)) == 20, "the plan chosen on a student's Plan and discount page is the one they're charged by");
		boolean charged = true, returned = true;
		for ( int i = 0; i < 3; i++ ) {
			post("alpha", cell + "here", admin, csrf);
			charged &= balance.get() < before - 0.005;
			post("alpha", cell + "away", admin, csrf);
			returned &= Math.abs(balance.get() - before) < 0.005;
		}
		check(charged && returned, "marked here by mistake again and again, a class is charged and given back every time");

		plan(alpha, student, PunchCards.PLAN);
		PostgresStore store = (PostgresStore) alpha.store();
		alpha.run(() -> Sql.update(store, "insert into punch_cards (studio_id, student, name, classes, used, starts, expires, price, sold_by) values ({studio}, ?, 'Roll card', 5, 2, current_date - 10, current_date + 10, 0, 'check')", student));
		charged = returned = true;
		for ( int i = 0; i < 2; i++ ) {
			post("alpha", cell + "here", admin, csrf);
			charged &= rollCard(alpha, store, student) == 3;
			post("alpha", cell + "away", admin, csrf);
			returned &= rollCard(alpha, store, student) == 2;
		}
		check(charged && returned && Math.abs(balance.get() - before) < 0.005, "taking back a class paid with a punch returns the punch, and only that one");
		alpha.run(() -> Sql.update(store, "delete from punch_cards where studio_id = {studio} and student = ? and name = 'Roll card'", student));

		plan(alpha, student, TuitionPricing.MONTHLY);
		boolean again = alpha.run(() -> {
			var entries = EntityMapper.get(TuitionEntriesRegistry.class);
			java.time.LocalTime at = java.time.LocalTime.of(9, 0);
			int extra = 0;
			while ( Math.abs(entries.balance(student) - before) < 0.005 && extra < 60 ) AttendanceRegistry.markPresent(student, "Extra " + ++extra, onDay, at, at.plusHours(1)); // until the plan is used up
			String last = "Extra " + extra;
			double owed = entries.balance(student);
			AttendanceRegistry.unmark(student, last, onDay);
			entries.unchargeClass(student, last, onDay, "check");
			AttendanceRegistry.markPresent(student, last, onDay, at, at.plusHours(1));
			boolean same = owed < before - 0.005 && Math.abs(entries.balance(student) - owed) < 0.005;
			for ( int i = 1; i <= extra; i++ ) AttendanceRegistry.unmark(student, "Extra " + i, onDay);
			entries.unchargeClass(student, last, onDay, "check");
			return same;
		});
		check(again && Math.abs(balance.get() - before) < 0.005, "on a monthly plan, an extra class taken back and marked again is charged again");
		plan(alpha, student, ownPlan);
		alpha.run(() -> { EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).setClassPrice(ownPrice); return null; });

		// marks: late, left early, in observation
		java.util.function.Supplier<AttendanceRegistry.Visit> visit = () -> {
			try {
				return alpha.run(() -> AttendanceRegistry.visits(onDay, onDay, student).stream().filter(v -> v.className().equals(className)).findFirst().orElse(null));
			} catch ( Exception e ) { throw new RuntimeException(e); }
		};
		check(post("alpha", cell + "left", admin, csrf).status() == 404 && post("alpha", cell + "not-late", admin, csrf).status() == 404 && post("alpha", cell + "nonsense", admin, csrf).status() == 404 && visit.get() == null,
			   "only someone in class can be marked as leaving early");
		check(post("alpha", cell + "late", admin, csrf).status() == 302 && post("alpha", cell + "left", admin, csrf).status() == 302 && post("alpha", cell + "observe", admin, csrf).status() == 302
			   && visit.get().marks().equals(List.of("Late", "Left early", "In observation")) && get("alpha", page, admin).body().contains("Late, Left early, In observation")
			   && get("alpha", "/students/" + student + "/attendance", admin).body().contains("Late, Left early, In observation"), "late, left early and in observation show on roll call and the student's attendance");
		check(alpha.run(() -> AttendanceRegistry.visits(onDay, onDay, student).size()) == visits + 1, "a marked student has one visit, which counts as attendance");
		post("alpha", cell + "not-late", admin, csrf);
		post("alpha", cell + "not-left", admin, csrf);
		check(visit.get().marks().equals(List.of("In observation")), "a mark can be taken off again");
		java.time.LocalTime in = visit.get().in(), out = visit.get().out();
		int full = visit.get().minutes();
		alpha.run(() -> {
			AttendanceRegistry.mark(student, className, onDay, LATE, Core.Utilities.Chronos.standardizeTime(in.plusMinutes(10)));
			AttendanceRegistry.mark(student, className, onDay, LEFT_EARLY, Core.Utilities.Chronos.standardizeTime(out.minusMinutes(5)));
			return null;
		});
		check(visit.get().minutes() == full - 15 && visit.get().in().equals(in.plusMinutes(10)), "the time tapped shortens the student's hours");
		post("alpha", cell + "not-late", admin, csrf);
		post("alpha", cell + "not-left", admin, csrf);
		check(visit.get().minutes() == full, "taking the marks off brings the full class back");
		post("alpha", cell + "away", admin, csrf);

		// excused: the class's own teacher sees it but only Attendance records it
		String teacher = alpha.run(() -> {
			var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			String role = roles.createRole("Roll teacher"), name = Entities.TopLevelEntities.SchedulesRegistry.teachers(Rosters.byId(url.split("/")[3]).teacher()).getFirst();
			roles.editRole(role, "Roll teacher", Map.of(), true);
			admins.update(admins.createAdmin("rollteacher", "pw-rollteacher"), role, true, name.substring(0, name.indexOf(' ')), name.substring(name.indexOf(' ') + 1));
			return signIn("alpha", "rollteacher", "pw-rollteacher").cookie();
		});
		Reply taught = get("alpha", page, teacher);
		String theirs = "csrf=" + enc(token(get("alpha", "/", teacher).body()));
		check(taught.status() == 200 && !taught.body().contains(cell + "excuse") && post("alpha", cell + "excuse", teacher, theirs).status() == 404 && !alpha.run(() -> AttendanceRegistry.away(student, onDay)),
			   "a teacher takes their class's roll but can't excuse anyone without Attendance");
		check(post("alpha", cell + "excuse", admin, csrf).status() == 302 && alpha.run(() -> AttendanceRegistry.away(student, onDay) && !AttendanceRegistry.away(student, onDay.minusDays(1)))
			   && get("alpha", "/students/" + student + "/attendance", admin).body().contains("Excused at roll call"), "Attendance excuses a student for that one day from roll call");
		String excused = get("alpha", page, teacher).body();
		check(excused.contains(">Excused<") && !excused.contains(cell + "late") && post("alpha", cell + "late", admin, csrf).status() == 404 && post("alpha", cell + "left", admin, csrf).status() == 404 && visit.get() == null,
			   "an excused student shows as Excused and can't be marked late or as leaving early");
		check(post("alpha", page + "/all", admin, csrf).status() == 302 && visit.get() == null, "marking the others here skips an excused student");
		check(post("alpha", cell + "observe", admin, csrf).status() == 302 && visit.get().marks().equals(List.of("In observation")) && post("alpha", cell + "left", admin, csrf).status() == 404,
			   "an excused student who comes anyway can be marked in observation");
		java.util.regex.Matcher absence = java.util.regex.Pattern.compile("(/students/" + student + "/absences/\\d+)/remove").matcher(get("alpha", "/students/" + student + "/attendance", admin).body());
		check(absence.find() && post("alpha", absence.group(1) + "/remove", admin, csrf).status() == 302 && post("alpha", cell + "away", admin, csrf).status() == 302 && get("alpha", page, admin).body().contains(cell + "late"),
			   "removing the absence puts the student back on the normal roll");

	}

	private static void spanish ( StudioDirectory studios, DataSource database ) throws Exception {

		String es = "; lang=es", director = signIn("alpha", "director", "pw").cookie();
		Reply login = get("alpha", "/parent/login", "none" + es), switched = get("alpha", "/parent/language?to=es", null);
		check(login.body().contains("<html lang=\"es\"") && login.body().contains("Parent sign-in") && login.body().contains(">English<") && get("alpha", "/parent/login", null).body().contains(">Español<") && switched.status() == 302
			   && switched.headers().allValues("Set-Cookie").stream().anyMatch(c -> c.startsWith("lang=es") && c.contains("HttpOnly")), "the sign-in page switches to Spanish in this browser; drafts aren't used until approved");
		check(get("alpha", Words.PANEL, director).status() == 404 && sendTo("localhost", Words.PANEL, null, HttpRequest.newBuilder().GET()).status() == 302
			   && sendTo("localhost", Words.PANEL + "/approve-all", null, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(""))).status() == 403, "only the operator opens or approves the phrase book");
		Reply panel = ops(Words.PANEL, null);
		String csrf = "csrf=" + enc(token(panel.body()));
		long family = count(database, "select id from words where english = 'Your family'"), signedAs = count(database, "select id from words where english = 'Signed in as {1}'");
		check(panel.body().contains("Waiting for review") && panel.body().contains("Acceso para padres") && panel.body().contains("Parent sign-in"), "the operator reads each phrase in English and Spanish side by side");
		check(ops(Words.PANEL + "/" + family, csrf + "&spanish=" + enc("Tu familia {1}")).status() == 400 && ops(Words.PANEL + "/" + signedAs, csrf + "&spanish=" + enc("Sesión iniciada")).status() == 400
			   && ops(Words.PANEL + "/" + family, csrf + "&spanish=" + enc("Tu familia")).status() == 302
			   && count(database, "select count(*) from words where id = " + family + " and approved and spanish = 'Tu familia' and changed_by = 'operator'") == 1,
			   "a correction keeps exactly the phrase's values ({1}...) and counts as approved");
		check(ops(Words.PANEL + "/approve-all", csrf).status() == 302 && count(database, "select count(*) from words where not approved") == 0, "the operator approves all the drafts at once");
		String abby = signInParent("alpha", "abby@alpha.test", "abby-long-password"), home = get("alpha", "/parent", abby + es).body();
		check(home.contains("<html lang=\"es\"") && home.contains("Tu familia") && home.contains("Cerrar sesión") && home.contains("Sesión iniciada como Abby Ruiz") && home.contains("Bea Zamora"),
			   "a family's portal is in Spanish; names and what the studio wrote stay as written");
		check(!get("alpha", "/parent", abby).body().contains("Tu familia") && !get("alpha", "/", director + es).body().contains("Cerrar sesión"), "without the choice, and on staff pages, it stays English");
		Reply kiosk = get("alpha", "/kiosk", "none" + es), pair = send("alpha", "/kiosk/api/pair", "none" + es, HttpRequest.newBuilder()
			   .POST(HttpRequest.BodyPublishers.ofString("{\"code\":\"NOPE1234\"}")).header("Content-Type", "application/json"));
		check(kiosk.body().contains("data-lang=\"es\"") && kiosk.body().contains("Vincular este quiosco") && (pair.body().contains("Ese código no funcionó") || pair.body().contains("Demasiados códigos incorrectos")), "the kiosk switches to Spanish, its answers too");
		Reply menu = get("alpha", "/parent/menu", abby + es);
		check(menu.body().contains("Idioma") && post("alpha", "/parent/language", abby, "csrf=" + enc(token(menu.body())) + "&language=" + enc("Español")).status() == 302
			   && count(database, "select count(*) from languages where who = 'abby@alpha.test' and lang = 'es'") == 1, "a parent saves their language");
		Reply again = get("alpha", "/parent/login", null);
		Reply in = post("alpha", "/parent/login", again.cookie(), "csrf=" + enc(token(again.body())) + "&email=" + enc("abby@alpha.test") + "&password=" + enc("abby-long-password"));
		check(in.headers().allValues("Set-Cookie").stream().anyMatch(c -> c.startsWith("lang=es")), "signing in on another device brings their language back");
		var alpha = studios.find("alpha");
		alpha.run(() -> Mail.queue((PostgresStore) alpha.store(), "Alpha Ballet", new Mail.Message("abby@alpha.test", null, "New message from Alpha Ballet",
			   "Hello Abby Ruiz,\n\nPlease reply there rather than to this email.\nBring your pointe shoes on Saturday.\nHi, everyone!\nSeason Finale\nLevel Up Jazz"), "check-spanish"));
		String mail = lastMail(studios, database, "alpha");
		check(mail.startsWith("Hola, Abby Ruiz:") && mail.contains("Por favor, responda ahí") && mail.contains("Bring your pointe shoes on Saturday.") && mail.contains("\nHi, everyone!\nSeason Finale\nLevel Up Jazz"), "a family's emails follow their language; what the studio wrote stays");
		execute(database, "delete from languages");
		Reply spanishLogin = get("alpha", "/parent/login", "none" + es);
		post("alpha", "/parent/login", spanishLogin.cookie() + es, "csrf=" + enc(token(spanishLogin.body())) + "&email=" + enc("abby@alpha.test") + "&password=" + enc("abby-long-password"));
		check(count(database, "select count(*) from languages where who = 'abby@alpha.test' and lang = 'es'") == 1, "choosing Español on the sign-in page carries to the family's emails");
		execute(database, "delete from languages");

	}

	private static void payroll ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), coach = signIn("alpha", "coach", "pw-coach").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/payroll", admin).body())), alpha = "(select id from studios where subdomain = 'alpha')";
		String[] ids = studios.find("alpha").run(() -> {
			var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
			String c = admins.getAdminID("coach"), d = admins.getAdminID("director");
			return new String[]{ c, d, Meetings.teacherName(c), Meetings.teacherName(d) };
		});
		check(get("alpha", "/payroll", desk).status() == 403 && get("alpha", "/payroll", coach).status() == 403 && get("alpha", "/payroll/mine", coach).status() == 404,
			   "payroll needs Finances; My pay only exists for people whose pay is set");
		check(post("alpha", "/payroll/settings", admin, csrf + "&period=Monthly&anchor=2027-01-04&share=20").status() == 302
			   && post("alpha", "/payroll/people", admin, csrf + "&admin=" + enc(ids[2]) + "&type=" + enc("By the hour") + "&rate=40&salary=&hours=").status() == 302
			   && post("alpha", "/payroll/people", admin, csrf + "&admin=" + enc(ids[3]) + "&type=" + enc("Office, set hours") + "&rate=20&salary=&hours=").status() == 400
			   && post("alpha", "/payroll/people", admin, csrf + "&admin=" + enc(ids[3]) + "&type=" + enc("Office, set hours") + "&rate=20&salary=&hours=10").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from pay_setups where position(convert_to('hourly', 'UTF8') in terms) > 0 or position(convert_to('office', 'UTF8') in terms) > 0") == 0
			   && DatabaseCheck.count(database, "select count(*) from pay_setups") == 2, "pay is set per person (office staff need their hours) and stored sealed");
		String[] nora = studios.find("alpha").run(() -> new String[]{ EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).createTeacher("Nora", "Contract"),
			   EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getAdminID("bookingsdesk") });
		check(get("alpha", "/payroll", admin).body().contains("Nora Contract (no sign-in)") && get("alpha", "/masterclasses/" + DatabaseCheck.count(database, "select max(id) from masterclasses where studio_id = " + alpha), admin).body().contains("Nora Contract (no sign-in)")
			   && post("alpha", "/payroll/people", admin, csrf + "&admin=" + enc("Nora Contract (no sign-in)") + "&type=" + enc("By the hour") + "&rate=30&salary=&hours=").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from pay_setups where admin = 'teacher-" + nora[0] + "'") == 1, "a teacher with no sign-in can be paid (and teach a masterclass)");
		studios.find("alpha").run(() -> { EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).editTeacherData(nora[0], LINKED_ADMIN, nora[1]); return null; });
		check(get("alpha", "/payroll", admin).status() == 200 && DatabaseCheck.count(database, "select count(*) from pay_setups where admin like 'teacher-%'") == 0
			   && DatabaseCheck.count(database, "select count(*) from pay_setups where admin = '" + nora[1] + "'") == 1 && !get("alpha", "/payroll", admin).body().contains("Nora Contract (no sign-in)"),
			   "once that teacher gets a sign-in, their pay moves to the account (nothing is paid twice)");
		post("alpha", "/payroll/people/" + nora[1] + "/remove", admin, csrf);
		long masterclass = DatabaseCheck.count(database, "select max(id) from masterclasses where studio_id = " + alpha);
		execute(database, "update masterclasses set day = current_date + 5 where id = " + masterclass);
		String mcsrf = "csrf=" + enc(token(get("alpha", "/masterclasses/" + masterclass, admin).body()));
		check(post("alpha", "/masterclasses/" + masterclass + "/studio-teacher", admin, mcsrf + "&teacher=" + enc("Nobody") + "&fee=50").status() == 400
			   && post("alpha", "/masterclasses/" + masterclass + "/studio-teacher", admin, mcsrf + "&teacher=" + enc(ids[2]) + "&fee=50").status() == 302, "a masterclass can name a studio teacher and their fee");
		execute(database, "insert into pay_periods (studio_id, starts, ends) values (" + alpha + ", current_date - 7, current_date + 60)");
		long period = DatabaseCheck.count(database, "select max(id) from pay_periods");
		String lines = "select count(*) from pay_lines where period_id = " + period;
		check(post("alpha", "/payroll/" + period + "/work-out", admin, csrf).status() == 302
			   && DatabaseCheck.count(database, lines + " and admin = '" + ids[0] + "' and kind = 'lesson' and cents = 3200") == 3
			   && DatabaseCheck.count(database, lines + " and admin = '" + ids[0] + "' and kind = 'lesson' and cents = 5600") == 1
			   && DatabaseCheck.count(database, lines + " and admin = '" + ids[0] + "' and kind = 'masterclass' and cents = 5000") == 1
			   && DatabaseCheck.count(database, lines + " and admin = '" + ids[1] + "' and kind = 'office' and cents > 0") == 1,
			   "working out a period: private lessons less the studio's share, the masterclass fee, office hours");
		long lesson = DatabaseCheck.count(database, "select min(id) from pay_lines where period_id = " + period + " and kind = 'lesson'");
		check(post("alpha", "/payroll/" + period + "/lines/" + lesson, admin, csrf + "&amount=10&reason=").status() == 400
			   && post("alpha", "/payroll/" + period + "/lines/" + lesson, admin, csrf + "&amount=10&reason=" + enc("Cut short")).status() == 302
			   && post("alpha", "/payroll/" + period + "/people/" + ids[0], admin, csrf + "&kind=Bonus&amount=25&reason=" + enc("Recital")).status() == 302
			   && post("alpha", "/payroll/" + period + "/people/" + ids[0], admin, csrf + "&kind=Deduction&amount=5&reason=" + enc("Uniform")).status() == 302
			   && post("alpha", "/payroll/" + period + "/work-out", admin, csrf).status() == 302
			   && DatabaseCheck.count(database, lines + " and kind = 'lesson'") == 4 && DatabaseCheck.count(database, "select cents from pay_lines where id = " + lesson) == 1000
			   && DatabaseCheck.count(database, lines + " and kind = 'deduction' and cents = -500") == 1, "a changed line and one-off lines stay when the period is worked out again");
		long other = DatabaseCheck.count(database, "select min(id) from pay_lines where period_id = " + period + " and admin = '" + ids[1] + "'");
		String ccsrf = "csrf=" + enc(token(get("alpha", "/payroll/mine/" + lesson, coach).body()));
		check(get("alpha", "/payroll/mine", coach).body().contains("Private lesson") && !get("alpha", "/payroll/mine", coach).body().contains("Office hours")
			   && get("alpha", "/payroll/" + period, coach).status() == 403 && post("alpha", "/payroll/mine/" + other, coach, ccsrf + "&note=" + enc("mine?")).status() == 404
			   && post("alpha", "/payroll/mine/" + lesson, coach, ccsrf + "&note=" + enc("It was the full hour")).status() == 302
			   && get("alpha", "/payroll/" + period, admin).body().contains("1 flag"), "each person sees only their own lines and can flag one; Finances sees the flag");
		long officeLines = DatabaseCheck.count(database, "select count(*) from pay_lines where period_id = " + period + " and admin = '" + ids[1] + "'");
		check(post("alpha", "/payroll/people/" + ids[1] + "/remove", admin, csrf).status() == 302 && post("alpha", "/payroll/" + period + "/work-out", admin, csrf).status() == 302
			   && get("alpha", "/payroll/" + period, admin).body().contains("1 flag")
			   && DatabaseCheck.count(database, "select count(*) from pay_lines where period_id = " + period + " and admin = '" + ids[1] + "'") == officeLines,
			   "working a period out again keeps a flagged line, and the lines of someone whose pay was removed");
		check(post("alpha", "/payroll/settings", admin, csrf + "&period=Weekly&anchor=2027-01-04&share=20").status() == 302
			   && post("alpha", "/payroll/periods", admin, csrf + "&which=current").status() == 400
			   && post("alpha", "/payroll/settings", admin, csrf + "&period=Monthly&anchor=2027-01-04&share=20").status() == 302, "a period that overlaps one already worked out is refused (no paying the same days twice)");
		// approved before it ended: what changes on its last days is settled once, in the next period
		execute(database, "insert into pay_periods (studio_id, starts, ends, status, approved_by, approved) values (" + alpha + ", current_date + 61, current_date + 70, 'approved', 'x', now())");
		long early = DatabaseCheck.count(database, "select max(id) from pay_periods");
		execute(database, "update masterclasses set day = current_date + 65, studio_teacher = '" + ids[0] + "', studio_fee = 7500 where id = " + masterclass);
		execute(database, "insert into pay_lines (studio_id, period_id, admin, kind, source, about, day, cents) values (" + alpha + ", " + early + ", '" + ids[0] + "', 'masterclass', 'masterclass|999999', 'Gone', current_date + 66, 4000)");
		execute(database, "insert into pay_periods (studio_id, starts, ends) values (" + alpha + ", current_date + 71, current_date + 80)");
		long next = DatabaseCheck.count(database, "select max(id) from pay_periods");
		execute(database, "insert into pay_periods (studio_id, starts, ends) values (" + alpha + ", current_date + 81, current_date + 90)");
		long after = DatabaseCheck.count(database, "select max(id) from pay_periods");
		String settled = "select count(*) from pay_lines where period_id = " + next + " and admin = '" + ids[0] + "'";
		check(post("alpha", "/payroll/" + next + "/work-out", admin, csrf).status() == 302 && post("alpha", "/payroll/" + next + "/work-out", admin, csrf).status() == 302
			   && DatabaseCheck.count(database, settled + " and source = 'late|" + early + "|masterclass|" + masterclass + "' and cents = 7500") == 1
			   && DatabaseCheck.count(database, settled + " and source = 'undo|" + early + "|masterclass|999999' and cents = -4000") == 1
			   && post("alpha", "/payroll/" + after + "/work-out", admin, csrf).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from pay_lines where period_id = " + after + " and (source like 'late|%' or source like 'undo|%')") == 0,
			   "a period approved early: work added after the approval is paid next period and cancelled work taken back, each only once");
		long total = DatabaseCheck.count(database, "select sum(cents) from pay_lines where period_id = " + period), payroll = DatabaseCheck.count(database,
			   "select coalesce(sum(l.cents), 0) from ledger_lines l join ledger_accounts a on a.id = l.account_id where a.code = 'payroll' and a.studio_id = " + alpha);
		check(post("alpha", "/payroll/" + period + "/approve", admin, csrf).status() == 302 && post("alpha", "/payroll/" + period + "/people/" + ids[0], admin, csrf + "&kind=Bonus&amount=1&reason=x").status() == 404
			   && post("alpha", "/payroll/" + period + "/paid", admin, csrf + "&how=Check").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from pay_periods where id = " + period + " and status = 'paid' and paid_how = 'Check'") == 1
			   && DatabaseCheck.count(database, "select coalesce(sum(l.cents), 0) from ledger_lines l join ledger_accounts a on a.id = l.account_id where a.code = 'payroll' and a.studio_id = " + alpha) == payroll + total,
			   "the director approves (lines are then locked); marking it paid posts the total to Books as Payroll");
		check(get("alpha", "/payroll/year?year=" + LocalDate.now().plusDays(60).getYear(), admin).body().contains(ids[2]) && get("alpha", "/payroll/" + period + "?csv=1", admin).body().contains(ids[2]),
			   "year totals and a spreadsheet per period for the accountant");

		// from the schedule: Sub Stitute (a login linked to that teacher) subs a real class
		String[] found = studios.find("alpha").run(() -> {
			var schedules = EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class);
			for ( int d = 1; d < 15; d++ ) {
				LocalDate day = Core.Utilities.Chronos.today().plusDays(d);
				for ( var c : schedules.getClassesOn(day) ) {
					Rosters.SchoolClass sc = Rosters.classes().get(c.get(NAME));
					if ( sc != null && !Entities.TopLevelEntities.SchedulesRegistry.teachers(c.get(TEACHER)).isEmpty() && !c.get(TEACHER).contains("Sub Stitute") )
						return new String[]{ sc.id(), day.toString(), c.get(START_TIME), c.get(END_TIME) };
				}
			}
			return null;
		});
		String scsrf = "csrf=" + enc(token(get("alpha", "/schedules/classes/" + found[0] + "/substitute?date=" + found[1], admin).body()));
		post("alpha", "/schedules/classes/" + found[0] + "/substitute?date=" + found[1] + "&teacher=" + enc("Sub Stitute"), admin, scsrf);
		String sub = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getAdminID("subteach"));
		post("alpha", "/payroll/people", admin, csrf + "&admin=" + enc(studios.find("alpha").run(() -> Meetings.teacherName(sub))) + "&type=" + enc("By the hour") + "&rate=30&salary=&hours=");
		execute(database, "insert into pay_periods (studio_id, starts, ends) values (" + alpha + ", current_date - 8, current_date + 20)");
		long schedule = DatabaseCheck.count(database, "select max(id) from pay_periods");
		post("alpha", "/payroll/" + schedule + "/work-out", admin, csrf);
		long minutes = DatabaseCheck.count(database, "select coalesce(sum(minutes), 0) from pay_lines where period_id = " + schedule + " and admin = '" + sub + "' and kind = 'substitute' and day = '" + found[1] + "'");
		check(minutes > 0 && DatabaseCheck.count(database, "select cents from pay_lines where period_id = " + schedule + " and admin = '" + sub + "' and kind = 'substitute' and day = '" + found[1] + "'") == minutes * 50,
			   "a substitute class on the schedule is paid at the substitute's hourly rate");
		post("alpha", "/payroll/people", admin, csrf + "&admin=" + enc(studios.find("alpha").run(() -> Meetings.teacherName(sub))) + "&type=" + enc("Yearly salary") + "&rate=&salary=52000&hours=");
		post("alpha", "/payroll/" + schedule + "/work-out", admin, csrf);
		check(DatabaseCheck.count(database, "select count(*) from pay_lines where period_id = " + schedule + " and admin = '" + sub + "' and kind = 'salary' and cents = 433333") == 1
			   && DatabaseCheck.count(database, "select cents from pay_lines where period_id = " + schedule + " and admin = '" + sub + "' and kind = 'substitute' and day = '" + found[1] + "'") == 0,
			   "a yearly salary is split by period and covers the classes taught");

	}

	private static void fittings ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		String admin = signIn("alpha", "director", "pw").cookie(), seam = signIn("alpha", "seamstress", "pw-seamstress").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String base = "/productions/Spring%20Recital/fittings", csrf = "csrf=" + enc(token(get("alpha", base, seam).body()));
		LocalDate day = Core.Utilities.Chronos.today().plusDays(5);
		String clara = alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getStudentsByRole("Clara")[0]);
		long mail = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		check(get("alpha", base, desk).status() == 403 && get("alpha", base, seam).body().contains("Roles never fitted")
			   && post("alpha", base, seam, csrf + "&role=Clara&day=" + day + "&starts=" + enc("5:00 PM") + "&ends=" + enc("4:00 PM")).status() == 400,
			   "a seamstress schedules fittings (times that make sense); staff without Costumes can't");
		check(post("alpha", base, seam, csrf + "&role=Clara&day=" + day + "&starts=" + enc("4:00 PM") + "&ends=" + enc("5:00 PM") + "&seamstress=Rosa").status() == 302
			   && DatabaseCheck.count(database, "select count(*) from fitting_dancers") == alpha.run(() -> EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProduction("Spring Recital").getStudentsByRole("Clara").length)
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox") > mail, "a fitting for a whole role takes its dancers, and their families get an email");
		long id = DatabaseCheck.count(database, "select max(id) from fittings");
		check(post("alpha", base + "/" + id + "/dancers/" + clara + "?outcome=" + enc("Needs alterations"), seam, csrf).status() == 302
			   && post("alpha", base + "/" + id + "/notes", seam, csrf + "&dancer=" + clara + "&notes=" + enc("Hem 2 inches")).status() == 302
			   && get("alpha", base + "/" + id, seam).body().contains("Hem 2 inches") && !get("alpha", base, seam).body().contains("Roles never fitted: Clara"),
			   "each dancer gets an outcome and notes, and the role is no longer listed as never fitted");

		String date = day.format(java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy"));
		check(get("alpha", "/schedules?view=Day&date=" + enc(date), admin).body().contains("Fitting: Spring Recital, Clara")
			   && !get("alpha", "/schedules?view=Day&date=" + enc(date) + "&fittings=Nutcracker", admin).body().contains("Fitting: Spring Recital"),
			   "fittings show on the schedule, filtered by production");
		check(alpha.run(() -> Reports.PdfSchedule.slots(Map.of("view", "Day", "date", date)).stream().anyMatch(s -> Reports.PdfSchedule.FITTING_COLUMN.equals(s.studio()) && s.kind().equals(Reports.PdfSchedule.FITTINGS)))
			   && get("alpha", "/print/schedule?view=Day&date=" + enc(date) + "&chosen=1", admin).status() == 200, "the printed schedule puts fittings in a column of their own");
		check(post("alpha", base + "/" + id + "/remove", seam, csrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from fitting_dancers") == 0, "a fitting is removed with its outcomes");

	}

	/** Season registration, with the teen (parent Mona) and the younger child (parent Ray) put in one family for the cap. */
	private static void seasons ( StudioDirectory studios, DataSource database, String admin, String teen, String mona, String monaCsrf, String young, String ray ) throws Exception {

		var alpha = studios.find("alpha");
		PostgresStore store = (PostgresStore) alpha.store();
		LocalDate today = Core.Utilities.Chronos.today();
		String acsrf = "csrf=" + enc(token(get("alpha", "/students/seasons", admin).body())), rayCsrf = "csrf=" + enc(token(get("alpha", "/parent", ray).body()));
		String dates = "&starts=" + today.plusDays(20) + "&ends=" + today.plusDays(200) + "&opens=" + today.minusDays(1);
		check(post("alpha", "/students/seasons", admin, acsrf + "&name=Fall&starts=" + today + "&ends=" + today.minusDays(1) + "&opens=" + today + "&closes=" + today).status() == 400
			   && get("alpha", "/students/seasons", null).status() != 200, "a season's dates must make sense, and only staff set seasons up");
		Reply made = post("alpha", "/students/seasons", admin, acsrf + "&name=" + enc("Season 2027") + dates + "&closes=" + today.plusDays(10) + "&fee=40&cap=60&forms=Waiver");
		String season = made.headers().firstValue("Location").orElse("").replace("/students/seasons/", "");
		String closed = post("alpha", "/students/seasons", admin, acsrf + "&name=Old" + dates.replace("opens=" + today.minusDays(1), "opens=" + today.minusDays(9)) + "&closes=" + today.minusDays(2))
			   .headers().firstValue("Location").orElse("").replace("/students/seasons/", "");
		long family = alpha.run(() -> Families.of(store, teen));
		post("alpha", "/students/families/" + family + "/add?student=" + young, admin, acsrf);

		String mine = "/parent/children/" + teen;
		check(made.status() == 302 && get("alpha", mine, mona).body().contains("Sign first: Waiver") && post("alpha", mine + "/seasons/" + season, mona, monaCsrf).status() == 400,
			   "a family sees the open season and must sign its forms before registering");
		post("alpha", mine + "/forms/FORM-0001", mona, monaCsrf + "&name=Mona+Lake&agree=on");
		check(post("alpha", mine + "/seasons/" + season, mona, monaCsrf).status() == 302 && get("alpha", mine, mona).body().contains("Registered ($40.00 on the account)")
			   && post("alpha", mine + "/seasons/" + season, mona, monaCsrf).status() == 302 && DatabaseCheck.count(database, "select count(*) from season_registrations where student_id = '" + teen + "'") == 1,
			   "registering charges the fee to the account, once");
		post("alpha", "/parent/children/" + young + "/forms/FORM-0001", ray, rayCsrf + "&name=Ray+Pine&agree=on");
		check(post("alpha", "/parent/children/" + young + "/seasons/" + season, mona, monaCsrf).status() == 404 && post("alpha", "/parent/children/" + young + "/seasons/" + season, ray, rayCsrf).status() == 302
			   && DatabaseCheck.count(database, "select cents from season_registrations where student_id = '" + young + "'") == 2000,
			   "a family's fees stop at the cap ($40 + $20 = $60), and a parent registers only their own child");
		check(post("alpha", mine + "/seasons/" + closed, mona, monaCsrf).status() == 404, "a season that closed takes no more registrations");

		Reply page = get("alpha", "/students/seasons/" + season, admin);
		long mail = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		post("alpha", "/students/seasons/" + season + "/remind", admin, acsrf);
		long once = DatabaseCheck.count(database, "select count(*) from mail_outbox");
		post("alpha", "/students/seasons/" + season + "/remind", admin, acsrf);
		check(page.body().contains("Not registered") && page.body().contains("$20.00") && once > mail && DatabaseCheck.count(database, "select count(*) from mail_outbox") == once,
			   "staff see who has and hasn't registered and email the rest a reminder (once a day)");

		alpha.run(() -> { // put things back: fees credited, the younger child in a family of their own
			var entries = EntityMapper.get(TuitionEntriesRegistry.class);
			entries.adjust(teen, true, "40.00", "check", "check");
			entries.adjust(young, true, "20.00", "check", "check");
			return null;
		});
		post("alpha", "/students/families/" + family + "/remove?student=" + young, admin, acsrf);

	}

	private static void yearStatements ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		PostgresStore store = (PostgresStore) alpha.store();
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String student = "STUDENT-0002";
		int last = Core.Utilities.Chronos.today().getYear() - 1;
		boolean refused = alpha.run(() -> {
			var config = EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class);
			config.setTaxID("12-3456789");
			try {
				config.setTaxID("12<script>");
				return false;
			} catch ( Core.Utilities.AppWarning e ) {
				return config.taxID().equals("12-3456789");
			}
		});
		check(refused && get("alpha", "/settings", admin).body().contains("12-3456789"), "the studio's tax ID is a Studio info setting, checked for odd characters");
		long family = alpha.run(() -> {
			var entries = EntityMapper.get(TuitionEntriesRegistry.class);
			entries.recordPayment(student, "120.00", LocalDate.of(last, 3, 1).format(StudentPages.DAY), "Card", "Check: March", "check");
			String voided = entries.recordPayment(student, "75.00", LocalDate.of(last, 4, 1).format(StudentPages.DAY), "Cash", "Check: voided", "check");
			entries.voidPayment(voided, "Check: bounced", "check");
			entries.recordPayment(student, "30.00", LocalDate.of(last - 1, 12, 31).format(StudentPages.DAY), "Cash", "Check: the year before", "check");
			return Families.of(store, student);
		});
		List<YearStatements.Payment> paid = alpha.run(() -> YearStatements.payments(Families.find(store, family), last));
		check(paid.stream().filter(p -> p.student().equals(student) && p.on().getYear() == last).mapToLong(YearStatements.Payment::cents).sum() >= 12000
			   && paid.stream().noneMatch(p -> p.cents() == 7500 && p.on().equals(LocalDate.of(last, 4, 1))) && paid.stream().allMatch(p -> p.on().getYear() == last),
			   "a statement holds the year's payments only, without voided ones");
		String text = alpha.run(() -> new com.lowagie.text.pdf.parser.PdfTextExtractor(new com.lowagie.text.pdf.PdfReader(YearStatements.pdf(Families.find(store, family), last))).getTextFromPage(1));
		check(text.contains("Tax ID: 12-3456789") && text.contains("Payment statement for " + last) && text.contains("$120.00"), "the statement shows the studio's tax ID and each payment, by child");

		String staff = YearStatements.link(family, last, false);
		Reply pdf = get("alpha", staff, admin);
		check(pdf.status() == 200 && pdf.headers().firstValue("Content-Type").orElse("").startsWith("application/pdf") && get("alpha", staff, desk).status() == 403
			   && get("alpha", staff.replace("year=" + last, "year=" + (last + 2)), admin).status() == 404, "staff with Finances print any family's statement");
		String parent = invite("alpha", admin, student, "statement@alpha.test", "Sol Reyes", "sol-long-password"), elsewhere = alpha.run(() -> {
			for ( String s : EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs() ) if ( Families.of(store, s) != family ) return s;
			return null;
		}), stranger = invite("alpha", admin, elsewhere, "stranger@alpha.test", "Ivo Stone", "ivo-long-password");
		String mine = YearStatements.link(family, last, true);
		check(get("alpha", "/parent", parent).body().contains(last + " payment statement") && get("alpha", mine, parent).status() == 200
			   && get("alpha", mine, stranger).status() == 404 && get("alpha", mine.replace("year=" + last, "year=" + (last + 1)), parent).status() == 404,
			   "a family downloads last year's statement from the portal; not another family's, and not this year's until it ends");
		alpha.run(() -> {
			YearStatements.email(store, LocalDate.of(last + 1, 6, 1), "http://alpha.localhost"); // not January: nothing
			return null;
		});
		long none = DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'statement:" + last + ":" + family + ":%'");
		alpha.run(() -> {
			YearStatements.email(store, LocalDate.of(last + 1, 1, 2), "http://alpha.localhost");
			YearStatements.email(store, LocalDate.of(last + 1, 1, 2), "http://alpha.localhost");
			return null;
		});
		check(none == 0 && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'statement:" + last + ":" + family + ":%'") >= 1
			   && DatabaseCheck.count(database, "select count(*) from statement_years where year = " + last) >= 1, "in January each family that paid is emailed once that its statement is ready");

	}

	private static void calendarFeed ( StudioDirectory studios ) throws Exception {

		var alpha = studios.find("alpha");
		String admin = signIn("alpha", "director", "pw").cookie();
		LocalDate today = Core.Utilities.Chronos.today();
		// a dancer with classes in the next 6 months, the names of those, and the names on the schedule that aren't theirs
		Object[] pick = alpha.run(() -> {
			List<Reports.PdfSchedule.Slot> all = CalendarFeed.slots(today.minusDays(30), today.plusMonths(6));
			for ( var e : Rosters.activeLevels().entrySet() ) {
				var mine = ParentPages.childSlots(e.getKey(), e.getValue(), all).stream().map(Reports.PdfSchedule.Slot::name).collect(java.util.stream.Collectors.toSet());
				var others = all.stream().map(Reports.PdfSchedule.Slot::name).filter(n -> !mine.contains(n)).collect(java.util.stream.Collectors.toSet());
				if ( !mine.isEmpty() && !others.isEmpty() ) return new Object[]{ e.getKey(), mine, others };
			}
			return null;
		});
		check(pick != null, "the seeded studio has a dancer with classes and classes that aren't theirs");
		if ( pick == null ) return;
		String parent = invite("alpha", admin, (String) pick[0], "feed@alpha.test", "Fern Lowe", "fern-long-password");
		Pattern link = Pattern.compile("/feeds/([A-Za-z0-9_-]{43})\\.ics");
		Matcher m = link.matcher(get("alpha", CalendarFeed.PARENT, parent).body());
		check(m.find(), "a family's calendar feed page shows their link");
		String token = m.group(1);
		Reply feed = get("alpha", "/feeds/" + token + ".ics", null);
		List<String> titles = Pattern.compile("SUMMARY:(?:Cancelled: )?(.*)\r\n").matcher(feed.body().replaceAll("\r\n ", "")).results().map(r -> r.group(1).replace("\\,", ",").replace("\\;", ";")).toList();
		check(feed.status() == 200 && feed.headers().firstValue("Content-Type").orElse("").startsWith("text/calendar") && feed.body().startsWith("BEGIN:VCALENDAR") && !titles.isEmpty(),
			   "the link gives an iCalendar feed without signing in");
		@SuppressWarnings("unchecked") java.util.Set<String> mine = (java.util.Set<String>) pick[1], others = (java.util.Set<String>) pick[2];
		check(titles.stream().allMatch(t -> mine.contains(t) || t.startsWith("Meeting")) && titles.stream().noneMatch(others::contains), "a family's feed holds their own child's schedule only");
		check(get("alpha", "/feeds/" + token.substring(1) + "x.ics", null).status() == 404 && get("beta", "/feeds/" + token + ".ics", null).status() == 404,
			   "a wrong link, or the link at another studio, finds nothing");
		check(post("alpha", CalendarFeed.PARENT + "/reset", parent, "csrf=x").status() == 403 && get("alpha", "/feeds/" + token + ".ics", null).status() == 200, "resetting needs the form token");
		check(post("alpha", CalendarFeed.PARENT + "/reset", parent, "csrf=" + enc(token(get("alpha", CalendarFeed.PARENT, parent).body()))).status() == 302
			   && get("alpha", "/feeds/" + token + ".ics", null).status() == 404, "after a reset the old link stops working");
		Matcher n = link.matcher(get("alpha", CalendarFeed.STAFF, admin).body());
		check(n.find() && !n.group(1).equals(token) && get("alpha", "/feeds/" + n.group(1) + ".ics", null).body().startsWith("BEGIN:VCALENDAR") && get("alpha", CalendarFeed.STAFF, null).status() == 302,
			   "staff get their own calendar link");

	}

	private static void lateFees ( StudioDirectory studios, DataSource database ) throws Exception {

		var alpha = studios.find("alpha");
		PostgresStore store = (PostgresStore) alpha.store();
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		Reply page = get("alpha", LateFees.PAGE, admin);
		String csrf = "csrf=" + enc(token(page.body()));
		check(page.status() == 200 && get("alpha", LateFees.PAGE, desk).status() == 403, "late fees are for staff with Finances");
		String rule = "&mode=" + enc("Flat amount") + "&amount=15&grace=10&warn=3&active=" + enc("Charge late fees");
		check(post("alpha", LateFees.PAGE, admin, csrf + "&mode=" + enc("Percent of the charge") + "&amount=150&grace=10&warn=3").status() == 400
			   && post("alpha", LateFees.PAGE, admin, csrf + rule.replace("grace=10", "grace=200")).status() == 400
			   && post("alpha", LateFees.PAGE, admin, csrf + rule).status() == 302 && get("alpha", LateFees.PAGE, admin).body().contains("10 days after the due date"),
			   "the studio sets a flat or percent fee and its grace period, within limits");

		String student = "STUDENT-0001";
		LocalDate today = Core.Utilities.Chronos.today();
		double before = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student));
		String[] charges = alpha.run(() -> {
			var entries = EntityMapper.get(TuitionEntriesRegistry.class);
			return new String[]{ entries.chargeTuition(student, today.minusDays(12), 5000, "Check: overdue tuition", "check", null),
				   entries.chargeTuition(student, today.minusDays(8), 5000, "Check: tuition due soon", "check", null) };
		});
		String dropIn = "STUDENT-0004";
		java.time.YearMonth month = java.time.YearMonth.from(today.minusMonths(3));
		double dropInBefore = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(dropIn));
		String[] checkIns = alpha.run(() -> { // two unpaid drop-ins in one month, recorded as check-ins are
			var entries = EntityMapper.get(TuitionEntriesRegistry.class);
			return new String[]{ entries.chargeTuition(dropIn, month.atDay(3), 2000, "Check: drop-in", "check-in", null), entries.chargeTuition(dropIn, month.atDay(10), 2000, "Check: drop-in", "check-in", null) };
		});
		alpha.run(() -> {
			LateFees.run(store, today, "http://alpha.localhost");
			LateFees.run(store, today.plusDays(3), "http://alpha.localhost"); // the last day the warning gives: still no fee
			return null;
		});
		check(DatabaseCheck.count(database, "select count(*) from late_fees where charge = '" + charges[0] + "' and status = 'warned' and charge_on = '" + today.plusDays(3) + "'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'late-fee-warning:" + charges[0] + ":%'") >= 1,
			   "a charge already past its fee date is warned first and given the full warning period, not charged at once");
		check(DatabaseCheck.count(database, "select count(*) from late_fees where charge = '" + charges[1] + "' and status = 'warned'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once like 'late-fee-warning:" + charges[1] + ":%'") >= 1,
			   "the family is warned a few days before a fee lands");
		alpha.run(() -> {
			LateFees.run(store, today.plusDays(4), "http://alpha.localhost");
			LateFees.run(store, today.plusDays(4), "http://alpha.localhost"); // twice: still once
			return null;
		});
		check(DatabaseCheck.count(database, "select count(*) from late_fees where charge = '" + charges[0] + "' and status = 'charged' and cents = 1500 and fee is not null") == 1
			   && alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).forStudent(student).stream().filter(e -> String.valueOf((Object) EntityMapper.get(TuitionEntriesRegistry.class).getFieldValue(e, NOTES)).equals("Late fee: Tuition of " + today.minusDays(12).format(StudentPages.DAY))).count()) == 1,
			   "past the grace period an overdue charge gets one late fee, however often the job runs");
		check(DatabaseCheck.count(database, "select count(*) from late_fees where charge = 'checkins:" + dropIn + ":" + month + "' and status = 'charged' and cents = 1500") == 1
			   && DatabaseCheck.count(database, "select count(*) from late_fees where charge in ('" + checkIns[0] + "', '" + checkIns[1] + "')") == 0,
			   "unpaid drop-in check-ins get one flat fee for the month, not one per class");
		String fee = alpha.run(() -> (String) Sql.rows(store, "select fee from late_fees where studio_id = {studio} and charge = ?", charges[0]).getFirst()[0]);
		check(alpha.run(() -> LateFees.overdue(store)).stream().noneMatch(o -> o.charge().equals(fee)), "a late fee never gets a fee of its own");

		long id = DatabaseCheck.count(database, "select id from late_fees where charge = '" + charges[0] + "'");
		String waive = LateFees.PAGE + "/" + id + "/waive", deskCsrf = "csrf=" + enc(token(get("alpha", "/", desk).body()));
		check(post("alpha", waive, desk, deskCsrf + "&reason=x").status() == 403 && post("alpha", waive, admin, csrf + "&reason=+").status() == 400, "waiving needs Finances and a reason");
		double owed = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student));
		check(post("alpha", waive, admin, csrf + "&reason=" + enc("First time, family was traveling")).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from late_fees where id = " + id + " and status = 'waived' and reason = 'First time, family was traveling'") == 1
			   && Math.abs(alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student)) - owed - 15) < 0.005
			   && get("alpha", LateFees.PAGE, admin).body().contains("First time, family was traveling"), "a waived fee is credited back and its reason kept");

		alpha.run(() -> { // the rule off and the student's balance as it was
			Sql.update(store, "update late_fee_rules set active = false where studio_id = {studio}");
			var entries = EntityMapper.get(TuitionEntriesRegistry.class);
			double gap = before - entries.balance(student);
			if ( gap > 0.005 ) entries.adjust(student, true, String.format(java.util.Locale.ROOT, "%.2f", gap), "Check: put back", "check");
			double dropInGap = dropInBefore - entries.balance(dropIn);
			if ( dropInGap > 0.005 ) entries.adjust(dropIn, true, String.format(java.util.Locale.ROOT, "%.2f", dropInGap), "Check: put back", "check");
			return null;
		});

	}

	private static void masterclasses ( StudioDirectory studios, DataSource database ) throws Exception {

		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		long proof = studios.find("alpha").run(() -> Uploads.save(store, "proof", null, "course.pdf", "%PDF-1.4 proof".getBytes(StandardCharsets.UTF_8), "application/pdf", "check"));
		check(proof > 0, "a volunteer's course proof can be stored (the files table allows it)");

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/masterclasses", admin).body()));
		check(get("alpha", "/masterclasses", admin).status() == 200 && get("alpha", "/masterclasses", desk).status() == 403, "masterclasses need the Schedules permission");
		post("alpha", "/masterclasses/guests", admin, csrf + "&name=" + enc("Mara Lind") + "&email=mara%40guest.test&bio=" + enc("Principal, Riverside Ballet"));
		long guest = DatabaseCheck.count(database, "select max(id) from guest_teachers");
		byte[] png = new byte[64];
		System.arraycopy(new byte[]{ (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' }, 0, png, 0, 8);
		check(upload("alpha", "/masterclasses/guests/" + guest + "/photo", admin, Map.of("csrf", token(get("alpha", "/masterclasses/guests", admin).body())), "photo", "mara.pdf", "%PDF-1.4".getBytes(StandardCharsets.UTF_8)).status() == 400
			   && upload("alpha", "/masterclasses/guests/" + guest + "/photo", admin, Map.of("csrf", token(get("alpha", "/masterclasses/guests", admin).body())), "photo", "mara.png", png).status() == 302
			   && DatabaseCheck.count(database, "select count(*) from guest_teachers where id = " + guest + " and photo_file is not null") == 1, "a guest teacher gets a bio and a photo (JPG or PNG only)");

		String day = LocalDate.now().plusDays(3).format(StudentPages.DAY), make = "&starts=" + enc("10:00 AM") + "&ends=" + enc("12:00 PM") + "&room=" + enc("No room") + "&price=30&capacity=2&guest=" + enc("Mara Lind") + "&fee=200";
		check(post("alpha", "/masterclasses", admin, csrf + "&title=" + enc("Pointe with Mara") + "&day=soon" + make).status() == 400, "a masterclass needs a real day");
		String room = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudiosRegistry.class).getAllStudioNames().getFirst()), early = LocalDate.now().plusDays(40).format(StudentPages.DAY);
		String clash = "&day=" + enc(early) + "&room=" + enc(room) + "&price=30&capacity=&guest=" + enc("No guest teacher") + "&fee=0";
		Reply firstEarly = post("alpha", "/masterclasses", admin, csrf + "&title=" + enc("Early barre") + "&starts=" + enc("6:00 AM") + "&ends=" + enc("7:00 AM") + clash);
		Reply overlap = post("alpha", "/masterclasses", admin, csrf + "&title=" + enc("Early stretch") + "&starts=" + enc("6:30 AM") + "&ends=" + enc("7:30 AM") + clash);
		Reply after = post("alpha", "/masterclasses", admin, csrf + "&title=" + enc("Early jumps") + "&starts=" + enc("7:00 AM") + "&ends=" + enc("8:00 AM") + clash);
		check(firstEarly.status() == 302 && overlap.status() == 400 && overlap.body().contains("already taken then by the masterclass Early barre") && after.status() == 302,
			   "two masterclasses can't share a room at the same time (back to back is fine)");
		for ( Reply r : List.of(firstEarly, after) ) post("alpha", r.headers().firstValue("Location").orElse("") + "/delete", admin, csrf);
		Reply made = post("alpha", "/masterclasses", admin, csrf + "&title=" + enc("Pointe with Mara") + "&day=" + enc(day) + make);
		String page = made.headers().firstValue("Location").orElse("");
		check(made.status() == 302 && page.matches("/masterclasses/\\d+") && get("alpha", page + "/join", null).status() == 404 && get("alpha", "/masterclasses/guests/" + guest + "/photo", null).status() == 404,
			   "a new masterclass isn't open yet: no public sign-up, and the guest's photo stays private");
		post("alpha", page + "/settings", admin, csrf + "&open=" + enc("Open for sign-ups") + "&outside=Yes&waitlist=Yes&details=" + enc("Bring pointe shoes"));

		double anaBefore = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0001"));
		String ana = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay("STUDENT-0001"));
		post("alpha", page + "/students", admin, csrf + "&student=" + enc(ana + " · STUDENT-0001"));
		double anaAfter = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0001"));
		check(anaAfter == anaBefore - 30 && post("alpha", page + "/students", admin, csrf + "&student=" + enc(ana + " · STUDENT-0001")).status() == 400,
			   "staff sign a student up once, and the price goes on the balance");

		String parent = invite("alpha", admin, "STUDENT-0002", "mc.parent@parent.test", "Mo Parent", "mo-long-password");
		String bea = studios.find("alpha").run(() -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay("STUDENT-0002"));
		Reply portal = get("alpha", "/parent/masterclasses", parent);
		long id = Long.parseLong(page.substring(page.lastIndexOf('/') + 1));
		check(portal.body().contains("Pointe with Mara with Mara Lind") && post("alpha", "/parent/masterclasses/" + id, parent, "csrf=" + enc(token(portal.body())) + "&child=" + enc(bea)).status() == 302
			   && get("alpha", "/parent/masterclasses", parent).body().contains(bea + ": signed up"), "a parent signs their child up in the portal");

		Reply join = get("alpha", page + "/join", null);
		String jcsrf = "csrf=" + enc(token(join.body()));
		Reply waiting = post("alpha", page + "/join", join.cookie(), jcsrf + "&name=" + enc("Nell Guest") + "&email=nell%40outside.test&phone=");
		long nell = DatabaseCheck.count(database, "select max(id) from masterclass_signups");
		check(join.body().contains("Principal, Riverside Ballet") && waiting.body().contains("waitlist") && DatabaseCheck.count(database, "select count(*) from masterclass_signups where id = " + nell + " and status = 'waitlist'") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'masterclass-waitlist:" + nell + "'") == 1
			   && get("alpha", "/masterclasses/guests/" + guest + "/photo", null).status() == 200, "when it's full, an outside dancer joins the waitlist; the open masterclass shows its guest");
		check(get("alpha", "/embed/schedule", null).body().contains("Pointe with Mara") && get("alpha", "/embed/schedule", null).body().contains("Masterclass with Mara Lind · Full"), "open masterclasses show on the website schedule, marked full");

		long beaSignup = DatabaseCheck.count(database, "select id from masterclass_signups where masterclass_id = " + id + " and student_id = 'STUDENT-0002' and status = 'in'");
		double beaBefore = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002"));
		post("alpha", page + "/signups/" + beaSignup + "/cancel", admin, csrf);
		double beaAfter = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance("STUDENT-0002"));
		check(beaAfter == beaBefore + 30, "cancelling a student's sign-up credits the charge back");
		post("alpha", page + "/signups/" + nell + "/admit", admin, csrf);
		String token = studios.find("alpha").run(() -> (String) Sql.rows(store, "select pay_token from masterclass_signups where studio_id = {studio} and id = ?", nell).getFirst()[0]);
		check(token != null && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'masterclass-offer:" + nell + "'") == 1
			   && get("alpha", "/embed/schedule", null).body().contains("Masterclass with Mara Lind · Full"), "moving an outside dancer in from the waitlist emails them a link to pay, and holds their place");

		boolean cardsWere = DatabaseCheck.count(database, "select card_payments::int from studios where subdomain = 'alpha'") == 1;
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha', card_payments = true where subdomain = ?", "alpha");
		Reply pay = get("alpha", "/masterclasses/pay/" + token, null);
		Call session = last("/v1/checkout/sessions");
		check(pay.status() == 303 && "3000".equals(session.params().get("line_items[0][price_data][unit_amount]")) && "masterclass".equals(session.params().get("metadata[kind]"))
			   && String.valueOf(nell).equals(session.params().get("metadata[signup]")), "the pay link goes to Checkout on the studio's own account");
		String sid = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from masterclass_signups where studio_id = {studio} and id = ?", nell).getFirst()[0]);
		String paid = event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid + "\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_mc_1\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"masterclass\",\"signup\":\"" + nell + "\"}}");
		webhook(paid, CONNECT, Instant.now());
		webhook(paid, CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from masterclass_signups where id = " + nell + " and status = 'in' and paid = 3000") == 1
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'masterclass-in:" + nell + "'") == 1, "once paid, the outside dancer is in, once, and emailed");

		check(post("alpha", page + "/guest-paid", admin, csrf + "&from=Bank").status() == 302 && post("alpha", page + "/guest-paid", admin, csrf + "&from=Bank").status() == 400
			   && studios.find("alpha").run(() -> Ledger.balance(store, Ledger.account(store, "guest_teachers"))) == 20000, "the guest's fee is booked once as Guest teacher fees");
		check(post("alpha", page + "/signups/" + nell + "/cancel", admin, csrf).status() == 302 && "3000".equals(last("/v1/refunds").params().get("amount"))
			   && "pi_mc_1".equals(last("/v1/refunds").params().get("payment_intent")), "cancelling an outside dancer refunds their card");

		Reply again = get("alpha", page + "/join", null);
		post("alpha", page + "/join", again.cookie(), "csrf=" + enc(token(again.body())) + "&name=" + enc("Ola Gone") + "&email=ola%40outside.test&phone=");
		long ola = Long.parseLong(last("/v1/checkout/sessions").params().getOrDefault("metadata[signup]", "0"));
		String sid2 = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from masterclass_signups where studio_id = {studio} and id = ?", ola).getFirst()[0]);
		webhook(event("checkout.session.expired", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid2 + "\",\"metadata\":{\"studio\":\"alpha\",\"kind\":\"masterclass\",\"signup\":\"" + ola + "\"}}"),
			   CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from masterclass_signups where id = " + ola + " and status = 'cancelled'") == 1, "an abandoned Checkout gives the place back");
		Accounts.update(database, "update studios set stripe_account = null, card_payments = " + cardsWere + " where subdomain = ?", "alpha");

		post("alpha", page + "/settings", admin, csrf + "&open=" + enc("Not open") + "&outside=Yes&waitlist=Yes&details=x");
		check(get("alpha", page + "/join", null).status() == 404 && get("alpha", page, parent).status() == 302, "a closed masterclass has no sign-up page; parents can't open the studio's masterclass pages");

	}

	/** The first class offered on the public trial page for a child born on birth, or null. */
	private static String firstSlot ( String birth ) throws Exception {

		Reply page = get("alpha", "/trial", null);
		Reply shown = post("alpha", "/trial", page.cookie(), "csrf=" + enc(token(page.body())) + "&birth=" + enc(birth));
		Matcher m = Pattern.compile("name=\"slot\"><option value=\"([^\"]+)\"").matcher(shown.body());
		return m.find() ? m.group(1).replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"") : null;

	}

	/** Trial classes: levels and ages, the public booking, the newcomer limit, caps, the waiver, payment, the roster, the follow-up and the outcome. */
	private static void trials ( StudioDirectory studios, DataSource database ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie();
		String csrf = "csrf=" + enc(token(get("alpha", "/trials", admin).body()));
		check(get("alpha", "/trials", admin).status() == 200 && get("alpha", "/trials", desk).status() == 403, "trial bookings need the Students permission");
		String seven = LocalDate.now().minusYears(7).minusDays(10).format(StudentPages.DAY), adult = LocalDate.now().minusYears(30).format(StudentPages.DAY);
		check(firstSlot(seven) == null, "with no levels taking trial students, nothing can be booked");
		List<String> levels = studios.find("alpha").run(Rosters::levelOrder);
		check(!levels.isEmpty() && post("alpha", "/trials/levels", admin, csrf + "&level=" + enc(levels.getFirst()) + "&min=9&max=4").status() == 400, "a level's youngest age can't be above its oldest");
		for ( String l : levels ) post("alpha", "/trials/levels", admin, csrf + "&level=" + enc(l) + "&min=4&max=12");
		String slot = firstSlot(seven);
		check(slot != null && firstSlot(adult) == null, "the trial page offers the classes of levels whose ages fit the child, and none when no level fits");
		if ( slot == null ) return;
		String className = slot.substring(slot.indexOf(": ") + 2);

		Reply page = get("alpha", "/trial", null);
		String tcsrf = "csrf=" + enc(token(page.body())), cookie = page.cookie();
		String family = "&slot=" + enc(slot) + "&birth=" + enc(seven) + "&last=Moon&experience=&parent=" + enc("Ida Moon") + "&email=ida%40newcomer.test&phone=555-0177&heard=" + enc("A friend");
		check(post("alpha", "/trial", cookie, tcsrf + family.replace("&parent=" + enc("Ida Moon"), "&parent=") + "&first=Lia").status() == 400, "a booking needs the parent's name");
		Reply booked = post("alpha", "/trial", cookie, tcsrf + family + "&first=Lia");
		long lia = DatabaseCheck.count(database, "select max(id) from trials");
		check(booked.status() == 200 && booked.body().contains("is booked") && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'trial-booked:" + lia + "'") == 1
			   && DatabaseCheck.count(database, "select count(*) from trials where position(convert_to('Lia', 'UTF8') in first_name) > 0") == 0,
			   "a free trial is booked at once, the family is emailed, and the details are encrypted");
		check(post("alpha", "/trial", cookie, tcsrf + family + "&first=lia").status() == 400
			   && post("alpha", "/trial", cookie, tcsrf + family.replace("ida%40newcomer", "other%40newcomer") + "&first=Lia").status() == 400,
			   "the same child (same first name, with the same email or the same phone) can't book more trials than the studio allows");
		check(post("alpha", "/trial", cookie, tcsrf + family + "&first=Noa").status() == 200, "a sibling (another first name) can book their own trial");

		String classId = studios.find("alpha").run(() -> Rosters.classes().get(className).id());
		String roster = get("alpha", "/schedules/classes/" + classId + "/roster", admin).body();
		check(roster.contains("Trial students") && roster.contains("Lia Moon") && roster.contains("555-0177"), "trials show on the class roster with a Trial tag and the parent's phone");
		int enrolled = studios.find("alpha").run(() -> Rosters.roster(Rosters.classes().get(className), Rosters.activeLevels(), Rosters.changes(Uploads.store())).size());
		post("alpha", "/schedules/classes/" + classId + "/limit", admin, csrf + "&limit=" + (enrolled + 2));
		check(!slot.equals(firstSlot(seven)), "a class that's full that day (its students plus its trials) isn't offered");
		post("alpha", "/schedules/classes/" + classId + "/limit", admin, csrf + "&limit=");

		String waiver = studios.find("alpha").run(() -> {
			Entities.TopLevelEntities.FormsRegistry forms = EntityMapper.get(Entities.TopLevelEntities.FormsRegistry.class);
			return forms.active().isEmpty() ? null : forms.title(forms.active().getFirst());
		});
		check(waiver != null, "the sample has a form to use as the trial waiver");
		post("alpha", "/trials/settings", admin, csrf + "&price=0&max=1&ahead=21&waiver=" + enc(String.valueOf(waiver)));
		Reply withWaiver = get("alpha", "/trial", null);
		String wcsrf = "csrf=" + enc(token(withWaiver.body())), other = family.replace("ida%40newcomer", "kim%40newcomer").replace("555-0177", "555-0188");
		check(get("alpha", "/trial/waiver", null).status() == 200 && post("alpha", "/trial", withWaiver.cookie(), wcsrf + other + "&first=Kai").status() == 400
			   && post("alpha", "/trial", withWaiver.cookie(), wcsrf + other + "&first=Kai&signature=" + enc("Kim Moon") + "&agree=on").status() == 200
			   && DatabaseCheck.count(database, "select count(*) from trials where waiver_signed is not null and waiver_version is not null") == 1,
			   "with a waiver set, the family reads it and signs with a typed name before booking");

		boolean cardsWere = DatabaseCheck.count(database, "select card_payments::int from studios where subdomain = 'alpha'") == 1;
		Accounts.update(database, "update studios set stripe_account = 'acct_alpha', card_payments = true where subdomain = ?", "alpha");
		post("alpha", "/trials/settings", admin, csrf + "&price=15&max=1&ahead=21&waiver=None");
		String paying = family.replace("ida%40newcomer", "pay%40newcomer").replace("555-0177", "555-0199");
		Reply checkout = post("alpha", "/trial", cookie, tcsrf + paying + "&first=Uma");
		Call session = last("/v1/checkout/sessions");
		long uma = Long.parseLong(session.params().getOrDefault("metadata[trial]", "0"));
		check(checkout.status() == 303 && "1500".equals(session.params().get("line_items[0][price_data][unit_amount]")) && "trial".equals(session.params().get("metadata[kind]")),
			   "a paid trial goes to Checkout on the studio's own account");
		PostgresStore store = (PostgresStore) studios.find("alpha").store();
		String sid = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from trials where studio_id = {studio} and id = ?", uma).getFirst()[0]);
		long tuitionBefore = studios.find("alpha").run(() -> Ledger.balance(store, Ledger.account(store, "tuition")));
		String paid = event("checkout.session.completed", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid + "\",\"mode\":\"payment\",\"payment_status\":\"paid\",\"payment_intent\":\"pi_trial_1\","
			   + "\"metadata\":{\"studio\":\"alpha\",\"kind\":\"trial\",\"trial\":\"" + uma + "\"}}");
		webhook(paid, CONNECT, Instant.now());
		webhook(paid, CONNECT, Instant.now());
		check(DatabaseCheck.count(database, "select count(*) from trials where id = " + uma + " and status = 'booked'") == 1
			   && studios.find("alpha").run(() -> Ledger.balance(store, Ledger.account(store, "tuition"))) == tuitionBefore - 1500
			   && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'trial-booked:" + uma + "'") == 1, "once paid, the trial is booked once and the money is in the books");
		check(post("alpha", "/trials/" + uma + "/cancel", desk, csrf).status() == 403 && post("alpha", "/trials/" + uma + "/cancel", admin, csrf).status() == 302
			   && "1500".equals(last("/v1/refunds").params().get("amount")) && DatabaseCheck.count(database, "select count(*) from trials where id = " + uma + " and status = 'cancelled'") == 1,
			   "cancelling a paid trial refunds it and emails the family");
		Reply abandoned = post("alpha", "/trial", cookie, tcsrf + paying.replace("pay%40", "gone%40").replace("555-0199", "555-0111") + "&first=Ivy");
		long ivy = Long.parseLong(last("/v1/checkout/sessions").params().getOrDefault("metadata[trial]", "0"));
		String sid2 = studios.find("alpha").run(() -> (String) Sql.rows(store, "select stripe_session from trials where studio_id = {studio} and id = ?", ivy).getFirst()[0]);
		webhook(event("checkout.session.expired", Instant.now().getEpochSecond(), "acct_alpha", "{\"id\":\"" + sid2 + "\",\"metadata\":{\"studio\":\"alpha\",\"kind\":\"trial\",\"trial\":\"" + ivy + "\"}}"),
			   CONNECT, Instant.now());
		check(abandoned.status() == 303 && DatabaseCheck.count(database, "select count(*) from trials where id = " + ivy + " and status = 'cancelled'") == 1, "an abandoned Checkout gives the place back");
		Accounts.update(database, "update studios set stripe_account = null, card_payments = " + cardsWere + " where subdomain = ?", "alpha");
		post("alpha", "/trials/settings", admin, csrf + "&price=0&max=1&ahead=21&waiver=None");

		check(post("alpha", "/trials/" + lia + "/outcome", admin, csrf + "&outcome=" + enc("Make them a student")).status() == 400, "what happened is recorded on or after the trial's day");
		studios.find("alpha").run(() -> Sql.update(store, "update trials set class_date = current_date - 1 where studio_id = {studio} and id = ?", lia));
		TrialPages.followUp(studios, LocalDate.now());
		TrialPages.followUp(studios, LocalDate.now());
		check(DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'trial-followup:" + lia + "'") == 1, "the family gets one follow-up email the day after the trial");
		Reply made = post("alpha", "/trials/" + lia + "/outcome", admin, csrf + "&outcome=" + enc("Make them a student"));
		String student = made.headers().firstValue("Location").orElse("");
		check(student.startsWith("/students/STUDENT-") && get("alpha", student, admin).body().contains("Lia") && DatabaseCheck.count(database, "select count(*) from mail_outbox where once = 'trial-welcome:" + lia + "'") == 1
			   && post("alpha", "/trials/" + lia + "/outcome", admin, csrf + "&outcome=" + enc("Didn't come")).status() == 400,
			   "\"Make them a student\" fills the new student in from the trial, invites the parent, and is recorded once");
		check(post("alpha", "/trial", cookie, tcsrf + family.replace("ida%40newcomer", "lia2%40newcomer") + "&first=Lia").status() == 400, "a dancer who became a student can't book trials again");
		check(get("alpha", "/trials", invite("alpha", admin, "STUDENT-0003", "trial.parent@parent.test", "Tess Parent", "tess-long-password")).status() == 302, "parents can't open the studio's trial bookings");

	}

	/** Rosters on the web: who may see and change them, a full class asks first, limits are checked, and the student page shows their classes. */
	private static void rostersOnTheWeb ( StudioDirectory studios ) throws Exception {

		String[] picked = studios.find("alpha").run(() -> { // a class with at least two students
			Map<String, String> levels = Rosters.activeLevels();
			for ( Rosters.SchoolClass c : Rosters.classes().values() ) {
				List<String> roster = Rosters.roster(c, levels, Map.of());
				if ( roster.size() >= 2 ) return new String[]{ c.id(), c.name(), roster.get(1) };
			}
			return null;
		});
		if ( picked == null ) {
			check(false, "the sample has a class with two students");
			return;
		}
		String admin = signIn("alpha", "director", "pw").cookie(), desk = signIn("alpha", "bookingsdesk", "pw-bookingsdesk").cookie(), planner = signIn("alpha", "planner", "pw-planner").cookie();
		String path = "/schedules/classes/" + picked[0], csrf = "csrf=" + enc(token(get("alpha", "/students", admin).body())), link = "/students/" + picked[2] + "\"";
		check(get("alpha", path + "/roster", null).status() == 302 && get("alpha", path + "/roster", desk).status() == 403 && get("alpha", path + "/roster", planner).status() == 200,
			   "a roster needs signing in and a role with Schedules, Students or Attendance");
		String plannerCsrf = "csrf=" + enc(token(get("alpha", "/schedules", planner).body()));
		check(post("alpha", path + "/roster/" + picked[2] + "/remove", planner, plannerCsrf).status() == 403 && post("alpha", path + "/limit", planner, plannerCsrf + "&limit=3").status() == 302,
			   "changing a roster needs Students; a class's limit needs Schedules");
		check(post("alpha", path + "/roster/" + picked[2] + "/remove", admin, csrf).status() == 302 && !get("alpha", path + "/roster", admin).body().contains(link), "a student can be taken out of their level's class");
		check(post("alpha", path + "/limit", admin, csrf + "&limit=abc").status() == 400 && post("alpha", path + "/limit", admin, csrf + "&limit=0").status() == 400, "a limit must be a whole number of 1 or more");
		post("alpha", path + "/limit", admin, csrf + "&limit=1");
		check(get("alpha", path + "/roster", admin).body().contains("(from this class)") && get("alpha", "/schedules", admin).body().contains("of 1"), "a class's own limit shows on its roster and the schedules page");
		Reply full = post("alpha", path + "/roster/add?student=" + picked[2], admin, csrf);
		check(full.status() == 409 && full.body().contains("Enroll anyway") && !get("alpha", path + "/roster", admin).body().contains(link), "adding to a full class asks first and changes nothing");
		check(post("alpha", path + "/roster/add?student=" + picked[2] + "&anyway=1", admin, csrf).status() == 302 && get("alpha", path + "/roster", admin).body().contains(link)
			   && get("alpha", "/students/" + picked[2], admin).body().contains(picked[1]), "Enroll anyway adds them, and the class shows on the student's page");
		check(post("alpha", path + "/roster/STUDENT-9999/remove", admin, csrf).status() == 404 && post("alpha", path + "/roster/add?student=STUDENT-9999", admin, csrf).status() == 404,
			   "a student who isn't one of this studio's active students is refused");
		check(post("alpha", "/students/" + picked[2] + "/promotion-review", admin, csrf).status() == 302 && get("alpha", "/students/" + picked[2], admin).body().contains("In review for promotion"),
			   "a student can be marked in review for promotion");
		post("alpha", "/students/" + picked[2] + "/promotion-review", admin, csrf);
		String room = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudiosRegistry.class).getOrderedIDs().getFirst());
		String teacher = signIn("alpha", "teacher", "pw5").cookie();
		check(get("alpha", "/settings/studios/" + room + "/limit", admin).status() == 200 && get("alpha", "/settings/studios/" + room + "/limit", teacher).status() == 403
			   && get("alpha", "/settings/studios/NOPE-1/limit", admin).status() == 404, "room limits are set with Schedules, for the studio's own rooms");
		post("alpha", path + "/limit", admin, csrf + "&limit=");
		check(get("alpha", path + "/roster", admin).body().contains("<dd>None</dd>") || !get("alpha", path + "/roster", admin).body().contains("(from this class)"), "an empty limit clears the class's own limit");

	}

	private static void deletion ( StudioDirectory studios, DataSource database, long gamma, String owner ) throws Exception {

		String teacher = signIn("alpha", "teacher", "pw5").cookie();
		check(get("alpha", "/settings/delete", teacher).status() == 403
			   && post("alpha", "/settings/delete", teacher, "csrf=" + enc(token(get("alpha", "/students", teacher).body()))).status() == 403
			   && get("alpha", "/settings/delete/export", teacher).status() == 403 && Accounts.account(database, "alpha").deleteAfter() == null,
			   "only an admin with the top role can delete a studio or download all its data");
		upload("gamma", "/students/forms/new", owner, Map.of("csrf", token(get("gamma", "/students/forms/new", owner).body()), "title", "Waiver", "needed", "Optional"),
			   "pdf", "w.pdf", "%PDF-1.4 gamma".getBytes(StandardCharsets.US_ASCII)); // a kept form file, which only erasing the whole studio removes
		Reply export = get("gamma", "/settings/delete/export", owner);
		check(export.status() == 200 && export.headers().firstValue("Content-Type").orElse("").startsWith("application/zip") && export.body().contains("gamma/config")
			   && export.body().contains("gamma/Uploads/form/") && export.body().contains("gamma/Uploads/signatures.csv") && export.body().contains("gamma/Uploads/rosters.csv") && export.body().contains("gamma/Uploads/payments.csv") && export.body().contains("gamma/Uploads/show-order.csv") && export.body().contains("gamma/Uploads/volunteers.csv") && export.body().contains("gamma/Uploads/show-auditions.csv"),
			   "the top role downloads the studio's data as a desktop data folder, with its uploaded files and signatures");

		String csrf = "csrf=" + enc(token(get("gamma", "/settings/delete", owner).body()));
		deletes = false;
		SUBSCRIPTIONS.put("sub_gamma2", "active");
		Reply failed = post("gamma", "/settings/delete", owner, csrf);
		deletes = true;
		check(failed.status() == 502 && Accounts.account(database, "gamma").deleteAfter() == null && !Accounts.standing(database, "gamma", Instant.now()).readOnly(),
			   "when Stripe can't cancel the subscription, nothing is scheduled and the studio stays as it was");
		Reply ask = post("gamma", "/settings/delete", owner, csrf);
		Instant after = Accounts.account(database, "gamma").deleteAfter();
		check(ask.status() == 302 && after != null && after.isAfter(Instant.now().plus(StudioDeletion.WAIT).minusSeconds(60))
			   && CALLS.stream().anyMatch(c -> c.path().equals("/v1/subscriptions/sub_gamma2") && c.params().isEmpty()),
			   "asking to delete cancels the subscription now and schedules deletion in 30 days");
		Reply refused = submit("gamma", "/settings/new-level", owner, Map.of("Level Name", "Level 8", "Recommended Hours to be Promoted", "40", "Required Classes Per Week", "2"));
		check(refused.status() == 402 && get("gamma", "/", owner).body().contains("will be deleted on")
			   && post("gamma", "/settings/billing/subscribe", owner, csrf).status() == 302, "a studio waiting to be deleted is read-only, says when, and can't subscribe again");
		check(post("gamma", StudioDeletion.UNDO, owner, csrf).status() == 302 && Accounts.account(database, "gamma").deleteAfter() == null
			   && !Accounts.standing(database, "gamma", Instant.now()).readOnly(), "the top role can cancel the deletion");

		post("gamma", "/settings/delete", owner, csrf);
		check(StudioDeletion.finishDue(studios, stripe(stripePort), Instant.now()) == 0 && studios.find("gamma") != null, "nothing is deleted before the 30 days are up");
		check(StudioDeletion.finishDue(studios, stripe(stripePort), Instant.now().plus(StudioDeletion.WAIT).plusSeconds(60)) == 1
			   && studios.keys().find(gamma) == null && DatabaseCheck.count(database, "select count(*) from documents where studio_id = " + gamma) == 0
			   && DatabaseCheck.count(database, "select count(*) from files where studio_id = " + gamma) == 0
			   && DatabaseCheck.count(database, "select count(*) from class_limits where studio_id = " + gamma) == 0
			   && Accounts.account(database, "gamma") == null && studios.find("gamma") == null && get("gamma", "/login", null).status() == 404
			   && CALLS.stream().anyMatch(c -> c.path().equals("/v1/customers/cus_gamma")), "after 30 days the studio's key, data, row and Stripe customer are gone, and it isn't served");

	}

	private static String completed ( long studio, String paymentStatus, String customer, String subscription ) {

		return event("checkout.session.completed", Instant.now().getEpochSecond(), null, "{\"id\":\"cs_done_" + studio + "\",\"mode\":\"subscription\",\"payment_status\":\""
			   + paymentStatus + "\",\"client_reference_id\":\"" + studio + "\",\"customer\":\"" + customer + "\",\"subscription\":\"" + subscription + "\"}");

	}

	private static double alphaBalance ( StudioDirectory studios ) throws Exception {

		return studios.find("alpha").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance("STUDENT-0002"));

	}

	private static double balance ( StudioDirectory studios, String student ) throws Exception {

		return studios.find("delta").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(student));

	}

	private static String welcome ( String key ) throws Exception { return sendTo("localhost", "/welcome?studio=" + key, null, HttpRequest.newBuilder().GET()).body(); }

	private static Call last ( String path ) { return CALLS.reversed().stream().filter(c -> c.path().equals(path)).findFirst().orElse(new Call(path, Map.of(), null)); }

	private static long studioID ( DataSource database, String key ) throws Exception {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select id from studios where subdomain = ?") ) {
			q.setString(1, key);
			try ( ResultSet r = q.executeQuery() ) { return r.next() ? r.getLong(1) : 0; }
		}

	}

	/** Posts the sign-up form as a browser does, in the browser session given (null: a new one). */
	private static Reply signup ( String browser, Map<String, String> fields ) throws Exception {

		Reply form = sendTo("localhost", "/signup", browser, HttpRequest.newBuilder().GET());
		StringBuilder body = new StringBuilder("csrf=" + enc(token(form.body())) + "&terms=yes");
		if ( !fields.containsKey("director") ) body.append("&director=Olga");
		for ( var f : fields.entrySet() ) body.append("&").append(f.getKey()).append("=").append(enc(f.getValue()));
		return sendTo("localhost", "/signup", form.cookie(), HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(body.toString()))
			   .header("Content-Type", "application/x-www-form-urlencoded"));

	}

	private static String event ( String type, long created, String account, String object ) {

		return "{\"id\":\"evt_" + System.nanoTime() + "\",\"type\":\"" + type + "\",\"created\":" + created + (account == null ? "" : ",\"account\":\"" + account + "\"")
			   + ",\"data\":{\"object\":" + object + "}}";

	}

	private static String subscription ( String type, String id, long studio ) {

		return event(type, Instant.now().getEpochSecond(), null, "{\"id\":\"" + id + "\",\"status\":\"past_due\",\"metadata\":{\"studio\":\"" + studio + "\"}}");

	}

	/** Sends a Stripe event signed with secret at time at, as Stripe does. */
	private static Reply webhook ( String payload, String secret, Instant at ) throws Exception {

		String t = String.valueOf(at.getEpochSecond());
		return sendTo("localhost", "/stripe/webhook", null, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(payload))
			   .header("Content-Type", "application/json").header("Stripe-Signature", "t=" + t + ",v1=" + HexFormat.of().formatHex(Stripe.hmac(secret, t + "." + payload))));

	}

}
