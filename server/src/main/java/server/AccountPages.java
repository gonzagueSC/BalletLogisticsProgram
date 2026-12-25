package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.AppWarning;
import Core.Utilities.FieldWarning;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import static Core.Utilities.DataConstants.*;

/**
 * Accounts by email. An admin with the Admins permission invites someone by email and role; the emailed link (shown once
 * on the page too, for before email is set up) lets them choose their username, name and password. "Forgot your
 * password?" on both sign-in pages emails a link: staff get one for an hour to choose a new password, parents their
 * account's sign-in link for an hour. The pages never say whether an account exists. Links keep only a hash of their
 * secret, expire, and work once.
 */
final class AccountPages {

	private AccountPages () { }

	static final int INVITE_DAYS = 7;
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String SENT = "If that matches an account here, we've emailed a link to choose a new password. It works for an hour. Check your spam folder if it doesn't arrive.";

	static void register ( Web.Site site ) {

		LoginLimiter tries = new LoginLimiter();

		// ---- inviting an admin ----
		site.get("/settings/new-admin", ctx -> invitePage(ctx, null));
		site.post("/settings/new-admin", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			AdminRolesRegistry roles = roles();
			String email = form(ctx, "email").toLowerCase(Locale.ROOT), roleName = form(ctx, "role");
			String role = roles.getAllRoles().contains(roleName) ? roles.getRoleID(roleName) : null;
			String problem = store == null ? "Inviting by email needs the PointeHQ service."
				   : !Mail.isAddress(email) ? "Enter the new admin's email address."
				   : role == null ? "Choose a role."
				   : roles.isTopRole(role) && !Session.allows(TOP_ROLE) ? "Only an admin with the " + roleName + " role can give that role."
				   : adminByEmail(email) != null ? "An admin here already uses that email." : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				invitePage(ctx, problem);
				return;
			}
			String link = sendInvite(site, ctx, email, roleName);
			Web.render(ctx, new View("Invite sent", "/settings").add(View.Block.facts(null, List.of(new View.Fact("To", email), new View.Fact("Role", roleName),
				   new View.Fact("Link", link)), List.of(View.Action.link("Done", "/settings").asMain())))
				   .add(View.Block.note(null, "We've emailed the link. It's shown here once too, in case the email is slow or lands in spam: it works once, for " + INVITE_DAYS + " days.", List.of())));
		});
		site.config().routes.get("/staff/invite/{token}", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> accept(ctx)));
		site.config().routes.post("/staff/invite/{token}", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> { if ( ServerMain.csrfMatches(ctx) ) accept(ctx); }));

		// ---- forgot your password: staff ----
		site.config().routes.get("/forgot", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> forgot(site, ctx, tries, false)));
		site.config().routes.post("/forgot", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> { if ( ServerMain.csrfMatches(ctx) ) forgot(site, ctx, tries, false); }));
		site.config().routes.get("/reset/{token}", ServerMain.inStudio(site.studios(), site.baseDomain(), AccountPages::reset));
		site.config().routes.post("/reset/{token}", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> { if ( ServerMain.csrfMatches(ctx) ) reset(ctx); }));

		// ---- forgot your password: parents (their account's sign-in link, for an hour) ----
		site.config().routes.get("/parent/forgot", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> forgot(site, ctx, tries, true)));
		site.config().routes.post("/parent/forgot", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> { if ( ServerMain.csrfMatches(ctx) ) forgot(site, ctx, tries, true); }));

	}

	private static void invitePage ( Context ctx, String problem ) throws Exception {

		if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
		AdminRolesRegistry roles = roles();
		List<String> choices = new ArrayList<>();
		for ( String r : roles.getAllRoles() ) if ( !roles.isTopRole(roles.getRoleID(r)) || Session.allows(TOP_ROLE) ) choices.add(r);
		View view = new View("Add an admin", "/settings");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(View.Block.form(null, "We'll email them a link to choose their own username, name and password. Their role decides what they can see and change.",
			   new View.Inline("/settings/new-admin", List.of(new View.Filter("email", "Their email", form(ctx, "email"), null),
				   new View.Filter("role", "Role", choices.isEmpty() ? "" : choices.getFirst(), choices)), "Send the invite")));
		Web.render(ctx, view);

	}

	/** The invite link: the new admin chooses their username, name and password, and the account is made with the invited role. */
	private static void accept ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		Object[] link = store == null ? null : link(store, ctx.pathParam("token"), "admin-invite");
		if ( link == null ) {
			expired(ctx, "Invite links work once, for " + INVITE_DAYS + " days. Ask the studio to send a new one.", "/login");
			return;
		}
		String email = new String(store.open((byte[]) link[1], "account-link"), StandardCharsets.UTF_8), role = (String) link[2];
		AdminRegistry admins = admins();
		ParentPages.outside(ctx, null);
		FormDialogs.Spec form = FormDialogs.form("Join " + studioName())
			   .field("Username", "One word: you'll sign in with it")
			   .field("First Name").field("Last Name")
			   .field("Password", "At least 10 characters")
			   .unique("Username", name -> admins.checkForAdmin(name.strip()), "That username is taken; choose another.")
			   .save(v -> {
				   String name = v.get("Username").strip(), password = v.get("Password");
				   if ( name.isEmpty() || name.contains(" ") || name.length() > 60 ) throw new FieldWarning("Username", "Use one word with no spaces.");
				   if ( v.get("First Name").isBlank() || v.get("Last Name").isBlank() ) throw new AppWarning("Enter your first and last name.");
				   if ( password.length() < 10 || password.length() > 200 ) throw new FieldWarning("Password", "Choose a password of at least 10 characters.");
				   if ( !roles().getOrderedIDs().contains(role) ) throw new AppWarning("The role you were invited with has been removed. Ask the studio for a new invite.");
				   String id = admins.createAdmin(name, password); // requests run one at a time per studio, so the link can't be used twice meanwhile
				   admins.editAdminData(id, EMAIL, email);
				   admins.update(id, role, true, v.get("First Name"), v.get("Last Name"));
				   Sql.update(store, "update account_links set used = now() where studio_id = {studio} and token_hash = ?", hash(ctx.pathParam("token")));
				   ServerMain.LOG.info("Invited admin joined: studio=" + ServerMain.studioKey(ctx) + " admin=" + id);
			   });
		if ( "GET".equals(ctx.req().getMethod()) ) Web.showForm(ctx, form, null);
		else Web.submitForm(ctx, form, null, c -> "/login?joined=1");

	}

	/** Asks for the username or email (staff) or the email (parents) and emails a link, saying the same whatever was typed. */
	private static void forgot ( Web.Site site, Context ctx, LoginLimiter tries, boolean parent ) throws Exception {

		ParentPages.outside(ctx, null);
		String home = parent ? "/parent/login" : "/login";
		if ( "1".equals(ctx.queryParam("sent")) ) {
			Web.render(ctx, new View("Check your email", home).add(View.Block.note(null, SENT, List.of(View.Action.link("Back to sign in", home)))));
			return;
		}
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.render(ctx, new View("Reset your password", home).add(View.Block.note(null, parent ? "Ask the studio for a new sign-in link." : "Ask an admin with the Admins permission to set you up again.", List.of())));
			return;
		}
		String address = "reset@" + ServerMain.studioKey(ctx) + "@" + ServerMain.clientIp(ctx);
		FormDialogs.Spec form = FormDialogs.form("Reset your password").button("Email me a link", Core.Swing.Icons.CHECK)
			   .field(parent ? "Email" : "Username or email", parent ? "The email you sign in with" : null)
			   .save(v -> {
				   if ( tries.waitSeconds(address) > 0 ) throw new AppWarning("Too many tries from here. Please wait a few minutes and try again.");
				   tries.failed(address); // every request counts toward this address's limit
				   String typed = v.get(parent ? "Email" : "Username or email").strip();
				   String origin = site.origin(ctx), studio = studioName();
				   if ( parent ) {
					   String token = typed.length() > 200 ? null : EntityMapper.get(ParentsRegistry.class).resetLink(typed);
					   if ( token != null )
						   Mail.queue(store, studio, new Mail.Message(typed.toLowerCase(Locale.ROOT), Payments.studioEmail(store, ServerMain.studioKey(ctx)), "Reset your password: " + studio,
							   "Hello,\n\nSomeone asked to reset the password for your " + studio + " account. To choose a new one, follow this link (it works once, for an hour):\n" + origin
							   + "/parent/invite/" + token + "\n\nIf it wasn't you, ignore this email: your password stays the same."), null);
					   return;
				   }
				   String admin = typed.length() > 200 ? null : typed.contains("@") ? adminByEmail(typed) : adminByName(typed);
				   String email = admin == null ? null : admins().getFieldValue(admin, EMAIL);
				   if ( admin == null || !admins().isActive(admin) || !Mail.isAddress(email) ) return;
				   String token = token();
				   Sql.update(store, "insert into account_links (token_hash, studio_id, kind, admin_id, expires) values (?, {studio}, 'admin-reset', ?, ?)", hash(token), admin,
					   Timestamp.from(Instant.now().plus(1, ChronoUnit.HOURS)));
				   Mail.queue(store, studio, new Mail.Message(email, null, "Reset your password: " + studio,
					   "Hello,\n\nSomeone asked to reset the password for your " + studio + " staff account (username " + admins().getFieldValue(admin, USERNAME) + "). To choose a new one, "
					   + "follow this link (it works once, for an hour):\n" + origin + "/reset/" + token + "\n\nIf it wasn't you, ignore this email: your password stays the same."), null);
				   ServerMain.LOG.info("Password reset asked: studio=" + ServerMain.studioKey(ctx) + " admin=" + admin);
			   });
		if ( "GET".equals(ctx.req().getMethod()) ) Web.showForm(ctx, form, home);
		else Web.submitForm(ctx, form, home, c -> (parent ? "/parent/forgot" : "/forgot") + "?sent=1");

	}

	/** The reset link: a new password for the admin it was made for. */
	private static void reset ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		Object[] link = store == null ? null : link(store, ctx.pathParam("token"), "admin-reset");
		if ( link == null ) {
			expired(ctx, "Reset links work once, for an hour. Ask for a new one from the sign-in page.", "/forgot");
			return;
		}
		String admin = (String) link[0];
		ParentPages.outside(ctx, null);
		FormDialogs.Spec form = FormDialogs.form("Choose a new password").button("Save the new password", Core.Swing.Icons.CHECK)
			   .field("New password", "At least 10 characters")
			   .save(v -> {
				   String password = v.get("New password");
				   if ( password.length() < 10 || password.length() > 200 ) throw new FieldWarning("New password", "Choose a password of at least 10 characters.");
				   if ( Sql.update(store, "update account_links set used = now() where studio_id = {studio} and token_hash = ? and used is null", hash(ctx.pathParam("token"))) != 1 )
					   throw new AppWarning("This link was just used. Ask for a new one from the sign-in page.");
				   admins().editAdminData(admin, PASSWORD, password); // the registry hashes it
				   ServerMain.LOG.info("Password reset: studio=" + ServerMain.studioKey(ctx) + " admin=" + admin);
			   });
		if ( "GET".equals(ctx.req().getMethod()) ) Web.showForm(ctx, form, null);
		else Web.submitForm(ctx, form, null, c -> "/login?reset=1");

	}

	// ---- helpers ----

	/** A still-valid, unused link of this kind: { admin, sealed email, role }, or null. */
	private static Object[] link ( PostgresStore store, String token, String kind ) throws Exception {

		if ( token == null || !token.matches("[A-Za-z0-9_-]{43}") ) return null;
		List<Object[]> rows = Sql.rows(store, "select admin_id, email, role_id from account_links where studio_id = {studio} and token_hash = ? and kind = ? and used is null and expires > now()", hash(token), kind);
		return rows.isEmpty() ? null : rows.getFirst();

	}

	private static void expired ( Context ctx, String why, String next ) {

		ctx.status(HttpStatus.NOT_FOUND);
		Web.render(ctx, ParentPages.outside(ctx, new View("This link has expired", null).add(View.Block.note(null, why, List.of(View.Action.link("Continue", next))))));

	}

	static String adminByEmail ( String email ) {

		AdminRegistry admins = admins();
		for ( String id : admins.getOrderedIDs() ) {
			String saved = admins.getFieldValue(id, EMAIL);
			if ( saved != null && saved.strip().equalsIgnoreCase(email.strip()) ) return id;
		}
		return null;

	}

	private static String adminByName ( String username ) {

		AdminRegistry admins = admins();
		for ( String id : admins.getOrderedIDs() ) if ( username.equalsIgnoreCase(String.valueOf((Object) admins.getFieldValue(id, USERNAME))) ) return id;
		return null;

	}

	/** Emails email a link to join with this role, from the signed-in admin (the caller checked they may give it); returns the link. */
	static String sendInvite ( Web.Site site, Context ctx, String email, String roleName ) throws Exception {

		PostgresStore store = Uploads.store();
		String role = roles().getRoleID(roleName), link = site.origin(ctx) + invite(store, email, role, SignedIn.adminID()), studio = studioName();
		Mail.queue(store, studio, new Mail.Message(email, Payments.studioEmail(store, ServerMain.studioKey(ctx)), "You're invited to " + studio + " on PointeHQ",
			   "Hello,\n\n" + Session.adminName() + " invited you to help run " + studio + " on PointeHQ as " + roleName + ".\n\nChoose your username, name and password here (the link works once, for "
			   + INVITE_DAYS + " days):\n" + link), null);
		ServerMain.LOG.info("Admin invited: studio=" + ServerMain.studioKey(ctx) + " role=" + role + " by=" + SignedIn.adminID());
		return link;

	}

	/** An admin invite for email with role, made by madeBy (an admin ID, or "operator"): its path, which works once, for INVITE_DAYS days. */
	static String invite ( PostgresStore store, String email, String role, String madeBy ) throws Exception {

		String token = token();
		Sql.update(store, "insert into account_links (token_hash, studio_id, kind, email, role_id, made_by, expires) values (?, {studio}, 'admin-invite', ?, ?, ?, ?)",
			   hash(token), store.seal(email.getBytes(StandardCharsets.UTF_8), "account-link"), role, madeBy, Timestamp.from(Instant.now().plus(INVITE_DAYS, ChronoUnit.DAYS)));
		return "/staff/invite/" + token;

	}

	private static String token () {

		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

	}

	private static String hash ( String token ) { return Uploads.sha256(token.getBytes(StandardCharsets.UTF_8)); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static AdminRegistry admins () { return EntityMapper.get(AdminRegistry.class); }

	private static AdminRolesRegistry roles () { return EntityMapper.get(AdminRolesRegistry.class); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

}
