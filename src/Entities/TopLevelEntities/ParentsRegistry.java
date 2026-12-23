package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FieldWarning;
import Core.Utilities.FilePaths;
import Core.Utilities.Passwords;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Parents' accounts: one per email, linked to any number of their children (and a child can have several parents).
 * The studio invites a parent with a one-time link; following it, the parent sets their name and password. A new link
 * for the same email is also how a forgotten password is replaced. Passwords and links are kept only as hashes.
 * A parent can also make a login for their teen (a student login): a username or email and a password, linked to that
 * one student, never counted as a parent (parentsOf leaves it out).
 */
public class ParentsRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { NAME, EMAIL, PASSWORD, CHILDREN, INVITE_HASH, INVITE_EXPIRES, IS_ACTIVE, SELF, STUDENT_LOGIN };
	public static final int INVITE_DAYS = 7;
	private static final SecureRandom RANDOM = new SecureRandom();

	public ParentsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.parents(), ENTITY_FIELDS, "PARENT-%05d");

	}

	private static String normal ( String email ) { return email == null ? "" : email.strip().toLowerCase(Locale.ROOT); }

	/** The parent with this email, or null. */
	public String find ( String email ) {

		String wanted = normal(email);
		return getOrderedIDs().stream().filter(id -> wanted.equals(getFieldValue(id, EMAIL))).findFirst().orElse(null);

	}

	/**
	 * Links the child to the parent with this email (made if new) and returns a new one-time link token, good for
	 * INVITE_DAYS days. Any earlier link for this parent stops working.
	 */
	public String invite ( String email, String studentID ) throws Exception { return invite(email, studentID, false); }

	/**
	 * As above; self makes it the adult student's own account (refused when the email already belongs to someone else).
	 * The caller checks the student is old enough.
	 */
	public String invite ( String email, String studentID, boolean self ) throws Exception {

		String address = normal(email);
		String existing = find(address);
		if ( existing != null && !(self ? studentID : "").equals(selfOf(existing)) )
			throw new FieldWarning("Email", self ? "That email already has a parent account here; use the student's own email." : "That email belongs to a student's own account.");
		if ( !address.matches("[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+") || address.length() > 200 ) throw new FieldWarning("Email", "Enter the parent's email address.");
		String id = find(address);
		if ( id == null ) {
			Map<EntityField, String> parent = new HashMap<>();
			parent.put(EMAIL, address);
			parent.put(CHILDREN, studentID);
			parent.put(IS_ACTIVE, "false");
			parent.put(SELF, self ? studentID : "");
			id = createNewEntry(parent);
		} else if ( !children(id).contains(studentID) ) {
			List<String> children = new ArrayList<>(children(id));
			children.add(studentID);
			changeRegisterValue(id, CHILDREN, String.join(",", children), false);
		}
		if ( self ) changeRegisterValue(id, STUDENT_LOGIN, "", true); // a teen's login, now the adult student's own account
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		changeRegisterValue(id, INVITE_HASH, sha256(token), true);
		changeRegisterValue(id, INVITE_EXPIRES, Core.Utilities.Chronos.now().plusDays(INVITE_DAYS).toString(), true);
		save();
		return token;

	}

	/**
	 * A sign-in link for someone signing up to volunteer: a new account with no children, or a new link for one never set
	 * up. Null when the email already has a working account (they sign in instead), so the link only ever reaches its owner.
	 */
	public String inviteVolunteer ( String email ) throws Exception {

		String address = normal(email);
		if ( !address.matches("[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+") || address.length() > 200 ) throw new FieldWarning("Email", "Enter your email address.");
		String id = find(address);
		if ( id != null && isActive(id) ) return null;
		if ( id == null ) {
			Map<EntityField, String> account = new HashMap<>();
			account.put(EMAIL, address);
			account.put(CHILDREN, "");
			account.put(IS_ACTIVE, "false");
			account.put(SELF, "");
			id = createNewEntry(account);
		}
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		changeRegisterValue(id, INVITE_HASH, sha256(token), true);
		changeRegisterValue(id, INVITE_EXPIRES, Core.Utilities.Chronos.now().plusDays(INVITE_DAYS).toString(), true);
		save();
		return token;

	}

	/**
	 * A password-reset link for the parent with this email: their account's sign-in link, good for an hour. Null when
	 * there's no working account (nothing is sent, and the page never says which).
	 */
	public String resetLink ( String email ) throws Exception {

		String id = find(normal(email));
		if ( id == null || !isActive(id) || isStudentLogin(id) ) return null; // a teen's login: their parent sets a new password
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		changeRegisterValue(id, INVITE_HASH, sha256(token), true);
		changeRegisterValue(id, INVITE_EXPIRES, Core.Utilities.Chronos.now().plusHours(1).toString(), true);
		save();
		return token;

	}

	/** The parent a still-valid link token belongs to, or null. */
	public String byInvite ( String token ) {

		if ( token == null || token.length() > 100 ) return null;
		byte[] sent = sha256(token).getBytes(StandardCharsets.UTF_8);
		for ( String id : getOrderedIDs() ) {
			String hash = getFieldValue(id, INVITE_HASH), expires = getFieldValue(id, INVITE_EXPIRES);
			if ( hash == null || hash.isBlank() || expires == null || expires.isBlank() ) continue;
			if ( MessageDigest.isEqual(sent, hash.getBytes(StandardCharsets.UTF_8)) && Core.Utilities.Chronos.now().isBefore(LocalDateTime.parse(expires)) ) return id;
		}
		return null;

	}

	/** Following a link: sets the parent's name and password, turns the account on, and uses the link up. */
	public void accept ( String id, String name, String password ) throws Exception {

		if ( name == null || name.isBlank() || name.strip().length() > 80 ) throw new FieldWarning("Your name", "Enter your name.");
		if ( password == null || password.length() < 10 || password.length() > 200 ) throw new FieldWarning("Password", "Choose a password of at least 10 characters.");
		changeRegisterValue(id, NAME, name.strip(), true);
		changeRegisterValue(id, PASSWORD, Passwords.hash(password), true);
		changeRegisterValue(id, IS_ACTIVE, "true", true);
		changeRegisterValue(id, INVITE_HASH, "", true);
		changeRegisterValue(id, INVITE_EXPIRES, "", true);
		save();

	}

	/** The active parent with this email and password, or null. */
	public String signIn ( String email, String password ) {

		String id = find(email);
		return id != null && isActive(id) && password != null && Passwords.verify(password, getFieldValue(id, PASSWORD)) ? id : null;

	}

	public boolean isActive ( String id ) {

		Object active = getFieldValue(id, IS_ACTIVE);
		return Boolean.TRUE.equals(active) || "true".equals(String.valueOf(active));

	}

	public String name ( String id ) { String name = getFieldValue(id, NAME); return name == null || name.isBlank() ? getFieldValue(id, EMAIL) : name; }

	public List<String> children ( String id ) {

		String children = getFieldValue(id, CHILDREN);
		return children == null || children.isBlank() ? List.of() : Arrays.asList(children.split(","));

	}

	/** The student this account belongs to when it's an adult student's own account; "" for a parent. */
	public String selfOf ( String id ) { String self = getFieldValue(id, SELF); return self == null ? "" : self; }

	/** The student's parents' accounts (and an adult student's own); not a student login. */
	public List<String> parentsOf ( String studentID ) { return loginsOf(studentID).stream().filter(id -> !isStudentLogin(id)).toList(); }

	/** Every account linked to the student, student logins included. */
	public List<String> loginsOf ( String studentID ) { return getOrderedIDs().stream().filter(id -> children(id).contains(studentID)).toList(); }

	public boolean isStudentLogin ( String id ) { return "true".equals(String.valueOf((Object) getFieldValue(id, STUDENT_LOGIN))); }

	/** The student's working student login, or null. */
	public String studentLoginOf ( String studentID ) {

		return getOrderedIDs().stream().filter(id -> isStudentLogin(id) && isActive(id) && children(id).contains(studentID)).findFirst().orElse(null);

	}

	/**
	 * A login a parent makes for their teen: a username (3 to 30 letters, digits, dots, dashes, underscores) or the
	 * teen's email, and a password, working at once. One per student; the caller checks the parent and the age.
	 */
	public String createStudentLogin ( String studentID, String login, String name, String password ) throws Exception {

		String user = normal(login);
		if ( !user.matches("[a-z0-9._-]{3,30}") && !(user.matches("[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+") && user.length() <= 200) )
			throw new FieldWarning("Username", "Choose a username of 3 to 30 letters, numbers, dots or dashes, or use your child's own email.");
		if ( studentLoginOf(studentID) != null ) throw new FieldWarning("Username", "Your child already has a login.");
		String id = find(user);
		if ( id != null && !(isStudentLogin(id) && !isActive(id) && children(id).isEmpty()) ) throw new FieldWarning("Username", "That username is taken; choose another.");
		if ( password == null || password.length() < 10 || password.length() > 200 ) throw new FieldWarning("Password", "Choose a password of at least 10 characters.");
		if ( id == null ) {
			Map<EntityField, String> account = new HashMap<>();
			account.put(EMAIL, user);
			account.put(CHILDREN, studentID);
			account.put(IS_ACTIVE, "false");
			account.put(SELF, studentID);
			account.put(STUDENT_LOGIN, "true");
			id = createNewEntry(account);
		} else { // a removed login's name, used again
			changeRegisterValue(id, CHILDREN, studentID, true);
			changeRegisterValue(id, SELF, studentID, true);
		}
		changeRegisterValue(id, NAME, name == null ? "" : name.strip(), true);
		changeRegisterValue(id, PASSWORD, Passwords.hash(password), true);
		changeRegisterValue(id, IS_ACTIVE, "true", true);
		save();
		return id;

	}

	/** A student login's new password, set by their parent. */
	public void setPassword ( String id, String password ) throws Exception {

		if ( password == null || password.length() < 10 || password.length() > 200 ) throw new FieldWarning("Password", "Choose a password of at least 10 characters.");
		changeRegisterValue(id, PASSWORD, Passwords.hash(password), false);

	}

	/** Turns a student login off: signed out, unlinked, its username free to use again. */
	public void removeStudentLogin ( String id ) throws Exception {

		changeRegisterValue(id, IS_ACTIVE, "false", true);
		changeRegisterValue(id, CHILDREN, "", true);
		changeRegisterValue(id, PASSWORD, "", true);
		save();

	}

	/** Unlinks the child; the parent keeps any other children. */
	public void unlink ( String id, String studentID ) throws AppWarning, IOException {

		List<String> children = new ArrayList<>(children(id));
		children.remove(studentID);
		changeRegisterValue(id, CHILDREN, String.join(",", children), false);

	}

	private static String sha256 ( String text ) {

		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch ( java.security.GeneralSecurityException e ) {
			throw new IllegalStateException(e);
		}

	}

}
