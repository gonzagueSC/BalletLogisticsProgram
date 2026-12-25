package Core.Utilities;

import java.time.LocalTime;

import Core.Utilities.EntityField;


public final class FieldRules {

	private FieldRules () { }

	public static EntityField text ( String label ) {

		return new EntityField(label, String.class);

	}

	public static boolean isFilled ( String text ) {

		return text.split(" ").length > 0 && text.split(" ")[0] != null && !text.split(" ")[0].isBlank();

	}

	public static boolean isSingleWord ( String text ) {

		return isFilled(text) && text.split(" ").length < 2;

	}

	/**
	 * Both times of a typed range ("4:30 - 6 PM"), as stored times (HH:mm:ss), or null when either can't be read.
	 * A start without AM/PM shares the end's ("8 - 9 PM"), and an end without AM/PM that would come before the
	 * start is read as the later one ("5 - 7" is 5 PM to 7 PM).
	 */
	public static String[] timeRange ( String text ) {

		String[] times = Chronos.splitTimeRange(text);
		if ( times == null ) return null;
		try {
			LocalTime start = Chronos.getStandardizedTime(times[0]), end = Chronos.getStandardizedTime(times[1]);
			String amPm = "(?i).*[ap]\\.?\\s*m?\\.?$";
			boolean startSays = times[0].strip().matches(amPm), endSays = times[1].strip().matches(amPm);
			if ( !startSays && endSays ) { // "8 - 9 PM": the start shares the end's AM/PM when that keeps it first
				LocalTime shared = Chronos.getStandardizedTime(times[0] + (end.getHour() < 12 ? " AM" : " PM"));
				if ( shared.isBefore(end) ) start = shared;
			}
			if ( !endSays && end.isBefore(start) && end.getHour() < 12 ) end = end.plusHours(12);
			if ( !end.isAfter(start) ) return null; // "6 - 4:30 PM" or "5 - 5 PM": a class has to end after it starts
			return new String[]{ Chronos.standardizeTime(start), Chronos.standardizeTime(end) };
		} catch ( AppWarning e ) {
			return null;
		}

	}

	/** A student key is "First Last BirthDate ID"; first and last names may be several words ("María José De la Cruz"). */
	public static String fullName ( String studentKey ) {

		String[] parts = studentKey.split(" ");
		return String.join(" ", java.util.Arrays.copyOf(parts, Math.min(parts.length, birthAt(parts))));

	}

	public static String birthDate ( String studentKey ) {

		String[] parts = studentKey.split(" ");
		return parts[birthAt(parts)];

	}

	/** Where the birth date is in a key's words: the first that looks like a date, after at least two words of name. */
	private static int birthAt ( String[] parts ) {

		for ( int i = 2; i < parts.length; i++ ) if ( parts[i].matches("\\d{1,4}[-/]\\d{1,2}[-/]\\d{1,4}") ) return i;
		return 2;

	}

	/** A name as saved: no spaces around it, one between words. */
	public static String name ( String typed ) { return typed.replaceAll("[\\s\\u00A0]+", " ").strip(); }

}
