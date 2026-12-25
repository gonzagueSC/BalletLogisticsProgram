package server;

import Core.Databases.EntityMapper;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import io.javalin.Javalin;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Server security check (security-guidelines.md sections 4, 5, 9 and 15): starts a real server with two studios,
 * alpha and beta, both copies of the compatibility sample, and checks sign-in, sessions, CSRF, the login limit,
 * studio separation, security headers, HTML escaping and failing closed outside a request.
 * Usage (run by `gradle check`): java -Djdk.httpclient.allowRestrictedHeaders=host -Dpointehq.server=true ... ServerSecurityCheck compat/data-v1
 */
public final class ServerSecurityCheck {

	private static int failures = 0;
	static int port;
	private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

	record Reply( int status, String body, String cookie, java.net.http.HttpHeaders headers ) { }

	public static void main ( String[] args ) throws Exception {

		Path sample = Path.of(args.length > 0 ? args[0] : "compat/data-v1");
		PlatformCheck.sample = sample;
		System.setProperty("pointehq.opsPassword", PlatformCheck.OPS_PASSWORD); // the operator's page exists only with a password
		Path root = Files.createTempDirectory("pointehq-server");
		copy(sample, root.resolve("alpha"));
		copy(sample, root.resolve("beta"));
		System.out.println("-- studios as folders");
		serve(StudioDirectory.inFolder(root.toFile()));

		String url = System.getenv("TEST_DATABASE_URL"); // the same checks against studios kept in PostgreSQL, when one is configured
		if ( url != null && !url.isBlank() ) {
			System.out.println("-- studios in the database");
			String schema = "check_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
			javax.sql.DataSource database = Database.connect(url, System.getenv("TEST_DATABASE_USER"), System.getenv("TEST_DATABASE_PASSWORD"), schema);
			try {
				Keys keys = DatabaseCheck.testKeys(schema);
				Importer.importStudio(sample, "alpha", database, keys);
				Importer.importStudio(sample, "beta", database, keys);
				serve(StudioDirectory.inDatabase(database, keys));
			} finally {
				try ( var c = database.getConnection() ) { c.createStatement().execute("drop schema " + schema + " cascade; drop schema if exists " + schema + "_keys cascade"); }
				((AutoCloseable) database).close();
			}
		}
		System.out.println(failures == 0 ? "Server security check passed." : failures + " server security check(s) failed.");
		System.exit(failures == 0 ? 0 : 1);

	}

	private static void serve ( StudioDirectory studios ) throws Exception {

		Javalin stripe = PlatformCheck.fakeStripe();
		Javalin server = ServerMain.create(studios, "localhost", true, PlatformCheck.stripe(stripe.port())).start(0);
		port = server.port();
		try {
			pages(studios); // before run(), whose login-limit test locks sign-in at alpha from this address
			kiosk(studios);
			PlatformCheck.run(studios);
			run(studios);
		} finally {
			server.stop();
			stripe.stop();
		}

	}

	private static void run ( StudioDirectory studios ) throws Exception {

		// signed out: pages send you to sign in; unknown studios look exactly like unknown pages
		Reply home = get("alpha", "/", null);
		check(home.status() == 302 && "/login".equals(home.headers().firstValue("Location").orElse("")), "signed out, the home page sends you to sign in");
		check(java.util.stream.Stream.of("/students/forms", "/students/forms/FORM-0001", "/students/STUDENT-0001/medical-documents", "/students/STUDENT-0001/medical-documents/1")
			   .allMatch(p -> { try { return get("alpha", p, null).status() == 302; } catch ( Exception e ) { return false; } })
			   && java.util.stream.Stream.of("/parent/children/STUDENT-0001/forms/FORM-0001", "/parent/children/STUDENT-0001/medical-documents", "/parent/children/STUDENT-0001/form-files/1")
			   .allMatch(p -> { try { return "/parent/login".equals(get("alpha", p, null).headers().firstValue("Location").orElse("")); } catch ( Exception e ) { return false; } }),
			   "signed out, forms and medical documents send you to sign in");
		Reply unknownStudio = get("nosuch", "/", null), unknownPage = get("alpha", "/nosuch", null);
		check(unknownStudio.status() == 404 && unknownPage.status() == 404 && unknownStudio.body().equals(unknownPage.body()), "an unknown studio gets the same 404 as an unknown page");

		// the sign-in page: session cookie flags, a form token, security headers
		Reply login = get("alpha", "/login", null);
		String cookieHeader = login.headers().firstValue("Set-Cookie").orElse("");
		check(cookieHeader.contains("HttpOnly") && cookieHeader.contains("Secure") && cookieHeader.toLowerCase().contains("samesite=lax"), "the session cookie is HttpOnly, Secure and SameSite=Lax: " + cookieHeader);
		check(login.headers().firstValue("Content-Security-Policy").orElse("").contains("frame-ancestors 'none'")
			   && "nosniff".equals(login.headers().firstValue("X-Content-Type-Options").orElse(""))
			   && login.headers().firstValue("Strict-Transport-Security").isPresent()
			   && "no-store".equals(login.headers().firstValue("Cache-Control").orElse("")), "security headers are set");
		String session = login.cookie(), token = token(login.body());
		check(token != null, "the sign-in form carries a CSRF token");

		// CSRF and wrong passwords
		check(post("alpha", "/login", session, "username=director&password=pw").status() == 403, "signing in without the form token is refused");
		Reply wrong = post("alpha", "/login", session, form(token, "director", "nope"));
		check(wrong.status() == 401 && wrong.body().contains("The username or password is incorrect."), "a wrong password gets the generic message");
		Reply unknownUser = post("alpha", "/login", session, form(token, "nobody", "nope"));
		check(unknownUser.status() == 401 && unknownUser.body().contains("The username or password is incorrect."), "an unknown username gets the same message");

		// signing in: a new session ID, and the admin's name on the home page
		Reply signedIn = signIn("alpha", "director", "pw"); // with two-step on the service
		String alphaSession = signedIn.cookie();
		check(signedIn.status() == 302 && alphaSession != null && !alphaSession.equals(session), "signing in works and issues a new session ID");
		Reply alphaHome = get("alpha", "/", alphaSession);
		check(alphaHome.status() == 200 && alphaHome.body().contains("Signed in as director"), "signed in, the home page shows the admin");

		// studio separation: alpha's session means nothing at beta
		Reply crossed = get("beta", "/", alphaSession);
		check(crossed.status() == 302, "alpha's session is not signed in at beta");

		// HTML escaping: a studio name with markup is shown as text
		studios.find("alpha").run(() -> { EntityMapper.get(ConfigEntity.class).setStudio("<script>alert(1)</script>", ""); return null; });
		Reply escaped = get("alpha", "/", alphaSession);
		check(escaped.body().contains("&lt;script&gt;") && !escaped.body().contains("<script>alert"), "studio text is escaped in pages");

		// signing out needs the token, and ends the session
		check(post("alpha", "/logout", alphaSession, "csrf=wrong").status() == 403, "signing out without the right token is refused");
		post("alpha", "/logout", alphaSession, "csrf=" + token(alphaHome.body()));
		check(get("alpha", "/", alphaSession).status() == 302, "after signing out the old session is useless");

		// a deactivated admin's session stops working at once (a second admin, since the last full Admin can't be deactivated)
		studios.find("beta").run(() -> {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			admins.createAdmin("frontdesk", "pw2");
			admins.giveRoleWhereMissing(EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class).topRoleID());
			return null;
		});
		Reply again = signIn("beta", "frontdesk", "pw2");
		check(get("beta", "/", again.cookie()).body().contains("Signed in as frontdesk"), "a second admin signs in");
		studios.find("beta").run(() -> {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			String id = admins.getAdminID("frontdesk");
			admins.update(id, admins.roleOf(id), false, "", "");
			return null;
		});
		check(get("beta", "/", again.cookie()).status() == 302, "deactivating an admin signs them out everywhere");

		// the login limit: after 5 misses even the right password waits
		String limitSession = get("alpha", "/login", null).cookie(), limitToken = token(get("alpha", "/login", limitSession).body());
		for ( int i = 0; i < 5; i++ ) post("alpha", "/login", limitSession, form(limitToken, "director", "guess" + i));
		Reply limited = post("alpha", "/login", limitSession, form(limitToken, "director", "pw"));
		check(limited.status() == 429 && limited.body().contains("Too many wrong attempts"), "after 5 misses even the right password waits");

		// behind the host's proxy: each visitor is limited by their own address, from the header only the host sets
		ServerMain.proxyHeader = "CF-Connecting-IP";
		for ( int i = 0; i < 5; i++ ) viaProxy("203.0.113.7", null, "ghost" + i);
		Reply sameVisitor = viaProxy("203.0.113.7", null, "ghost5"), otherVisitor = viaProxy("203.0.113.8", null, "ghost6"),
			   spoofed = viaProxy("203.0.113.7", "203.0.113.9", "ghost7"), garbage = viaProxy("not an address", null, "ghost8");
		ServerMain.proxyHeader = null;
		Reply untrusted = viaProxy("203.0.113.7", null, "ghost9");
		check(sameVisitor.status() == 429 && otherVisitor.status() == 401 && spoofed.status() == 429 && garbage.status() == 401 && untrusted.status() == 401,
			   "behind the proxy one visitor's misses lock only that visitor; X-Forwarded-For and a bad header can't dodge it; the header counts only when trusted");

		// fail closed: outside a request there is no studio and nobody signed in
		try {
			Studio.current();
			check(false, "outside a request no studio is reachable");
		} catch ( IllegalStateException refused ) {
			check(true, "outside a request no studio is reachable");
		}

	}

	/** The web admin: every page opens, forms save through the desktop's rules, roles and studios are kept apart. */
	private static void pages ( StudioDirectory studios ) throws Exception {

		studios.find("alpha").run(() -> { EntityMapper.get(ConfigEntity.class).setStudio("Alpha Ballet", "1 A St"); return null; });
		String session = signIn("alpha", "director", "pw").cookie();
		String classID = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.SchedulesRegistry.class).getActiveClassIDs().getFirst());
		String audition = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class).newestFirst().getFirst());
		String booking = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class).withStatus(Core.Utilities.DataConstants.APPROVED).getFirst());
		String studioID = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudiosRegistry.class).getOrderedIDs().getFirst());
		String roleID = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class).topRoleID());
		String adminID = studios.find("alpha").run(() -> EntityMapper.get(AdminRegistry.class).getAdminID("director"));
		List<String> paths = List.of("/", "/students", "/students?q=ana&level=Level%201", "/students/STUDENT-0001", "/students/STUDENT-0001/attendance",
			   "/students/STUDENT-0001/tuition", "/students/new", "/students/STUDENT-0001/profile", "/students/STUDENT-0001/enrollment",
			   "/students/STUDENT-0001/medical", "/students/STUDENT-0001/measurements", "/students/STUDENT-0001/payment", "/students/STUDENT-0001/adjust",
			   "/students/STUDENT-0001/plan", "/schedules", "/roll-call", "/schedules?week=12/07/2026", "/schedules/new-class", "/schedules/one-off", "/schedules/new-rehearsal",
			   "/schedules/classes/" + classID + "/change", "/schedules/classes/" + classID + "/pause", "/bookings", "/bookings/" + booking + "/cancel",
			   "/productions", "/productions/Nutcracker", "/productions/Nutcracker/cast", "/productions/Nutcracker/role", "/productions/Nutcracker/performance",
			   "/productions/Nutcracker/casting", "/costumes", "/costumes/new-type", "/auditions", "/auditions/" + audition, "/auditions/new", "/productions/new",
			   "/print", "/print/students", "/print/statements", "/print/schedule", "/settings", "/settings/new-level", "/settings/new-studio",
			   "/settings/new-teacher", "/settings/pricing", "/settings/studio-info", "/settings/new-role", "/settings/studios/" + studioID + "/rate",
			   "/settings/admins/" + adminID, "/settings/roles/" + roleID, "/settings/adult-age", "/students/forms", "/students/forms/new",
			   "/students/STUDENT-0001/medical-documents", "/students/families", "/books", "/theme.css", "/static/app.css", "/static/app.js");
		List<String> broken = new java.util.ArrayList<>();
		for ( String path : paths ) if ( get("alpha", path, session).status() != 200 ) broken.add(path + " " + get("alpha", path, session).status());
		check(broken.isEmpty(), "every admin page and form opens (" + paths.size() + "): " + broken);
		Reply pdf = get("alpha", "/print/students/pdf", session), drawn = get("alpha", "/print/schedule/pdf", session);
		check(pdf.status() == 200 && "application/pdf".equals(pdf.headers().firstValue("Content-Type").orElse("")) && pdf.body().startsWith("%PDF")
			   && drawn.status() == 200 && drawn.body().startsWith("%PDF"), "reports download as PDFs");

		// saving through the web uses the desktop's rules
		Reply added = submit("alpha", "/students/new", session, Map.of("First Name", "Mia", "Last Name", "Reyes", "Level", "Level 1", "Email", "mia@example.com",
			   "Phone No.", "801-555-0101", "Date Of Birth", "04/05/2014", "Gender", "Female"));
		check(added.status() == 302 && get("alpha", "/students?q=reyes", session).body().contains("Reyes, Mia"), "a student added on the web shows in the directory");
		String mia = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).findID("Mia Reyes", "2014-04-05"));
		Reply many = submit("alpha", "/students/new", session, Map.of("First Name", " María  José ", "Last Name", "De la Cruz", "Level", "Level 1", "Email", "mj@example.com",
			   "Phone No.", "801-555-0101", "Date Of Birth", "04/06/2014", "Gender", "Female"));
		String maria = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).findID("María José De la Cruz", "2014-04-06"));
		check(many.status() == 302 && maria != null && get("alpha", "/students/" + maria, session).body().contains("De la Cruz") && get("alpha", "/students/" + maria + "/tuition", session).status() == 200
			   && submit("alpha", "/students/" + maria + "/profile", session, Map.of("Last Name", "De la Cruz Ortiz")).status() == 302
			   && studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).findID("María José De la Cruz Ortiz", "2014-04-06")) != null,
			   "first and last names may have several words: added, opened and renamed");
		studios.find("alpha").run(() -> { EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent(maria).saveField(Core.Utilities.DataConstants.ACTIVITY_STATUS, "INACTIVE", true); return null; }); // out of the counts below
		Reply blank = submit("alpha", "/students/new", session, Map.of("First Name", ""));
		check(blank.status() == 422 && blank.body().contains("Enter a first name."), "a blank required field is refused under that field");
		check(post("alpha", "/settings/new-level", session, "f0=Level+9").status() == 403, "a form without its token is refused");
		Reply paid = submit("alpha", "/students/STUDENT-0001/payment", session, Map.of("Amount", "40", "Date", "11/30/2026", "Method", "Cash"));
		check(paid.status() == 302 && get("alpha", "/students/STUDENT-0001/tuition", session).body().contains("$15.00 credit"), "a payment recorded on the web updates the balance");
		Reply changed = submit("alpha", "/schedules/classes/" + classID + "/change", session, Map.of("Date", java.time.LocalDate.now().plusDays(7).format(java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy")), "This Day", "Cancelled this day")); // a day still ahead
		check(changed.status() == 302 || changed.body().contains("doesn't meet"), "a one-day class change goes through the desktop's rules");
		check(submit("alpha", "/settings/new-level", session, Map.of("Level Name", "Level 9", "Recommended Hours to be Promoted", "40", "Required Classes Per Week", "2")).status() == 302
			   && get("alpha", "/settings", session).body().contains("Level 9"), "settings forms save");

		// a role without permissions is refused on the server, and doesn't see medical notes
		studios.find("alpha").run(() -> {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			String role = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class).createRole("Front Desk");
			admins.update(admins.createAdmin("desk", "pw3"), role, true, "", "");
			return null;
		});
		String desk = signIn("alpha", "desk", "pw3").cookie();
		check(get("alpha", "/students/STUDENT-0001/tuition", desk).status() == 403 && get("alpha", "/settings/pricing", desk).status() == 403
			   && submit("alpha", "/settings/new-level", desk, Map.of("Level Name", "Sneaky")).status() == 403, "a role without permission is refused tuition, pricing and settings forms");
		check(get("alpha", "/students/STUDENT-0001", desk).status() == 200 && !get("alpha", "/students/STUDENT-0001", desk).body().contains("Medical conditions"), "medical notes are hidden from roles that don't manage students");

		// a record only alpha has is a 404 at beta
		Reply betaLogin = signIn("beta", "director", "pw");
		check(betaLogin.status() == 302 && get("beta", "/students/" + mia, betaLogin.cookie()).status() == 404, "a student added at alpha doesn't exist at beta");

	}

	/** The kiosk: pairing, PINs, check-ins (online, resent and saved offline), and who may use the kiosk API. */
	private static void kiosk ( StudioDirectory studios ) throws Exception {

		String admin = signIn("alpha", "director", "pw").cookie();
		check(get("alpha", "/kiosk", null).status() == 200 && get("alpha", "/kiosk", null).body().contains("/static/kiosk.js")
			   && get("alpha", "/kiosk-sw.js", null).status() == 200, "the kiosk page and its offline helper are served");
		String code = pairingCode(admin, "Front desk");
		check(api("alpha", "/kiosk/api/pair", null, "{\"code\":\"WRONG123\"}").status() == 401, "a wrong pairing code is refused");
		Reply paired = api("alpha", "/kiosk/api/pair", null, "{\"code\":\"" + code + "\"}");
		String key = field(paired.body(), "key");
		check(paired.status() == 200 && key != null, "a pairing code gives the kiosk its key");
		check(api("alpha", "/kiosk/api/pair", null, "{\"code\":\"" + code + "\"}").status() == 401, "a pairing code works only once");

		check(submit("alpha", "/students/STUDENT-0001/pin", admin, Map.of("PIN", "12a4")).status() == 422, "a PIN must be 4 digits");
		check(submit("alpha", "/students/STUDENT-0001/pin", admin, Map.of("PIN", "1234")).status() == 302, "an admin sets a student's PIN");

		check(api("alpha", "/kiosk/api/signin", null, "{\"name\":\"Ana Lopez\",\"pin\":\"1234\"}").status() == 401, "the kiosk API needs a device key");
		check(apiWithCookie("alpha", "/kiosk/api/signin", admin, "{\"name\":\"Ana Lopez\",\"pin\":\"1234\"}").status() == 401, "an admin's session cookie can't stand in for a device key");
		check(api("alpha", "/kiosk/api/signin", key, "{\"name\":\"Ana Lopez\",\"pin\":\"9999\"}").status() == 401, "a wrong PIN is refused");
		Reply signed = api("alpha", "/kiosk/api/signin", key, "{\"name\":\"ana lopez\",\"pin\":\"1234\"}");
		String token = field(signed.body(), "token");
		check(signed.status() == 200 && token != null && signed.body().contains("Open Practice") && signed.body().contains("\"others\":"), "a student signs in with name and PIN and sees today's classes (their own first, others apart)");
		Object born = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getFieldValue("STUDENT-0001", Core.Utilities.DataConstants.DATE_OF_BIRTH));
		studios.find("alpha").run(() -> {
			EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).changeRegisterValue("STUDENT-0001", Core.Utilities.DataConstants.DATE_OF_BIRTH, java.time.LocalDate.now().minusYears(9).toString(), false);
			return null;
		});
		Reply birthday = api("alpha", "/kiosk/api/signin", key, "{\"name\":\"ana lopez\",\"pin\":\"1234\"}");
		studios.find("alpha").run(() -> {
			EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).changeRegisterValue("STUDENT-0001", Core.Utilities.DataConstants.DATE_OF_BIRTH, String.valueOf(born), false);
			return null;
		});
		check(!signed.body().contains("\"birthday\":true") && birthday.body().contains("\"birthday\":true"), "on their birthday, the kiosk is told to wish the student a happy birthday");

		String checkIn = "{\"token\":\"" + token + "\",\"className\":\"Open Practice\",\"id\":\"visit-1\"}";
		check(api("alpha", "/kiosk/api/checkin", key, checkIn).status() == 200, "a student checks in");
		check(api("alpha", "/kiosk/api/checkin", key, checkIn).body().contains("already"), "the same check-in sent again counts once");
		check(get("alpha", "/students/STUDENT-0001/attendance", admin).body().contains("Open Practice"), "the check-in shows in the student's attendance");
		String earlier = java.time.LocalDateTime.now().minusMinutes(30).withNano(0).toString(), later = java.time.LocalDateTime.now().plusDays(1).withNano(0).toString();
		check(api("alpha", "/kiosk/api/checkout", key, "{\"name\":\"Ana Lopez\",\"pin\":\"1234\",\"id\":\"visit-2\",\"at\":\"" + earlier + "\"}").status() == 200,
			   "a check-out saved offline is accepted later with its real time");
		check(api("alpha", "/kiosk/api/checkin", key, "{\"name\":\"Ana Lopez\",\"pin\":\"1234\",\"className\":\"Open Practice\",\"id\":\"visit-3\",\"at\":\"" + later + "\"}").status() == 400,
			   "a saved check-in from the future is refused");
		check(api("alpha", "/kiosk/api/checkin", key, "{\"token\":\"" + token + "\",\"className\":\"Open Practice\",\"id\":\"visit-4\",\"at\":\"" + later + "\"}").status() == 200,
			   "a signed-in check-in uses the server's time, whatever the kiosk's clock says");
		check(api("alpha", "/kiosk/api/me", key, "{\"token\":\"" + token + "\"}").status() == 200, "a student sees their week and messages");

		String other = field(api("alpha", "/kiosk/api/pair", null, "{\"code\":\"" + pairingCode(admin, "Hall") + "\"}").body(), "key");
		check(api("alpha", "/kiosk/api/me", other, "{\"token\":\"" + token + "\"}").status() == 401, "a student's sign-in can't be used from another kiosk");
		check(api("beta", "/kiosk/api/today", key).status() == 401, "alpha's kiosk key means nothing at beta");
		String kioskID = key.substring(0, key.indexOf('.'));
		post("alpha", "/settings/kiosks/" + kioskID + "/revoke", admin, "csrf=" + enc(token(get("alpha", "/settings/kiosks", admin).body())));
		check(api("alpha", "/kiosk/api/today", key).status() == 401, "a revoked kiosk stops working at once");

		for ( int i = 0; i < 5; i++ ) api("alpha", "/kiosk/api/signin", other, "{\"name\":\"Ana Lopez\",\"pin\":\"000" + i + "\"}");
		check(api("alpha", "/kiosk/api/signin", other, "{\"name\":\"Ana Lopez\",\"pin\":\"1234\"}").status() == 429, "after 5 wrong PINs even the right one waits");

		// a burst of guesses at once is checked one at a time, so it can't outrun the limit
		check(submit("alpha", "/students/STUDENT-0002/pin", admin, Map.of("PIN", "4321")).status() == 302, "a second student gets a PIN");
		String third = field(api("alpha", "/kiosk/api/pair", null, "{\"code\":\"" + pairingCode(admin, "Studio B") + "\"}").body(), "key");
		List<java.util.concurrent.CompletableFuture<Integer>> burst = new java.util.ArrayList<>();
		for ( int i = 0; i < 8; i++ ) {
			String guess = "{\"name\":\"Bea Zamora\",\"pin\":\"00" + (10 + i) + "\"}";
			burst.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
				try {
					return api("alpha", "/kiosk/api/signin", third, guess).status();
				} catch ( Exception e ) {
					return 0;
				}
			}));
		}
		long checked = burst.stream().map(java.util.concurrent.CompletableFuture::join).filter(st -> st == 401).count();
		check(checked == 5, "8 PIN guesses sent at once: only 5 are checked before the lock (" + checked + ")");

		// students choose their own PIN the first time they use the studio's starting one (on a fresh kiosk: the others are revoked or locked above)
		String pinKiosk = field(api("alpha", "/kiosk/api/pair", null, "{\"code\":\"" + pairingCode(admin, "Studio C") + "\"}").body(), "key");
		String bea = studios.find("alpha").run(() -> EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getDisplay("STUDENT-0003")); // Bea is locked by the burst above
		submit("alpha", "/students/STUDENT-0003/pin", admin, Map.of("PIN", "5173"));
		Reply starter = api("alpha", "/kiosk/api/signin", pinKiosk, "{\"name\":\"" + bea + "\",\"pin\":\"5173\"}");
		String beaToken = field(starter.body(), "token");
		check(starter.status() == 200 && starter.body().contains("\"choosePin\":true"), "signing in with the studio's starting PIN makes the kiosk ask for the student's own");
		check(java.util.stream.Stream.of("1111", "1234", "9876", "5173", "2014", "0202", "12").allMatch(p -> {
			try { return api("alpha", "/kiosk/api/pin", pinKiosk, "{\"token\":\"" + beaToken + "\",\"pin\":\"" + p + "\"}").status() == 422; } catch ( Exception e ) { return false; }
		}) && api("alpha", "/kiosk/api/pin", pinKiosk, "{\"pin\":\"4826\"}").status() == 400, "easy PINs (repeats, runs, the starting one, the birth year or birthday) are refused, and choosing needs a sign-in");
		check(api("alpha", "/kiosk/api/pin", pinKiosk, "{\"token\":\"" + beaToken + "\",\"pin\":\"4826\"}").status() == 200
			   && api("alpha", "/kiosk/api/signin", pinKiosk, "{\"name\":\"" + bea + "\",\"pin\":\"5173\"}").status() == 401
			   && api("alpha", "/kiosk/api/signin", pinKiosk, "{\"name\":\"" + bea + "\",\"pin\":\"4826\"}").body().contains("\"choosePin\":false")
			   && api("alpha", "/kiosk/api/pin", pinKiosk, "{\"token\":\"" + beaToken + "\",\"pin\":\"3958\"}").status() == 409,
			   "the student's own PIN replaces the starting one, which stops working; it's chosen once (the studio can reset it)");

		LoginLimiter limiter = new LoginLimiter();
		java.time.Instant longAgo = java.time.Instant.now().minusSeconds(3600);
		for ( int i = 0; i < 5; i++ ) limiter.failed(longAgo, "typos");
		limiter.failed("typos");
		check(limiter.waitSeconds("typos") == 0, "misses more than 15 minutes old don't add up to a lock");

	}

	private static String pairingCode ( String admin, String name ) throws Exception {

		Reply page = post("alpha", "/settings/kiosks/pair", admin, "csrf=" + enc(token(get("alpha", "/settings/kiosks", admin).body())) + "&name=" + enc(name));
		Matcher m = Pattern.compile("Pairing code</dt><dd>([A-Z0-9]{8})").matcher(page.body());
		return m.find() ? m.group(1) : "MISSING1";

	}

	static String field ( String json, String name ) {

		Matcher m = Pattern.compile("\"" + name + "\":\"([^\"]+)\"").matcher(json);
		return m.find() ? m.group(1) : null;

	}

	static Reply api ( String studio, String path, String key ) throws Exception {

		HttpRequest.Builder request = HttpRequest.newBuilder().GET();
		if ( key != null ) request.header("Authorization", "Kiosk " + key);
		return send(studio, path, null, request);

	}

	static Reply api ( String studio, String path, String key, String json ) throws Exception {

		HttpRequest.Builder request = HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(json)).header("Content-Type", "application/json");
		if ( key != null ) request.header("Authorization", "Kiosk " + key);
		return send(studio, path, null, request);

	}

	static Reply apiWithCookie ( String studio, String path, String session, String json ) throws Exception {

		return send(studio, path, session, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(json)).header("Content-Type", "application/json"));

	}

	/** Opens the form at path, fills its fields by label (the rest stay as shown), and submits it. */
	static Reply submit ( String studio, String path, String session, Map<String, String> values ) throws Exception {

		Reply page = get(studio, path, session);
		if ( page.status() != 200 ) return page;
		StringBuilder body = new StringBuilder("csrf=" + enc(token(page.body())));
		Matcher labels = Pattern.compile("<label for=\"(f\\d+)\">([^<]+)").matcher(page.body());
		while ( labels.find() ) {
			String name = labels.group(1), label = labels.group(2).strip();
			String value = values.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(label)).map(Map.Entry::getValue).findFirst().orElse(null); // labels show in sentence case
			if ( value == null ) {
				Matcher shown = Pattern.compile("name=\"" + name + "\" value=\"([^\"]*)\"").matcher(page.body());
				Matcher chosen = Pattern.compile("name=\"" + name + "\"[^>]*>\\s*<option value=\"([^\"]*)\"").matcher(page.body());
				value = shown.find() ? shown.group(1).replace("&amp;", "&") : chosen.find() ? chosen.group(1) : "";
			}
			body.append("&").append(name).append("=").append(enc(value));
		}
		return post(studio, path, session, body.toString());

	}

	/** Each staff member's two-step secret and remembered browser, as their phone and browser would keep them. */
	static final Map<String, String> TWO_STEP = new java.util.concurrent.ConcurrentHashMap<>(), DEVICES = new java.util.concurrent.ConcurrentHashMap<>(),
		   BACKUPS = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Signs in as a person would: the password, then (on the service) two-step, set up the first time with "remember
	 * this computer" ticked, so later sign-ins skip the code. Answers 302 with the signed-in session once it worked.
	 */
	/** A wrong sign-in at beta as if through the host's proxy, which reports the visitor's address in CF-Connecting-IP. */
	static Reply viaProxy ( String visitor, String forwardedFor, String user ) throws Exception {

		Reply page = get("beta", "/login", null);
		HttpRequest.Builder request = HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(form(token(page.body()), user, "wrong-password")))
			   .header("Content-Type", "application/x-www-form-urlencoded").header("CF-Connecting-IP", visitor);
		if ( forwardedFor != null ) request.header("X-Forwarded-For", forwardedFor);
		return sendTo("beta.localhost", "/login", page.cookie(), request);

	}

	static Reply signIn ( String studio, String user, String password ) throws Exception {

		Reply page = get(studio, "/login", null);
		String who = studio + "|" + user, device = DEVICES.get(who);
		Reply sent = sendTo(studio + ".localhost", "/login", null, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(form(token(page.body()), user, password)))
			   .header("Content-Type", "application/x-www-form-urlencoded").header("Cookie", "pointehq_session=" + page.cookie() + (device == null ? "" : "; pointehq_device=" + device)));
		if ( sent.cookie() == null ) sent = new Reply(sent.status(), sent.body(), page.cookie(), sent.headers());
		String next = sent.headers().firstValue("Location").orElse("");
		if ( !next.equals("/login/setup") && !next.equals("/login/code") ) return sent;
		Reply step = get(studio, next, sent.cookie());
		if ( next.equals("/login/setup") ) TWO_STEP.put(who, setupKey(step.body()));
		String secret = TWO_STEP.get(who);
		if ( secret == null ) return step;
		Reply done = post(studio, next, step.cookie(), "csrf=" + enc(token(step.body())) + "&remember=yes&code=" + freshCode(secret, next.equals("/login/setup") ? 0 : 1));
		Matcher backup = Pattern.compile("<li><code>([a-z0-9-]+)</code>").matcher(done.body());
		if ( backup.find() ) BACKUPS.put(who, backup.group(1));
		done.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("pointehq_device=")).findFirst()
			   .ifPresent(c -> DEVICES.put(who, c.substring("pointehq_device=".length(), c.indexOf(';'))));
		return done.status() == 200 || done.status() == 302 ? new Reply(302, done.body(), done.cookie(), sent.headers()) : done;

	}

	/** The key shown under the QR code, as typed into an app. */
	static String setupKey ( String html ) {

		Matcher m = Pattern.compile("Type this key into the app: <code>([A-Z2-7 ]+)</code>").matcher(html);
		return m.find() ? m.group(1).replace(" ", "") : null;

	}

	/** The app's code ahead steps of 30 seconds from now: setting up uses now's, signing in the next one's, so the server (which takes one step either side, each once) hasn't seen it. */
	static String freshCode ( String secret, int ahead ) { return TwoStep.code(secret, TwoStep.step(java.time.Instant.now().getEpochSecond()) + ahead); }

	static String form ( String token, String user, String password ) {

		return "csrf=" + enc(token) + "&username=" + enc(user) + "&password=" + enc(password);

	}

	static String enc ( String s ) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

	static String token ( String html ) {

		Matcher m = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(html);
		return m.find() ? m.group(1) : null;

	}

	static Reply get ( String studio, String path, String session ) throws Exception {

		return send(studio, path, session, HttpRequest.newBuilder().GET());

	}

	static Reply post ( String studio, String path, String session, String body ) throws Exception {

		return send(studio, path, session, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(body))
			   .header("Content-Type", "application/x-www-form-urlencoded"));

	}

	static Reply send ( String studio, String path, String session, HttpRequest.Builder request ) throws Exception {

		return sendTo(studio + ".localhost", path, session, request);

	}

	/** A request as if to host (a studio's subdomain, the bare domain "localhost", or a studio's own address). */
	static Reply sendTo ( String host, String path, String session, HttpRequest.Builder request ) throws Exception {

		request.uri(URI.create("http://127.0.0.1:" + port + path)).header("Host", host + ":" + port);
		if ( session != null ) request.header("Cookie", "pointehq_session=" + session);
		HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		String cookie = response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("pointehq_session="))
			   .map(c -> c.substring("pointehq_session=".length(), c.indexOf(';') < 0 ? c.length() : c.indexOf(';'))).findFirst().orElse(session);
		return new Reply(response.statusCode(), response.body(), cookie, response.headers());

	}

	static void check ( boolean ok, String what ) {

		System.out.println((ok ? "PASS " : "FAIL ") + what);
		if ( !ok ) failures++;

	}

	static void copy ( Path from, Path to ) throws IOException {

		try ( Stream<Path> files = Files.walk(from) ) {
			for ( Path file : files.sorted(Comparator.naturalOrder()).toList() ) {
				Path target = to.resolve(from.relativize(file).toString());
				if ( Files.isDirectory(file) ) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		}

	}

}
