package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.ConflictChecker;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static Core.Utilities.DataConstants.*;

/**
 * One-day exceptions to the weekly classes: a class moved, taught by a substitute, held in another studio or cancelled on
 * one date, and one-off classes held only once. The weekly class itself never changes; these are applied whenever a
 * day's classes are read (SchedulesRegistry.getClassesOn), so the calendars, check-in, conflict checks and printed
 * schedules all follow them. A change is matched to its class by name and date. Students in the class's levels get
 * an inbox notice when a change is made or removed.
 */
public class ClassChangesRegistry extends SimpleRegistry {

	public static final String CHANGED = "Changed", CANCELLED = "Cancelled", ONE_OFF = "One-off";

	public static final EntityField[] ENTITY_FIELDS = { NAME, DATE, CHANGE_KIND, START_TIME, END_TIME, LOCATION, TEACHER, LEVEL, REASON, DECIDED_BY, DECIDED_ON };

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM/dd");

	public ClassChangesRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.classChanges(), ENTITY_FIELDS, "CHANGE-%05d");

	}

	private static SchedulesRegistry classes () { return EntityMapper.get(SchedulesRegistry.class); }

	// ---- reading ----

	/** A field as stored ("2026-12-01", "17:15:00"); getFieldValue would hand dates and times back as objects. */
	public String text ( String id, EntityField field ) {

		Object raw = getMapForID(id).get(field); // read as Object: the registry may hold a LocalDate or LocalTime here
		if ( raw instanceof LocalTime time ) return Chronos.standardizeTime(time);
		return raw == null ? null : String.valueOf(raw);

	}

	public LocalDate date ( String id ) { return LocalDate.parse(text(id, DATE)); }

	public String kind ( String id ) { return text(id, CHANGE_KIND); }

	public List<String> on ( LocalDate date ) { return getOrderedIDs().stream().filter(id -> date(id).equals(date)).toList(); }

	/** Changes and one-offs from today on, soonest first. */
	public List<String> upcoming () {

		return getOrderedIDs().stream().filter(id -> !date(id).isBefore(Core.Utilities.Chronos.today()))
			   .sorted(Comparator.comparing(this::date).thenComparing(id -> Objects.toString(text(id, START_TIME), ""))).toList();

	}

	/** How many upcoming one-day changes a weekly class has, for its row on the Classes screen. */
	public long upcomingFor ( String className ) {

		return upcoming().stream().filter(id -> !ONE_OFF.equals(kind(id)) && className.equals(text(id, NAME))).count();

	}

	/** "Mon 12/01 · Ballet 1 · moved from 5:00 PM, sub: John Doe" for the Changes screen. */
	public String describe ( String id ) {

		String when = weekday(date(id)) + " " + date(id).format(DAY) + " · " + text(id, NAME) + " · ";
		if ( CANCELLED.equals(kind(id)) ) return when + "cancelled";
		String times = span(text(id, START_TIME), text(id, END_TIME));
		if ( ONE_OFF.equals(kind(id)) ) return when + "one-off, " + times + " in " + text(id, LOCATION);
		return when + times + " in " + text(id, LOCATION) + " with " + text(id, TEACHER);

	}

	// ---- applying ----

	/**
	 * The day's classes with its changes applied: moved or substituted classes carry a CHANGE_NOTE, cancelled ones are
	 * left out (or are the only ones returned, when cancelled is true), and one-off classes are added.
	 */
	public List<Map<EntityField, String>> apply ( LocalDate date, List<Map<EntityField, String>> weekly, boolean cancelled ) {

		List<Map<EntityField, String>> held = new ArrayList<>(), dropped = new ArrayList<>();
		List<String> changes = on(date);
		for ( Map<EntityField, String> c : weekly ) {
			String change = changes.stream().filter(id -> !ONE_OFF.equals(kind(id)) && Objects.equals(c.get(NAME), text(id, NAME))).findFirst().orElse(null);
			if ( change == null ) held.add(c);
			else if ( CANCELLED.equals(kind(change)) ) dropped.add(c);
			else {
				Map<EntityField, String> moved = new HashMap<>(c);
				for ( EntityField f : List.of(START_TIME, END_TIME, LOCATION, TEACHER) ) moved.put(f, text(change, f));
				moved.put(CHANGE_NOTE, note(c, moved));
				held.add(moved);
			}
		}
		if ( cancelled ) return dropped;
		for ( String id : changes ) {
			if ( !ONE_OFF.equals(kind(id)) ) continue;
			Map<EntityField, String> once = new HashMap<>();
			for ( EntityField f : List.of(NAME, START_TIME, END_TIME, LOCATION, TEACHER, LEVEL) ) once.put(f, text(id, f));
			once.put(DAYS_OF_THE_WEEK, weekday(date));
			once.put(START_DATE, date.toString());
			once.put(END_DATE, date.toString());
			once.put(CHANGE_NOTE, "one-off");
			held.add(once);
		}
		return held;

	}

	/** "moved from 5:00 PM, sub: John Doe, in Studio B": what differs from the weekly class. */
	private static String note ( Map<EntityField, String> usual, Map<EntityField, String> today ) {

		List<String> parts = new ArrayList<>();
		if ( !same(usual.get(START_TIME), today.get(START_TIME)) ) parts.add("moved from " + SchedulesRegistry.displayTime(usual.get(START_TIME)));
		else if ( !same(usual.get(END_TIME), today.get(END_TIME)) ) parts.add("ends at " + SchedulesRegistry.displayTime(today.get(END_TIME)));
		if ( !Objects.equals(usual.get(TEACHER), today.get(TEACHER)) ) parts.add("sub: " + SchedulesRegistry.showTeachers(today.get(TEACHER)));
		if ( !Objects.equals(usual.get(LOCATION), today.get(LOCATION)) ) parts.add("in " + today.get(LOCATION));
		return String.join(", ", parts);

	}

	private static boolean same ( String a, String b ) {

		try {
			return Chronos.getStandardizedTime(a).equals(Chronos.getStandardizedTime(b));
		} catch ( AppWarning e ) {
			return Objects.equals(a, b);
		}

	}

	// ---- changing ----

	/**
	 * Moves, substitutes, re-rooms or cancels one date of a weekly class, replacing any change already made for that
	 * date. Refuses past dates, days the class doesn't meet, a change that changes nothing, and clashes.
	 */
	public String change ( String className, LocalDate date, boolean cancel, String startTime, String endTime, String studio, String teacher,
	                       String reason, String admin ) throws Exception {

		Map<EntityField, String> usual = weekly(className, date);
		if ( date.isBefore(Core.Utilities.Chronos.today()) ) throw new AppWarning("Pick today or a later date.");
		if ( usual == null ) throw new AppWarning(className + " doesn't meet on " + weekday(date) + " " + date.format(DAY) + ".");
		String existing = changeFor(className, date);

		Map<EntityField, String> record = new HashMap<>();
		record.put(NAME, className);
		record.put(DATE, date.toString());
		record.put(CHANGE_KIND, cancel ? CANCELLED : CHANGED);
		if ( !cancel ) {
			LocalTime start = Chronos.getStandardizedTime(startTime), end = Chronos.getStandardizedTime(endTime);
			if ( !end.isAfter(start) ) throw new AppWarning("The end time must be after the start time.");
			record.put(START_TIME, Chronos.standardizeTime(start));
			record.put(END_TIME, Chronos.standardizeTime(end));
			record.put(LOCATION, studio);
			record.put(TEACHER, teacher);
			if ( note(usual, record).isEmpty() ) throw new AppWarning("That's how " + className + " usually runs, so there's nothing to change.");
			ConflictChecker.checkDay(date, start, end, studio, teacher, className);
		}
		String id = save(record, existing, reason, admin);
		String day = weekday(date) + " " + date.format(DAY);
		notify(usual.get(LEVEL), (cancel ? className + " is cancelled on " + day + "."
			   : "Change for " + day + ": " + className + " is at " + span(record.get(START_TIME), record.get(END_TIME)) + " in " + studio + " with " + SchedulesRegistry.showTeachers(teacher) + ".")
			   + reasonText(reason));
		return id;

	}

	/** A class held once. editing is the one-off being changed, or null. Refuses past dates and clashes. */
	public String oneOff ( String name, LocalDate date, String startTime, String endTime, String studio, String teacher, String levels,
	                       String reason, String admin, String editing ) throws Exception {

		if ( date.isBefore(Core.Utilities.Chronos.today()) ) throw new AppWarning("Pick today or a later date.");
		LocalTime start = Chronos.getStandardizedTime(startTime), end = Chronos.getStandardizedTime(endTime);
		if ( !end.isAfter(start) ) throw new AppWarning("The end time must be after the start time.");
		if ( weekly(name, date) != null && changeFor(name, date) == null )
			throw new AppWarning(name + " already meets that day. Use Change One Day… on it instead.");
		ConflictChecker.checkDay(date, start, end, studio, teacher, editing == null ? null : text(editing, NAME));

		Map<EntityField, String> record = new HashMap<>();
		record.put(NAME, name.strip());
		record.put(DATE, date.toString());
		record.put(CHANGE_KIND, ONE_OFF);
		record.put(START_TIME, Chronos.standardizeTime(start));
		record.put(END_TIME, Chronos.standardizeTime(end));
		record.put(LOCATION, studio);
		record.put(TEACHER, teacher);
		record.put(LEVEL, levels);
		String id = save(record, editing, reason, admin);
		notify(levels, "Extra class on " + weekday(date) + " " + date.format(DAY) + ": " + name.strip() + ", " + span(record.get(START_TIME), record.get(END_TIME))
			   + " in " + studio + " with " + SchedulesRegistry.showTeachers(teacher) + "." + reasonText(reason));
		return id;

	}

	/** Undoes an upcoming change or one-off, telling the same students. Past ones stay as history. */
	public void remove ( String id ) throws Exception {

		ValidateID(id);
		LocalDate date = date(id);
		if ( date.isBefore(Core.Utilities.Chronos.today()) ) throw new AppWarning("That day has passed, so the change stays in the history.");
		String name = text(id, NAME), day = weekday(date) + " " + date.format(DAY);
		boolean once = ONE_OFF.equals(kind(id));
		String levels = once ? text(id, LEVEL) : null;
		deleteRegister(id);
		if ( once ) {
			notify(levels, "The extra class " + name + " on " + day + " is cancelled.");
			return;
		}
		Map<EntityField, String> usual = weekly(name, date);
		if ( usual != null ) notify(usual.get(LEVEL), name + " on " + day + " is back to normal: " + span(usual.get(START_TIME), usual.get(END_TIME))
			   + " in " + usual.get(LOCATION) + " with " + SchedulesRegistry.showTeachers(usual.get(TEACHER)) + ".");

	}

	/** The change already made for this class on this date (not a one-off), or null. */
	public String changeFor ( String className, LocalDate date ) {

		return on(date).stream().filter(id -> !ONE_OFF.equals(kind(id)) && className.equals(text(id, NAME))).findFirst().orElse(null);

	}

	private String save ( Map<EntityField, String> record, String replacing, String reason, String admin ) throws Exception {

		record.put(REASON, reason == null || reason.isBlank() ? null : reason.strip());
		record.put(DECIDED_BY, admin);
		record.put(DECIDED_ON, Core.Utilities.Chronos.now().withNano(0).toString());
		record.values().removeIf(Objects::isNull);
		if ( replacing != null ) deleteRegister(replacing);
		return createNewEntry(record);

	}

	/** The weekly class by that name held on that date, before any change, or null. */
	private static Map<EntityField, String> weekly ( String className, LocalDate date ) throws Exception {

		return classes().getWeeklyClassesOn(date).stream().filter(c -> className.equals(c.get(NAME))).findFirst().orElse(null);

	}

	/** An inbox notice to every student in one of the levels ("Level 1|Level 2"); inactive students are skipped. */
	private static void notify ( String levels, String text ) {

		if ( levels == null || levels.isBlank() ) return;
		List<String> wanted = Arrays.asList(levels.split("\\|"));
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		InboxRegistry inbox = EntityMapper.get(InboxRegistry.class);
		for ( String id : students.getOrderedIDs() ) {
			try {
				String[] info = students.getStudent(id).getInfo();
				if ( wanted.contains(info[2]) && !"INACTIVE".equalsIgnoreCase(info[10]) ) inbox.send(id, INBOX_CLASS, text);
			} catch ( Exception e ) {
				AppError.log(e); // one unreadable student shouldn't stop the others hearing about it
			}
		}

	}

	private static String reasonText ( String reason ) { return reason == null || reason.isBlank() ? "" : " " + reason.strip() + (reason.strip().matches(".*[.!?]$") ? "" : "."); }

	private static String weekday ( LocalDate date ) { return date.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH); }

	private static String span ( String start, String end ) { return SchedulesRegistry.displayTime(start) + " - " + SchedulesRegistry.displayTime(end); }

}
