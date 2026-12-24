package server;

import Core.Databases.SignedIn;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * The pilot's feedback loop. "Report a problem" (at the foot of every signed-in page, for staff and for parents) saves
 * what the person typed, sealed with the studio's key, with the page they came from and their role, never their name,
 * and tells the operator in Google Chat without the text. The operator reads and closes reports, and sees the server's
 * recent errors, on a private page at the bare domain (/ops), signed in with OPS_PASSWORD; without it the page doesn't exist.
 */
final class ReportPages {

	private ReportPages () { }

	private static final String OPS = "pointehq.ops", OPS_PENDING = "pointehq.ops.pending", HEADING = "PointeHQ operations";
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MM/dd/yyyy h:mm a");

	/** opsPassword: OPS_PASSWORD (the checks pass their own through the pointehq.opsPassword property). */
	static void register ( Web.Site site ) {

		String opsPassword = System.getProperty("pointehq.opsPassword", System.getenv("OPS_PASSWORD"));

		// ---- reporting, from inside a studio ----
		site.get("/report", ctx -> form(ctx, "/report"));
		site.post("/report", ctx -> save(site, ctx, "admin", "/report"));
		site.config().routes.get("/parent/report", ParentPages.parentPage(site, false, ctx -> form(ctx, "/parent/report")));
		site.config().routes.post("/parent/report", ParentPages.parentPage(site, true, ctx -> save(site, ctx, "parent", "/parent/report")));

		// ---- the operator's page, at the bare domain ----
		if ( opsPassword == null || opsPassword.isBlank() || site.studios().database() == null ) return;
		byte[] expected = opsPassword.getBytes(StandardCharsets.UTF_8);
		TwoStep.Account operator = TwoStep.operator(site.studios().database(), site.studios().keys());
		LoginLimiter limiter = new LoginLimiter();
		site.config().routes.get("/ops", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) ) {
				ServerMain.notFound(ctx);
				return;
			}
			if ( ServerMain.sessionValue(ctx, OPS, null) != null ) ops(site, ctx);
			else signIn(ctx, null);
		});
		site.config().routes.post("/ops/login", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) || !ServerMain.csrfMatches(ctx) ) return;
			String address = "ops@" + ServerMain.clientIp(ctx);
			if ( limiter.waitSeconds(address) > 0 ) {
				ctx.status(HttpStatus.TOO_MANY_REQUESTS);
				signIn(ctx, "Too many wrong attempts. Wait a few minutes.");
				return;
			}
			String sent = ctx.formParam("password");
			if ( sent == null || !MessageDigest.isEqual(sent.getBytes(StandardCharsets.UTF_8), expected) ) {
				limiter.failed(address);
				ServerMain.LOG.warning("Operator sign-in refused: ip=" + ServerMain.clientIp(ctx));
				ctx.status(HttpStatus.UNAUTHORIZED);
				signIn(ctx, "That password is incorrect.");
				return;
			}
			limiter.succeeded(address);
			ctx.req().changeSessionId();
			ctx.req().getSession().setAttribute(OPS_PENDING, String.valueOf(System.currentTimeMillis())); // signed in only after the code
			ctx.redirect(operator.enrollment() == null ? "/ops/setup" : "/ops/code");
		});
		site.config().routes.get("/ops/code", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) ) ServerMain.notFound(ctx);
			else if ( !opsPending(ctx) ) ctx.redirect("/ops");
			else TwoStep.page(ctx, HEADING, "/ops/code", null, null, null, null, false);
		});
		site.config().routes.post("/ops/code", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) || !ServerMain.csrfMatches(ctx) ) return;
			if ( !opsPending(ctx) ) {
				ctx.redirect("/ops");
				return;
			}
			if ( !TwoStep.tried(ctx, "ops") ) return;
			if ( !TwoStep.accept(operator, ctx.formParam("code")) ) {
				TwoStep.refused(ctx, "ops", "/ops/code", HEADING);
				return;
			}
			TwoStep.TRIES.succeeded("ops");
			signedIn(ctx);
			ctx.redirect("/ops");
		});
		site.config().routes.get("/ops/setup", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) ) ServerMain.notFound(ctx);
			else if ( !opsPending(ctx) || operator.enrollment() != null ) ctx.redirect("/ops");
			else TwoStep.setupPage(ctx, HEADING, "/ops/setup", "operator", null);
		});
		site.config().routes.post("/ops/setup", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) || !ServerMain.csrfMatches(ctx) ) return;
			String secret = ServerMain.sessionValue(ctx, TwoStep.SECRET, null);
			if ( !opsPending(ctx) || secret == null || operator.enrollment() != null ) {
				ctx.redirect("/ops");
				return;
			}
			if ( !TwoStep.tried(ctx, "ops") ) return;
			List<String> codes = TwoStep.confirm(operator, secret, ctx.formParam("code"));
			if ( codes == null ) {
				TwoStep.TRIES.failed("ops", "code@" + ServerMain.clientIp(ctx));
				ctx.status(HttpStatus.UNAUTHORIZED);
				TwoStep.setupPage(ctx, HEADING, "/ops/setup", "operator", "That code didn't match. Type the 6 digits the app shows now.");
				return;
			}
			TwoStep.TRIES.succeeded("ops");
			signedIn(ctx);
			ServerMain.LOG.info("Operator two-step set up: ip=" + ServerMain.clientIp(ctx));
			TwoStep.codesPage(ctx, HEADING, codes, "/ops");
		});
		site.config().routes.post("/ops/logout", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) || !ServerMain.csrfMatches(ctx) ) return;
			var session = ctx.req().getSession(false);
			if ( session != null ) session.invalidate();
			ctx.redirect("/ops");
		});
		OpsPages.register(site);
		OutreachPages.register(site);
		RevenuePages.register(site);
		site.config().routes.post("/ops/reports/{id}/done", ctx -> {
			if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) || ServerMain.sessionValue(ctx, OPS, null) == null ) {
				ctx.status(HttpStatus.FORBIDDEN).result("Sign in first.");
				return;
			}
			if ( !ServerMain.csrfMatches(ctx) ) return;
			String id = ctx.pathParam("id");
			if ( id.matches("\\d{1,18}") ) Accounts.update(site.studios().database(), "update reports set done = now() where id = ? and done is null", Long.parseLong(id));
			ctx.redirect("/ops");
		});

	}

	/** The password was right in this session less than 10 minutes ago, and the code is still to come. */
	private static boolean opsPending ( Context ctx ) {

		String at = ServerMain.sessionValue(ctx, OPS_PENDING, null);
		return at != null && System.currentTimeMillis() - Long.parseLong(at) < 10 * 60_000;

	}

	private static void signedIn ( Context ctx ) {

		ctx.req().changeSessionId();
		var session = ctx.req().getSession();
		session.removeAttribute(OPS_PENDING);
		session.removeAttribute(TwoStep.SECRET);
		session.setAttribute(OPS, "yes");
		session.setAttribute(ServerMain.CSRF, ServerMain.randomToken());
		ServerMain.LOG.info("Operator signed in: ip=" + ServerMain.clientIp(ctx));

	}

	private static void form ( Context ctx, String action ) {

		Web.render(ctx, new View("Report a Problem", null).add(View.Block.form(null, "Tell us what happened, or what you'd like PointeHQ to do. We see the page you came "
			   + "from and whether you're staff or a parent, not your name. Please don't include other people's details.",
			   new View.Inline(action + "?from=" + from(ctx), List.of(new View.Filter("kind", "This is", "A problem", List.of("A problem", "An idea")),
				   new View.Filter("message", "What happened", "", null)), "Send"))));

	}

	/** The page someone came from: a path on this site (from ?from= or the Referer), or "" when there's none. */
	private static String from ( Context ctx ) {

		String from = ctx.queryParam("from");
		if ( from == null ) {
			try {
				String referer = ctx.header("Referer");
				URI uri = referer == null ? null : URI.create(referer);
				from = uri != null && ctx.host() != null && ctx.host().equalsIgnoreCase(uri.getAuthority()) ? uri.getRawPath() : "";
			} catch ( IllegalArgumentException e ) {
				from = "";
			}
		}
		return from != null && from.matches("/(?![/\\\\])[A-Za-z0-9/_.-]{0,199}") && !from.contains("..") ? from : ""; // a path here, never //another-site

	}

	private static void save ( Web.Site site, Context ctx, String role, String back ) throws Exception {

		PostgresStore store = Uploads.store();
		String message = ctx.formParam("message"), kind = "An idea".equals(ctx.formParam("kind")) ? "idea" : "problem";
		if ( store == null ) {
			Web.render(ctx, new View("Report a Problem", null).add(View.Block.note(null, "Reports need the PointeHQ service.", List.of())));
			return;
		}
		if ( message == null || message.isBlank() || message.strip().length() > 2000 ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			Web.render(ctx, new View("Not sent", back).add(View.Block.note(null, "Write what happened (up to 2,000 characters).", List.of(View.Action.link("Back", back)))));
			return;
		}
		String page = from(ctx);
		try ( Connection c = store.database().getConnection();
		      PreparedStatement q = c.prepareStatement("insert into reports (studio_id, kind, role, page, message) values (?, ?, ?, ?, ?) returning id") ) {
			q.setLong(1, store.studio());
			q.setString(2, kind);
			q.setString(3, role);
			q.setString(4, page);
			q.setBytes(5, store.seal(message.strip().getBytes(StandardCharsets.UTF_8), "report"));
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				ServerMain.LOG.info("Report sent: studio=" + ServerMain.studioKey(ctx) + " id=" + r.getLong(1) + " kind=" + kind + " role=" + role);
			}
		}
		Alerts alerts = Alerts.current;
		if ( alerts != null ) alerts.chat("📝 New " + kind + " from a " + (role.equals("admin") ? "staff member" : "parent") + " at " + ServerMain.studioKey(ctx)
			   + (page.isEmpty() ? "" : " (on " + page.replaceAll("\\b[A-Z]+-\\d+\\b", "ID") + ")") + ". Read it at " + site.origin(ctx).replaceFirst("//[^/]*$", "//" + site.baseDomain()) + "/ops");
		Web.render(ctx, new View("Thank You", null).add(View.Block.note(null, "Sent. Thank you: it goes straight to the people who build PointeHQ.",
			   List.of(View.Action.link("Back to where you were", page.isEmpty() ? (role.equals("admin") ? "/" : "/parent") : page)))));

	}

	private static void signIn ( Context ctx, String error ) {

		ctx.attribute(Web.FRAME, frame(ctx, null));
		View view = new View("Operator Sign-in", null);
		if ( error != null ) view.add(View.Block.note(null, error, List.of()));
		Web.render(ctx, view.add(View.Block.form(null, null, new View.Inline("/ops/login", List.of(new View.Filter("password", "Password", "", null, "password")), "Sign in"))));

	}

	/** Every open report, newest first (its text opened with its studio's key), then the latest closed ones and recent errors. */
	private static void ops ( Web.Site site, Context ctx ) throws Exception {

		DataSource database = site.studios().database();
		Keys keys = site.studios().keys();
		ctx.attribute(Web.FRAME, frame(ctx, "operator"));
		ctx.header("Cache-Control", "no-store");
		List<View.Row> open = new ArrayList<>(), closed = new ArrayList<>();
		java.util.Map<Long, javax.crypto.SecretKey> studioKeys = new java.util.HashMap<>(); // one key lookup per studio, not per report
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("""
			   select r.id, s.subdomain, r.studio_id, r.kind, r.role, r.page, r.message, r.created, r.done from reports r join studios s on s.id = r.studio_id
			   order by r.done is not null, r.created desc limit 200""") ) {
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					String text;
					try {
						long studio = r.getLong(3);
						text = new String(Keys.open(studioKeys.computeIfAbsent(studio, keys::of), r.getBytes(7), studio + ":report"), StandardCharsets.UTF_8);
					} catch ( RuntimeException unreadable ) {
						text = "(can't be read)";
					}
					List<View.Cell> cells = List.of(View.Cell.of(WHEN.format(r.getTimestamp(8).toInstant().atZone(Core.Utilities.Chronos.zone()))), View.Cell.of(r.getString(2)),
						   View.Cell.of(r.getString(4) + " from " + r.getString(5)), View.Cell.of(r.getString(6)), View.Cell.of(text));
					if ( r.getTimestamp(9) == null ) open.add(new View.Row(cells, List.of(View.Action.post("Done", "/ops/reports/" + r.getLong(1) + "/done"))));
					else if ( closed.size() < 30 ) closed.add(new View.Row(cells, List.of()));
				}
			}
		}
		List<String> columns = List.of("Sent", "Studio", "What", "Page", "Message");
		List<View.Row> errors = new ArrayList<>();
		for ( String[] e : Alerts.recent(database, 50) ) errors.add(new View.Row(List.of(View.Cell.of(e[0]), View.Cell.of(e[1]), View.Cell.of(e[2]), View.Cell.of(e[3])), List.of()));
		List<View.Row> mail = new ArrayList<>();
		for ( String[] m : Mail.recent(database, keys, 50) ) mail.add(new View.Row(java.util.Arrays.stream(m).map(View.Cell::of).toList(), List.of()));
		View view = new View("Operations", null);
		OpsPages.overview(site, Core.Utilities.Chronos.today()).forEach(view::add);
		Web.render(ctx, view
			   .add(View.Block.table("Open reports", new View.Table(columns, open, "Nothing open."), List.of()))
			   .add(View.Block.table("Recent errors", new View.Table(List.of("What", "Times", "First", "Last"), errors, "No errors."), List.of()))
			   .add(View.Block.table("Recent emails", new View.Table(List.of("Queued", "Studio", "Status", "Tries", "Problem", "Recorded (not sent)"), mail, "No emails yet."), List.of()))
			   .add(View.Block.table("Done lately", new View.Table(columns, closed, "None yet."), List.of())));

	}

	/** The operator's menu: the overview (with reports), the studios, outreach and the revenue calculator. */
	static Web.Frame frame ( Context ctx, String who ) {

		List<Web.NavGroup> nav = who == null ? List.of(new Web.NavGroup("Overview", "today", List.of(new Web.NavItem("Overview", "/ops"))))
			   : List.of(new Web.NavGroup("Overview", "today", List.of(new Web.NavItem("Overview", "/ops"))), new Web.NavGroup("Studios", "students", List.of(new Web.NavItem("Studios", "/ops/studios"), new Web.NavItem("Outreach", OutreachPages.PANEL), new Web.NavItem("Revenue", RevenuePages.PANEL), new Web.NavItem("Spanish", Words.PANEL))));
		return new Web.Frame("PointeHQ operations", who, ServerMain.csrf(ctx), Web.Frame.place(nav, ctx.path()), nav, "/ops/logout", null);

	}

	/** True on the bare domain with the operator signed in; otherwise answers (404 elsewhere, sign in first here) and returns false. */
	static boolean operator ( Web.Site site, Context ctx ) {

		if ( !PublicSite.isPublicHost(ctx, site.baseDomain()) ) ServerMain.notFound(ctx);
		else if ( ServerMain.sessionValue(ctx, OPS, null) != null ) return true;
		else if ( "GET".equals(ctx.req().getMethod()) ) ctx.redirect("/ops");
		else ctx.status(HttpStatus.FORBIDDEN).result("Sign in first.");
		return false;

	}

}
