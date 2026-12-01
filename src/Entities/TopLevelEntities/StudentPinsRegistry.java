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
 * name and birthday can't open their inbox or audition notes at the kiosk. The studio hands out a starting PIN; the
 * first time the student signs in with it, the kiosk asks them to choose their own (choose()), and easy ones are refused.
 */
public class StudentPinsRegistry extends SimpleRegistry {

	public static final Core.Utilities.EntityField[] ENTITY_FIELDS = { STUDENT, PIN_HASH, PIN_STARTER };

	private static final SecureRandom RANDOM = new SecureRandom();

	public StudentPinsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.studentPins(), ENTITY_FIELDS, "PIN-%05d");

	}

	private String rowFor ( String studentID ) {

		return getOrderedIDs().stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT))).findFirst().orElse(null);

	}

	public boolean hasPin ( String studentID ) { return rowFor(studentID) != null; }

	/** Sets (or replaces) a student's starting PIN, from the studio; it must be exactly 4 digits. */
	public void setPin ( String studentID, String pin ) throws Exception { save(studentID, pin, true); }

	private void save ( String studentID, String pin, boolean starter ) throws Exception {

		if ( pin == null || !pin.strip().matches("\\d{4}") ) throw new FieldWarning("PIN", "Enter exactly 4 digits.");
		String row = rowFor(studentID);
		if ( row != null ) {
			changeRegisterValue(row, PIN_HASH, Passwords.hash(pin.strip()), true);
			changeRegisterValue(row, PIN_STARTER, String.valueOf(starter), true);
			save();
		} else {
			Map<Core.Utilities.EntityField, String> entry = new HashMap<>();
			entry.put(STUDENT, studentID);
			entry.put(PIN_HASH, Passwords.hash(pin.strip()));
			entry.put(PIN_STARTER, String.valueOf(starter));
			createNewEntry(entry);
		}

	}

	/** True while the student still has the studio's starting PIN. */
	public boolean isStarter ( String studentID ) {

		String row = rowFor(studentID);
		return row != null && !"false".equals(String.valueOf((Object) getFieldValue(row, PIN_STARTER)));

	}

	/**
	 * The student's own PIN, replacing the starting one. Refused when it's easy to guess: one digit repeated, a run
	 * (1234, 4321), their birth year or birthday, or the PIN they have now. birthday may be null.
	 */
	public void choose ( String studentID, String pin, java.time.LocalDate birthday ) throws Exception {

		if ( pin == null || !pin.strip().matches("\\d{4}") ) throw new FieldWarning("PIN", "Choose exactly 4 digits.");
		String p = pin.strip();
		boolean run = true, runDown = true;
		for ( int i = 1; i < 4; i++ ) {
			run &= p.charAt(i) - p.charAt(i - 1) == 1;
			runDown &= p.charAt(i - 1) - p.charAt(i) == 1;
		}
		java.util.List<String> dates = birthday == null ? java.util.List.of() : java.util.List.of(String.valueOf(birthday.getYear()), // a list: 02/02 is the same both ways
			   String.format("%02d%02d", birthday.getMonthValue(), birthday.getDayOfMonth()), String.format("%02d%02d", birthday.getDayOfMonth(), birthday.getMonthValue()));
		if ( p.chars().distinct().count() == 1 || run || runDown || dates.contains(p) ) throw new FieldWarning("PIN", "That PIN is too easy to guess. Choose another.");
		if ( matches(studentID, p) ) throw new FieldWarning("PIN", "Choose a PIN different from the one you were given.");
		save(studentID, p, false);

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
