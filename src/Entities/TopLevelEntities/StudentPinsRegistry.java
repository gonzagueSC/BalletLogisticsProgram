package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.FieldWarning;
import Core.Utilities.FilePaths;
import Core.Utilities.Passwords;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Students' kiosk PINs (4 digits), kept only as password-strength hashes. With a PIN, a classmate who knows a student's
 * name and birthday can't open their inbox or audition notes at the kiosk.
 */
public class StudentPinsRegistry extends SimpleRegistry {

	public static final Core.Utilities.EntityField[] ENTITY_FIELDS = { STUDENT, PIN_HASH };

	private static final SecureRandom RANDOM = new SecureRandom();

	public StudentPinsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.studentPins(), ENTITY_FIELDS, "PIN-%05d");

	}

	private String rowFor ( String studentID ) {

		return getOrderedIDs().stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT))).findFirst().orElse(null);

	}

	public boolean hasPin ( String studentID ) { return rowFor(studentID) != null; }

	/** Sets (or replaces) a student's PIN; it must be exactly 4 digits. */
	public void setPin ( String studentID, String pin ) throws Exception {

		if ( pin == null || !pin.strip().matches("\\d{4}") ) throw new FieldWarning("PIN", "Enter exactly 4 digits.");
		String row = rowFor(studentID);
		if ( row != null ) changeRegisterValue(row, PIN_HASH, Passwords.hash(pin.strip()), false);
		else {
			Map<Core.Utilities.EntityField, String> entry = new HashMap<>();
			entry.put(STUDENT, studentID);
			entry.put(PIN_HASH, Passwords.hash(pin.strip()));
			createNewEntry(entry);
		}

	}

	/** Gives the student a random PIN and returns it (to hand to them); it's kept only as a hash. */
	public String newPin ( String studentID ) throws Exception {

		String pin = String.format("%04d", RANDOM.nextInt(10_000));
		setPin(studentID, pin);
		return pin;

	}

	public boolean matches ( String studentID, String pin ) {

		String row = rowFor(studentID);
		return row != null && pin != null && Passwords.verify(pin.strip(), getFieldValue(row, PIN_HASH));

	}

}
