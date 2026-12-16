package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.FilePaths;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * The kiosks paired with this studio. An admin starts a pairing with a one-time code (8 characters, 15 minutes); the
 * kiosk trades it for its own device key, which it sends with every request. Only hashes of the code and key are kept,
 * so this file never holds anything a kiosk could be impersonated with. A revoked kiosk stops working at once.
 */
public class KioskRegistry extends SimpleRegistry {

	public static final String PAIRING = "Pairing", ACTIVE = "Active", REVOKED = "Revoked";

	public static final Core.Utilities.EntityField[] ENTITY_FIELDS = { NAME, KIOSK_STATUS, KEY_HASH, CODE_HASH, CODE_EXPIRES, LAST_SEEN, DECIDED_BY, DECIDED_ON };

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O or 1/I to misread

	public KioskRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.kioskDevices(), ENTITY_FIELDS, "KIOSK-%04d");

	}

	public String status ( String id ) { return getFieldValue(id, KIOSK_STATUS); }

	public List<String> devices () { return getOrderedIDs().stream().filter(id -> !PAIRING.equals(status(id))).toList(); }

	/** Starts pairing a kiosk called name; returns the one-time code to type on it (shown once, kept only as a hash). */
	public String startPairing ( String name, String admin ) throws Exception {

		StringBuilder code = new StringBuilder();
		for ( int i = 0; i < 8; i++ ) code.append(CODE_LETTERS.charAt(RANDOM.nextInt(CODE_LETTERS.length())));
		Map<Core.Utilities.EntityField, String> kiosk = new HashMap<>();
		kiosk.put(NAME, name == null || name.isBlank() ? "Kiosk" : name.strip());
		kiosk.put(KIOSK_STATUS, PAIRING);
		kiosk.put(CODE_HASH, sha256(code.toString()));
		kiosk.put(CODE_EXPIRES, Core.Utilities.Chronos.now().plusMinutes(15).withNano(0).toString());
		kiosk.put(DECIDED_BY, admin);
		kiosk.put(DECIDED_ON, Core.Utilities.Chronos.now().withNano(0).toString());
		createNewEntry(kiosk);
		return code.toString();

	}

	/** Finishes pairing with the code typed on the kiosk; returns the kiosk's new device key, or null if the code is wrong, used or expired. */
	public synchronized String pair ( String code ) throws Exception {

		if ( code == null ) return null;
		String hash = sha256(code.strip().toUpperCase());
		for ( String id : getOrderedIDs() ) {
			if ( !PAIRING.equals(status(id)) || !MessageDigest.isEqual(hash.getBytes(), String.valueOf((Object) getFieldValue(id, CODE_HASH)).getBytes()) ) continue;
			if ( LocalDateTime.parse(getFieldValue(id, CODE_EXPIRES)).isBefore(Core.Utilities.Chronos.now()) ) return null;
			byte[] bytes = new byte[32];
			RANDOM.nextBytes(bytes);
			String key = id + "." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
			changeRegisterValue(id, KEY_HASH, sha256(key), true);
			changeRegisterValue(id, CODE_HASH, "", true); // the code works once
			changeRegisterValue(id, KIOSK_STATUS, ACTIVE, true);
			changeRegisterValue(id, LAST_SEEN, Core.Utilities.Chronos.now().withNano(0).toString(), false);
			return key;
		}
		return null;

	}

	/** The kiosk this device key belongs to, if it's active; null otherwise. */
	public String kioskFor ( String key ) {

		if ( key == null || !key.contains(".") ) return null;
		String id = key.substring(0, key.indexOf('.'));
		if ( !getOrderedIDs().contains(id) || !ACTIVE.equals(status(id)) ) return null;
		String stored = getFieldValue(id, KEY_HASH);
		return stored != null && MessageDigest.isEqual(sha256(key).getBytes(), stored.getBytes()) ? id : null;

	}

	public void seen ( String id ) throws Exception { changeRegisterValue(id, LAST_SEEN, Core.Utilities.Chronos.now().withNano(0).toString(), false); }

	public void revoke ( String id, String admin ) throws Exception {

		changeRegisterValue(id, KIOSK_STATUS, REVOKED, true);
		changeRegisterValue(id, KEY_HASH, "", true);
		changeRegisterValue(id, DECIDED_BY, admin, false);

	}

	static String sha256 ( String text ) {

		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch ( Exception e ) {
			throw new IllegalStateException(e);
		}

	}

}
