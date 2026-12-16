package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Core.Utilities.Chronos;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static Core.Utilities.DataConstants.*;

/**
 * Birthdays: on Mondays, each teacher with an email gets the week's birthdays (Monday to Sunday) among the students in
 * the classes they teach. The kiosk's greeting and the roster's mark on the day itself use the same rule
 * (Chronos.isBirthday).
 */
final class Birthdays {

	private Birthdays () { }

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE MM/dd", Locale.US);

	/** On a Monday, emails every studio's teachers their week's birthdays (once per teacher and week). Run hourly. */
	static void weekly ( StudioDirectory studios, LocalDate today ) throws Exception {

		if ( studios.database() == null ) return;
		List<String> keys = new ArrayList<>();
		try ( Connection c = studios.database().getConnection(); PreparedStatement q = c.prepareStatement("select subdomain from studios"); ResultSet r = q.executeQuery() ) {
			while ( r.next() ) keys.add(r.getString(1));
		}
		for ( String key : keys ) {
			Studio studio = studios.find(key);
			if ( studio == null ) continue;
			try {
				synchronized ( studio ) {
					studio.run(() -> SignedIn.run(null, () -> {
						LocalDate here = Zones.local(today); // Monday at this studio
						if ( here.getDayOfWeek() == DayOfWeek.MONDAY ) send((PostgresStore) studio.store(), key, here);
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Birthday emails failed for a studio: studio=" + key, e);
			}
		}

	}

	/** Each teacher's list: "Ana Lopez: Wednesday 12/09, turning 9", from the rosters of their classes. */
	static Map<String, List<String>> lists ( PostgresStore store, LocalDate monday ) throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		Map<String, String> levels = Rosters.activeLevels();
		var changes = Rosters.changes(store);
		Map<String, Map<String, String>> byTeacher = new LinkedHashMap<>(); // email -> student -> line, in date order below
		for ( Rosters.SchoolClass c : Rosters.classes().values() ) {
			String email = Rosters.teacherEmail(c.teacher());
			if ( email == null ) continue;
			for ( String s : Rosters.roster(c, levels, changes) ) {
				LocalDate born = Chronos.birthDate(students.getFieldValue(s, DATE_OF_BIRTH));
				for ( int d = 0; d < 7; d++ ) {
					LocalDate day = monday.plusDays(d);
					if ( !Chronos.isBirthday(born, day) ) continue;
					byTeacher.computeIfAbsent(email, k -> new TreeMap<>()).put(day + " " + s, students.getDisplay(s) + ": " + day.format(DAY) + ", turning " + Period.between(born, day).getYears());
				}
			}
		}
		Map<String, List<String>> lists = new LinkedHashMap<>();
		byTeacher.forEach(( email, lines ) -> lists.put(email, List.copyOf(lines.values())));
		return lists;

	}

	private static void send ( PostgresStore store, String key, LocalDate monday ) throws Exception {

		String studioName = EntityMapper.get(ConfigEntity.class).studioName();
		for ( var teacher : lists(store, monday).entrySet() )
			Mail.queue(store, studioName, new Mail.Message(teacher.getKey(), null, "Birthdays this week", "Hello,\n\nBirthdays in your classes this week:\n\n- "
				   + String.join("\n- ", teacher.getValue()) + "\n\nThe kiosk wishes them a happy birthday when they check in."), "birthdays:" + teacher.getKey() + ":" + monday);

	}

}
