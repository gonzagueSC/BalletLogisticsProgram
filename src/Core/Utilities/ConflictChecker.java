package Core.Utilities;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static Core.Utilities.DataConstants.*;

/**
 * Studio / teacher / role clashes between classes and rehearsals. Each check throws an AppWarning naming the clash.
 */
public class ConflictChecker {
	
	/** A class on these days (short names, "Mon") against running classes and upcoming rehearsals. ignoreID skips the class being edited. */
	public static void checkClass ( String[] days, String startTime, String endTime, String studio, String teacher,
	                                String ignoreID ) throws Exception {
		
		LocalTime start = Chronos.getStandardizedTime(startTime), end = Chronos.getStandardizedTime(endTime);
		List<String> dayList = Arrays.asList(days);
		
		SchedulesRegistry classes = EntityMapper.get(SchedulesRegistry.class);
		for ( String ID : classes.getOrderedIDs() ) {
			if ( ID.equals(ignoreID) ) continue;
			Map<EntityField, String> c = classes.getMapForID(ID);
			if ( !overlaps(start, end, c.get(START_TIME), c.get(END_TIME)) ) continue;
			for ( String day : c.get(DAYS_OF_THE_WEEK).split(" ") ) {
				if ( !dayList.contains(day) ) continue;
				if ( studio.equals(c.get(LOCATION)) ) throw new AppWarning("Studio is already Booked with " + c.get(NAME) + " on " + day);
				if ( SchedulesRegistry.sharedTeacher(teacher, c.get(TEACHER)) != null ) throw new AppWarning(SchedulesRegistry.sharedTeacher(teacher, c.get(TEACHER)) + " is already Booked with " + c.get(NAME) + " on " + day);
			}
		}
		
		// upcoming one-off classes and moved classes on those weekdays (the edited class's own changes don't count)
		var changes = EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class);
		String ignoreName = ignoreID == null ? null : classes.getFieldValue(ignoreID, NAME);
		for ( String id : changes.upcoming() ) {
			if ( Entities.TopLevelEntities.ClassChangesRegistry.CANCELLED.equals(changes.kind(id)) || Objects.equals(ignoreName, changes.text(id, NAME)) ) continue;
			String day = changes.date(id).getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
			if ( !dayList.contains(day) || !overlaps(start, end, changes.text(id, START_TIME), changes.text(id, END_TIME)) ) continue;
			String what = changes.text(id, NAME) + " on " + changes.date(id).format(DateTimeFormatter.ofPattern("MM/dd/yyyy"));
			if ( studio.equals(changes.text(id, LOCATION)) ) throw new AppWarning("Studio is already Booked with " + what);
			if ( SchedulesRegistry.sharedTeacher(teacher, changes.text(id, TEACHER)) != null ) throw new AppWarning(SchedulesRegistry.sharedTeacher(teacher, changes.text(id, TEACHER)) + " is already Booked with " + what);
		}
		
		// upcoming rehearsal: production, name, date, start, end, studio, teacher, roles
		for ( String rehearsal : EntityMapper.get(ProductionsRegistryEntity.class).getAllUpcomingRehearsals() ) {
			String[] r = rehearsal.split(", ");
			String day = LocalDate.parse(r[2]).getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
			if ( !dayList.contains(day) || !overlaps(start, end, r[3], r[4]) ) continue;
			if ( studio.equals(r[5]) ) throw new AppWarning("Studio is already Booked with " + r[1] + " on " + r[2]);
			if ( r.length > 6 && SchedulesRegistry.sharedTeacher(teacher, r[6]) != null ) throw new AppWarning(SchedulesRegistry.sharedTeacher(teacher, r[6]) + " is already Booked with " + r[1] + " on " + r[2]);
		}
		
	}
	
	/** A rehearsal on one date against that day's rehearsals and classes. Returns false when there's no clash. */
	public static boolean hasConflict ( String date, String startTime, String endTime, String studio, String teacher,
	                                    String[] roles ) throws Exception {
		
		LocalTime start = Chronos.getStandardizedTime(startTime), end = Chronos.getStandardizedTime(endTime);
		
		// rehearsal: name, date, start, end, studio, teacher, roles joined with "|"
		for ( String rehearsal : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(date) ) {
			String[] r = rehearsal.split(", ");
			if ( !overlaps(start, end, r[2], r[3]) ) continue;
			if ( studio.equals(r[4]) ) throw new AppWarning("Studio is already Booked with " + r[0]);
			if ( r.length > 5 && SchedulesRegistry.sharedTeacher(teacher, r[5]) != null ) throw new AppWarning(SchedulesRegistry.sharedTeacher(teacher, r[5]) + " is already Booked with " + r[0]);
			List<String> booked = r.length > 6 ? Arrays.asList(r[6].split("\\|")) : List.of();
			for ( String role : roles ) {
				if ( booked.contains(role) ) throw new AppWarning(role + " is already Booked with " + r[0]);
			}
		}
		
		for ( Map<EntityField, String> c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(Chronos.getStandardizedDate(date)) ) {
			if ( !overlaps(start, end, c.get(START_TIME), c.get(END_TIME)) ) continue;
			if ( studio.equals(c.get(LOCATION)) ) throw new AppWarning("Studio is already Booked with " + c.get(NAME));
			if ( SchedulesRegistry.sharedTeacher(teacher, c.get(TEACHER)) != null ) throw new AppWarning(SchedulesRegistry.sharedTeacher(teacher, c.get(TEACHER)) + " is already Booked with " + c.get(NAME));
		}
		String booked = studioClash(Chronos.getStandardizedDate(date), start, end, studio, null);
		if ( booked != null ) throw new AppWarning("Studio is already Booked with " + booked);

		return false;
		
	}
	
	/**
	 * A class on one date (a one-day change or a one-off) against that day's classes, rehearsals and approved bookings.
	 * ignoreClass skips the class being changed. Throws an AppWarning naming the clash.
	 */
	public static void checkDay ( LocalDate date, LocalTime start, LocalTime end, String studio, String teacher, String ignoreClass ) throws Exception {
		
		for ( Map<EntityField, String> c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(date) ) {
			if ( c.get(NAME).equals(ignoreClass) || !overlaps(start, end, c.get(START_TIME), c.get(END_TIME)) ) continue;
			String what = c.get(NAME) + " (" + span(c.get(START_TIME), c.get(END_TIME)) + ")";
			if ( studio.equals(c.get(LOCATION)) ) throw new AppWarning(studio + " is already taken then by " + what + ".");
		}
		for ( String rehearsal : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(date.toString()) ) {
			String[] r = rehearsal.split(", "); // name, date, start, end, studio, teacher, roles
			if ( !overlaps(start, end, r[2], r[3]) ) continue;
			String what = "the " + r[0] + " rehearsal (" + span(r[2], r[3]) + ")";
			if ( studio.equals(r[4]) ) throw new AppWarning(studio + " is already taken then by " + what + ".");
		}
		String busy = teacherBusy(date, start, end, teacher, ignoreClass);
		if ( busy != null ) throw new AppWarning(busy);
		Entities.TopLevelEntities.BookingsRegistry bookings = EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class);
		for ( String id : bookings.onDate(date, studio, APPROVED) )
			if ( start.isBefore(bookings.end(id)) && bookings.start(id).isBefore(end) )
				throw new AppWarning(studio + " is booked then (" + bookings.start(id).format(SchedulesRegistry.DISPLAY_TIME) + " - "
					   + bookings.end(id).format(SchedulesRegistry.DISPLAY_TIME) + ").");
		
	}
	
	/**
	 * Why one of these teachers (a stored teacher field) can't take that time on that date: "Jane Doe is already
	 * teaching Ballet 1 (5:00 PM - 6:00 PM)." from that day's classes and rehearsals; null when they're free.
	 * ignoreClass skips the class being changed.
	 */
	public static String teacherBusy ( LocalDate date, LocalTime start, LocalTime end, String teacher, String ignoreClass ) throws Exception {
		
		for ( Map<EntityField, String> c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(date) ) {
			if ( c.get(NAME).equals(ignoreClass) || !overlaps(start, end, c.get(START_TIME), c.get(END_TIME)) ) continue;
			String who = SchedulesRegistry.sharedTeacher(teacher, c.get(TEACHER));
			if ( who != null ) return who + " is already teaching " + c.get(NAME) + " (" + span(c.get(START_TIME), c.get(END_TIME)) + ").";
		}
		for ( String rehearsal : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(date.toString()) ) {
			String[] r = rehearsal.split(", "); // name, date, start, end, studio, teacher, roles
			String who = r.length > 5 ? SchedulesRegistry.sharedTeacher(teacher, r[5]) : null;
			if ( who != null && overlaps(start, end, r[2], r[3]) ) return who + " is already teaching the " + r[0] + " rehearsal (" + span(r[2], r[3]) + ").";
		}
		return null;
		
	}
	
	/**
	 * What already holds a studio at that time on that date (a class, a rehearsal or an approved booking), as
	 * "Ballet 1 (5:00 PM - 6:00 PM)", or null when it's free. ignoreBooking skips one booking (the one being approved).
	 */
	public static String studioClash ( LocalDate date, LocalTime start, LocalTime end, String studio, String ignoreBooking ) throws Exception {

		for ( String rehearsal : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(date.toString()) ) {
			String[] r = rehearsal.split(", ");
			if ( studio.equals(r[4]) && overlaps(start, end, r[2], r[3]) ) return r[0] + " (" + span(r[2], r[3]) + ")";
		}
		for ( Map<EntityField, String> c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(date) )
			if ( studio.equals(c.get(LOCATION)) && overlaps(start, end, c.get(START_TIME), c.get(END_TIME)) )
				return c.get(NAME) + " (" + span(c.get(START_TIME), c.get(END_TIME)) + ")";
		Entities.TopLevelEntities.BookingsRegistry bookings = EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class);
		for ( String id : bookings.onDate(date, studio, APPROVED) ) {
			LocalTime bookedStart = bookings.start(id), bookedEnd = bookings.end(id);
			if ( !id.equals(ignoreBooking) && start.isBefore(bookedEnd) && bookedStart.isBefore(end) )
				return "another booking (" + bookedStart.format(Entities.TopLevelEntities.SchedulesRegistry.DISPLAY_TIME) + " - "
					   + bookedEnd.format(Entities.TopLevelEntities.SchedulesRegistry.DISPLAY_TIME) + ")";
		}
		return null;

	}

	private static String span ( String start, String end ) throws AppWarning {

		return Chronos.getStandardizedTime(start).format(Entities.TopLevelEntities.SchedulesRegistry.DISPLAY_TIME) + " - "
			   + Chronos.getStandardizedTime(end).format(Entities.TopLevelEntities.SchedulesRegistry.DISPLAY_TIME);

	}

	/** Times overlap when each starts before the other ends; back-to-back (5–6 then 6–7) is not a clash. */
	static boolean overlaps ( LocalTime start, LocalTime end, String otherStart, String otherEnd ) throws AppWarning {
		
		return start.isBefore(Chronos.getStandardizedTime(otherEnd)) && Chronos.getStandardizedTime(otherStart).isBefore(end);
		
	}
	
}
