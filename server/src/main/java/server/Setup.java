package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.KioskRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * A new studio's setup. After signing up, the director answers a few questions and puts in their logo, levels, rooms,
 * teachers, prices and first class, then sees their price and pays, or looks around first. Until the first payment only
 * the pages in stopped() work: nothing public, no emails, no families and no students, so no child's data sits in a
 * studio nobody pays for. An unpaid studio gets three reminders and is deleted after 30 days. Once it's open, Today
 * lists what's left. A studio the operator starts (paid by check or cash) gets the same steps without the payment.
 */
public final class Setup {

	private Setup () { }

	static final String SUPPORT = "support@pointehq.com", STUDENT_LIST = "students";
	/** The line on top of every page while the studio is unpaid; layout.jte adds the button to it. */
	public static final String NOTICE = "This is your studio, not open yet. Families, students, emails and public pages start once you pay.";
	/** Request attribute: the studio is unpaid. */
	static final String UNPAID = "pointehq.unpaid";
	/** Session attribute: signed in straight from sign-up, without the second step. It only counts while the studio is unpaid. */
	static final String FROM_SIGNUP = "from_signup";
	static final int DAYS = 30;

	private static final List<String> STEPS = List.of("about", "logo", "levels", "rooms", "team", "prices", "class");
	private static final String PAY = "pay"; // the step once all of STEPS are behind them
	private static final ObjectMapper JSON = new ObjectMapper();

	/** answers: director, students, shows, company, uses, lang, teachers and staff ("name, email" lines), invited (emails). */
	record Row( Map<String, String> answers, String step, boolean shows, boolean company, boolean finished, boolean hidden, Instant listSent, Instant migrated ) {

		String answer ( String key ) { return answers.getOrDefault(key, ""); }

		int students () { return answer("students").matches("\\d{1,6}") ? Integer.parseInt(answer("students")) : 0; }

	}

	/** This studio's setup, or null (a studio from before setup, or no database). */
	static Row row ( PostgresStore store ) throws Exception {

		if ( store == null ) return null;
		List<Object[]> rows = Sql.rows(store, "select answers, step, shows, company, finished is not null, hidden is not null, list_sent, migrated from studio_setup where studio_id = {studio}");
		if ( rows.isEmpty() ) return null;
		Object[] r = rows.getFirst();
		return new Row(JSON.readValue(store.open((byte[]) r[0], "setup"), new TypeReference<Map<String, String>>() { }), (String) r[1], (Boolean) r[2], (Boolean) r[3], (Boolean) r[4], (Boolean) r[5],
			   r[6] == null ? null : ((java.sql.Timestamp) r[6]).toInstant(), r[7] == null ? null : ((java.sql.Timestamp) r[7]).toInstant());

	}

	private static void answer ( PostgresStore store, Map<String, String> changed ) throws Exception {

		Map<String, String> answers = new HashMap<>(row(store).answers());
		answers.putAll(changed);
		Sql.update(store, "update studio_setup set answers = ? where studio_id = {studio}", store.seal(JSON.writeValueAsBytes(answers), "setup"));

	}

	/** Starts setup in a studio just made (run inside it): the director's name, and roles ready for a teacher and a front desk. */
	static void begin ( PostgresStore store, String director, String email, String lang ) throws Exception {

		Sql.update(store, "insert into studio_setup (studio_id, answers) values ({studio}, ?)", store.seal(JSON.writeValueAsBytes(Map.of("director", director, "lang", lang)), "setup"));
		Words.choose(store, email, lang);
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		roles.editRole(roles.createRole("Teacher"), "Teacher", permissions(PERM_ATTENDANCE), true);
		roles.editRole(roles.createRole("Front desk"), "Front desk", permissions(PERM_STUDENTS, PERM_ATTENDANCE, PERM_BOOKINGS, PERM_MESSAGES, PERM_SALES), false);

	}

	private static Map<EntityField, Boolean> permissions ( EntityField... on ) {

		Map<EntityField, Boolean> all = new HashMap<>();
		for ( EntityField p : on ) all.put(p, true);
		return all;

	}

	// ---- what works before the first payment ----

	private static final Set<String> ANYONE = Set.of("/login", "/login/code", "/login/setup", "/logout", "/forgot", "/theme.css", "/logo", "/setup/start");
	private static final List<String> SAVES = List.of("/setup/", "/schedules/", "/settings/logo", "/settings/new-level", "/settings/new-studio", "/settings/new-teacher", "/settings/studio-info",
		   "/tuition/pricing", "/workspace", "/report"),
		   LOCKED = List.of("/students/new", "/students/families/invite", "/settings/new-admin", "/settings/billing", "/settings/card-payments", "/settings/embeds", "/settings/kiosks",
			   "/settings/delete", "/setup/students", "/setup/invites");

	/** In an unpaid studio: answers the request itself and returns true when it isn't open yet. Everything not listed is refused. */
	static boolean stopped ( Context ctx, String admin ) {

		String path = ctx.path(), method = ctx.req().getMethod();
		boolean reads = method.equals("GET") || method.equals("HEAD");
		if ( ANYONE.contains(path) || path.startsWith("/reset/") ) return false;
		if ( admin == null ) { // nothing public yet
			if ( reads ) ctx.redirect("/login");
			else ctx.status(HttpStatus.FORBIDDEN).result("Sign in first.");
			return true;
		}
		boolean locked = LOCKED.stream().anyMatch(p -> under(path, p)) || !reads && path.endsWith("/substitute"); // asking a substitute emails them
		if ( !locked && (reads || SAVES.stream().anyMatch(p -> p.endsWith("/") ? path.startsWith(p) : under(path, p))) ) return false;
		ctx.status(HttpStatus.PAYMENT_REQUIRED);
		Web.render(ctx, new View("This opens once you've paid", "/").add(View.Block.note(null, "Until then you can set up your studio and look around. Students, families, emails, "
			   + "card payments and public pages start with your first payment.", List.of(View.Action.link("Finish and pay", "/setup").asMain()))));
		return true;

	}

	private static boolean under ( String path, String page ) { return path.equals(page) || path.startsWith(page + "/"); }

	// ---- from sign-up (on the bare domain) into the studio, signed in ----

	private record Ticket( String studio, String username, Instant until ) { }

	// shortcut: kept in memory, so it only works on one server; with several, keep a hash in account_links
	private static final Map<String, Ticket> TICKETS = new ConcurrentHashMap<>();

	/** The path that signs username in to the studio they just made: works once, for 2 minutes, only while it's unpaid. */
	static String ticket ( String studio, String username ) {

		TICKETS.values().removeIf(t -> t.until().isBefore(Instant.now()));
		String token = ServerMain.randomToken();
		TICKETS.put(token, new Ticket(studio, username, Instant.now().plus(Duration.ofMinutes(2))));
		return "/setup/start?t=" + token;

	}

	// ---- the pages ----

	static void register ( Web.Site site ) {

		site.config().routes.get("/setup/start", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			String token = ctx.queryParam("t");
			Ticket t = token == null ? null : TICKETS.remove(token);
			if ( t != null && t.until().isAfter(Instant.now()) && t.studio().equals(ServerMain.studioKey(ctx)) && ctx.attribute(UNPAID) != null ) {
				ctx.req().getSession(); // this browser is new to the studio's address, and signing in changes the ID of a session it has
				ServerMain.signInAdmin(ctx, EntityMapper.get(AdminRegistry.class).getAdminID(t.username()));
				ctx.req().getSession().setAttribute(FROM_SIGNUP, "yes");
			}
			ctx.redirect("/setup");
		}));
		site.get("/setup", ctx -> {
			Row row = director(ctx);
			if ( row != null ) ctx.redirect(!row.finished() ? "/setup/" + row.step() : ctx.attribute(UNPAID) != null ? "/setup/pay" : "/");
		});
		site.post("/setup/skip", ctx -> {
			Row row = director(ctx);
			String step = ctx.queryParam("step");
			if ( row == null ) return;
			if ( !STEPS.contains(step) ) Web.notFound(ctx);
			else ctx.redirect(next(ctx, row, step));
		});

		page(site, "about", Setup::aboutForm, Setup::saveAbout);
		page(site, "logo", ( ctx, row ) -> new View.Inline("/setup/logo", List.of(View.Filter.file("logo", "Logo (JPG or PNG)", ".jpg,.jpeg,.png,image/jpeg,image/png")), "Use this logo"),
			   ( ctx, store ) -> Logo.save(store, Uploads.bytes(ctx.uploadedFile("logo"))) ? null : Logo.BAD);
		page(site, "levels", ( ctx, row ) -> new View.Inline("/setup/levels", List.of(View.Filter.textarea("levels", "Levels, one per line",
			   typed(ctx, "levels", EntityMapper.get(LevelsRegistry.class).getAllLevelNames().isEmpty() ? String.join("\n", suggestedLevels(row)) : ""))), "Save levels"), Setup::saveLevels);
		page(site, "rooms", ( ctx, row ) -> new View.Inline("/setup/rooms", List.of(View.Filter.textarea("rooms", "Rooms, one per line",
			   typed(ctx, "rooms", EntityMapper.get(StudiosRegistry.class).getAllStudioNames().isEmpty() ? "Studio A" : ""))), "Save rooms"), Setup::saveRooms);
		page(site, "team", ( ctx, row ) -> new View.Inline("/setup/team", List.of(new View.Filter("teachers", "Teachers, one per line", typed(ctx, "teachers", row.answer("teachers")), null, "notes"),
			   new View.Filter("staff", "Front desk and office, one per line", typed(ctx, "staff", row.answer("staff")), null, "notes")), "Save"), Setup::saveTeam);
		page(site, "prices", Setup::pricesForm, Setup::savePrices);

		// the first class: the schedule's own form
		site.get("/setup/class", ctx -> {
			if ( director(ctx) == null ) return;
			String missing = missingForClass();
			ParentPages.outside(ctx, null);
			ctx.attribute(Web.SKIP, "/setup/skip?step=class");
			if ( missing == null ) Web.showForm(ctx, SchedulePages.newClass(heading("class")), "/setup/prices");
			else Web.render(ctx, new View(heading("class"), "/setup/prices").add(View.Block.note(null, "A class needs a level, a room and a teacher first.",
				   List.of(View.Action.link("Add them", "/setup/" + missing).asMain(), View.Action.post("Skip for now", "/setup/skip?step=class")))));
		});
		site.post("/setup/class", ctx -> {
			Row row = director(ctx);
			if ( row == null ) return;
			ParentPages.outside(ctx, null);
			ctx.attribute(Web.SKIP, "/setup/skip?step=class");
			Web.submitForm(ctx, SchedulePages.newClass(heading("class")), "/setup/prices", c -> "/setup/done");
		});
		site.get("/setup/done", ctx -> { // the class was saved (a form's own redirect can't also move the step on)
			Row row = director(ctx);
			if ( row != null ) ctx.redirect(next(ctx, row, "class"));
		});

		site.get("/setup/pay", ctx -> {
			Row row = director(ctx);
			if ( row == null ) return;
			if ( ctx.attribute(UNPAID) == null ) {
				if ( row.step().equals(PAY) ) finish(); // open without paid() having got this far: never back and forth between here and Today
				ctx.redirect("/");
			}
			else if ( row.students() == 0 ) ctx.redirect("/setup/about"); // the price needs their size
			else payPage(site, ctx, row, null);
		});
		site.post("/setup/pay", ctx -> pay(site, ctx));
		site.post("/setup/look", ctx -> {
			if ( director(ctx) == null ) return;
			finish();
			ctx.redirect("/");
		});

		// ---- once it's open ----
		site.post("/setup/hide", ctx -> {
			if ( director(ctx) == null ) return;
			Sql.update(Uploads.store(), "update studio_setup set hidden = now() where studio_id = {studio}");
			ctx.redirect("/");
		});
		site.get("/setup/invites", ctx -> invites(ctx, null));
		site.post("/setup/invites", ctx -> sendInvites(site, ctx));
		site.get("/setup/students", ctx -> studentList(ctx, null));
		site.post("/setup/students", ctx -> {
			if ( director(ctx) == null ) return;
			PostgresStore store = Uploads.store();
			byte[] list = Uploads.bytes(ctx.uploadedFile("list"));
			if ( list == null || !spreadsheet(list) ) {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				studentList(ctx, "Choose a spreadsheet (Excel, Numbers or CSV) or a PDF of up to 10 MB.");
				return;
			}
			long id = Uploads.save(store, STUDENT_LIST, null, ctx.uploadedFile("list").filename(), list, "application/octet-stream", SignedIn.adminID());
			Sql.update(store, "delete from files where studio_id = {studio} and kind = 'students' and id <> ?", id);
			Sql.update(store, "update studio_setup set list_sent = now(), migrated = null where studio_id = {studio}");
			ServerMain.LOG.info("Student list sent: studio=" + ServerMain.studioKey(ctx));
			ctx.redirect("/setup/students");
		});

	}

	/** This studio's setup when the signed-in admin has the top role; otherwise answers (403 or 404) and returns null. */
	private static Row director ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, TOP_ROLE) ) return null;
		Row row = row(Uploads.store());
		if ( row == null ) Web.notFound(ctx);
		return row;

	}

	private interface Fields { View.Inline of ( Context ctx, Row row ) throws Exception; }

	/** Saves a step; returns what to fix, or null. */
	private interface Save { String of ( Context ctx, PostgresStore store ) throws Exception; }

	/** One step: its question, its form, and a way past it. */
	private static void page ( Web.Site site, String step, Fields fields, Save save ) {

		site.get("/setup/" + step, ctx -> {
			Row row = director(ctx);
			if ( row != null ) show(ctx, row, step, fields, null);
		});
		site.post("/setup/" + step, ctx -> {
			Row row = director(ctx);
			if ( row == null ) return;
			String problem = save.of(ctx, Uploads.store());
			if ( problem == null ) {
				ctx.redirect(next(ctx, row, step));
				return;
			}
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			show(ctx, row, step, fields, problem);
		});

	}

	private static void show ( Context ctx, Row row, String step, Fields fields, String problem ) throws Exception {

		int at = STEPS.indexOf(step);
		View view = new View(row.finished() ? TITLES.get(step) : heading(step), row.finished() ? step.equals("about") || step.equals("logo") ? "/settings" : "/" : at == 0 ? null : "/setup/" + STEPS.get(at - 1));
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(View.Block.form(null, NOTES.get(step), fields.of(ctx, row)));
		if ( !row.finished() && !step.equals("about") ) view.add(View.Block.note(null, "Not sure yet? You can do this later.", List.of(View.Action.post("Skip for now", "/setup/skip?step=" + step))));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	private static final Map<String, String> TITLES = Map.of("about", "About your studio", "logo", "Your logo", "levels", "Your levels", "rooms", "Your rooms",
		   "team", "Your teachers and staff", "prices", "Your prices", "class", "Your first class");
	private static final Map<String, String> NOTES = Map.of(
		   "about", "A few questions, so PointeHQ fits your studio.",
		   "logo", "Shown in your menu, on your sign-in pages, the kiosk, the parent portal and your printouts. A PNG with a clear background looks best.",
		   "levels", "Change these to match your studio. After a comma you can add how many classes a week a level takes, like Level 1, 2.",
		   "rooms", "The rooms you teach in. If you rent one out, add its hourly rate after a comma, like Studio A, 25.",
		   "team", "One person per line: their name, then a comma and their email if you have it, like Ana Lopez, ana@example.com. Nobody is emailed now; you send the invites yourself once your studio is open.",
		   "prices", "What a family pays a month by how many classes a week a student takes, and the price of a single class. Leave a box empty if you don't offer it. You can change these any time.");

	private static String heading ( String step ) { return TITLES.get(step) + " · " + (STEPS.indexOf(step) + 1) + " of " + STEPS.size(); }

	/** Where to go after a step, moving the saved step on (never back). */
	private static String next ( Context ctx, Row row, String step ) throws Exception {

		boolean unpaid = ctx.attribute(UNPAID) != null;
		if ( row.step().equals(PAY) || unpaid && row.finished() && step.equals("about") ) return "/setup/pay"; // changed something from the price page
		if ( row.finished() ) return step.equals("about") || step.equals("logo") ? "/settings" : "/";
		int after = STEPS.indexOf(step) + 1;
		if ( after == STEPS.size() ) {
			if ( unpaid ) {
				Sql.update(Uploads.store(), "update studio_setup set step = ? where studio_id = {studio}", PAY);
				return "/setup/pay";
			}
			finish();
			return "/";
		}
		if ( after > STEPS.indexOf(row.step()) ) Sql.update(Uploads.store(), "update studio_setup set step = ? where studio_id = {studio}", STEPS.get(after));
		return "/setup/" + STEPS.get(after);

	}

	private static String sent ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	/** What was just typed (a refused form keeps it), or otherwise. */
	private static String typed ( Context ctx, String name, String otherwise ) { return ctx.formParam(name) == null ? otherwise : ctx.formParam(name); }

	// ---- the steps ----

	private static View.Inline aboutForm ( Context ctx, Row row ) {

		List<String> yesNo = List.of("Yes", "No");
		return new View.Inline("/setup/about", List.of(
			   new View.Filter("director", "Your first name", typed(ctx, "director", row.answer("director")), null),
			   new View.Filter("students", "About how many students do you have?", typed(ctx, "students", row.answer("students")), null),
			   new View.Filter("shows", "Do you put on shows or recitals?", typed(ctx, "shows", row.shows() ? "Yes" : "No"), yesNo),
			   new View.Filter("company", "Do you have a performing company?", typed(ctx, "company", row.company() ? "Yes" : "No"), yesNo),
			   new View.Filter("lang", "Our emails to you in", typed(ctx, "lang", "es".equals(row.answer("lang")) ? "Español" : "English"), List.of("English", "Español")),
			   new View.Filter("uses", "What do you run the studio with now? A program, spreadsheets, paper… (optional)", typed(ctx, "uses", row.answer("uses")), null, "notes")), row.finished() ? "Save" : "Continue");

	}

	private static String saveAbout ( Context ctx, PostgresStore store ) throws Exception {

		String director = sent(ctx, "director"), students = sent(ctx, "students").replace(",", ""), uses = sent(ctx, "uses");
		if ( director.isEmpty() || director.length() > 60 ) return "Enter your first name.";
		if ( hasLink(director) ) return "Leave web addresses out of your name.";
		if ( !students.matches("[1-9]\\d{0,4}") ) return "Enter about how many students you have, as a number.";
		if ( uses.length() > 500 ) return "Shorten what you use now (up to 500 characters).";
		String lang = "Español".equals(sent(ctx, "lang")) ? "es" : "en";
		answer(store, Map.of("director", director, "students", students, "uses", uses, "lang", lang));
		Sql.update(store, "update studio_setup set shows = ?, company = ? where studio_id = {studio}", !"No".equals(sent(ctx, "shows")), !"No".equals(sent(ctx, "company")));
		String email = Payments.studioEmail(store, ServerMain.studioKey(ctx));
		if ( email != null ) Words.choose(store, email, lang);
		return null;

	}

	/** A web address in a name: names go into emails sent before anyone has paid, so sign-up can't be used to mail links to strangers. */
	static boolean hasLink ( String name ) { return name.contains("://") || name.matches(".*\\w\\.\\w{2,}.*"); }

	/** A starting list by size, and a company level when they have one. */
	private static List<String> suggestedLevels ( Row row ) {

		List<String> levels = new ArrayList<>(List.of("Creative Movement", "Pre-Ballet", "Level 1", "Level 2", "Level 3"));
		if ( row.students() > 100 ) levels.addAll(List.of("Level 4", "Level 5"));
		if ( row.students() > 250 ) levels.add("Level 6");
		if ( row.company() ) levels.add("Company");
		return levels;

	}

	/** The filled lines of a box, each split at its first comma: { name, rest }. Null when there are too many or a name is too long. */
	private static List<String[]> lines ( String text ) {

		List<String[]> out = new ArrayList<>();
		for ( String line : text.split("\\R") ) {
			if ( line.isBlank() ) continue;
			String[] parts = line.split(",", 2);
			String name = Core.Utilities.FieldRules.name(parts[0]);
			if ( name.isEmpty() || name.length() > 80 || name.contains("|") || out.size() == 100 ) return null;
			out.add(new String[]{ name, parts.length > 1 ? parts[1].strip() : "" });
		}
		return out;

	}

	private static final String LINES = "Put one name on each line (up to 80 characters).";

	/** Reads "name, number" lines and hands on the names that aren't there yet; what to fix, or null. */
	private static String saveNumbered ( String text, String number, java.util.function.Predicate<String> exists, NamedNumber save ) throws Exception {

		List<String[]> lines = lines(text);
		if ( lines == null ) return LINES;
		for ( String[] l : lines ) if ( !l[1].matches("|\\$?\\d{1,4}(\\.\\d{1,2})?") ) return "After the comma, " + l[0] + " needs " + number + ".";
		for ( String[] l : lines ) if ( !exists.test(l[0]) ) save.of(l[0], l[1].isEmpty() ? 0 : Double.parseDouble(l[1].replace("$", "")));
		return null;

	}

	private interface NamedNumber { void of ( String name, double number ) throws Exception; }

	private static String saveLevels ( Context ctx, PostgresStore store ) throws Exception {

		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		return saveNumbered(sent(ctx, "levels"), "a number of classes a week", levels::checkForLevel, ( name, classes ) -> levels.createLevel(name, 0, classes));

	}

	private static String saveRooms ( Context ctx, PostgresStore store ) throws Exception {

		StudiosRegistry rooms = EntityMapper.get(StudiosRegistry.class);
		return saveNumbered(sent(ctx, "rooms"), "an hourly rate", rooms::checkForStudio, ( name, rate ) -> rooms.editStudioData(rooms.createStudio(name), PRICE, String.valueOf(rate)));

	}

	private static String saveTeam ( Context ctx, PostgresStore store ) throws Exception {

		Map<String, String> kept = new HashMap<>();
		for ( String who : List.of("teachers", "staff") ) {
			List<String[]> lines = lines(sent(ctx, who));
			if ( lines == null ) return LINES;
			for ( String[] l : lines ) if ( !l[1].isEmpty() && !Mail.isAddress(l[1]) ) return "Check the email after " + l[0] + ".";
			kept.put(who, String.join("\n", lines.stream().map(l -> l[1].isEmpty() ? l[0] : l[0] + ", " + l[1]).toList()));
			if ( who.equals("teachers") ) kept.put("(names)", String.join("\n", lines.stream().map(l -> l[0]).toList()));
		}
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		for ( String name : kept.remove("(names)").split("\n") ) {
			String[] n = TeachersRegistry.splitName(name);
			if ( !name.isBlank() && !teachers.checkForTeacher(n[0], n[1]) ) teachers.createTeacher(n[0], n[1]);
		}
		answer(store, kept);
		return null;

	}

	private static View.Inline pricesForm ( Context ctx, Row row ) throws Exception {

		Map<Integer, Long[]> now = TuitionPricing.prices(Uploads.store());
		double single = EntityMapper.get(ConfigEntity.class).classPrice();
		List<View.Filter> fields = new ArrayList<>();
		for ( int i = 1; i <= 6; i++ ) {
			Long price = now.containsKey(i) ? now.get(i)[0] : null;
			fields.add(new View.Filter("m" + i, (i == 6 ? "6 or more classes" : i == 1 ? "1 class" : i + " classes") + " a week, a month (" + Zones.symbol() + ")",
				   typed(ctx, "m" + i, price == null ? "" : Payments.dollars(price)), null));
		}
		fields.add(new View.Filter("single", "A single class (" + Zones.symbol() + ")", typed(ctx, "single", single == 0 ? "" : Payments.dollars(Math.round(single * 100))), null));
		return new View.Inline("/setup/prices", fields, "Save prices");

	}

	private static String savePrices ( Context ctx, PostgresStore store ) throws Exception {

		Long[] monthly = new Long[7];
		Long single = TuitionPricing.cents(sent(ctx, "single"));
		boolean bad = single == null;
		for ( int i = 1; i <= 6; i++ ) {
			String price = sent(ctx, "m" + i);
			monthly[i] = price.isEmpty() ? null : TuitionPricing.cents(price);
			bad |= !price.isEmpty() && monthly[i] == null;
		}
		if ( bad ) return "Enter prices as numbers (like 120 or 120.50), or leave a box empty.";
		for ( int i = 1; i <= 6; i++ )
			Sql.update(store, "insert into tuition_prices (studio_id, per_week, monthly) values ({studio}, ?, ?) on conflict (studio_id, per_week) do update set monthly = excluded.monthly", i, monthly[i]);
		Sql.update(store, "delete from tuition_prices where studio_id = {studio} and monthly is null and quarterly is null");
		EntityMapper.get(ConfigEntity.class).setClassPrice(single / 100.0);
		return null;

	}

	/** The step to go back to before a class can be made, or null. */
	private static String missingForClass () {

		return EntityMapper.get(LevelsRegistry.class).getAllLevelNames().isEmpty() ? "levels" : EntityMapper.get(StudiosRegistry.class).getAllStudioNames().isEmpty() ? "rooms"
			   : EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().isEmpty() ? "team" : null;

	}

	// ---- paying ----

	private static void payPage ( Web.Site site, Context ctx, Row row, String problem ) {

		int price = BillingPages.monthly(row.students());
		View view = new View(row.answer("director") + ", your studio is ready to open", null);
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(View.Block.facts(null, List.of(new View.Fact("Your address", ctx.host()), new View.Fact("Students", "About " + row.students()), new View.Fact("Your price", "$" + price + " a month")),
			   List.of(View.Action.post("Pay and open my studio", "/setup/pay").asMain(), View.Action.post("Look around first", "/setup/look"), View.Action.link("Change the number of students", "/setup/about"))))
			   .add(View.Block.note("What happens next", "Your families can sign in, you can invite your teachers and staff, take card payments, and send us your student list: we move your students over for you. "
				   + "From your first renewal the price follows how many students you really have. Cancel any time. Everything you've set up is kept for " + DAYS + " days if you'd rather decide later.", List.of()));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	private static void pay ( Web.Site site, Context ctx ) throws Exception {

		Row row = director(ctx);
		if ( row == null ) return;
		String key = ServerMain.studioKey(ctx), welcome = (site.secure() ? "https://" : "http://") + ctx.host().substring(key.length() + 1) + "/welcome?studio=" + key;
		Accounts.Account account = Accounts.account(site.studios().database(), key);
		if ( ctx.attribute(UNPAID) == null || site.stripe() == null || site.stripe().price == null || row.students() == 0 ) {
			ctx.redirect("/setup");
			return;
		}
		if ( account.checkout() != null && !closed(site.stripe(), account.checkout()) ) { // paid, or being paid: a second one would charge twice
			ctx.status(HttpStatus.CONFLICT);
			payPage(site, ctx, row, "Your payment has already gone through, or your bank is still confirming it. Your studio opens as soon as it arrives; reload this page in a minute.");
			return;
		}
		String url;
		try {
			JsonNode session = BillingPages.checkoutSession(site.stripe(), account.id(), null, account.email(), row.students(), welcome, site.origin(ctx) + "/setup/pay");
			Accounts.update(site.studios().database(), "update studios set checkout_session = ? where id = ?", session.path("id").asText(), account.id());
			url = session.path("url").asText();
		} catch ( Exception e ) {
			ServerMain.LOG.warning("Stripe call failed at sign-up: " + e.getMessage());
			ctx.status(HttpStatus.BAD_GATEWAY);
			payPage(site, ctx, row, "Payment couldn't be started. Please try again in a minute.");
			return;
		}
		ctx.redirect(url, HttpStatus.SEE_OTHER);

	}

	/** Closes a sign-up's Checkout page so it can't be paid any more; false when it was paid (or Stripe can't say). */
	private static boolean closed ( Stripe stripe, String checkout ) {

		try {
			String status = stripe.get("v1/checkout/sessions/" + checkout, null).path("status").asText();
			if ( status.equals("open") ) stripe.post("v1/checkout/sessions/" + checkout + "/expire", Map.of(), null);
			return status.equals("open") || status.equals("expired");
		} catch ( Exception e ) {
			ServerMain.LOG.info("A sign-up's Checkout couldn't be closed: " + e.getMessage());
			return false;
		}

	}

	/** The first payment arrived (the studio is served now): ends setup and sends the welcome, once however often Stripe tells us. */
	static void paid ( Web.Site site, long studio ) throws Exception {

		List<Object[]> found = OpsPages.rows(site.studios().database(), "select s.subdomain, s.name, s.email from studios s join studio_setup t on t.studio_id = s.id where s.id = ? and s.status = 'active'", studio);
		if ( found.isEmpty() ) return;
		String key = (String) found.getFirst()[0], name = (String) found.getFirst()[1], email = (String) found.getFirst()[2];
		PostgresStore store = store(site.studios().database(), site.studios().keys(), studio, key);
		Sql.update(store, "update studio_setup set finished = coalesce(finished, now()) where studio_id = {studio}");
		String origin = (site.secure() ? "https://" : "http://") + key + "." + site.baseDomain();
		if ( Mail.isAddress(email) ) Mail.queue(store, name, new Mail.Message(email, SUPPORT, "Welcome to PointeHQ, " + name, "Hello " + row(store).answer("director") + ",\n\n" + name
			   + " is open on PointeHQ: " + origin + "\n\nThe first time you sign in, you'll set up two-step sign-in with an app on your phone.\n\n" + WHATS_LEFT + "\n\n" + REACH_US), "welcome");

	}

	/** A bank payment for the first month didn't go through: its subscription ends, and the studio can be paid for again (or deleted in time). */
	static void bounced ( Web.Site site, long studio, String checkout, String subscription ) throws Exception {

		if ( Accounts.exists(site.studios().database(), "select 1 from studios where id = ? and status = 'pending' and checkout_session = ?", studio, checkout) ) {
			// first: Stripe would keep trying the bank while they pay again; when it can't be cancelled now, Stripe sends this event again
			if ( !StudioDeletion.cancelSubscription(site.stripe(), subscription, studio) ) throw new IllegalStateException("The subscription of a failed first payment is still running.");
			Accounts.update(site.studios().database(), "update studios set checkout_session = null where id = ?", studio);
			ServerMain.LOG.info("A first payment by bank failed: studio id=" + studio);
		}

	}

	private static void finish () throws java.sql.SQLException { Sql.update(Uploads.store(), "update studio_setup set finished = coalesce(finished, now()) where studio_id = {studio}"); }

	static final String WHATS_LEFT = "Your Today page lists what's left: inviting your teachers and staff, taking card payments, and sending us your student list. We move your students over for you.",
		   REACH_US = "Questions? Reply to this email, or write to " + SUPPORT + ". A person answers.";

	static PostgresStore store ( DataSource database, Keys keys, long studio, String key ) { return new PostgresStore(database, keys, studio, new File("/pointehq-studios", key)); }

	/** Every hour: reminders 1, 7 and 25 days after an unpaid sign-up, and its end after DAYS; also imports that never finished (4 days). */
	static void hourly ( StudioDirectory studios, Stripe stripe, Instant now, Function<String, String> origin ) throws Exception {

		DataSource database = studios.database();
		for ( Object[] r : OpsPages.rows(database, """
			   select s.id, s.subdomain, s.name, s.email, s.created, s.checkout_session, s.status, t.studio_id is not null
			   from studios s left join studio_setup t on t.studio_id = s.id where s.status in ('pending', 'importing')""") ) {
			long id = (Long) r[0], days = Duration.between(((java.sql.Timestamp) r[4]).toInstant(), now).toDays();
			String key = (String) r[1], name = (String) r[2], email = (String) r[3], checkout = (String) r[5];
			try {
				if ( days >= ("importing".equals(r[6]) ? 4 : DAYS) ) {
					if ( checkout != null && (stripe == null || !closed(stripe, checkout)) ) {
						ServerMain.LOG.warning("An unpaid sign-up stays: its Checkout may have been paid: studio=" + key);
						continue;
					}
					Importer.discard(database, studios.keys(), id);
					studios.forget(key);
					ServerMain.LOG.info("Unpaid sign-up deleted after " + days + " days: studio=" + key);
				} else if ( (Boolean) r[7] && days >= 1 && Mail.isAddress(email) ) {
					PostgresStore store = store(database, studios.keys(), id, key);
					Mail.queue(store, name, new Mail.Message(email, SUPPORT, days >= 25 ? "Your studio will be deleted soon: " + name : "Your studio is waiting: " + name,
						   "Hello " + row(store).answer("director") + ",\n\nEverything you set up for " + name + " is saved. Pick up where you left off here: " + origin.apply(key) + "/setup\n\nIf you don't open your studio by "
							   + Accounts.day(((java.sql.Timestamp) r[4]).toInstant().plus(Duration.ofDays(DAYS))) + ", we delete it and its web address becomes free again.\n\n" + REACH_US),
						   "setup-" + (days >= 25 ? 25 : days >= 7 ? 7 : 1));
				}
			} catch ( Exception e ) { // one studio failing doesn't stop the rest
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "An unpaid sign-up couldn't be followed up: studio=" + key, e);
			}
		}

	}

	// ---- on Today ----

	/** Whether the signed-in director still has setup steps to go through. */
	static boolean waiting () throws Exception {

		Row row = Session.allows(TOP_ROLE) ? row(Uploads.store()) : null;
		return row != null && !row.finished();

	}

	/** What a director still has to do, or null when there's nothing, it was put away, or this isn't the director. */
	static View.Block checklist ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		Row row = Session.allows(TOP_ROLE) ? row(store) : null;
		if ( row == null || row.hidden() ) return null;
		List<String[]> items = new ArrayList<>(); // label, page, how it stands ("" is done)
		String todo = "To do";
		items.add(new String[]{ "Add your logo", "/settings/logo", Logo.id(store) == null ? todo : "" });
		if ( EntityMapper.get(LevelsRegistry.class).getAllLevelNames().isEmpty() ) items.add(new String[]{ "Add your levels", "/setup/levels", todo });
		if ( EntityMapper.get(StudiosRegistry.class).getAllStudioNames().isEmpty() ) items.add(new String[]{ "Add your rooms", "/setup/rooms", todo });
		if ( EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().isEmpty() ) items.add(new String[]{ "Add your teachers", "/setup/team", todo });
		if ( TuitionPricing.prices(store).isEmpty() && EntityMapper.get(ConfigEntity.class).classPrice() == 0 ) items.add(new String[]{ "Set your prices", "/setup/prices", todo });
		if ( EntityMapper.get(SchedulesRegistry.class).getActiveClassIDs().isEmpty() ) items.add(new String[]{ "Add your first class", "/schedules/new-class", todo });
		if ( ctx.attribute(UNPAID) == null ) {
			boolean toInvite = !uninvited(row).isEmpty();
			items.add(new String[]{ "Invite your teachers and staff", toInvite ? "/setup/invites" : "/settings/new-admin",
				   toInvite || row.answer("invited").isEmpty() && EntityMapper.get(AdminRegistry.class).getOrderedIDs().size() < 2 ? todo : "" });
			boolean students = !EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().isEmpty();
			items.add(new String[]{ "Send us your student list", "/setup/students", row.migrated() != null || row.listSent() == null && students ? "" : row.listSent() != null ? "We're moving your students over" : todo });
			items.add(new String[]{ "Take card payments", "/settings/card-payments", Accounts.account(store.database(), ServerMain.studioKey(ctx)).cardPayments() ? "" : todo });
			items.add(new String[]{ "Invite your families", FamilyInvites.PATH, !EntityMapper.get(ParentsRegistry.class).getOrderedIDs().isEmpty() ? "" : students ? todo : "After your students are in" });
			items.add(new String[]{ "Set up the check-in kiosk", "/settings/kiosks", EntityMapper.get(KioskRegistry.class).devices().isEmpty() ? todo : "" });
			Long trials = Sql.one(store, "select count(*) from trial_levels where studio_id = {studio}");
			items.add(new String[]{ "Put your trial-class link on your website", "/settings/embeds", trials == null || trials == 0 ? todo : "" });
		}
		List<View.Action> tryOut = List.of(View.Action.link("See your schedule", "/schedules"), View.Action.link("Try the check-in kiosk", "/kiosk"));
		if ( items.stream().allMatch(i -> i[2].isEmpty()) ) return ctx.attribute(UNPAID) == null ? null : View.Block.note("Look around", "Everything you set up is here. Open any page to see how it works.", tryOut);
		List<View.Row> rows = items.stream().map(i -> new View.Row(List.of(i[2].isEmpty() ? View.Cell.of(i[0]) : View.Cell.link(i[0], i[1]), View.Cell.of(i[2].isEmpty() ? "✓ Done" : i[2])), List.of())).toList();
		return View.Block.table("Getting started", new View.Table(List.of("What", "Where it stands"), rows, ""), ctx.attribute(UNPAID) != null
			   ? tryOut : List.of(View.Action.post("Hide this list", "/setup/hide")));

	}

	// ---- inviting the people named during setup ----

	/** { name, email, suggested role } of everyone named with an email who has no invite and no account yet. */
	private static List<String[]> uninvited ( Row row ) {

		List<String> invited = Arrays.asList(row.answer("invited").split("\n"));
		Map<String, String[]> people = new java.util.LinkedHashMap<>(); // someone listed twice is invited once
		for ( String who : List.of("teachers", "staff") )
			for ( String line : row.answer(who).split("\n") ) {
				String[] l = line.split(", ", 2);
				if ( l.length == 2 && !invited.contains(l[1].toLowerCase(java.util.Locale.ROOT)) && AccountPages.adminByEmail(l[1]) == null )
					people.putIfAbsent(l[1].toLowerCase(java.util.Locale.ROOT), new String[]{ l[0], l[1].toLowerCase(java.util.Locale.ROOT), who.equals("teachers") ? "Teacher" : "Front desk" });
			}
		return List.copyOf(people.values());

	}

	private static final String NOT_NOW = "Not now";

	private static void invites ( Context ctx, String problem ) throws Exception {

		Row row = director(ctx);
		if ( row == null ) return;
		List<String[]> people = uninvited(row);
		View view = new View("Invite your teachers and staff", "/");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		if ( people.isEmpty() ) view.add(View.Block.note(null, "Everyone you named with an email is invited.", List.of(View.Action.link("Invite someone else", "/settings/new-admin"), View.Action.link("Done", "/").asMain())));
		else {
			List<String> roles = new ArrayList<>(EntityMapper.get(AdminRolesRegistry.class).getAllRoles());
			roles.add(NOT_NOW);
			List<View.Filter> fields = new ArrayList<>();
			for ( int i = 0; i < people.size(); i++ )
				fields.add(new View.Filter("role" + i, people.get(i)[0] + " (" + people.get(i)[1] + ")", roles.contains(people.get(i)[2]) ? people.get(i)[2] : NOT_NOW, roles));
			view.add(View.Block.form(null, "Choose what each person can do. We email them a link to choose their own username and password; it works once, for " + AccountPages.INVITE_DAYS
				   + " days. What a role can see is under Settings.", new View.Inline("/setup/invites", fields, "Send the invites")));
		}
		Web.render(ctx, view);

	}

	private static void sendInvites ( Web.Site site, Context ctx ) throws Exception {

		Row row = director(ctx);
		if ( row == null ) return;
		List<String[]> people = uninvited(row);
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		for ( int i = 0; i < people.size(); i++ ) {
			String role = sent(ctx, "role" + i);
			if ( role.equals(NOT_NOW) ) continue;
			if ( !roles.getAllRoles().contains(role) ) {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				invites(ctx, "Choose a role for " + people.get(i)[0] + ".");
				return;
			}
		}
		for ( int i = 0; i < people.size(); i++ ) {
			if ( sent(ctx, "role" + i).equals(NOT_NOW) ) continue;
			AccountPages.sendInvite(site, ctx, people.get(i)[1], sent(ctx, "role" + i));
			answer(Uploads.store(), Map.of("invited", (row(Uploads.store()).answer("invited") + "\n" + people.get(i)[1]).strip()));
		}
		ctx.redirect("/setup/invites");

	}

	// ---- the student list ----

	private static void studentList ( Context ctx, String problem ) throws Exception {

		Row row = director(ctx);
		if ( row == null ) return;
		View view = new View("Your student list", "/");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		if ( row.migrated() != null ) view.add(View.Block.note("Your students are in", "We moved them over on " + Accounts.day(row.migrated()) + ". The copy you sent has been deleted.", List.of(View.Action.link("See your students", "/students").asMain())));
		else if ( row.listSent() != null ) view.add(View.Block.note("We have your list", "Sent " + Accounts.day(row.listSent()) + ". We're moving your students over; this page and Today show when they're in.", List.of()));
		if ( row.migrated() == null ) view.add(View.Block.form(row.listSent() == null ? null : "Send a newer list", "Export your students from what you use now, as a spreadsheet if you can: names, birth dates, "
			   + "levels, and the family's email and phone. Any layout works. It's stored encrypted, only PointeHQ opens it, and it's deleted once your students are in.",
			   new View.Inline("/setup/students", List.of(View.Filter.file("list", "Your list", ".csv,.xls,.xlsx,.ods,.numbers,.tsv,.txt,.pdf")), "Send it to PointeHQ")));
		Web.render(ctx, view);

	}

	/** On the operator's page about a studio: how its setup and student list stand. Null for a studio without setup. */
	static View.Block forOperator ( PostgresStore store, String page ) throws Exception {

		Row row = row(store);
		if ( row == null ) return null;
		List<View.Fact> facts = new ArrayList<>(List.of(new View.Fact("Director", row.answer("director")), new View.Fact("Setup", row.finished() ? "Finished" : "At: " + TITLES.getOrDefault(row.step(), "Payment")),
			   new View.Fact("Students they said they have", row.students() == 0 ? "Not answered" : String.valueOf(row.students()))));
		if ( !row.answer("uses").isEmpty() ) facts.add(new View.Fact("Uses now", row.answer("uses")));
		facts.add(new View.Fact("Student list", row.migrated() != null ? "Moved over " + Accounts.day(row.migrated()) : row.listSent() != null ? "Sent " + Accounts.day(row.listSent()) : "Not sent"));
		List<View.Action> actions = new ArrayList<>();
		if ( row.migrated() == null && row.listSent() != null ) actions.add(View.Action.link("Download their list", page + "/students").asMain());
		if ( row.migrated() == null ) actions.add(View.Action.danger("Mark students as moved over", page + "/migrated", "Mark this studio's students as moved over? "
			   + (row.listSent() != null ? "The list they sent is deleted for good, and they" : "They") + " see that their students are in."));
		return View.Block.facts("Setup", facts, actions);

	}

	/** Sends the operator the list a studio uploaded; false when there's none. */
	static boolean sendList ( PostgresStore store, Context ctx ) throws Exception {

		Long id = Sql.one(store, "select max(id) from files where studio_id = {studio} and kind = 'students'");
		if ( id == null ) return false;
		Uploads.File list = Uploads.find(store, id);
		ServerMain.LOG.info("Student list downloaded by the operator: studio id=" + store.studio());
		ctx.contentType("application/octet-stream").header("Content-Disposition", "attachment; filename=\"" + list.name().replaceAll("[^A-Za-z0-9._ -]", "_") + "\"");
		ctx.result(Uploads.content(store, list));
		return true;

	}

	/** The operator moved the studio's students over: the uploaded list isn't needed any more, so it's deleted. False for a studio without setup. */
	static boolean migrated ( PostgresStore store ) throws Exception {

		if ( Sql.update(store, "update studio_setup set migrated = now() where studio_id = {studio}") == 0 ) return false;
		Sql.update(store, "delete from files where studio_id = {studio} and kind = 'students'");
		ServerMain.LOG.info("Students marked as moved over: studio id=" + store.studio());
		return true;

	}

	/** An Excel, Numbers or OpenDocument file (zip), an old Excel file, a PDF, or plain text (CSV): by its bytes, whatever it's called. */
	static boolean spreadsheet ( byte[] file ) {

		String start = new String(file, 0, Math.min(8, file.length), StandardCharsets.ISO_8859_1);
		if ( start.startsWith("PK\u0003\u0004") || start.startsWith("\u00D0\u00CF\u0011\u00E0") || start.startsWith("%PDF-") ) return true;
		for ( byte b : file ) if ( b >= 0 && b < 32 && b != '\t' && b != '\n' && b != '\r' ) return false;
		return true;

	}

}
