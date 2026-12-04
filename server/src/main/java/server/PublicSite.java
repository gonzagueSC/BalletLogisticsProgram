package server;

import Core.Databases.EntityMapper;
import Core.Databases.Migrations;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import gg.jte.output.StringOutput;
import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import io.javalin.http.UploadedFile;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The public site at the bare domain (pointehq.com): what PointeHQ does, pricing, the terms and privacy policy, and
 * sign-up. A new studio starts fresh or from its desktop data (a .zip), and isn't served until Stripe confirms the
 * first payment. Studio subdomains never answer these pages.
 */
final class PublicSite {

	private PublicSite () { }

	/** Subdomains a studio can't take: ours, or ones people would mistake for ours. */
	private static final Set<String> RESERVED = Set.of("www", "api", "admin", "app", "mail", "email", "staging", "status", "help", "support",
		   "billing", "kiosk", "static", "login", "signup", "pointehq", "test", "dev", "demo");
	// a studio's data is a few MB; each file is read whole into memory, so one file is held to 10 MB
	private static final long MOST_UPLOAD = 50L << 20, MOST_UNZIPPED = 50L << 20, MOST_PER_FILE = 10L << 20;
	private static final java.util.concurrent.Semaphore IMPORTING = new java.util.concurrent.Semaphore(1); // one upload unpacked at a time
	private static final String SIGNUP = "signup"; // the session's own unpaid sign-up, so going back to fix something can retry it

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
			page(site, ctx, "welcome", Map.of(), null, key, site.studios().find(key) != null);
		}));

	}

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
		values.put("baseDomain", site.baseDomain());
		values.put("csrf", page.equals("signup") ? ServerMain.csrf(ctx) : "");
		values.put("sent", sent);
		values.put("error", error);
		values.put("studio", studio);
		values.put("ready", ready);
		values.put("graceDays", Accounts.GRACE_DAYS);
		values.put("legal", LEGAL.containsKey(page) ? new String[]{ LEGAL.get(page), legalText(page) } : null);
		values.put("scenes", page.equals("home") ? Showcase.scenes(java.time.LocalDate.now()) : List.of());
		values.put("quotes", Showcase.QUOTES);
		StringOutput out = new StringOutput();
		Web.PAGES.render("public.jte", values, out);
		ctx.html(out.toString());

	}

	private static void signup ( Web.Site site, Context ctx, LoginLimiter signups ) throws Exception {

		if ( !ServerMain.csrfMatches(ctx) ) return;
		Map<String, String> sent = new HashMap<>();
		for ( String name : new String[]{ "name", "subdomain", "email", "start", "username" } ) {
			String value = ctx.formParam(name);
			sent.put(name, value == null ? "" : value.strip());
		}
		String password = ctx.formParam("password"), key = sent.get("subdomain").toLowerCase();
		sent.put("subdomain", key);
		boolean importing = "import".equals(sent.get("start"));
		UploadedFile data = importing ? ctx.uploadedFile("data") : null;
		String address = "signup@" + ctx.ip();

		String problem = !open(site) ? "Sign-ups aren't open yet."
			   : signups.waitSeconds(address) > 0 ? "Too many sign-ups from this address. Try again later."
			   : sent.get("name").isEmpty() || sent.get("name").length() > 80 ? "Enter the studio's name (up to 80 characters)."
			   : !StudioDirectory.validKey(key) || RESERVED.contains(key) ? "Choose a web address of lowercase letters, digits and hyphens (not " + key + ")."
			   : !sent.get("email").matches("[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+") || sent.get("email").length() > 200 ? "Enter a valid email address."
			   : !"yes".equals(ctx.formParam("terms")) ? "Please agree to the Customer Agreement for your studio."
			   : importing && (data == null || data.size() == 0) ? "Choose the .zip of your desktop data."
			   : importing && data.size() > MOST_UPLOAD ? "That file is larger than any studio's data (50 MB); check it's the right one."
			   : !importing && !sent.get("username").matches("[A-Za-z0-9._-]{1,40}") ? "Choose an admin username: letters, digits, dots, hyphens or underscores."
			   : !importing && (password == null || password.length() < 10 || password.length() > 200) ? "Choose a password of at least 10 characters."
			   : null;
		if ( problem != null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			page(site, ctx, "signup", sent, problem, null, false);
			return;
		}

		DataSource database = site.studios().database();
		removeAbandoned(database, site.studios().keys());
		boolean ownTry = key.equals(ServerMain.sessionValue(ctx, SIGNUP, null));
		if ( !ownTry && Accounts.account(database, key) != null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			page(site, ctx, "signup", sent, key + "." + site.baseDomain() + " is taken. Choose another web address.", null, false);
			return;
		}
		if ( ownTry && !closeOwnTry(site, key) ) {
			ctx.status(HttpStatus.CONFLICT);
			page(site, ctx, "signup", sent, "Your first try for " + key + "." + site.baseDomain() + " is already paid or being paid. Wait a minute, then open "
				   + "https://" + key + "." + site.baseDomain() + ".", null, false);
			return;
		}
		signups.failed(address); // every studio made or imported counts toward this address's limit, finished or not
		if ( importing && !IMPORTING.tryAcquire() ) {
			ctx.status(HttpStatus.SERVICE_UNAVAILABLE);
			page(site, ctx, "signup", sent, "We're busy setting up another studio. Please try again in a minute.", null, false);
			return;
		}
		long id;
		try {
			id = importing ? importUpload(data, key, database, site.studios().keys(), sent.get("email")) : createFresh(database, site.studios().keys(), key, sent.get("name"), sent.get("email"), sent.get("username"), password);
		} catch ( Exception e ) { // the studio was removed again; say what to fix without the details
			String message = e.getMessage() != null && e.getMessage().contains("already exists") ? key + "." + site.baseDomain() + " is taken. Choose another web address."
				   : importing ? "That file isn't PointeHQ desktop data, or it's from a newer version. Zip the \"Data Management App\" folder itself and try again." : "The studio couldn't be created. Please try again.";
			ServerMain.LOG.warning("Sign-up refused: " + key + ": " + e.getMessage());
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			page(site, ctx, "signup", sent, message, null, false);
			return;
		} finally {
			if ( importing ) IMPORTING.release();
		}
		Accounts.update(database, "update studios set name = ? where id = ?", sent.get("name"), id);
		ctx.req().getSession().setAttribute(SIGNUP, key);
		ServerMain.LOG.info("Signed up (waiting for payment): studio=" + key + " id=" + id);

		String url;
		try {
			File root = new File("/pointehq-studios", key); // not served yet, so nothing else is using it
			int students = new Studio(root, new PostgresStore(database, site.studios().keys(), id, root)).run(BillingPages::billableStudents);
			JsonNode session = BillingPages.checkoutSession(site.stripe(), id, null, sent.get("email"), students, site.origin(ctx) + "/welcome?studio=" + key, site.origin(ctx) + "/signup");
			Accounts.update(database, "update studios set checkout_session = ? where id = ?", session.path("id").asText(), id);
			url = session.path("url").asText();
		} catch ( Exception e ) {
			ServerMain.LOG.warning("Stripe call failed at sign-up: " + e.getMessage());
			Importer.discard(database, site.studios().keys(), id);
			ctx.status(HttpStatus.BAD_GATEWAY);
			page(site, ctx, "signup", sent, "Payment couldn't be started. Please try again in a minute.", null, false);
			return;
		}
		ctx.redirect(url, HttpStatus.SEE_OTHER);

	}

	/**
	 * Removes sign-ups never paid within 4 days (and imports that never finished): by then their Checkout page has
	 * expired (24 hours) and Stripe has stopped retrying a payment's event (3 days), so nothing paid is thrown away.
	 */
	private static void removeAbandoned ( DataSource database, Keys keys ) throws Exception {

		List<Long> abandoned = new java.util.ArrayList<>();
		try ( Connection c = database.getConnection();
		      PreparedStatement q = c.prepareStatement("select id from studios where status in ('pending', 'importing') and created < now() - interval '4 days'");
		      ResultSet r = q.executeQuery() ) {
			while ( r.next() ) abandoned.add(r.getLong(1));
		}
		for ( long id : abandoned ) Importer.discard(database, keys, id);

	}

	/**
	 * This browser signing up again for the address it tried before: closes the earlier Checkout page and removes that
	 * try. False when it can't be closed (it was paid, or Stripe can't say), so the paid studio is kept.
	 */
	private static boolean closeOwnTry ( Web.Site site, String key ) throws Exception {

		Accounts.Account earlier = Accounts.account(site.studios().database(), key);
		if ( earlier == null ) return true;
		if ( !"pending".equals(earlier.status()) ) return false;
		if ( earlier.checkout() != null ) {
			try {
				site.stripe().post("v1/checkout/sessions/" + earlier.checkout() + "/expire", Map.of(), null);
			} catch ( Exception e ) {
				ServerMain.LOG.info("An earlier Checkout couldn't be closed, so its sign-up stays: studio=" + key + " (" + e.getMessage() + ")");
				return false;
			}
		}
		Importer.discard(site.studios().database(), site.studios().keys(), earlier.id());
		return true;

	}

	/** A new, empty studio with its first admin (in the top role), waiting for payment. */
	static long createFresh ( DataSource database, Keys keys, String key, String name, String email, String username, String password ) throws Exception {

		long id = Importer.newStudio(database, keys, key, email);
		File root = new File("/pointehq-studios", key);
		try {
			new Studio(root, new PostgresStore(database, keys, id, root)).run(() -> {
				Migrations.run();
				EntityMapper.get(ConfigEntity.class).setStudio(name, "");
				EntityMapper.get(AdminRegistry.class).createAdmin(username, password);
				EntityMapper.get(AdminRegistry.class).giveRoleWhereMissing(EntityMapper.get(AdminRolesRegistry.class).topRoleID());
				return null;
			});
			Accounts.update(database, "update studios set status = 'pending' where id = ?", id);
			return id;
		} catch ( Exception e ) {
			Importer.discard(database, keys, id);
			throw new IllegalStateException("Couldn't create the studio", e);
		}

	}

	/** Unpacks an uploaded .zip of a desktop data folder and imports it as a new studio waiting for payment. */
	private static long importUpload ( UploadedFile upload, String key, DataSource database, Keys keys, String email ) throws Exception {

		Path folder = Files.createTempDirectory("pointehq-signup");
		try {
			try ( InputStream in = upload.content() ) { unzip(in, folder); }
			Importer.importStudio(dataRoot(folder), key, database, keys, "pending", email);
			try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select id from studios where subdomain = ?") ) {
				q.setString(1, key);
				try ( ResultSet r = q.executeQuery() ) {
					r.next();
					return r.getLong(1);
				}
			}
		} finally {
			try ( Stream<Path> all = Files.walk(folder) ) {
				for ( Path p : all.sorted(java.util.Comparator.reverseOrder()).toList() ) Files.deleteIfExists(p);
			}
		}

	}

	/**
	 * Unpacks a zip into folder, refusing entries that would land outside it, too many entries, and more than
	 * MOST_UNZIPPED bytes (a zip bomb). macOS's resource-fork copies are skipped.
	 */
	static void unzip ( InputStream in, Path folder ) throws IOException {

		long total = 0;
		int entries = 0;
		byte[] buffer = new byte[64 * 1024];
		try ( ZipInputStream zip = new ZipInputStream(in) ) {
			for ( ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
				if ( ++entries > 50_000 ) throw new IllegalArgumentException("Too many files in the zip.");
				String name = entry.getName();
				if ( name.startsWith("__MACOSX/") || name.endsWith(".DS_Store") ) continue;
				Path target = folder.resolve(name).normalize();
				if ( !target.startsWith(folder) || target.equals(folder) || name.contains("\\") ) throw new SecurityException("A zip entry points outside its folder: " + name);
				if ( entry.isDirectory() ) {
					Files.createDirectories(target);
					continue;
				}
				Files.createDirectories(target.getParent());
				try ( OutputStream out = Files.newOutputStream(target) ) {
					long file = 0;
					for ( int n; (n = zip.read(buffer)) > 0; ) {
						total += n;
						file += n;
						if ( total > MOST_UNZIPPED || file > MOST_PER_FILE ) throw new IllegalArgumentException("The zip unpacks to far more than a studio's data.");
						out.write(buffer, 0, n);
					}
				}
			}
		}

	}

	/** The data folder inside an unpacked zip: the zip's top level, or the one folder in it (zipping the folder itself). */
	private static Path dataRoot ( Path folder ) throws IOException {

		if ( Files.isRegularFile(folder.resolve("config")) ) return folder;
		try ( Stream<Path> inside = Files.list(folder) ) {
			java.util.List<Path> folders = inside.filter(Files::isDirectory).toList();
			return folders.size() == 1 ? folders.getFirst() : folder;
		}

	}

}
