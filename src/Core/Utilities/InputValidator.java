package Core.Utilities;

import java.util.regex.Pattern;
import java.util.regex.Matcher;
public class InputValidator {
	
	public final static String[] allDateFormats = {
		   Chronos.DateFormat,
		   "MM/dd/yyyy",
		   "M/d/yyyy",
		   "MM-dd-yyyy",
		   "M-d-yyyy",
		   "MM.dd.yyyy",
		   "M.d.yyyy",
		   "MMM d, yyyy",
		   "MMMM d, yyyy",
		   "MMM d yyyy",
		   "MMMM d yyyy",
		   "EEEE, MMMM d yyyy",
		   "MM/dd/yy",
		   "M/d/yy",
		   "yyyy-MM-dd",
		   "yyyy/MM/dd",
		   "yyyy.MM.dd",
		   "yyyyMMdd",
		   "dd/MM/yyyy",
		   "d/M/yyyy",
		   "dd-MM-yyyy",
		   "d-M-yyyy",
		   "dd.MM.yyyy",
		   "d.M.yyyy",
		   "d MMM yyyy",
		   "d MMMM yyyy",
		   "dd/MM/yy",
		   "d/M/yy",
	};

	public final static String[] allTimeFormats = {
		   Chronos.TimeFormat,
		   "HH:mm:ss",
		   "HH:mm",
		   "hh:mm a",
		   "h:mm a",
		   "hh:mm:ss a",
		   "h:mm:ss a",
		   "hh:mma",
		   "h:mma",
		   "H:mm",
		   "H:mm:ss",
		   "HHmm",
		   "hhmm a"
	};
	

	public static boolean isValidPhoneNumber(String phoneNumber) throws Exception {

		final String PhoneNumberRegEx = "^(?:(?:\\+1[\\s-]?)?(?:\\(\\d{3}\\)|\\d{3})[ -.]?\\d{3}[ -.]?\\d{4}|\\d{10}|(?:\\+52[\\s-]?)?\\d{2}[\\s-]?\\d{4}[\\s-]?\\d{4})$";

		if (!phoneNumber.matches(PhoneNumberRegEx) && !phoneNumber.toLowerCase().equals("n/a")) {

			throw new Exception("Please format Phone Number correctly");

		}

		return true;

	}

	public static boolean isValidEmail(String email) throws Exception {

		final String EMAIL_REGEX = "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$";

		final Pattern EMAIL_PATTERN = Pattern.compile(EMAIL_REGEX);

		Matcher matcher = EMAIL_PATTERN.matcher(email);

		if (!matcher.matches() && !email.toLowerCase().equals("n/a")) {

			throw new Exception("Please format Email correctly");

		}

		return true;

	}

}
