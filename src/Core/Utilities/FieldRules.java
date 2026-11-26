package Core.Utilities;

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

	/** Both times of a typed range ("4:30 - 6 PM"), or null when either can't be read. */
	public static String[] timeRange ( String text ) {

		String[] times = Core.Utilities.Chronos.splitTimeRange(text);
		if ( times == null ) return null;
		try {
			Core.Utilities.Chronos.getStandardizedTime(times[0]);
			Core.Utilities.Chronos.getStandardizedTime(times[1]);
			return times;
		} catch ( Core.Utilities.AppWarning e ) {
			return null;
		}

	}

	public static String fullName ( String studentKey ) {

		String[] parts = studentKey.split(" ");

		return parts[0] + " " + parts[1];

	}

	public static String birthDate ( String studentKey ) {

		return studentKey.split(" ")[2];

	}

}
