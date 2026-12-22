package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Utilities.*;
import Entities.UtilityEntities.SchedulesAuditRegistry;
import Entities.UtilityEntities.SchedulesGeneralRegistry;
import Core.Utilities.ConflictChecker;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.*;

import static Core.Utilities.DataConstants.*;

/**
 * Class schedules. Running classes live here; a class that has ended (edited, paused or removed) moves to
 * SchedulesAuditRegistry with its END_DATE so past calendar days still show it.
 * Days are stored as short names ("Mon Tue"), several levels are joined with "|".
 */
public class SchedulesRegistry extends SchedulesGeneralRegistry {
	
	public static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
	
	private SchedulesAuditRegistry auditRegistry;
	
	
	public SchedulesRegistry () throws IllegalClassFormatException, IOException, AppWarning {
		
		super(FilePaths.classSchedules());
		cleanUp();
		
	}
	
	private SchedulesAuditRegistry auditRegistry () throws IllegalClassFormatException, IOException, AppWarning {
		
		if ( auditRegistry == null ) auditRegistry = new SchedulesAuditRegistry();
		return auditRegistry;
		
	}
	
	/** Adds a class that runs from startDate on; throws an AppWarning naming the clash if it conflicts. */
	public String addClass ( String name, String[] days, String studio, String teacher, String levels, String startTime,
	                         String endTime, LocalDate startDate ) throws Exception {
		
		ConflictChecker.checkClass(days, startTime, endTime, studio, teacher, null);
		return this.createNewEntry(classFields(name, String.join(" ", days), studio, teacher, levels, startTime, endTime, startDate));
		
	}
	
	/** Ends the class today and starts the edited copy today. Checks conflicts first, so a clash changes nothing. */
	public void editClass ( String ID, String[] days, String studio, String teacher, String levels, String startTime,
	                        String endTime ) throws Exception {
		
		ValidateID(ID);
		ConflictChecker.checkClass(days, startTime, endTime, studio, teacher, ID);
		String name = this.getFieldValue(ID, NAME);
		endClass(ID, Core.Utilities.Chronos.today());
		this.createNewEntry(classFields(name, String.join(" ", days), studio, teacher, levels, startTime, endTime, Core.Utilities.Chronos.today()));
		
	}
	
	/** The class runs until pauseStart (inclusive) and again from resume on. */
	public void pauseClass ( String ID, LocalDate pauseStart, LocalDate resume ) throws AppWarning, IOException, IllegalClassFormatException {
		
		ValidateID(ID);
		Map<EntityField, String> copy = withoutNulls(this.getMapForID(ID));
		copy.put(START_DATE, resume.toString());
		copy.remove(END_DATE);
		endClass(ID, pauseStart);
		this.createNewEntry(copy);
		
	}
	
	/** Last day the class runs. A past or current end moves it to the audit registry; a future one is kept until then. */
	public void endClass ( String ID, LocalDate lastDay ) throws AppWarning, IOException, IllegalClassFormatException {
		
		ValidateID(ID);
		if ( lastDay.isAfter(Core.Utilities.Chronos.today()) ) {
			this.changeRegisterValue(ID, END_DATE, lastDay.toString(), false);
			return;
		}
		Map<EntityField, String> details = withoutNulls(this.getMapForID(ID));
		details.put(END_DATE, lastDay.toString());
		auditRegistry().createSchedule(details);
		this.deleteRegister(ID);
		
	}
	
	/** Classes with no end date: the ones listed on the Classes screen. */
	public List<String> getActiveClassIDs () {
		
		return getOrderedIDs().stream().filter(ID -> this.getFieldValue(ID, END_DATE) == null).toList();
		
	}
	
	/**
	 * Every class held on that date, with that day's one-time changes applied: moved or substituted classes carry a
	 * CHANGE_NOTE, cancelled ones are left out, and one-off classes are included.
	 */
	public List<Map<EntityField, String>> getClassesOn ( LocalDate date ) throws AppWarning, IOException, IllegalClassFormatException {
		
		return EntityMapper.get(ClassChangesRegistry.class).apply(date, getWeeklyClassesOn(date), false);
		
	}
	
	/** The weekly classes cancelled for that one date. */
	public List<Map<EntityField, String>> getCancelledOn ( LocalDate date ) throws AppWarning, IOException, IllegalClassFormatException {
		
		return EntityMapper.get(ClassChangesRegistry.class).apply(date, getWeeklyClassesOn(date), true);
		
	}
	
	/** Every weekly class (running or ended) that meets on that date, before any one-time change. */
	public List<Map<EntityField, String>> getWeeklyClassesOn ( LocalDate date ) throws AppWarning, IOException, IllegalClassFormatException {
		
		List<Map<EntityField, String>> held = new ArrayList<>();
		for ( SchedulesGeneralRegistry registry : List.of(this, auditRegistry()) ) {
			for ( String ID : registry.getOrderedIDs() ) {
				Map<EntityField, String> details = new HashMap<>(registry.getMapForID(ID));
				if ( isHeldOn(details, date) ) held.add(details);
			}
		}
		return held;
		
	}
	
	/** Calendar entries for a date in the old "name, days, start time" shape the week calendar reads. */
	public List<String> getCalendarEntriesOn ( LocalDate date ) throws AppWarning, IOException, IllegalClassFormatException {
		
		List<String> entries = new ArrayList<>(getClassesOn(date).stream()
			   .map(c -> c.get(NAME) + (c.get(CHANGE_NOTE) == null || c.get(CHANGE_NOTE).isBlank() ? "" : " (" + c.get(CHANGE_NOTE) + ")") + ", "
				   + c.get(DAYS_OF_THE_WEEK) + ", " + displayTime(c.get(START_TIME))).toList());
		for ( Map<EntityField, String> c : getCancelledOn(date) ) entries.add(c.get(NAME) + " (cancelled), " + c.get(DAYS_OF_THE_WEEK) + ", " + displayTime(c.get(START_TIME)));
		return entries;
		
	}
	
	/** Names of today's classes that haven't started yet and teach the given level or one below it. */
	public List<String> getUpcomingClassNamesToday ( String studentLevel ) throws AppWarning, IOException, IllegalClassFormatException {
		
		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		List<String> names = new ArrayList<>();
		for ( Map<EntityField, String> c : getClassesOn(Core.Utilities.Chronos.today()) ) {
			if ( !Core.Utilities.Chronos.time().isBefore(Chronos.getStandardizedTime(c.get(START_TIME))) ) continue;
			String classLevels = c.get(LEVEL) == null ? "" : c.get(LEVEL);
			boolean fits = studentLevel == null || !levels.checkForLevel(studentLevel)
				   || Arrays.stream(classLevels.split("\\|")).anyMatch(l -> l.equals(studentLevel)
				   || levels.checkForLevel(l) && isBefore(levels, studentLevel, l));
			if ( fits && !names.contains(c.get(NAME)) ) names.add(c.get(NAME));
		}
		return names;
		
	}
	
	private static boolean isBefore ( LevelsRegistry levels, String level1, String level2 ) {
		
		try {
			return levels.isBefore(level1, level2);
		} catch ( AppWarning e ) {
			return false;
		}
		
	}
	
	public static boolean isHeldOn ( Map<EntityField, String> c, LocalDate date ) throws AppWarning {
		
		String day = date.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
		LocalDate start = Chronos.getStandardizedDate(c.get(START_DATE));
		LocalDate end = c.get(END_DATE) == null ? null : Chronos.getStandardizedDate(c.get(END_DATE));
		return Arrays.asList(c.get(DAYS_OF_THE_WEEK).split(" ")).contains(day)
			   && !date.isBefore(start) && (end == null || !date.isAfter(end));
		
	}
	
	/** The teachers in a stored teacher field: one or more names (or IDs) separated by "|"; the first shows where space is short. */
	public static java.util.List<String> teachers ( String stored ) {
		if ( stored == null ) return java.util.List.of();
		return java.util.Arrays.stream(stored.split("\\|")).map(String::strip).filter(t -> !t.isEmpty()).toList();
	}
	
	/** The first teacher two stored teacher fields have in common (a clash), or null. */
	public static String sharedTeacher ( String a, String b ) {
		java.util.List<String> theirs = teachers(b).stream().map(t -> t.toLowerCase(java.util.Locale.ROOT)).toList();
		return teachers(a).stream().filter(t -> theirs.contains(t.toLowerCase(java.util.Locale.ROOT))).findFirst().orElse(null);
	}
	
	/** A stored teacher field for reading: "Jane Doe, John Smith". */
	public static String showTeachers ( String stored ) { return String.join(", ", teachers(stored)); }
	
	public static String displayTime ( String storedTime ) {
		
		try {
			return Chronos.getStandardizedTime(storedTime).format(DISPLAY_TIME);
		} catch ( AppWarning e ) {
			return storedTime;
		}
		
	}
	
	private static Map<EntityField, String> classFields ( String name, String days, String studio, String teacher, String levels,
	                                                      String startTime, String endTime, LocalDate startDate ) {
		
		Map<EntityField, String> fields = new HashMap<>();
		fields.put(NAME, name);
		fields.put(DAYS_OF_THE_WEEK, days);
		fields.put(LOCATION, studio);
		fields.put(TEACHER, teacher);
		fields.put(LEVEL, levels);
		fields.put(START_TIME, startTime);
		fields.put(END_TIME, endTime);
		fields.put(START_DATE, startDate.toString());
		return fields;
		
	}
	
	private static Map<EntityField, String> withoutNulls ( Map<EntityField, String> fields ) {
		
		Map<EntityField, String> copy = new HashMap<>(fields);
		copy.values().removeIf(Objects::isNull);
		return copy;
		
	}
	
	/** Moves classes whose end date has passed into the audit registry. */
	public void cleanUp () throws AppWarning, IllegalClassFormatException, IOException {
		
		for ( String ID : new ArrayList<>(this.getDataMap().keySet()) ) {
			LocalDate end = this.getFieldValue(ID, END_DATE);
			if ( end != null && Chronos.isPastDate(end) ) endClass(ID, end);
		}
		
	}
	
}
