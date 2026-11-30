package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Core.Utilities.Passwords;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import gg.jte.ContentType;
import gg.jte.TemplateEngine;
import gg.jte.output.StringOutput;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.HttpStatus;
import jakarta.servlet.http.HttpSession;
import org.eclipse.jetty.ee10.servlet.SessionHandler;
import org.eclipse.jetty.http.HttpCookie;

import java.io.File;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The PointeHQ web server. Every studio page runs inside its studio (found from the subdomain) and the request's
 * signed-in admin, so the shared rules only ever see that studio's data.
 *
 * Settings come from environment variables:
 * PORT (default 7070); BASE_DOMAIN (default pointehq.com; "localhost" for development);
 * DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD (studios in PostgreSQL); without DATABASE_URL, studios are folders under
 * DATA_DIR (development only); SECURE (default true: HTTPS-only cookies and HSTS;
 * "false" only for local development over plain HTTP).
 */
public final class ServerMain {

	private ServerMain () { }

	static final Logger LOG = Logger.getLogger("pointehq");

	private static final TemplateEngine PAGES = TemplateEngine.createPrecompiled(ContentType.Html); // escapes HTML by default
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String STUDIO = "studio", ADMIN = "admin", CSRF = "csrf";
	private static final String WRONG = "The username or password is incorrect.";

	public static void main ( String[] args ) {

		System.setProperty("pointehq.server", "true"); // before any studio data is touched: no desktop default on the server
		System.setProperty("java.awt.headless", "true");
		int port = Integer.parseInt(env("PORT", "7070"));
		StudioDirectory studios = System.getenv("DATABASE_URL") != null ? StudioDirectory.inDatabase(Database.fromEnvironment())
			   : StudioDirectory.inFolder(new File(env("DATA_DIR", "server-data")));
		create(studios, env("BASE_DOMAIN", "pointehq.com"), !"false".equals(env("SECURE", "true"))).start(port);

	}

	private static String env ( String name, String fallback ) {

		String value = System.getenv(name);
		return value == null || value.isBlank() ? fallback : value;

	}

	/** The server: studios found in directory by subdomain of baseDomain; secure means it's served over HTTPS. */
	static Javalin create ( StudioDirectory directory, String baseDomain, boolean secure ) {

		LoginLimiter limiter = new LoginLimiter();
		String unknownUser = Passwords.hash(randomToken()); // checked against when the username doesn't exist, so timing doesn't tell

		return Javalin.create(config -> {
			config.http.maxRequestSize = 1_000_000; // forms are small; larger uploads get their own limits later
			config.jetty.modifyServletContextHandler(handler -> {
				SessionHandler sessions = new SessionHandler();
				sessions.setSessionCookie("pointehq_session");
				sessions.setHttpOnly(true);              // page scripts can't read it
				sessions.setSecureCookies(secure);       // only sent over HTTPS
				sessions.setSameSite(HttpCookie.SameSite.LAX); // not sent along with other sites' form posts
				sessions.setMaxInactiveInterval(12 * 3600);
				handler.setSessionHandler(sessions);
			});

			config.routes.before(ctx -> securityHeaders(ctx, secure));
			config.routes.get("/health", ctx -> ctx.result("ok"));

			config.staticFiles.add(files -> {
				files.hostedPath = "/static";
				files.directory = "/static";
				files.location = io.javalin.http.staticfiles.Location.CLASSPATH;
			});
			Web.register(new Web.Site(config, directory, baseDomain));

			config.routes.get("/login", inStudio(directory, baseDomain, ctx -> loginPage(ctx, null)));

			config.routes.post("/login", inStudio(directory, baseDomain, ctx -> {
				if ( !csrfMatches(ctx) ) return;
				String username = ctx.formParam("username"), password = ctx.formParam("password");
				if ( username == null || password == null || username.isBlank() || username.length() > 100 || password.length() > 200 ) {
					ctx.status(HttpStatus.BAD_REQUEST);
					loginPage(ctx, WRONG);
					return;
				}
				String account = studioKey(ctx, baseDomain) + "|" + username.strip().toLowerCase(),
					   address = studioKey(ctx, baseDomain) + "@" + ctx.ip();
				long wait = limiter.waitSeconds(account, address);
				if ( wait > 0 ) {
					ctx.status(HttpStatus.TOO_MANY_REQUESTS);
					loginPage(ctx, "Too many wrong attempts. Try again in " + (wait + 1) + " seconds.");
					return;
				}
				AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
				boolean known = admins.checkForAdmin(username.strip());
				if ( !known ) Passwords.verify(password, unknownUser);
				if ( !known || !admins.isValidAdmin(username.strip(), password) ) {
					limiter.failed(account, address);
					LOG.warning("Sign-in refused: studio=" + studioKey(ctx, baseDomain) + " ip=" + ctx.ip());
					ctx.status(HttpStatus.UNAUTHORIZED);
					loginPage(ctx, WRONG);
					return;
				}
				limiter.succeeded(account);
				ctx.req().changeSessionId(); // a session ID planted before sign-in is worthless after it
				HttpSession session = ctx.req().getSession();
				session.setAttribute(STUDIO, studioKey(ctx, baseDomain));
				session.setAttribute(ADMIN, admins.getAdminID(username.strip()));
				session.setAttribute(CSRF, randomToken());
				LOG.info("Signed in: studio=" + studioKey(ctx, baseDomain) + " admin=" + admins.getAdminID(username.strip()));
				ctx.redirect("/");
			}));

			config.routes.post("/logout", inStudio(directory, baseDomain, ctx -> {
				if ( !csrfMatches(ctx) ) return;
				HttpSession session = ctx.req().getSession(false);
				if ( session != null ) session.invalidate();
				ctx.redirect("/login");
			}));

			config.routes.error(404, ServerMain::notFound); // the same plain answer as an unknown studio, with no routing details
			config.routes.exception(Exception.class, ( e, ctx ) -> {
				LOG.log(Level.SEVERE, "Request failed: " + ctx.method() + " " + ctx.path(), e); // details stay in the server log
				ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).result("Something went wrong. Please try again.");
			});
		});

	}

	/**
	 * Runs handler inside the request's studio, with the session's admin signed in only if the session belongs to this
	 * studio and the admin still exists and is active. A host that isn't one of our studios gets a plain 404, the same
	 * as a page that doesn't exist, so it doesn't reveal which studios exist.
	 */
	/*
	 * oneAtATime: a studio's requests (admin pages and kiosk calls alike, synchronized on the Studio) run one at a time,
	 * because its registries are plain in-memory maps and each change rewrites a whole file or document. Other studios
	 * aren't held up.
	 * shortcut: one request at a time per studio, fine for a small studio; split the busiest documents into rows before
	 * a studio's traffic makes pages wait.
	 */
	static Handler inStudio ( StudioDirectory directory, String baseDomain, Handler handler ) {

		return ctx -> {
			String key = studioKey(ctx, baseDomain);
			Studio studio = directory.find(key);
			if ( studio == null ) {
				notFound(ctx);
				return;
			}
			String sessionAdmin = key.equals(sessionValue(ctx, STUDIO, null)) ? sessionValue(ctx, ADMIN, null) : null;
			synchronized ( studio ) { // see oneAtATime
				studio.run(() -> {
					AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
					String admin = sessionAdmin != null && admins.getOrderedIDs().contains(sessionAdmin) && admins.isActive(sessionAdmin) ? sessionAdmin : null;
					return SignedIn.run(admin, () -> {
						handler.handle(ctx);
						return null;
					});
				});
			}
		};

	}

	private static String studioKey ( Context ctx, String baseDomain ) { return StudioDirectory.keyFromHost(ctx.host(), baseDomain); }

	static String studioKeyOf ( Context ctx, String baseDomain ) { return studioKey(ctx, baseDomain); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

	private static void loginPage ( Context ctx, String error ) {

		Map<String, Object> values = new java.util.HashMap<>();
		values.put("studioName", studioName());
		values.put("csrf", csrf(ctx));
		values.put("error", error);
		page(ctx, "login.jte", values);

	}

	private static void page ( Context ctx, String template, Map<String, Object> values ) {

		StringOutput out = new StringOutput();
		PAGES.render(template, values, out);
		ctx.html(out.toString());

	}

	/** Headers that make browsers refuse framing, sniffing, outside scripts and plain HTTP (once served over HTTPS). */
	private static void securityHeaders ( Context ctx, boolean secure ) {

		ctx.header("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'");
		ctx.header("X-Content-Type-Options", "nosniff");
		ctx.header("X-Frame-Options", "DENY");
		ctx.header("Referrer-Policy", "same-origin");
		ctx.header("Cache-Control", "no-store"); // pages hold student data: don't keep them in shared or back-button caches
		if ( secure ) ctx.header("Strict-Transport-Security", "max-age=31536000; includeSubDomains");

	}

	/** This session's form token, made the first time it's needed. */
	static String csrf ( Context ctx ) {

		HttpSession session = ctx.req().getSession(true);
		Object token = session.getAttribute(CSRF);
		if ( token == null ) session.setAttribute(CSRF, token = randomToken());
		return (String) token;

	}

	/** True when the form's token matches this session's; otherwise answers 403 and the handler stops. */
	static boolean csrfMatches ( Context ctx ) {

		String sent = ctx.formParam(CSRF), expected = sessionValue(ctx, CSRF, null);
		if ( sent != null && expected != null && MessageDigest.isEqual(sent.getBytes(), expected.getBytes()) ) return true;
		ctx.status(HttpStatus.FORBIDDEN).result("This form has expired. Reload the page and try again.");
		return false;

	}

	private static String sessionValue ( Context ctx, String name, String fallback ) {

		HttpSession session = ctx.req().getSession(false);
		Object value = session == null ? null : session.getAttribute(name);
		return value instanceof String text ? text : fallback;

	}

	private static String randomToken () {

		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

	}

	static void notFound ( Context ctx ) { ctx.status(HttpStatus.NOT_FOUND).result("Not found."); }

}
