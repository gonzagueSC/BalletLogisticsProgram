package Core.Utilities;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Password hashing with Java's built-in PBKDF2. Stored form: pbkdf2$iterations$salt$hash (Base64).
 * Old hashes (the original custom hash, and unsalted SHA-256) still verify, and needsUpgrade()
 * tells the caller to re-save them with hash() after a successful login.
 */
public final class Passwords {
	
	private static final String PREFIX = "pbkdf2$";
	// OWASP's figure for PBKDF2-HMAC-SHA256; hashes saved with fewer rounds still verify (each records its own count)
	// and needsUpgrade() has them re-saved at this count on the next successful login
	private static final int ITERATIONS = 600_000;
	private static final SecureRandom RANDOM = new SecureRandom();
	
	private Passwords () { }
	
	public static String hash ( String password ) {
		
		byte[] salt = new byte[16];
		RANDOM.nextBytes(salt);
		Base64.Encoder b64 = Base64.getEncoder();
		return PREFIX + ITERATIONS + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(pbkdf2(password, salt, ITERATIONS));
		
	}
	
	public static boolean verify ( String password, String stored ) {
		
		if ( password == null || stored == null ) return false;
		
		if ( stored.startsWith(PREFIX) ) {
			
			String[] parts = stored.split("\\$");
			if ( parts.length != 4 ) return false;
			Base64.Decoder b64 = Base64.getDecoder();
			byte[] expected = b64.decode(parts[3]);
			return MessageDigest.isEqual(expected, pbkdf2(password, b64.decode(parts[2]), Integer.parseInt(parts[1])));
			
		}
		
		return equal(sha256(password), stored) || equal(legacyHash(password), stored);
		
	}
	
	public static boolean needsUpgrade ( String stored ) {
		
		return stored == null || !stored.startsWith(PREFIX + ITERATIONS + "$");
		
	}
	
	private static boolean equal ( String a, String b ) {
		
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
		
	}
	
	private static byte[] pbkdf2 ( String password, byte[] salt, int iterations ) {
		
		try {
			
			PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
			return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
			
		} catch ( GeneralSecurityException e ) {
			
			throw new IllegalStateException("PBKDF2 is part of every Java runtime", e);
			
		}
		
	}
	
	private static String sha256 ( String password ) {
		
		try {
			
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(password.getBytes(StandardCharsets.UTF_8)));
			
		} catch ( GeneralSecurityException e ) {
			
			throw new IllegalStateException(e);
			
		}
		
	}

	/**
	 * The original custom hash, kept only to check old stored passwords before upgrading them.
	 * Generates a simple, custom hash of a string. Note: This is NOT
	 * cryptographically secure, simply for low LEVEL security. You can't peek into
	 * the files and find a password
	 *
	 * @param s The string to hash.
	 * @return The resulting hash string in hexadecimal format.
	 */
	private static String legacyHash(String s) {

		// convert string to character array

		char[] Init = s.toCharArray();
		String n = "";

		// perform bitwise NOT operation on each character

		for (int i = 0; i < Init.length; i++) {

			Init[i] = (char) ~Init[i];

		}

		// iterate over pairs of characters (for string length > 1)

		for (int i = 0; i < Init.length - 1; i++) {

			// calculate a weighted sum

			int Total = Init[i] * 3 + Init[i + 1] * 2 + Init.length;

			// perform bitwise NOT, then ensure positive

			Total = ~Total;
			if (Total < 0)
				Total *= -1;

			// append binary representation of the result

			n += Integer.toString(Total, 2);

		}

		// handle single-character strings

		if (s.length() == 1) {

			// calculate a hash for a single character

			int l = ~(Init[0] * 4);
			if (l < 0)
				l *= -1;

			// append binary representation

			n += Integer.toString(l, 2);

		}

		// padding: pad the binary string with zeros to make length a multiple of 16

		while (n.length() % 16 != 0) {

			n += "0";

		}

		String fin = "";

		// convert the binary string into hexadecimal groups

		for (int i = 0; i < n.length() / 16; i++) {

			// get 16-bit chunk

			String sub = n.substring(i * 16, i * 16 + 16);

			// convert binary chunk to integer

			int b = Integer.parseInt(sub, 2);
			char c = (char) b;

			// convert integer to hex string and append

			fin += Integer.toHexString(c);

		}

		// return final hash

		return fin;

	}

	public static void main ( String[] args ) {
		
		// self-check: run with java -ea Core.Utilities.Passwords
		String stored = hash("s3cret pass");
		assert verify("s3cret pass", stored) && !verify("wrong", stored) && !needsUpgrade(stored);
		assert verify("s3cret pass", legacyHash("s3cret pass")) && needsUpgrade(legacyHash("s3cret pass"));
		assert verify("s3cret pass", sha256("s3cret pass")) && !verify("wrong", sha256("s3cret pass"));
		assert !hash("x").equals(hash("x")); // salted
		System.out.println("Passwords self-check passed");
		
	}
	
}
