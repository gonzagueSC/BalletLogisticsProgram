package server;

import Core.Databases.EntityMapper;
import Core.Databases.Migrations;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import gg.jte.output.StringOutput;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The public site at the bare domain (pointehq.com): what PointeHQ does, pricing, the terms and privacy policy, and
 * sign-up. A new studio starts fresh (desktop data is brought over by hand with Importer) and isn't served until
 * Stripe confirms the first payment. Studio subdomains never answer these pages.
 */
final class PublicSite {

	private PublicSite () { }

	/** Subdomains a studio can't take: ours, or ones people would mistake for ours. */
	static final Set<String> RESERVED = Set.of("www", "api", "admin", "app", "mail", "email", "staging", "status", "help", "support",
		   "billing", "kiosk", "static", "login", "signup", "pointehq", "test", "dev", "demo");

	/** Turns on the slide between pages. Inside the page, because Chrome skips the slide when this arrives in a stylesheet just before it paints. */
	private static final String SLIDE = "@media (prefers-reduced-motion: no-preference) { @view-transition { navigation: auto; } }";
	/** Allows that one inline style, by its exact text, and no other. */
	private static final String ALLOW_SLIDE = "; style-src 'self' 'sha256-" + Base64.getEncoder().encodeToString(HexFormat.of().parseHex(Uploads.sha256(SLIDE.getBytes(StandardCharsets.UTF_8)))) + "'";

	static boolean isPublicHost ( Context ctx, String baseDomain ) {

		String host = ctx.host() == null ? "" : ctx.host().toLowerCase().replaceFirst(":\\d+$", "");
		return host.equals(baseDomain.toLowerCase()) || host.equals("www." + baseDomain.toLowerCase());

	}

	static void register ( Web.Site site ) {

		LoginLimiter signups = new LoginLimiter();
		for ( String page : new String[]{ "pricing", "privacy", "terms", "customer-agreement", "data-processing" } ) site.config().routes.get("/" + page, onPublicHost(site, ctx -> page(site, ctx, page, Map.of(), null, null, false)));
		site.config().routes.get("/signup", onPublicHost(site, ctx -> page(site, ctx, "signup", Map.of(), open(site) ? null : "Sign-ups aren't open yet.", null, false)));
		site.config().routes.post("/signup", onPublicHost(site, ctx -> signup(site, ctx, signups)));
		site.config().routes.get("/welcome", onPublicHost(site, ctx -> {
			String key = ctx.queryParam("studio");
			if ( !StudioDirectory.validKey(key) ) {
				ServerMain.notFound(ctx);
				return;
			}
			page(site, ctx, "welcome", Map.of(), null, key, paid(site, key));
		}));

	}

	/** Whether the studio is open: its first payment arrived. */
	private static boolean paid ( Web.Site site, String key ) {

		Accounts.Account account = Accounts.account(site.studios().database(), key);
		return account == null ? site.studios().find(key) != null : "active".equals(account.status());

	}

	/** A studio's address, from a page on the bare domain (the host keeps a dev port; the site also opens on www). */
	static String studioOrigin ( Web.Site site, Context ctx, String key ) { return (site.secure() ? "https://" : "http://") + key + "." + ctx.host().replaceFirst("^www\\.", ""); }

	/** The home page, for "/" on the bare domain. */
	static void home ( Web.Site site, Context ctx ) { page(site, ctx, "home", Map.of(), null, null, false); }

	private static io.javalin.http.Handler onPublicHost ( Web.Site site, io.javalin.http.Handler handler ) {

		return ctx -> {
			if ( isPublicHost(ctx, site.baseDomain()) ) handler.handle(ctx);
			else ServerMain.notFound(ctx);
		};

	}

	/** The legal pages: their titles; the text is a fragment in resources/legal (our own, so shown as HTML). */
	private static final Map<String, String> LEGAL = Map.of("privacy", "Privacy Policy", "terms", "Terms of Use", "customer-agreement", "Customer Agreement",
		   "data-processing", "Data Processing Addendum");

	private static String legalText ( String page ) {

		try ( InputStream in = PublicSite.class.getResourceAsStream("/legal/" + page + ".html") ) {
			return in == null ? "<p>Being written.</p>" : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		} catch ( IOException e ) {
			throw new java.io.UncheckedIOException(e);
		}

	}

	private static boolean open ( Web.Site site ) { return site.stripe() != null && site.stripe().price != null && site.studios().database() != null; }

	private static void page ( Web.Site site, Context ctx, String page, Map<String, String> sent, String error, String studio, boolean ready ) {

		Map<String, Object> values = new HashMap<>();
		values.put("page", page);
		List<String[]> tiers = new java.util.ArrayList<>();
		int from = 0;
		for ( int[] tier : BillingPages.TIERS ) {
			tiers.add(new String[]{ tier[0] == Integer.MAX_VALUE ? String.format("%,d or more", from) : String.format("%,d to %,d", from, tier[0]), "$" + tier[1] + " a month" });
			from = tier[0] + 1;
		}
		values.put("tiers", tiers);
		values.put("campus", BillingPages.CAMPUS);
		values.put("baseDomain", site.baseDomain());
		values.put("csrf", page.equals("signup") ? ServerMain.csrf(ctx) : "");
		values.put("sent", sent);
		values.put("error", error);
		values.put("studio", studio);
		values.put("ready", ready);
		values.put("graceDays", Accounts.GRACE_DAYS);
		values.put("legal", LEGAL.containsKey(page) ? new String[]{ LEGAL.get(page), legalText(page) } : null);
		values.put("scenes", page.equals("home") ? Showcase.scenes(Core.Utilities.Chronos.today()) : List.of());
		values.put("quotes", Showcase.QUOTES);
		values.put("slide", SLIDE);
		String policy = ctx.res().getHeader("Content-Security-Policy") + ALLOW_SLIDE;
		if ( page.equals("signup") ) policy = policy.replace("form-action 'self'", "form-action 'self' " + studioOrigin(site, ctx, "*")); // sign-up's form ends in the new studio
		ctx.header("Content-Security-Policy", policy);
		StringOutput out = new StringOutput();
		Web.PAGES.render("public.jte", values, out);
		ctx.html(out.toString());

	}

	private static void signup ( Web.Site site, Context ctx, LoginLimiter signups ) throws Exception {

		if ( !ServerMain.csrfMatches(ctx) ) return;
		Map<String, String> sent = new HashMap<>();
		for ( String name : new String[]{ "name", "director", "subdomain", "email", "username" } ) {
			String value = ctx.formParam(name);
			sent.put(name, value == null ? "" : value.strip());
		}
		String password = ctx.formParam("password"), key = sent.get("subdomain").toLowerCase();
		sent.put("subdomain", key);
		String address = "signup@" + ServerMain.clientIp(ctx);

		String problem = !open(site) ? "Sign-ups aren't open yet."
			   : signups.waitSeconds(address) > 0 ? "Too many sign-ups from this address. Try again later."
			   : sent.get("name").isEmpty() || sent.get("name").length() > 80 ? "Enter the studio's name (up to 80 characters)."
			   : sent.get("director").isEmpty() || sent.get("director").length() > 60 ? "Enter your first name."
			   : Setup.hasLink(sent.get("name")) || Setup.hasLink(sent.get("director")) ? "Leave web addresses out of the names."
			   : !StudioDirectory.validKey(key) || RESERVED.contains(key) ? "Choose a web address of lowercase letters, digits and hyphens (not " + key + ")."
			   : !sent.get("email").matches("[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+") || sent.get("email").length() > 200 ? "Enter a valid email address."
			   : !"yes".equals(ctx.formParam("terms")) ? "Please agree to the Customer Agreement for your studio."
			   : !sent.get("username").matches("[A-Za-z0-9._-]{1,40}") ? "Choose an admin username: letters, digits, dots, hyphens or underscores."
			   : (password == null || password.length() < 10 || password.length() > 200) ? "Choose a password of at least 10 characters."
			   : null;
		if ( problem != null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			page(site, ctx, "signup", sent, problem, null, false);
			return;
		}

		DataSource database = site.studios().database();
		if ( Accounts.account(database, key) != null ) {
			String taken = key + "." + site.baseDomain();
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			page(site, ctx, "signup", sent, taken + " is taken. If you started it, sign in at " + taken + "/login to carry on; otherwise choose another web address.", null, false);
			return;
		}
		signups.failed(address); // every studio made counts toward this address's limit, finished or not
		long id;
		try {
			id = createFresh(database, site.studios().keys(), key, sent.get("name"), sent.get("director"), sent.get("email").toLowerCase(java.util.Locale.ROOT), sent.get("username"), password);
		} catch ( Exception e ) { // the studio was removed again; say what to fix without the details
			String message = e.getMessage() != null && e.getMessage().contains("already exists") ? key + "." + site.baseDomain() + " is taken. Choose another web address."
				   : "The studio couldn't be created. Please try again.";
			ServerMain.LOG.warning("Sign-up refused: " + key + ": " + e.getMessage());
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			page(site, ctx, "signup", sent, message, null, false);
			return;
		}
		Accounts.update(database, "update studios set name = ? where id = ?", sent.get("name"), id);
		ServerMain.LOG.info("Signed up (waiting for payment): studio=" + key + " id=" + id);

		ctx.redirect(studioOrigin(site, ctx, key) + Setup.ticket(key, sent.get("username")), HttpStatus.SEE_OTHER);

	}

	/** A new, empty studio with its first admin (in the top role), waiting for payment. */
	static long createFresh ( DataSource database, Keys keys, String key, String name, String director, String email, String username, String password ) throws Exception {

		long id = Importer.newStudio(database, keys, key, email);
		File root = new File("/pointehq-studios", key);
		try {
			PostgresStore store = new PostgresStore(database, keys, id, root);
			new Studio(root, store).run(() -> {
				Migrations.run();
				EntityMapper.get(ConfigEntity.class).setStudio(name, "");
				AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
				String admin = admins.createAdmin(username, password);
				admins.editAdminData(admin, Core.Utilities.DataConstants.EMAIL, email); // for "Forgot your password?"
				admins.editAdminData(admin, Core.Utilities.DataConstants.FIRST_NAME, director);
				admins.giveRoleWhereMissing(EntityMapper.get(AdminRolesRegistry.class).topRoleID());
				Setup.begin(store, director, email, "en");
				return null;
			});
			Accounts.update(database, "update studios set status = 'pending' where id = ?", id);
			return id;
		} catch ( Exception e ) {
			Importer.discard(database, keys, id);
			throw new IllegalStateException("Couldn't create the studio", e);
		}

	}

}
