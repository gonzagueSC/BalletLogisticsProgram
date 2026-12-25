package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Core.Utilities.DataPoint;
import Core.Utilities.Globals;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * One day of attendance, stored as its own JSON file in that month's folder (see FilePaths.attendanceFile).
 * Each record: ID = student ID, NAME = class, START_TIME = check-in, END_TIME = check-out (empty while in class).
 * The static methods work across days; every call opens the file for the date it needs, so midnight is handled.
 */
public class AttendanceRegistry extends SimpleRegistry {

	protected static final String format = "ATT-%04d";

	public static final EntityField[] ENTITY_FIELDS = { ID, NAME, START_TIME, END_TIME, LATE, LEFT_EARLY, OBSERVED };

	public static final int AUTO_CHECKOUT_MINUTES = 90;
	public static final String OPEN_PRACTICE = "Open Practice";

	public AttendanceRegistry ( LocalDate date ) throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.attendanceFile(date), ENTITY_FIELDS, format);

	}

	/** A finished or open visit, read back from a day file; in and out follow a late or left-early time, and marks holds "Late", "Left early" and "In observation". */
	public record Visit( LocalDate date, String studentID, String className, LocalTime in, LocalTime out, List<String> marks ) {

		public int minutes () { return out == null ? 0 : (int) Math.max(0, Duration.between(in, out).toMinutes()); }

	}

	// ---------- writes ----------

	public static void checkIn ( String studentID, String className ) throws Exception { checkIn(studentID, className, Core.Utilities.Chronos.now()); }

	/** A check-in at a given moment: a kiosk that was offline sends its check-ins with the time they really happened. */
	public static void checkIn ( String studentID, String className, java.time.LocalDateTime at ) throws Exception {

		Map<EntityField, String> visit = new HashMap<>();
		visit.put(ID, studentID);
		visit.put(NAME, className);
		visit.put(START_TIME, Chronos.standardizeTime(at.toLocalTime()));
		new AttendanceRegistry(at.toLocalDate()).createNewEntry(visit);
		if ( !OPEN_PRACTICE.equals(className) ) EntityMapper.get(TuitionEntriesRegistry.class).chargeClass(studentID, className, at.toLocalDate());

	}

	/** A teacher's roll call: the student was in the class that day, start to end (no kiosk), and the class is charged as a check-in is. */
	public static void markPresent ( String studentID, String className, LocalDate day, LocalTime start, LocalTime end ) throws Exception {

		Map<EntityField, String> visit = new HashMap<>();
		visit.put(ID, studentID);
		visit.put(NAME, className);
		visit.put(START_TIME, Chronos.standardizeTime(start));
		visit.put(END_TIME, Chronos.standardizeTime(end));
		new AttendanceRegistry(day).createNewEntry(visit);
		EntityMapper.get(TuitionEntriesRegistry.class).chargeClass(studentID, className, day);

	}

	/** Takes back the student's visits to that class that day (marked by mistake); true when there was one. */
	public static boolean unmark ( String studentID, String className, LocalDate day ) throws Exception {

		if ( !Core.Databases.Studio.data().exists(FilePaths.attendanceFile(day)) ) return false;
		AttendanceRegistry d = new AttendanceRegistry(day);
		boolean any = false;
		for ( String key : new ArrayList<>(d.getOrderedIDs()) )
			if ( studentID.equals(d.getFieldValue(key, ID)) && className.equals(d.getFieldValue(key, NAME)) ) {
				d.deleteRegister(key);
				any = true;
			}
		return any;

	}

	/** Sets a roll call mark (LATE, LEFT_EARLY or OBSERVED) on the student's visits to that class that day; null clears it. The check-in and check-out times stay as they were. */
	public static void mark ( String studentID, String className, LocalDate day, EntityField mark, String value ) throws Exception {

		AttendanceRegistry d = new AttendanceRegistry(day);
		for ( String key : d.getOrderedIDs() )
			if ( studentID.equals(d.getFieldValue(key, ID)) && className.equals(d.getFieldValue(key, NAME)) ) d.changeRegisterValue(key, mark, value, false);

	}

	/** The time a late or left-early mark holds, or null (not marked, or marked outside the class). */
	private LocalTime markedTime ( String key, EntityField mark ) throws AppWarning {

		String value = getFieldValue(key, mark);
		return value == null || value.equals("yes") ? null : Chronos.getStandardizedTime(value);

	}

	public static void checkOut ( String studentID ) throws Exception { checkOut(studentID, Core.Utilities.Chronos.now()); }

	public static void checkOut ( String studentID, java.time.LocalDateTime at ) throws Exception {

		AttendanceRegistry day = new AttendanceRegistry(at.toLocalDate());
		for ( String key : day.openVisitIDs(studentID) )
			day.changeRegisterValue(key, END_TIME, Chronos.standardizeTime(at.toLocalTime()), false);

	}

	public static boolean isStudentIn ( String studentID ) throws Exception {

		return Core.Databases.Studio.data().exists(FilePaths.attendanceFile(Core.Utilities.Chronos.today()))
			   && !new AttendanceRegistry(Core.Utilities.Chronos.today()).openVisitIDs(studentID).isEmpty();

	}

	/** Closes visits left open on earlier days at check-in + 90 minutes (run at startup). */
	public static void autoCheckOut () throws Exception {

		for ( LocalDate date : savedDays() ) {

			if ( !date.isBefore(Core.Utilities.Chronos.today()) ) continue;

			AttendanceRegistry day = new AttendanceRegistry(date);
			for ( String key : day.openVisitIDs(null) ) {

				LocalTime in = day.getFieldValue(key, START_TIME);
				LocalTime out = in.plusMinutes(AUTO_CHECKOUT_MINUTES);
				if ( out.isBefore(in) ) out = LocalTime.of(23, 59, 59); // don't wrap past midnight
				day.changeRegisterValue(key, END_TIME, Chronos.standardizeTime(out), false);

			}

		}

	}

	private List<String> openVisitIDs ( String studentID ) throws AppWarning {

		List<String> open = new ArrayList<>();
		for ( String key : getOrderedIDs() ) {
			if ( getFieldValue(key, END_TIME) != null || markedTime(key, LEFT_EARLY) != null ) continue;
			if ( studentID == null || studentID.equals(getFieldValue(key, ID)) ) open.add(key);
		}
		return open;

	}

	// ---------- reads ----------

	/** Dates that have an attendance file, oldest first. */
	public static List<LocalDate> savedDays () {

		List<LocalDate> days = new ArrayList<>();
		var data = Core.Databases.Studio.data();
		for ( File month : data.children(FilePaths.attendanceFolder()) ) {
			if ( !data.isFolder(month) ) continue;
			for ( File file : data.children(month) ) {
				String name = file.getName();
				if ( !name.startsWith(FilePaths.ATTENDANCE_PREFIX) ) continue;
				try {
					days.add(LocalDate.parse(name.substring(FilePaths.ATTENDANCE_PREFIX.length())));
				} catch ( Exception _ ) { } // not an attendance day file
			}
		}

		days.sort(null);
		return days;

	}

	/** Visits between two dates (inclusive), for one student or for everyone when studentID is null. */
	public static List<Visit> visits ( LocalDate start, LocalDate end, String studentID ) throws Exception {

		List<Visit> visits = new ArrayList<>();

		for ( LocalDate date : savedDays() ) {

			if ( date.isBefore(start) || date.isAfter(end) ) continue;

			AttendanceRegistry day = new AttendanceRegistry(date);
			for ( String key : day.getOrderedIDs() ) {
				String student = day.getFieldValue(key, ID);
				if ( studentID != null && !studentID.equals(student) ) continue;
				LocalTime in = day.getFieldValue(key, START_TIME), out = day.getFieldValue(key, END_TIME), late = day.markedTime(key, LATE), left = day.markedTime(key, LEFT_EARLY);
				List<String> marks = new ArrayList<>();
				if ( day.getFieldValue(key, LATE) != null ) marks.add("Late");
				if ( day.getFieldValue(key, LEFT_EARLY) != null ) marks.add("Left early");
				if ( day.getFieldValue(key, OBSERVED) != null ) marks.add("In observation");
				visits.add(new Visit(date, student, day.getFieldValue(key, NAME), late != null && late.isAfter(in) ? late : in,
					   left != null && (out == null || left.isBefore(out)) ? left : out, marks));
			}

		}

		return visits;

	}

	/** The student's visits as log lines, in the same format the student log used for attendance. */
	public static String[] getAttendanceRecords ( String studentID ) throws Exception {

		return visits(LocalDate.MIN, LocalDate.MAX, studentID).stream().map(v -> v.out() == null
			   ? String.format(Globals.AttendanceEnteredFormat, v.date(), Chronos.standardizeTime(v.in()), v.className())
			   : String.format(Globals.AttendanceExitFormat, v.date(), Chronos.standardizeTime(v.in()),
			   Chronos.standardizeTime(v.out()), v.className())).toArray(String[]::new);

	}

	/** Hours of finished visits between two dates (inclusive). Visits still open count as 0. */
	public static double getHoursOverRange ( LocalDate start, LocalDate end, String studentID ) throws Exception {

		return visits(start, end, studentID).stream().mapToInt(Visit::minutes).sum() / 60.0;

	}

	/**
	 * Classes taken versus classes required (level's classes per week × weeks in range), as a percentage.
	 * Days after a status change containing "Injured" or "Out" (until the next status change) don't count.
	 */
	public static double getComplianceScoreOverRange ( LocalDate start, LocalDate end, String studentID ) throws Exception {

		return getComplianceScoreOverRange(start, end, studentID, visits(start, end, studentID));

	}

	/** As above, from visits already read (any that fall outside the dates or belong to others are ignored), for many students at once. */
	public static double getComplianceScoreOverRange ( LocalDate start, LocalDate end, String studentID, List<Visit> read ) throws Exception {

		double[] rt = requiredAndTaken(start, end, studentID, read);
		return rt[0] <= 0 ? 100.0 : rt[1] / rt[0] * 100;

	}

	/**
	 * Classes the student's level required but they didn't take inside [start, end], week by week (extra classes one week
	 * don't make up another), leaving out days after today and days away (leave, excused). From visits already read.
	 */
	public static double missedOverRange ( LocalDate start, LocalDate end, String studentID, List<Visit> read ) throws Exception {

		LocalDate last = end.isAfter(Core.Utilities.Chronos.today()) ? Core.Utilities.Chronos.today() : end;
		double missed = 0;
		for ( LocalDate from = start; !from.isAfter(last); ) {
			LocalDate to = from.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
			if ( to.isAfter(last) ) to = last;
			double[] rt = requiredAndTaken(from, to, studentID, read);
			missed += Math.max(0, rt[0] - rt[1]);
			from = to.plusDays(1);
		}
		return missed;

	}

	/**
	 * {classes required, classes taken} inside [start, end]: required by the level per week, over the days the student
	 * belonged to the studio (from the day they joined) and wasn't away.
	 */
	private static double[] requiredAndTaken ( LocalDate start, LocalDate end, String studentID, List<Visit> read ) throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		String level = students.getFieldValue(studentID, LEVEL);
		double classesPerWeek = level == null || !levels.getAllLevelNames().contains(level) ? 0 : levels.getRequiredClasses(level); // no level, nothing required

		var student = students.getStudent(studentID);
		LocalDate joined = joined(student.getFieldValue(DATE_JOINED)), from = joined != null && joined.isAfter(start) ? joined : start;
		long classesTaken = read.stream().filter(v -> studentID.equals(v.studentID()) && !v.date().isBefore(from) && !v.date().isAfter(end) && !OPEN_PRACTICE.equals(v.className())).count();
		if ( from.isAfter(end) ) return new double[]{ 0, classesTaken };
		long days = ChronoUnit.DAYS.between(from, end) + 1 - daysAway(from, end, student.getAllRecords(), excusedRanges(studentID));
		return new double[]{ days / 7.0 * classesPerWeek, classesTaken };

	}

	/** The saved join date, or null when it's missing or unreadable (then every day counts, as before). */
	private static LocalDate joined ( Object saved ) {

		try {
			return saved == null || String.valueOf(saved).isBlank() ? null : LocalDate.parse(String.valueOf(saved));
		} catch ( RuntimeException unreadable ) {
			return null;
		}

	}

	/** Excused absences (web only): the student's approved date ranges, each {first day, last day}. Unset on the desktop. */
	public interface Excused { List<LocalDate[]> ranges ( String studentID ) throws Exception; }

	public static volatile Excused excused;

	/**
	 * Days inside [start, end] the student wasn't expected in class: on medical leave (or the old "Injured"/"Out"
	 * statuses), from the status-change log lines, or inside an excused absence. A day in both counts once.
	 */
	static long daysAway ( LocalDate start, LocalDate end, String[] studentLog, List<LocalDate[]> excusedRanges ) {

		java.util.BitSet away = new java.util.BitSet();
		String marker = ": Status Changed to ";
		LocalDate awaySince = null;

		for ( String line : studentLog ) {

			if ( !line.startsWith(Globals.PROFILEDATA + " ") || !line.contains(marker) ) continue;

			LocalDate date = LocalDate.parse(line.substring(Globals.PROFILEDATA.length() + 1, line.indexOf(marker)));
			String status = line.substring(line.indexOf(marker) + marker.length());
			boolean nowAway = status.strip().equalsIgnoreCase(Globals.MEDICAL_LEAVE) || status.contains("Injured") || status.contains("Out");

			if ( nowAway && awaySince == null ) awaySince = date;
			if ( !nowAway && awaySince != null ) {
				mark(away, awaySince, date, start, end);
				awaySince = null;
			}

		}

		if ( awaySince != null ) mark(away, awaySince, end.plusDays(1), start, end);
		for ( LocalDate[] r : excusedRanges ) mark(away, r[0], r[1].plusDays(1), start, end);
		return away.cardinality();

	}

	/** Marks the days of [from, to) that fall inside [start, end], as offsets from start. */
	private static void mark ( java.util.BitSet days, LocalDate from, LocalDate to, LocalDate start, LocalDate end ) {

		LocalDate a = from.isAfter(start) ? from : start;
		LocalDate b = to.isBefore(end.plusDays(1)) ? to : end.plusDays(1);
		if ( a.isBefore(b) ) days.set((int) ChronoUnit.DAYS.between(start, a), (int) ChronoUnit.DAYS.between(start, b));

	}

	/** Whether the student isn't expected in class that day: on medical leave, or inside an excused absence. */
	public static boolean away ( String studentID, LocalDate day ) throws Exception {

		return daysAway(day, day, EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID).getAllRecords(), excusedRanges(studentID)) > 0;

	}

	private static List<LocalDate[]> excusedRanges ( String studentID ) throws Exception {

		Excused hook = excused;
		return hook == null ? List.of() : hook.ranges(studentID);

	}

	// ---------- graph data (AdminAttendanceDataView) ----------

	private static LocalDate dateOf ( String date ) throws Exception { return Chronos.isValidDateTime(date).toLocalDate(); }

	public static DataPoint[] getYearData ( String date, String ID ) throws Exception {

		LocalDate current = dateOf(date).with(TemporalAdjusters.firstDayOfYear());
		DataPoint[] yearData = new DataPoint[12];

		for ( int i = 0; i < yearData.length; i++ ) {
			double hours = getHoursOverRange(current, current.with(TemporalAdjusters.lastDayOfMonth()), ID);
			yearData[i] = new DataPoint(Globals.Months[i].substring(0, 3), hours, String.format("%.0f Hours", hours));
			current = current.plusMonths(1);
		}

		return yearData;

	}

	public static double getYearComplianceScore ( String date, String ID ) throws Exception {

		LocalDate day = dateOf(date);
		return round(getComplianceScoreOverRange(day.with(TemporalAdjusters.firstDayOfYear()),
			   day.with(TemporalAdjusters.lastDayOfYear()), ID));

	}

	public static DataPoint[] getMonthData ( String date, String ID ) throws Exception {

		LocalDate firstDayOfMonth = dateOf(date).with(TemporalAdjusters.firstDayOfMonth());
		LocalDate lastDayOfMonth = firstDayOfMonth.with(TemporalAdjusters.lastDayOfMonth());

		int weeks = 1;
		for ( LocalDate d = firstDayOfMonth; !d.isAfter(lastDayOfMonth); d = d.plusWeeks(1) ) weeks++;

		DataPoint[] monthData = new DataPoint[weeks];
		LocalDate current = firstDayOfMonth;

		for ( int i = 0; i < monthData.length; i++ ) {
			LocalDate startOfWeek = current.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			LocalDate endOfWeek = current.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
			double hours = getHoursOverRange(startOfWeek, endOfWeek, ID);
			monthData[i] = new DataPoint("Week " + (i + 1), hours,
				   String.format("%.0f Hours", hours) + "\n" + startOfWeek.toString().substring(5) + " - " + endOfWeek.toString().substring(5));
			current = current.plusWeeks(1);
		}

		return monthData;

	}

	public static double getMonthComplianceScore ( String date, String ID ) throws Exception {

		LocalDate day = dateOf(date);
		return round(getComplianceScoreOverRange(day.with(TemporalAdjusters.firstDayOfMonth()),
			   day.with(TemporalAdjusters.lastDayOfMonth()), ID));

	}

	public static DataPoint[] getWeekData ( String date, String ID ) throws Exception {

		LocalDate current = dateOf(date).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		DataPoint[] weekData = new DataPoint[7];

		for ( int i = 0; i < weekData.length; i++ ) {
			double hours = getHoursOverRange(current, current, ID);
			weekData[i] = new DataPoint(Globals.DaysOfTheWeek[i], hours, String.format("%.0f Hours", hours) + "\n" + current);
			current = current.plusDays(1);
		}

		return weekData;

	}

	public static double getWeekComplianceScore ( String date, String ID ) throws Exception {

		LocalDate day = dateOf(date);
		return round(getComplianceScoreOverRange(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
			   day.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)), ID));

	}

	private static double round ( double score ) { return Math.round(score * 100) / 100.0; }

}
