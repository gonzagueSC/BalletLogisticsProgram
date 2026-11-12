package SwingCards;

import Core.Utilities.EntityField;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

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

	public static boolean isTimeValid ( String time, String pattern ) {

		if ( time == null ) return false;

		try {

			LocalTime.parse(time.trim(), DateTimeFormatter.ofPattern(pattern));

			return true;

		} catch ( Exception e ) {

			return false;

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
