package Core.Utilities;

import java.time.format.DateTimeParseException;

import java.util.Locale;
import java.util.List;
import java.util.Arrays;
import java.time.temporal.ChronoField;
import java.time.format.ResolverStyle;
import java.time.format.DateTimeFormatterBuilder;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

public class Chronos {
	
	/** The studio's time zone, set by the web server (each studio has its own); unset, the computer's own zone. */
	public interface Zone { java.time.ZoneId get (); }

	public static volatile Zone zone;

	/** The zone "today" and "now" are read in: the current studio's on the web, the computer's on the desktop. */
	public static java.time.ZoneId zone () {

		Zone z = zone;
		java.time.ZoneId id = z == null ? null : z.get();
		return id == null ? java.time.ZoneId.systemDefault() : id;

	}

	/** Today in the studio's time zone; use this, never LocalDate.now(), so a studio elsewhere gets its own date. */
	public static LocalDate today () { return LocalDate.now(zone()); }

	public static LocalDateTime now () { return LocalDateTime.now(zone()); }

	public static LocalTime time () { return LocalTime.now(zone()); }

	public static final String DateFormat = "yyyy-MM-dd";
	public static String TimeFormat = "HH:mm:ss";
	public static final DateTimeFormatter standardizedDate = DateTimeFormatter.ofPattern(DateFormat);
	public static DateTimeFormatter standardizedTime = DateTimeFormatter.ofPattern(TimeFormat);
	
	private static final DateTimeFormatter[] DATE_READERS = Arrays.stream(InputValidator.allDateFormats).map(Chronos::reader).toArray(DateTimeFormatter[]::new);
	private static final DateTimeFormatter[] AM_PM_READERS = Arrays.stream(new String[]{ "h:mma", "h:mm:ssa", "ha" }).map(Chronos::reader).toArray(DateTimeFormatter[]::new);
	private static final DateTimeFormatter[] PLAIN_READERS = Arrays.stream(new String[]{ "H:mm:ss", "H:mm", "HHmm", "H" }).map(Chronos::reader).toArray(DateTimeFormatter[]::new);
	
	/** A trailing time in a date-and-time entry: " 7:30 pm", " 19:30", " 7pm". */
	private static final java.util.regex.Pattern TRAILING_TIME =
		   java.util.regex.Pattern.compile("\\s(\\d{1,2}(?::\\d{2}){0,2}\\s*(?:[ap]\\.?m?\\.?)?)$", java.util.regex.Pattern.CASE_INSENSITIVE);
	
	private static DateTimeFormatter reader ( String pattern ) {
		
		return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.ENGLISH);
		
	}
	
	/** Reads a date typed in any common way: 11/26/2026, 2026-11-26, Nov 26 2026, November 26, 2026... */
	public static LocalDate getStandardizedDate ( String date ) throws AppWarning {
		
		if ( date == null || date.isBlank() ) throw new AppWarning("Enter a date, like 11/26/2026.");
		String cleaned = date.strip().replaceAll("\\s+", " ");
		
		for ( DateTimeFormatter reader : DATE_READERS ) {
			try {
				return LocalDate.parse(cleaned, reader);
			} catch ( DateTimeParseException ignored ) { }
		}
		
		throw new AppWarning("\"" + date.strip() + "\" isn't a date. Try 11/26/2026.");
		
	}
	
	/**
	 * Reads a time typed in 12- or 24-hour form: 1:30 pm, 1:30PM, 1pm, 13:30, 1330.
	 * Without AM/PM, 1:00 to 6:59 counts as afternoon (classes don't run before 7 AM). Stored times keep seconds
	 * (HH:mm:ss), so they are read exactly and never shifted.
	 */
	public static LocalTime getStandardizedTime ( String time ) throws AppWarning {
		
		if ( time == null || time.isBlank() ) throw new AppWarning("Enter a time, like 4:30 PM.");
		String cleaned = time.strip().toUpperCase(Locale.ENGLISH).replace(".", "").replaceAll("\\s+", "")
			   .replaceAll("([AP])$", "$1M"); // "1:30 p.m." and "1:30p" -> "1:30PM"
		boolean amPm = cleaned.endsWith("AM") || cleaned.endsWith("PM");
		
		for ( DateTimeFormatter reader : amPm ? AM_PM_READERS : PLAIN_READERS ) {
			try {
				LocalTime read = LocalTime.parse(cleaned, reader);
				boolean typed = !amPm && !cleaned.matches(".*:\\d\\d:\\d\\d");
				return typed && read.getHour() >= 1 && read.getHour() < 7 ? read.plusHours(12) : read;
			} catch ( DateTimeParseException ignored ) { }
		}
		
		throw new AppWarning("\"" + time.strip() + "\" isn't a time. Try 4:30 PM or 16:30.");
		
	}
	
	/** Reads a date followed by a time, each typed any way the two readers above accept: "11/26/2026 7:30pm". */
	public static LocalDateTime getStandardizedDateTime ( String dateTime ) throws AppWarning {
		
		var match = TRAILING_TIME.matcher(dateTime == null ? "" : dateTime.strip());
		if ( !match.find() ) throw new AppWarning("Enter a date and a time, like 11/26/2026 7:30 PM.");
		return getStandardizedDate(dateTime.strip().substring(0, match.start())).atTime(getStandardizedTime(match.group(1)));
		
	}
	
	/** Splits a typed time range ("4:30 - 6pm", "16:30-18:00", "4:30 to 6") into its two times, or null. */
	public static String[] splitTimeRange ( String range ) {
		
		if ( range == null ) return null;
		String[] times = range.strip().split("(?i)\\s*(?:-|\u2013|\u2014|\\bto\\b)\\s*");
		return times.length == 2 && !times[0].isBlank() && !times[1].isBlank() ? times : null;
		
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
	/** Whether day is the birthday of someone born on born; a February 29 birthday is kept on February 28 in other years. */
	public static boolean isBirthday ( LocalDate born, LocalDate day ) {

		if ( born == null || day == null || born.isAfter(day) ) return false;
		if ( born.getMonthValue() == 2 && born.getDayOfMonth() == 29 && !day.isLeapYear() ) return day.getMonthValue() == 2 && day.getDayOfMonth() == 28;
		return born.getMonthValue() == day.getMonthValue() && born.getDayOfMonth() == day.getDayOfMonth();

	}

	/** A saved date of birth (a LocalDate, or its ISO text) as a date; null when missing or unreadable. */
	public static LocalDate birthDate ( Object saved ) {

		if ( saved instanceof LocalDate day ) return day;
		try {
			return saved == null || String.valueOf(saved).isBlank() ? null : LocalDate.parse(String.valueOf(saved).strip());
		} catch ( java.time.format.DateTimeParseException e ) {
			return null;
		}

	}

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
	
	/** The date typed, or null when blank; same formats as getStandardizedDate. */
	public static LocalDate isValidDate ( String dateString ) throws AppWarning {
		
		return dateString == null || dateString.isBlank() ? null : getStandardizedDate(dateString);
		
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
