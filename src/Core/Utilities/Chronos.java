package Core.Utilities;

import java.time.format.DateTimeParseException;

import java.util.Locale;
import java.util.List;
import java.util.Arrays;
import java.time.temporal.ChronoField;
import java.time.format.ResolverStyle;
import java.time.format.DateTimeFormatterBuilder;
import util.Globals;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

public class Chronos {
	
	public static final String DateFormat = "yyyy-MM-dd";
	public static String TimeFormat = "HH:mm:ss";
	public static final DateTimeFormatter standardizedDate = DateTimeFormatter.ofPattern(DateFormat);
	public static DateTimeFormatter standardizedTime = DateTimeFormatter.ofPattern(TimeFormat);
	
	public static LocalDate getStandardizedDate ( String date ) throws AppWarning {
		
		for ( String format : InputValidator.allDateFormats ) {
			
			DateTimeFormatter dateParser = DateTimeFormatter.ofPattern(format);
			
			try {
				
				return LocalDate.parse(date, dateParser);
				
			} catch ( Exception _ ) {
			
			}
			
		}
		
		throw new AppWarning("Date is un-parseable");
		
	}
	
	public static LocalTime getStandardizedTime ( String date ) throws AppWarning {
		
		for ( String format : InputValidator.allTimeFormats ) {
			
			DateTimeFormatter dateParser = DateTimeFormatter.ofPattern(format);
			
			try {
				
				return LocalTime.parse(date, dateParser);
				
			} catch ( Exception _ ) {
			
			}
			
		}
		
		throw new AppWarning("Time is un-parseable");
		
	}
	
	/**
	 *
	 * @param chrono time that you input to get a LocalDateTime
	 * @return A generalized Temporal Object that can handle either times, dates, or a combination of both, using
	 * LocalDateTime, but only to be used for quick use, as times will be set to the current day, and dates to the start of
	 * the day.
	 */
	public static LocalDateTime getStandardizedChrono(String chrono) throws AppWarning {
		try {
			return LocalDateTime.parse(chrono);
		} catch (Exception _) {}
		
		try {
			LocalDate date = getStandardizedDate(chrono);
			return date.atStartOfDay();
		} catch (Exception _) {}
		
		try {
			LocalTime time = getStandardizedTime(chrono);
			return time.atDate(LocalDate.now());
		} catch (Exception _) {}
		
		throw new AppWarning("Input could not be converted to a valid Chrono: " + chrono);
	}
	
	@SuppressWarnings("unused")
	public static String standardizeDate ( LocalDate date ) {
		
		return date.format(standardizedDate);
		
	}
	
	@SuppressWarnings("unused")
	public static String standardizeTime ( LocalTime time ) {
		
		return time.format(standardizedTime);
		
	}
	
	/**
	 Returns 1 if time1 comes before time2, 0 if they are the same, and -1 if time1 is after time2
	 **/
	public static int compareChrono(String chrono1, String chrono2) throws AppWarning {
		LocalDateTime dateTime1 = getStandardizedChrono(chrono1);
		LocalDateTime dateTime2 = getStandardizedChrono(chrono2);
		
		return compareChrono(dateTime1, dateTime2);
	}
	
	public static int compareChrono(LocalDateTime chrono1, LocalDateTime chrono2) throws AppWarning {
		
		if (chrono1.isBefore(chrono2)) {
			return 1;
		} else if (chrono1.isAfter(chrono2)) {
			return -1;
		} else {
			return 0;
		}
	}
	
	public static boolean isBetween(String startDate, String endDate, String date) throws AppWarning {
		
		return compareChrono(startDate, date) == 1 && compareChrono(date, endDate) == 1 || compareChrono(startDate,
			   date) == 0 || compareChrono(date, endDate) == 0;
		
	}
	
	public static boolean isBetween(LocalDate startDate, LocalDate endDate, LocalDate date) throws AppWarning {
		
		LocalDateTime dateTime1 = startDate.atStartOfDay();
		LocalDateTime dateTime2 = endDate.atStartOfDay();
		LocalDateTime dateTarget = date.atStartOfDay();
		
		return compareChrono(dateTime1, dateTarget) == 1 && compareChrono(dateTarget, dateTime2) == 1 || compareChrono(dateTime1,
			   dateTarget) == 0 || compareChrono(dateTarget, dateTime2) == 0;
		
	}
	
	public static DayOfWeek getDayOfWeek(String date) throws AppWarning {
		
		return getDayOfWeek(getStandardizedDate(date));
		
	}
	
	public static DayOfWeek getDayOfWeek(LocalDate date) throws AppWarning {
		
		return date.getDayOfWeek();
		
	}
	
	public static boolean isSameDay(String date1, String date2) throws AppWarning {
		
		return compareChrono(date1, date2) == 0;
		
	}
	
	public static boolean isSameDayOfWeek(String date1, String date2) throws AppWarning {
		
		return getDayOfWeek(date1) == getDayOfWeek(date2);
		
	}
	
	public static boolean isSameDayOfWeek(LocalDate date1, LocalDate date2) throws AppWarning {
		
		return getDayOfWeek(date1) == getDayOfWeek(date2);
		
	}
	
	public static boolean isPastDate(String date) throws AppWarning {
		
		return isPastDate(getStandardizedDate(date));
		
	}
	
	public static boolean isPastDate(LocalDate date) throws AppWarning {
		
		return date.isBefore(LocalDate.now());
		
	}
	
	public static int unitsBetween(String startTime, String endTime, String units) throws Exception {
		
		if (!units.equals(Globals.MINUTES) && !units.equals(Globals.HOURS) && !units.equals(Globals.DAYS)) {
			
			return -1;
			
		}
		
		LocalDateTime start = Chronos.getStandardizedChrono(startTime);
		LocalDateTime end = Chronos.getStandardizedChrono(endTime);
		
		return unitsBetween(start, end, units);
		
	}
	
	public static int unitsBetween(LocalDateTime startTime, LocalDateTime endTime, String units) throws Exception {
		
		long time = switch (units) {
			
			case Globals.MINUTES -> ChronoUnit.MINUTES.between(startTime, endTime);
			case Globals.HOURS -> Math.round(ChronoUnit.MINUTES.between(startTime, endTime) / 60.0);
			case Globals.DAYS -> Math.round(ChronoUnit.HOURS.between(startTime, endTime) / 24.0);
			default -> throw new IllegalArgumentException("Unexpected value: " + units);
			
		};
		
		return Math.round(time);
		
	}
	
	/** Monday of the week a date (yyyy-MM-dd) falls in. */
	public static String mondayOf ( String date ) {
		
		return LocalDate.parse(date).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
		
	}
	
	/** The seven dates Monday..Sunday of a date's week. */
	public static String[] weekDatesOf ( String date ) {
		
		LocalDate monday = LocalDate.parse(mondayOf(date));
		String[] dates = new String[7];
		for ( int i = 0; i < 7; i++ ) dates[i] = monday.plusDays(i).toString();
		return dates;
		
	}
	
	/** Monday of the week that is `weeks` weeks away from a date's week. */
	public static String shiftWeek ( String date, int weeks ) {
		
		return LocalDate.parse(mondayOf(date)).plusWeeks(weeks).toString();
		
	}
	
	/** Parses a stored time, or midnight when there is none. */
	public static LocalTime getStandardizedTimeOrNull ( String time ) {
		
		try {
			return time == null ? LocalTime.MIDNIGHT : getStandardizedTime(time);
		} catch ( AppWarning e ) {
			return LocalTime.MIDNIGHT;
		}
		
	}
	
	// Lenient parsers moved from the old DatabaseCore; they accept the many formats users type.
	public static LocalDate isValidDate(String dateString) throws Exception {

		final List<String> DATE_PATTERNS = Arrays.asList("MM/dd/yyyy", // 11/26/2025
				"M/d/yyyy", // 1/1/2025
				"MM-dd-yyyy", // 11-26-2025
				"yyyy-MM-dd", // 2025-11-26 (ISO Standard)
				"MMM dd, yyyy", // Nov 26, 2025
				"MMMM dd, yyyy", // November 26, 2025
				"M/d/yy", // 1/1/25 (Two-digit year)
				"dd-MMM-yyyy" // 26-Nov-2025 (European style)
		);

		if (dateString == null || dateString.trim().isEmpty()) {

			return null;

		}

		// Clean up the string to handle common small mistakes (like multiple spaces)
		String cleanedDateString = dateString.trim().replaceAll("\\s+", " ");

		for (String pattern : DATE_PATTERNS) {

			try {

				// 1. Create the formatter for the specific pattern
				DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);

				// 2. Attempt to parse the cleaned string
				return LocalDate.parse(cleanedDateString, formatter);

			} catch (Exception e) {

				// Ignore the ParseException for this pattern and try the next one
				continue;

			}

		}

		throw new Exception("Date Incorrectly Formatted");

	}

	public static LocalTime isValidTime(String dateString) throws Exception {

		final List<String> DATE_PATTERNS = Arrays.asList("h:mma", // 1:30PM
				"hh:mm a", // 01:30 PM
				"HH:mm", // 13:30
				"hh:mma", // 01:30PM
				"HH:mm:ss", "h:mma", "h:mm a" // 1:30 PM
		);

		if (dateString == null || dateString.trim().isEmpty()) {

			return null;

		}

		// Clean up the string to handle common small mistakes (like multiple spaces)
		String cleanedDateString = dateString.trim().replaceAll("\\s+", " ");
		cleanedDateString.toUpperCase();

		for (String pattern : DATE_PATTERNS) {

			try {

				// 1. Create the formatter for the specific pattern
				DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);

				// 2. Attempt to parse the cleaned string
				return LocalTime.parse(cleanedDateString, formatter);

			} catch (Exception e) {

				// Ignore the ParseException for this pattern and try the next one
				continue;

			}

		}

		throw new Exception("Date Incorrectly Formatted");

	}

	public static LocalDateTime isValidDateTime(String dateTimeString) throws Exception {

		final List<String> DATETIME_PATTERNS = Arrays.asList(
				// U.S. / Standard Formats
				"MM/dd/yyyy h:mm a", // 11/26/2025 7:30 PM
				"M/d/yyyy H:mm", // 1/1/2025 19:30 (24-hour)
				"MM-dd-yyyy hh:mm a", // 11-26-2025 07:30 PM
				"yyyy-MM-dd hh:mm a", "yyyy-MM-dd h:mm a", "yyyy-MM-dd H:mm a",

				// ISO / 24-Hour Formats
				"yyyy-MM-dd HH:mm:ss", // 2025-11-26 19:30:00 (Full ISO)
				"yyyy-MM-dd HH:mm", // 2025-11-26 19:30 (Partial ISO)

				// Long Formats
				"MMM dd, yyyy h:mm a", // Nov 26, 2025 7:30 PM
				"MMMM dd, yyyy h:mm a", // November 26, 2025 7:30 PM
				"dd-MMM-yyyy HH:mm", // 26-Nov-2025 19:30 (European/24hr)
				"yyyy-MM-dd'T'hh:mm:ss.SSS", // ISO Standard
				"yyyy-MM-dd'T'hh:mm:ss.SSSSS", "yyyy-MM-dd'T'hh:mm:ss.SSSSSS");

		if (dateTimeString == null || dateTimeString.trim().isEmpty()) {

			return null;

		}

		try {

			LocalDate check = Chronos.isValidDate(dateTimeString);
			LocalDateTime val = check.atStartOfDay();
			return val;

		} catch (Exception e) {

		}

		try {

			return LocalDateTime.parse(dateTimeString);

		} catch (Exception e) {

		}

		// 1. Clean up and standardize the input for robustness
		String cleanedDateTimeString = dateTimeString.trim().replaceAll("\\s+", " ").toUpperCase();

		for (String pattern : DATETIME_PATTERNS) {

			try {

				// 2. Create the formatter with specific rules for leniency and
				// internationalization
				DateTimeFormatter formatter = new DateTimeFormatterBuilder().appendPattern(pattern)
						.appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
						// Use ResolverStyle.LENIENT for forgiving parsing (e.g., 2025-02-30 ->
						// 2025-03-02)
						.toFormatter(Locale.US)
						// Locale.US is used to correctly parse English month names (MMM) and AM/PM
						// markers (a)
						.withResolverStyle(ResolverStyle.LENIENT);

				// 3. Attempt to parse the cleaned string
				return LocalDateTime.parse(cleanedDateTimeString, formatter);

			} catch (DateTimeParseException e) {

				// Ignore this pattern's failure and try the next one
				continue;

			}

		}

		// 4. If all patterns fail, throw a specific exception
		throw new DateTimeParseException("Date/Time incorrectly formatted or unparsable.", dateTimeString, 0);

	}

}
