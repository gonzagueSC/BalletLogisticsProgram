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
	private static int port;
	private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

	record Reply( int status, String body, String cookie, java.net.http.HttpHeaders headers ) { }

	public static void main ( String[] args ) throws Exception {

		Path sample = Path.of(args.length > 0 ? args[0] : "compat/data-v1");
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
				Importer.importStudio(sample, "alpha", database);
				Importer.importStudio(sample, "beta", database);
				serve(StudioDirectory.inDatabase(database));
			} finally {
				try ( var c = database.getConnection() ) { c.createStatement().execute("drop schema " + schema + " cascade"); }
				((AutoCloseable) database).close();
			}
		}
		System.out.println(failures == 0 ? "Server security check passed." : failures + " server security check(s) failed.");
		System.exit(failures == 0 ? 0 : 1);

	}

	private static void serve ( StudioDirectory studios ) throws Exception {

		Javalin server = ServerMain.create(studios, "localhost", true).start(0);
		port = server.port();
		try {
			run(studios);
		} finally {
			server.stop();
		}

	}

	private static void run ( StudioDirectory studios ) throws Exception {

		// signed out: pages send you to sign in; unknown studios look exactly like unknown pages
		Reply home = get("alpha", "/", null);
		check(home.status() == 302 && "/login".equals(home.headers().firstValue("Location").orElse("")), "signed out, the home page sends you to sign in");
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
		Reply signedIn = post("alpha", "/login", session, form(token, "director", "pw"));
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

		// fail closed: outside a request there is no studio and nobody signed in
		try {
			Studio.current();
			check(false, "outside a request no studio is reachable");
		} catch ( IllegalStateException refused ) {
			check(true, "outside a request no studio is reachable");
		}

	}

	private static Reply signIn ( String studio, String user, String password ) throws Exception {

		Reply page = get(studio, "/login", null);
		return post(studio, "/login", page.cookie(), form(token(page.body()), user, password));

	}

	private static String form ( String token, String user, String password ) {

		return "csrf=" + enc(token) + "&username=" + enc(user) + "&password=" + enc(password);

	}

	private static String enc ( String s ) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

	private static String token ( String html ) {

		Matcher m = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(html);
		return m.find() ? m.group(1) : null;

	}

	private static Reply get ( String studio, String path, String session ) throws Exception {

		return send(studio, path, session, HttpRequest.newBuilder().GET());

	}

	private static Reply post ( String studio, String path, String session, String body ) throws Exception {

		return send(studio, path, session, HttpRequest.newBuilder().POST(HttpRequest.BodyPublishers.ofString(body))
			   .header("Content-Type", "application/x-www-form-urlencoded"));

	}

	private static Reply send ( String studio, String path, String session, HttpRequest.Builder request ) throws Exception {

		request.uri(URI.create("http://127.0.0.1:" + port + path)).header("Host", studio + ".localhost:" + port);
		if ( session != null ) request.header("Cookie", "pointehq_session=" + session);
		HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		String cookie = response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("pointehq_session="))
			   .map(c -> c.substring("pointehq_session=".length(), c.indexOf(';') < 0 ? c.length() : c.indexOf(';'))).findFirst().orElse(session);
		return new Reply(response.statusCode(), response.body(), cookie, response.headers());

	}

	private static void check ( boolean ok, String what ) {

		System.out.println((ok ? "PASS " : "FAIL ") + what);
		if ( !ok ) failures++;

	}

	private static void copy ( Path from, Path to ) throws IOException {

		try ( Stream<Path> files = Files.walk(from) ) {
			for ( Path file : files.sorted(Comparator.naturalOrder()).toList() ) {
				Path target = to.resolve(from.relativize(file).toString());
				if ( Files.isDirectory(file) ) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		}

	}

}
