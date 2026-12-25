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
 * "false" only for local development over plain HTTP); the STRIPE_* settings (see Stripe) for subscriptions and card payments.
 */
public final class ServerMain {

	private ServerMain () { }

	static final Logger LOG = Logger.getLogger("pointehq");

	private static final TemplateEngine PAGES = TemplateEngine.createPrecompiled(ContentType.Html); // escapes HTML by default
	private static final SecureRandom RANDOM = new SecureRandom();
	static final String STUDIO = "studio", ADMIN = "admin", PARENT = "parent", CSRF = "csrf";
	private static final String KEY = "pointehq.studio", NOTICE = "pointehq.notice"; // request attributes set by inStudio
	private static final java.util.Set<String> OPEN_WHILE_READ_ONLY = java.util.Set.of("/login", "/login/code", "/login/setup", "/logout", "/parent/login", "/parent/logout",
		   "/settings/billing/subscribe", "/settings/billing/manage", StudioDeletion.UNDO, "/forgot", "/parent/forgot");
	private static final String WRONG = "The username or password is incorrect.";

	public static void main ( String[] args ) {

		System.setProperty("pointehq.server", "true"); // before any studio data is touched: no desktop default on the server
		System.setProperty("java.awt.headless", "true");
		int port = Integer.parseInt(env("PORT", "7070"));
		Stripe stripe = Stripe.fromEnvironment();
		StudioDirectory studios;
		if ( System.getenv("DATABASE_URL") == null ) studios = StudioDirectory.inFolder(new File(env("DATA_DIR", "server-data")));
		else {
			javax.sql.DataSource database = Database.fromEnvironment();
			Keys keys = Keys.fromEnvironment();
			try {
				PostgresStore.sealPlainDocuments(database, keys);
			} catch ( java.sql.SQLException e ) {
				throw new IllegalStateException("Couldn't encrypt the studios' existing data", e);
			}
			StudioDirectory inDatabase = StudioDirectory.inDatabase(database, keys);
			Alerts.install(database, System.getenv("CHAT_WEBHOOK_URL"));
			studios = inDatabase;
			java.util.concurrent.Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory()).scheduleWithFixedDelay(() -> {
				try {
					StudioDeletion.finishDue(inDatabase, stripe, java.time.Instant.now());
				} catch ( Exception e ) {
					LOG.log(java.util.logging.Level.SEVERE, "Deleting studios failed; tried again in an hour", e);
				}
				String base = env("BASE_DOMAIN", "pointehq.com"), scheme = "false".equals(env("SECURE", "true")) ? "http://" : "https://";
				java.util.function.Function<String, String> origin = key -> scheme + key + "." + base;
				// each job on its own: one failing doesn't stop the others
				hourly("Auto-pay", () -> Autopay.run(inDatabase, stripe, Core.Utilities.Chronos.today(), origin));
				hourly("Volunteer reminders", () -> Volunteers.remind(inDatabase, Core.Utilities.Chronos.today(), origin));
				hourly("Volunteer hour reminders", () -> VolunteerHours.remind(inDatabase, Core.Utilities.Chronos.today(), origin));
				hourly("Lesson requests", () -> Lessons.hourly(inDatabase, stripe));
				hourly("Meeting reminders", () -> Meetings.remind(inDatabase, Core.Utilities.Chronos.today(), origin));
				hourly("Trial follow-ups", () -> TrialPages.followUp(inDatabase, Core.Utilities.Chronos.today()));
				hourly("Birthday emails", () -> Birthdays.weekly(inDatabase, Core.Utilities.Chronos.today()));
				hourly("Late fees", () -> LateFees.hourly(inDatabase, Core.Utilities.Chronos.today(), origin));
				hourly("Year-end statements", () -> YearStatements.hourly(inDatabase, origin));
				hourly("Waitlists", () -> Waitlists.hourly(inDatabase, origin));
				hourly("Weekly emails", () -> WeeklyEmail.send(inDatabase, Core.Utilities.Chronos.today(), origin));
				hourly("Paid-until reminders", () -> OpsPages.remind(database, keys, Core.Utilities.Chronos.today(), origin));
				hourly("Unpaid sign-ups", () -> Setup.hourly(inDatabase, stripe, java.time.Instant.now(), origin));
				hourly("The daily summary", () -> OpsPages.daily(database, java.time.ZonedDateTime.now(Core.Utilities.Chronos.zone())));
			}, 1, 60, java.util.concurrent.TimeUnit.MINUTES);
			Mail.Sender mail = Mail.Sender.fromEnvironment(env("BASE_DOMAIN", "pointehq.com"));
			if ( mail == null ) LOG.warning("RESEND_API_KEY isn't set: emails are recorded (see /ops), not sent");
			java.util.concurrent.Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory()).scheduleWithFixedDelay(() -> {
				try {
					Mail.flush(database, keys, mail);
				} catch ( Exception e ) {
					LOG.log(java.util.logging.Level.SEVERE, "Sending emails failed; tried again shortly", e);
				}
			}, 10, 30, java.util.concurrent.TimeUnit.SECONDS);
		}
		proxyHeader = switch ( env("TRUST_PROXY", "") ) {
			case "" -> null;
			case "render" -> "CF-Connecting-IP"; // Render's edge sets it on every request and overwrites any the visitor sends
			default -> throw new IllegalStateException("TRUST_PROXY must be render or unset");
		};
		create(studios, env("BASE_DOMAIN", "pointehq.com"), !"false".equals(env("SECURE", "true")), stripe).start(port);

	}

	/** The header the host's proxy puts the visitor's address in (TRUST_PROXY), or null to use the connection's own address. */
	static volatile String proxyHeader;

	private static final java.util.regex.Pattern IP = java.util.regex.Pattern.compile("[0-9A-Fa-f:.]{2,45}");

	/**
	 * The visitor's IP address, for sign-in limits, signatures and logs. Behind Render the connection comes from its proxy,
	 * so without TRUST_PROXY every visitor would share one address (and one sign-in limit). Only the header the host
	 * itself sets is read: X-Forwarded-For can be written by the visitor.
	 */
	static String clientIp ( Context ctx ) {

		String header = proxyHeader, sent = header == null ? null : ctx.header(header);
		return sent != null && IP.matcher(sent.strip()).matches() ? sent.strip() : ctx.ip();

	}

	private static String env ( String name, String fallback ) {

		String value = System.getenv(name);
		return value == null || value.isBlank() ? fallback : value;

	}

	/** The server: studios found in directory by subdomain of baseDomain; secure means it's served over HTTPS; stripe may be null (not set up). */
	static Javalin create ( StudioDirectory directory, String baseDomain, boolean secure, Stripe stripe ) {

		LoginLimiter limiter = new LoginLimiter();
		String unknownUser = Passwords.hash(randomToken()); // checked against when the username doesn't exist, so timing doesn't tell

		return Javalin.create(config -> {
			config.http.maxRequestSize = 1_000_000; // forms are small; only sign-up's data upload is bigger (multipart, below)
			config.jetty.multipartConfig.maxFileSize(60, io.javalin.config.SizeUnit.MB); // above sign-up's own 50 MB, which explains itself
			config.jetty.multipartConfig.maxTotalRequestSize(61, io.javalin.config.SizeUnit.MB);
			config.jetty.modifyServletContextHandler(handler -> {
				SessionHandler sessions = new SessionHandler();
				sessions.setSessionCookie("pointehq_session");
				sessions.setHttpOnly(true);              // page scripts can't read it
				sessions.setSecureCookies(secure);       // only sent over HTTPS
				sessions.setSameSite(HttpCookie.SameSite.LAX); // not sent along with other sites' form posts
				sessions.setMaxInactiveInterval(12 * 3600);
				handler.setSessionHandler(sessions);
			});

			config.jetty.modifyServer(server -> server.setErrorHandler(new BareErrors(secure))); // a request too broken to reach the routes
			config.routes.before(ctx -> securityHeaders(ctx, secure));
			config.routes.get("/health", ctx -> ctx.result("ok"));

			config.staticFiles.add(files -> {
				files.hostedPath = "/static";
				files.directory = "/static";
				files.location = io.javalin.http.staticfiles.Location.CLASSPATH;
			});
			Web.register(new Web.Site(config, directory, baseDomain, secure, stripe));

			config.routes.get("/login", inStudio(directory, baseDomain, ctx -> loginPage(ctx, null)));

			config.routes.post("/login", inStudio(directory, baseDomain, ctx -> {
				if ( !csrfMatches(ctx) ) return;
				String username = ctx.formParam("username"), password = ctx.formParam("password");
				if ( username == null || password == null || username.isBlank() || username.length() > 100 || password.length() > 200 ) {
					ctx.status(HttpStatus.BAD_REQUEST);
					loginPage(ctx, WRONG);
					return;
				}
				String account = studioKey(ctx) + "|" + username.strip().toLowerCase(),
					   address = studioKey(ctx) + "@" + clientIp(ctx);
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
					LOG.warning("Sign-in refused: studio=" + studioKey(ctx) + " ip=" + clientIp(ctx));
					ctx.status(HttpStatus.UNAUTHORIZED);
					loginPage(ctx, WRONG);
					return;
				}
				limiter.succeeded(account);
				String admin = admins.getAdminID(username.strip());
				PostgresStore store = Uploads.store();
				if ( store != null && !TwoStep.trusted(ctx, store, admin) ) { // on the service, staff always take the second step
					TwoStep.begin(ctx, studioKey(ctx), admin);
					ctx.redirect(TwoStep.enrolled(store, admin) ? "/login/code" : "/login/setup");
					return;
				}
				signInAdmin(ctx, admin);
				ctx.redirect("/");
			}));
			TwoStep.register(config, directory, baseDomain, secure);

			config.routes.post("/logout", inStudio(directory, baseDomain, ctx -> {
				if ( !csrfMatches(ctx) ) return;
				HttpSession session = ctx.req().getSession(false);
				if ( session != null ) session.invalidate();
				ctx.redirect("/login");
			}));

			Handler lost = inStudio(directory, baseDomain, ServerMain::notFound); // an address nothing answers: drawn in its studio, so staff keep the menu
			config.routes.error(404, ctx -> { if ( ctx.attribute(DRAWN) == null ) lost.handle(ctx); }); // a page notFound already drew stays
			config.routes.exception(Exception.class, ( e, ctx ) -> {
				LOG.log(Level.SEVERE, "Request failed: studio=" + ctx.attribute(KEY) + " " + ctx.method() + " " + (ctx.path().startsWith(CalendarFeed.FEED) ? CalendarFeed.FEED + "…" : ctx.path()), e); // details stay in the server log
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
			String key = resolveKey(ctx, directory, baseDomain);
			Studio studio = directory.find(key);
			if ( studio == null ) {
				notFound(ctx);
				return;
			}
			if ( refusedWhileReadOnly(ctx, directory, key) ) return;
			String sessionAdmin = key.equals(sessionValue(ctx, STUDIO, null)) ? sessionValue(ctx, ADMIN, null) : null,
			       sessionParent = key.equals(sessionValue(ctx, STUDIO, null)) ? sessionValue(ctx, PARENT, null) : null;
			boolean unpaid = ctx.attribute(Setup.UNPAID) != null;
			if ( sessionAdmin != null && !unpaid && sessionValue(ctx, Setup.FROM_SIGNUP, null) != null && !ctx.path().equals("/theme.css") && !ctx.path().equals("/logo") ) {
				TwoStep.begin(ctx, key, sessionAdmin); // the studio opened since sign-up: from here on the second step is needed, as for everyone
				ctx.redirect("/login/setup");
				return;
			}
			synchronized ( studio ) { // see oneAtATime
				studio.run(() -> {
					AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
					String admin = sessionAdmin != null && admins.getOrderedIDs().contains(sessionAdmin) && admins.isActive(sessionAdmin) ? sessionAdmin : null;
					if ( !unpaid ) OpsPages.seen(directory.database(), key, admin != null ? "a:" + admin : sessionParent != null ? "p:" + sessionParent : null); // counted for the operator, never named
					return SignedIn.run(admin, () -> {
						if ( !unpaid || !Setup.stopped(ctx, admin) ) handler.handle(ctx);
						return null;
					});
				});
			}
		};

	}

	/** The studio this request is for, by subdomain or by the studio's own address; remembered for studioKey. */
	static String resolveKey ( Context ctx, StudioDirectory directory, String baseDomain ) {

		String key = StudioDirectory.keyFromHost(ctx.host(), baseDomain);
		if ( key == null ) key = Accounts.keyForDomain(directory.database(), ctx.host());
		ctx.attribute(KEY, key);
		return key;

	}

	/** The request's studio subdomain (inside inStudio). */
	static String studioKey ( Context ctx ) { return ctx.attribute(KEY); }

	/**
	 * Unpaid past the grace period: changes are refused here, for every page, while signing in and fixing billing still
	 * work. Answers the request and returns true when refused; otherwise notes the warning for the page header.
	 */
	static boolean refusedWhileReadOnly ( Context ctx, StudioDirectory directory, String key ) {

		Accounts.Standing standing = Accounts.standing(directory.database(), key, java.time.Instant.now());
		ctx.attribute(NOTICE, standing.notice());
		if ( Setup.NOTICE.equals(standing.notice()) ) ctx.attribute(Setup.UNPAID, true);
		if ( !standing.readOnly() || !"POST".equals(ctx.req().getMethod()) || OPEN_WHILE_READ_ONLY.contains(ctx.path()) ) return false;
		if ( ctx.path().startsWith("/parent/invite/") || ctx.path().startsWith("/reset/") || ctx.path().startsWith("/parent/children/") && ctx.path().endsWith("/pay") ) return false; // parents can still join and pay the studio
		ctx.status(HttpStatus.PAYMENT_REQUIRED).result("Changes can't be saved right now: this studio's PointeHQ subscription needs attention.");
		return true;

	}

	/** Signs admin in on a fresh session ID (one planted before sign-in is worthless after it), with nothing else of an earlier sign-in left. */
	private interface Job { void run () throws Exception; }

	/** Runs one hourly job, logging (not throwing) a failure. */
	private static void hourly ( String what, Job job ) {

		try {
			job.run();
		} catch ( Exception e ) {
			LOG.log(java.util.logging.Level.SEVERE, what + " failed; tried again in an hour", e);
		}

	}

	static void signInAdmin ( Context ctx, String admin ) {

		ctx.req().changeSessionId();
		HttpSession session = ctx.req().getSession();
		for ( String left : new String[]{ PARENT, TwoStep.PENDING, TwoStep.PENDING_AT, TwoStep.SECRET, Setup.FROM_SIGNUP } ) session.removeAttribute(left); // one person per session
		session.setAttribute(STUDIO, studioKey(ctx));
		session.setAttribute(ADMIN, admin);
		session.setAttribute(CSRF, randomToken());
		LOG.info("Signed in: studio=" + studioKey(ctx) + " admin=" + admin);

	}

	/** The billing warning for this request's studio, or null. */
	static String notice ( Context ctx ) { return ctx.attribute(NOTICE); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

	private static void loginPage ( Context ctx, String error ) {

		Map<String, Object> values = new java.util.HashMap<>();
		values.put("studioName", studioName());
		values.put("csrf", csrf(ctx));
		values.put("error", error);
		values.put("parent", false);
		values.put("note", error != null ? null : "1".equals(ctx.queryParam("joined")) ? "Your account is ready. Sign in with your new username and password."
			   : "1".equals(ctx.queryParam("reset")) ? "Your password is changed. Sign in with the new one." : null);
		page(ctx, "login.jte", values);

	}

	private static void page ( Context ctx, String template, Map<String, Object> values ) {

		StringOutput out = new StringOutput();
		PAGES.render(template, values, out);
		ctx.html(out.toString());

	}

	/** Stripe's own pages, which sign-up, billing and Pay forms are redirected to (form-action covers a form's redirects too). */
	static final String STRIPE_PAGES = "https://checkout.stripe.com https://billing.stripe.com https://connect.stripe.com";

	/** Headers that make browsers refuse framing, sniffing, outside scripts and plain HTTP (once served over HTTPS). */
	private static void securityHeaders ( Context ctx, boolean secure ) {

		ctx.header("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self' " + STRIPE_PAGES + "; object-src 'none'");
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

	static String sessionValue ( Context ctx, String name, String fallback ) {

		HttpSession session = ctx.req().getSession(false);
		Object value = session == null ? null : session.getAttribute(name);
		return value instanceof String text ? text : fallback;

	}

	static String randomToken () {

		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

	}

	/**
	 * A 404. Someone signed in to a studio (staff or a parent) gets the studio's page with its menu, so they can carry on;
	 * anyone else gets the same plain page for a missing page and an unknown studio, so it doesn't tell which studios exist.
	 */
	private static final String DRAWN = "pointehq.notFoundDrawn";

	static void notFound ( Context ctx ) {

		ctx.status(HttpStatus.NOT_FOUND);
		ctx.attribute(DRAWN, true);
		if ( SignedIn.known() && SignedIn.adminID() != null || ctx.attribute(Web.FRAME) != null ) { // outside a studio nobody is signed in
			try {
				Web.render(ctx, new View("Page not found", null).add(View.Block.note(null, "There's nothing at this address. It may have been moved or removed, or the link has a typo.",
					   java.util.List.of(View.Action.link("Go to the start", ctx.attribute(Web.FRAME) != null ? "/parent" : "/")))));
				return;
			} catch ( RuntimeException e ) {
				LOG.log(Level.WARNING, "Couldn't draw the not-found page", e); // fall through to the plain one
			}
		}
		ctx.contentType("text/html; charset=utf-8").result(NOT_FOUND_PAGE);

	}

	private static final String NOT_FOUND_PAGE = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
		   + "<title>Page not found</title><link rel=\"stylesheet\" href=\"/static/app.css\"></head><body class=\"plain-error\"><main><h1>Page not found</h1>"
		   + "<p>There's nothing at this address. Check it for a typo, or start again from the home page.</p><p><a href=\"/\">Go to the home page</a></p></main></body></html>";

	/** Jetty's own answer to a request it can't read (a broken header or address): plain text, with the same safety headers as every page. */
	private static final class BareErrors extends org.eclipse.jetty.server.handler.ErrorHandler {

		private final boolean secure;

		BareErrors ( boolean secure ) { this.secure = secure; }

		@Override
		public boolean handle ( org.eclipse.jetty.server.Request request, org.eclipse.jetty.server.Response response, org.eclipse.jetty.util.Callback callback ) {

			org.eclipse.jetty.http.HttpFields.Mutable h = response.getHeaders();
			h.put("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
			h.put("X-Content-Type-Options", "nosniff");
			h.put("X-Frame-Options", "DENY");
			h.put("Referrer-Policy", "same-origin");
			h.put("Cache-Control", "no-store");
			if ( secure ) h.put("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
			h.put("Content-Type", "text/plain; charset=utf-8");
			response.write(true, java.nio.ByteBuffer.wrap((response.getStatus() < 500 ? "Bad request." : "Something went wrong.").getBytes(java.nio.charset.StandardCharsets.UTF_8)), callback);
			return true;

		}

	}

}
