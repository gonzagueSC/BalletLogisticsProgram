package server;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;

/**
 * Each studio's encryption key, kept in its own small database (not the studios' one) and itself encrypted with the
 * master key from the server's settings. Destroying a studio's key makes every copy of its data unreadable, backups
 * included, once the key database's own short-lived backups have expired.
 * Settings: KEYS_DATABASE_URL, KEYS_DATABASE_USER, KEYS_DATABASE_PASSWORD and MASTER_KEY (32 random bytes, base64).
 * shortcut: one master key; rotating it means re-encrypting every row of studio_keys with the new one.
 */
final class Keys {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final byte FORMAT = 1;
	private static final int NONCE = 12, TAG_BITS = 128;

	private final DataSource keys;
	private final SecretKey master;

	Keys ( DataSource keys, byte[] master ) {

		if ( master.length != 32 ) throw new IllegalArgumentException("The master key must be 32 bytes.");
		this.keys = keys;
		this.master = new SecretKeySpec(master, "AES");

	}

	/** From the environment; refuses to start without them, since studio data must never be saved unencrypted. */
	static Keys fromEnvironment () {

		String master = System.getenv("MASTER_KEY"), url = System.getenv("KEYS_DATABASE_URL");
		if ( master == null || master.isBlank() || url == null || url.isBlank() )
			throw new IllegalStateException("Set MASTER_KEY and KEYS_DATABASE_URL (with KEYS_DATABASE_USER and KEYS_DATABASE_PASSWORD): studio data is encrypted.");
		return new Keys(Database.connect(url, System.getenv("KEYS_DATABASE_USER"), System.getenv("KEYS_DATABASE_PASSWORD"), null, Database.KEYS), Base64.getDecoder().decode(master.strip()));

	}

	/** A new key for a new studio. */
	SecretKey create ( long studio ) {

		try {
			KeyGenerator generator = KeyGenerator.getInstance("AES");
			generator.init(256, RANDOM);
			SecretKey key = generator.generateKey();
			try ( Connection c = keys.getConnection(); PreparedStatement q = c.prepareStatement("insert into studio_keys (studio_id, wrapped) values (?, ?)") ) {
				q.setLong(1, studio);
				q.setBytes(2, seal(master, key.getEncoded(), label(studio)));
				q.executeUpdate();
			}
			return key;
		} catch ( GeneralSecurityException | SQLException e ) {
			throw new IllegalStateException("Couldn't create the studio's key", e);
		}

	}

	/** The studio's key, or null when it has none (never created, or destroyed). */
	SecretKey find ( long studio ) {

		try ( Connection c = keys.getConnection(); PreparedStatement q = c.prepareStatement("select wrapped from studio_keys where studio_id = ?") ) {
			q.setLong(1, studio);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? new SecretKeySpec(open(master, r.getBytes(1), label(studio)), "AES") : null;
			}
		} catch ( SQLException e ) {
			throw new IllegalStateException("Couldn't read the studio's key", e);
		}

	}

	/** The studio's key; refused when it has none, so its data is never read or written without one. */
	SecretKey of ( long studio ) {

		SecretKey key = find(studio);
		if ( key == null ) throw new IllegalStateException("Studio " + studio + " has no encryption key.");
		return key;

	}

	/** Destroys the studio's key: its data, wherever a copy is, can no longer be read. Doing it twice is harmless. */
	void destroy ( long studio ) {

		try ( Connection c = keys.getConnection(); PreparedStatement q = c.prepareStatement("delete from studio_keys where studio_id = ?") ) {
			q.setLong(1, studio);
			q.executeUpdate();
		} catch ( SQLException e ) {
			throw new IllegalStateException("Couldn't destroy the studio's key", e);
		}

	}

	private static String label ( long studio ) { return "studio-key:" + studio; }

	/** The operator's own secrets (they belong to no studio), sealed with the master key. */
	byte[] sealOperator ( byte[] plain ) { return seal(master, plain, "operator"); }

	byte[] openOperator ( byte[] sealed ) { return open(master, sealed, "operator"); }

	/**
	 * AES-256-GCM: a format byte, a fresh random nonce, then the encrypted bytes with their tag. about is bound in, so
	 * a sealed value moved to another studio or document fails to open instead of being read as that one.
	 */
	static byte[] seal ( SecretKey key, byte[] plain, String about ) {

		try {
			byte[] nonce = new byte[NONCE];
			RANDOM.nextBytes(nonce);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
			cipher.updateAAD(about.getBytes(StandardCharsets.UTF_8));
			byte[] sealed = cipher.doFinal(plain);
			return ByteBuffer.allocate(1 + NONCE + sealed.length).put(FORMAT).put(nonce).put(sealed).array();
		} catch ( GeneralSecurityException e ) {
			throw new IllegalStateException("AES-GCM is part of every Java runtime", e);
		}

	}

	/** The plain bytes of a sealed value; refused when the key, about or any byte doesn't match. */
	static byte[] open ( SecretKey key, byte[] sealed, String about ) {

		if ( sealed == null || sealed.length < 1 + NONCE + TAG_BITS / 8 || sealed[0] != FORMAT ) throw new IllegalStateException("Not a sealed value.");
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, 1, NONCE));
			cipher.updateAAD(about.getBytes(StandardCharsets.UTF_8));
			return cipher.doFinal(sealed, 1 + NONCE, sealed.length - 1 - NONCE);
		} catch ( GeneralSecurityException e ) {
			throw new IllegalStateException("A sealed value couldn't be opened (wrong key, or it was changed).", e);
		}

	}

}
