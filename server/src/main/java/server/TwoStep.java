package server;

import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import io.nayuki.qrcodegen.QrCode;
import jakarta.servlet.http.HttpSession;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Two-step sign-in: after the password, a 6-digit code from an authenticator app (1Password, Google Authenticator…),
 * the standard kind that changes every 30 seconds (RFC 6238). Every staff account needs it once the studio is on the
 * PointeHQ service; the first sign-in sets it up (a QR code, then one code to confirm, then 10 one-time backup codes
 * shown once). A browser can be remembered for 30 days. Each code works once, and wrong codes are limited like
 * passwords. The operator's page uses the same steps with its own secret.
 */
final class TwoStep {

	private TwoStep () { }

	static final String PENDING = "pending_admin", PENDING_AT = "pending_at", SECRET = "pending_secret";
	private static final String DEVICE = "pointehq_device";
	private static final int STEP_SECONDS = 30, DEVICE_DAYS = 30, BACKUP_CODES = 10;
	private static final long PENDING_MILLIS = 10 * 60_000;
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567", BACKUP_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789";
	static final LoginLimiter TRIES = new LoginLimiter();

	// ---- the codes (RFC 6238: HMAC-SHA1, 30-second steps, 6 digits) ----

	static String newSecret () {

		byte[] bytes = new byte[20];
		RANDOM.nextBytes(bytes);
		return base32(bytes);

	}

	static String code ( String secret, long step ) {

		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(unbase32(secret), "HmacSHA1"));
			byte[] h = mac.doFinal(java.nio.ByteBuffer.allocate(8).putLong(step).array());
			int at = h[h.length - 1] & 0xf;
			int value = ((h[at] & 0x7f) << 24 | (h[at + 1] & 0xff) << 16 | (h[at + 2] & 0xff) << 8 | h[at + 3] & 0xff) % 1_000_000;
			return String.format("%06d", value);
		} catch ( GeneralSecurityException e ) {
			throw new IllegalStateException(e);
		}

	}

	static long step ( long epochSeconds ) { return epochSeconds / STEP_SECONDS; }

	/** The step a typed code belongs to: now or one step either side (a phone's clock drifts), and newer than last; -1 otherwise. */
	static long matches ( String secret, String sent, long last, long epochSeconds ) {

		String digits = sent == null ? "" : sent.replaceAll("\\s", "");
		if ( !digits.matches("\\d{6}") ) return -1;
		long now = step(epochSeconds);
		for ( long s = now - 1; s <= now + 1; s++ )
			if ( s > last && MessageDigest.isEqual(code(secret, s).getBytes(StandardCharsets.US_ASCII), digits.getBytes(StandardCharsets.US_ASCII)) ) return s;
		return -1;

	}

	static String base32 ( byte[] bytes ) {

		StringBuilder out = new StringBuilder();
		int buffer = 0, bits = 0;
		for ( byte b : bytes ) {
			buffer = buffer << 8 | b & 0xff;
			bits += 8;
			while ( bits >= 5 ) {
				out.append(BASE32.charAt(buffer >> bits - 5 & 31));
				bits -= 5;
			}
		}
		if ( bits > 0 ) out.append(BASE32.charAt(buffer << 5 - bits & 31));
		return out.toString();

	}

	static byte[] unbase32 ( String text ) {

		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		int buffer = 0, bits = 0;
		for ( char c : text.toUpperCase().replaceAll("[\\s=]", "").toCharArray() ) {
			int v = BASE32.indexOf(c);
			if ( v < 0 ) throw new IllegalArgumentException("Not base32");
			buffer = buffer << 5 | v;
			bits += 5;
			if ( bits >= 8 ) {
				out.write(buffer >> bits - 8 & 0xff);
				bits -= 8;
			}
		}
		return out.toByteArray();

	}

	/** What the authenticator app scans: otpauth://totp/PointeHQ:who?secret=…&issuer=PointeHQ */
	static String uri ( String who, String secret ) {

		String label = URLEncoder.encode("PointeHQ:" + who, StandardCharsets.UTF_8).replace("+", "%20");
		return "otpauth://totp/" + label + "?secret=" + secret + "&issuer=PointeHQ&algorithm=SHA1&digits=6&period=30";

	}

	/** The QR code as SVG: black squares on white with a quiet border, which every camera app reads. */
	static String qrSvg ( String text ) {

		QrCode qr = QrCode.encodeText(text, QrCode.Ecc.MEDIUM);
		int border = 4, size = qr.size + border * 2;
		StringBuilder path = new StringBuilder();
		for ( int y = 0; y < qr.size; y++ )
			for ( int x = 0; x < qr.size; x++ )
				if ( qr.getModule(x, y) ) path.append('M').append(x + border).append(',').append(y + border).append("h1v1h-1z");
		return "<svg class=\"qr\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + size + " " + size + "\" role=\"img\" aria-label=\"QR code for your authenticator app\">"
			   + "<rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path d=\"" + path + "\" fill=\"#000\"/></svg>";

	}

	/** Ten one-time codes like "k7m2-x9p4", for a lost phone. */
	static List<String> backupCodes () {

		List<String> codes = new ArrayList<>();
		for ( int i = 0; i < BACKUP_CODES; i++ ) {
			StringBuilder c = new StringBuilder();
			for ( int j = 0; j < 8; j++ ) c.append(BACKUP_LETTERS.charAt(RANDOM.nextInt(BACKUP_LETTERS.length())));
			codes.add(c.substring(0, 4) + "-" + c.substring(4));
		}
		return codes;

	}

	/** A backup code's fingerprint (they're long and random, so a plain hash is enough). */
	static String hash ( String code ) {

		try {
			String plain = code == null ? "" : code.toLowerCase().replaceAll("[^a-z0-9]", "");
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(plain.getBytes(StandardCharsets.UTF_8)));
		} catch ( GeneralSecurityException e ) {
			throw new IllegalStateException(e);
		}

	}

	// ---- where a secret is kept: a staff member's, in the studio, or the operator's ----

	record Enrollment( String secret, long lastStep ) { }

	interface Account {

		/** The confirmed secret, or null before setup. */
		Enrollment enrollment () throws SQLException;

		void enroll ( String secret, List<String> backupHashes, long step ) throws SQLException;

		/** Marks step used; false when it (or a later one) already was, so a code is never accepted twice. */
		boolean useStep ( long step ) throws SQLException;

		/** Crosses a backup code off; false when it isn't one of the unused ones. */
		boolean useBackup ( String hash ) throws SQLException;

	}

	static Account staff ( PostgresStore store, String admin ) {

		return new Account() {

			public Enrollment enrollment () throws SQLException {
				List<Object[]> rows = Sql.rows(store, "select secret, last_step from two_step where studio_id = {studio} and admin_id = ?", admin);
				return rows.isEmpty() ? null : new Enrollment(new String(store.open((byte[]) rows.getFirst()[0], "two-step"), StandardCharsets.UTF_8), (Long) rows.getFirst()[1]);
			}

			public void enroll ( String secret, List<String> backupHashes, long step ) throws SQLException {
				try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
					   insert into two_step (studio_id, admin_id, secret, backup_codes, last_step) values (?, ?, ?, ?, ?)
					   on conflict (studio_id, admin_id) do update set secret = excluded.secret, backup_codes = excluded.backup_codes, last_step = excluded.last_step, enabled = now()""") ) {
					q.setLong(1, store.studio());
					q.setString(2, admin);
					q.setBytes(3, store.seal(secret.getBytes(StandardCharsets.UTF_8), "two-step"));
					q.setArray(4, c.createArrayOf("text", backupHashes.toArray()));
					q.setLong(5, step);
					q.executeUpdate();
				}
			}

			public boolean useStep ( long step ) throws SQLException {
				return Sql.update(store, "update two_step set last_step = ? where studio_id = {studio} and admin_id = ? and last_step < ?", step, admin, step) == 1;
			}

			public boolean useBackup ( String hash ) throws SQLException {
				return Sql.update(store, "update two_step set backup_codes = array_remove(backup_codes, ?) where studio_id = {studio} and admin_id = ? and ? = any(backup_codes)", hash, admin, hash) == 1;
			}

		};

	}

	static Account operator ( DataSource database, Keys keys ) {

		return new Account() {

			public Enrollment enrollment () throws SQLException {
				try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select secret, last_step from operator_two_step where id = 1");
				      ResultSet r = q.executeQuery() ) {
					return r.next() ? new Enrollment(new String(keys.openOperator(r.getBytes(1)), StandardCharsets.UTF_8), r.getLong(2)) : null;
				}
			}

			public void enroll ( String secret, List<String> backupHashes, long step ) throws SQLException {
				try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("""
					   insert into operator_two_step (id, secret, backup_codes, last_step) values (1, ?, ?, ?)
					   on conflict (id) do update set secret = excluded.secret, backup_codes = excluded.backup_codes, last_step = excluded.last_step""") ) {
					q.setBytes(1, keys.sealOperator(secret.getBytes(StandardCharsets.UTF_8)));
					q.setArray(2, c.createArrayOf("text", backupHashes.toArray()));
					q.setLong(3, step);
					q.executeUpdate();
				}
			}

			public boolean useStep ( long step ) throws SQLException {
				return Accounts.update(database, "update operator_two_step set last_step = ? where id = 1 and last_step < ?", step, step) == 1;
			}

			public boolean useBackup ( String hash ) throws SQLException {
				return Accounts.update(database, "update operator_two_step set backup_codes = array_remove(backup_codes, ?) where id = 1 and ? = any(backup_codes)", hash, hash) == 1;
			}

		};

	}

	/** A typed code or backup code, checked and used up; false when it's wrong or already used. */
	static boolean accept ( Account account, String sent ) throws SQLException {

		Enrollment e = account.enrollment();
		if ( e == null || sent == null || sent.length() > 40 ) return false;
		long step = matches(e.secret(), sent, e.lastStep(), java.time.Instant.now().getEpochSecond());
		if ( step >= 0 ) return account.useStep(step);
		return !sent.replaceAll("[^A-Za-z0-9]", "").matches("\\d{6}") && account.useBackup(hash(sent));

	}

	/** Confirms a new secret with a code from the app; returns the backup codes to show once, or null when the code is wrong. */
	static List<String> confirm ( Account account, String secret, String sent ) throws SQLException {

		long step = matches(secret, sent, 0, java.time.Instant.now().getEpochSecond());
		if ( step < 0 ) return null;
		List<String> codes = backupCodes();
		account.enroll(secret, codes.stream().map(TwoStep::hash).toList(), step);
		return codes;

	}

	// ---- remembered browsers (staff only) ----

	static boolean trusted ( Context ctx, PostgresStore store, String admin ) throws SQLException {

		String token = ctx.cookie(DEVICE);
		if ( token == null || token.length() > 100 ) return false;
		return !Sql.rows(store, "select 1 from two_step_devices where token_hash = ? and studio_id = {studio} and admin_id = ? and expires > now()", hash(token), admin).isEmpty()
			   && account(store, admin);

	}

	/** Still set up (a director's reset also forgets the browsers, but this keeps a stale row from letting anyone in). */
	private static boolean account ( PostgresStore store, String admin ) throws SQLException {

		return !Sql.rows(store, "select 1 from two_step where studio_id = {studio} and admin_id = ?", admin).isEmpty();

	}

	static void remember ( Context ctx, PostgresStore store, String admin, boolean secure ) throws SQLException {

		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		Sql.update(store, "delete from two_step_devices where expires < now()");
		Sql.update(store, "insert into two_step_devices (token_hash, studio_id, admin_id, expires) values (?, {studio}, ?, now() + interval '" + DEVICE_DAYS + " days')", hash(token), admin);
		ctx.res().addHeader("Set-Cookie", DEVICE + "=" + token + "; Path=/; Max-Age=" + DEVICE_DAYS * 86_400 + "; HttpOnly; SameSite=Lax" + (secure ? "; Secure" : ""));

	}

	/** A director's reset (a lost phone): the next sign-in sets it up again, and remembered browsers are forgotten. */
	static void reset ( PostgresStore store, String admin ) throws SQLException {

		Sql.update(store, "delete from two_step_devices where studio_id = {studio} and admin_id = ?", admin);
		Sql.update(store, "delete from two_step where studio_id = {studio} and admin_id = ?", admin);

	}

	static boolean enrolled ( PostgresStore store, String admin ) throws SQLException { return account(store, admin); }

	// ---- the sign-in steps for staff ----

	/** The password was right: the session waits for the code (nobody is signed in yet). */
	static void begin ( Context ctx, String studio, String admin ) {

		ctx.req().changeSessionId();
		HttpSession session = ctx.req().getSession();
		session.removeAttribute(ServerMain.ADMIN);
		session.removeAttribute(ServerMain.PARENT);
		session.removeAttribute(SECRET);
		session.removeAttribute(Setup.FROM_SIGNUP);
		session.setAttribute(ServerMain.STUDIO, studio);
		session.setAttribute(PENDING, admin);
		session.setAttribute(PENDING_AT, String.valueOf(System.currentTimeMillis()));

	}

	/** The admin waiting for their code in this studio, or null (none, another studio's, or more than 10 minutes ago). */
	static String pending ( Context ctx ) {

		String admin = ServerMain.sessionValue(ctx, PENDING, null), at = ServerMain.sessionValue(ctx, PENDING_AT, "0");
		boolean here = ServerMain.studioKey(ctx).equals(ServerMain.sessionValue(ctx, ServerMain.STUDIO, null));
		return admin != null && here && System.currentTimeMillis() - Long.parseLong(at) < PENDING_MILLIS ? admin : null;

	}

	static void register ( io.javalin.config.JavalinConfig config, StudioDirectory directory, String baseDomain, boolean secure ) {

		config.routes.get("/login/code", ServerMain.inStudio(directory, baseDomain, ctx -> {
			if ( pending(ctx) == null ) ctx.redirect("/login");
			else page(ctx, studioName(), "/login/code", null, null, null, null, true);
		}));
		config.routes.post("/login/code", ServerMain.inStudio(directory, baseDomain, ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			String admin = pending(ctx);
			PostgresStore store = Uploads.store();
			if ( admin == null || store == null ) {
				ctx.redirect("/login");
				return;
			}
			String who = ServerMain.studioKey(ctx) + "|" + admin;
			if ( !tried(ctx, who) ) return;
			if ( !accept(staff(store, admin), ctx.formParam("code")) ) {
				refused(ctx, who, "/login/code", studioName());
				return;
			}
			TRIES.succeeded(who);
			if ( "yes".equals(ctx.formParam("remember")) ) remember(ctx, store, admin, secure);
			ServerMain.signInAdmin(ctx, admin);
			ctx.redirect("/");
		}));
		config.routes.get("/login/setup", ServerMain.inStudio(directory, baseDomain, ctx -> {
			String admin = pending(ctx);
			PostgresStore store = Uploads.store();
			if ( admin == null || store == null ) ctx.redirect("/login");
			else if ( enrolled(store, admin) ) ctx.redirect("/login/code");
			else setupPage(ctx, studioName(), "/login/setup", who(ctx, admin), null);
		}));
		config.routes.post("/login/setup", ServerMain.inStudio(directory, baseDomain, ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			String admin = pending(ctx), secret = ServerMain.sessionValue(ctx, SECRET, null);
			PostgresStore store = Uploads.store();
			if ( admin == null || store == null || secret == null || enrolled(store, admin) ) {
				ctx.redirect("/login");
				return;
			}
			String who = ServerMain.studioKey(ctx) + "|" + admin;
			if ( !tried(ctx, who) ) return;
			List<String> codes = confirm(staff(store, admin), secret, ctx.formParam("code"));
			if ( codes == null ) {
				TRIES.failed(who);
				ctx.status(HttpStatus.UNAUTHORIZED);
				setupPage(ctx, studioName(), "/login/setup", who(ctx, admin), "That code didn't match. Type the 6 digits the app shows now.");
				return;
			}
			TRIES.succeeded(who);
			if ( "yes".equals(ctx.formParam("remember")) ) remember(ctx, store, admin, secure);
			ServerMain.signInAdmin(ctx, admin);
			ServerMain.LOG.info("Two-step set up: studio=" + ServerMain.studioKey(ctx) + " admin=" + admin);
			codesPage(ctx, studioName(), codes, "/");
		}));

	}

	/** The account name the app shows: "alpha · director". */
	private static String who ( Context ctx, String admin ) {

		var admins = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
		return ServerMain.studioKey(ctx) + " · " + admins.getFieldValue(admin, Core.Utilities.DataConstants.USERNAME);

	}

	private static String studioName () { return Core.Databases.EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).studioName(); }

	/** False (and the page answered) while too many wrong codes lock this account. */
	static boolean tried ( Context ctx, String who ) {

		long wait = TRIES.waitSeconds(who, "code@" + ServerMain.clientIp(ctx));
		if ( wait <= 0 ) return true;
		ctx.status(HttpStatus.TOO_MANY_REQUESTS).result("Too many wrong codes. Try again in " + (wait + 1) + " seconds.");
		return false;

	}

	static void refused ( Context ctx, String who, String action, String heading ) {

		TRIES.failed(who, "code@" + ServerMain.clientIp(ctx));
		ServerMain.LOG.warning("Two-step code refused: " + who.replaceFirst("\\|.*", "") + " ip=" + ServerMain.clientIp(ctx));
		ctx.status(HttpStatus.UNAUTHORIZED);
		page(ctx, heading, action, "That code didn't work. Codes change every 30 seconds and each works once.", null, null, null, !action.startsWith("/ops"));

	}

	// ---- pages ----

	/** The code step: a box for the 6 digits (or a backup code) and, for staff, "remember this computer". */
	static void page ( Context ctx, String heading, String action, String error, String qr, String secret, List<String> codes, boolean remember ) {

		Map<String, Object> values = new java.util.HashMap<>();
		values.put("heading", heading);
		values.put("csrf", ServerMain.csrf(ctx));
		values.put("action", action);
		values.put("error", error);
		values.put("qr", qr);
		values.put("secret", secret);
		values.put("codes", codes);
		values.put("remember", remember);
		values.put("next", "/");
		Web.html(ctx, "twostep.jte", values);

	}

	/** Setting it up: the QR code (and the secret to type in by hand), then one code to confirm. */
	static void setupPage ( Context ctx, String heading, String action, String account, String error ) {

		String secret = ServerMain.sessionValue(ctx, SECRET, null);
		if ( secret == null ) ctx.req().getSession().setAttribute(SECRET, secret = newSecret());
		String spaced = String.join(" ", secret.split("(?<=\\G.{4})"));
		page(ctx, heading, action, error, qrSvg(uri(account, secret)), spaced, null, !action.startsWith("/ops"));

	}

	/** The backup codes, shown once, then on to next. */
	static void codesPage ( Context ctx, String heading, List<String> codes, String next ) {

		Map<String, Object> values = new java.util.HashMap<>();
		values.put("heading", heading);
		values.put("csrf", ServerMain.csrf(ctx));
		values.put("action", null);
		values.put("error", null);
		values.put("qr", null);
		values.put("secret", null);
		values.put("codes", codes);
		values.put("remember", false);
		values.put("next", next);
		Web.html(ctx, "twostep.jte", values);

	}

}
