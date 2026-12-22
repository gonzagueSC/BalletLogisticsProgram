package server;

import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Class rosters. Every active student is in each class that teaches their level; roster_changes holds only what an admin
 * changed (added to a class outside their level, or taken out of one in it). Classes are known by name, as attendance and
 * the kiosk know them, so pausing or editing a class keeps its roster. Limits: a class's own limit wins; otherwise a
 * single-level class takes the smaller of its room's and its level's, and a class of several levels just has to fit
 * the room. Without the PointeHQ service (store null) rosters are by level alone and there are no limits.
 */
final class Rosters {

	private Rosters () { }

	static final String ROOM = "room", LEVEL_LIMIT = "level", CLASS = "class";

	/** A class as rosters see it: its first running entry's details, its levels from every entry with its name. */
	record SchoolClass( String id, String name, List<String> levels, String room, String days, String time, String teacher ) {

		String when () { return days + " · " + time; }

	}

	/** The studio's limits by kind ("room", "level", "class") and name. */
	record Limits( Map<String, Map<String, Integer>> byKind ) {

		Integer of ( String kind, String name ) { return byKind.getOrDefault(kind, Map.of()).get(name); }

	}

	/** The roster's size against its limit, and where the limit comes from ("Studio A", "Level 2", "this class"). */
	record Count( int enrolled, Integer most, String from ) {

		boolean full () { return most != null && enrolled >= most; }

		boolean over () { return most != null && enrolled > most; }

		String text () { return most == null ? String.valueOf(enrolled) : enrolled + " of " + most; }

	}

	private static SchedulesRegistry schedules () { return EntityMapper.get(SchedulesRegistry.class); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	/** The running and upcoming classes, by name, in the order they're listed. */
	static Map<String, SchoolClass> classes () {

		Map<String, SchoolClass> classes = new LinkedHashMap<>();
		for ( String id : schedules().getActiveClassIDs() ) {
			Map<EntityField, String> c = schedules().getMapForID(id);
			String name = c.get(NAME);
			List<String> levels = c.get(LEVEL) == null || c.get(LEVEL).isBlank() ? List.of() : Arrays.stream(c.get(LEVEL).split("\\|")).map(String::strip).filter(l -> !l.isEmpty()).toList();
			SchoolClass known = classes.get(name);
			if ( known == null ) classes.put(name, new SchoolClass(id, name, levels, blank(c.get(LOCATION)), blank(c.get(DAYS_OF_THE_WEEK)),
				   SchedulesRegistry.displayTime(c.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(c.get(END_TIME)), blank(c.get(TEACHER))));
			else { // a paused class has its next run listed too: one class, every level either teaches
				Set<String> all = new LinkedHashSet<>(known.levels());
				all.addAll(levels);
				classes.put(name, new SchoolClass(known.id(), name, List.copyOf(all), known.room(), known.days(), known.time(), known.teacher()));
			}
		}
		return classes;

	}

	/** The class whose running entry has this id, or null. */
	static SchoolClass byId ( String id ) {

		if ( id == null ) return null;
		return classes().values().stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);

	}

	private static String blank ( String value ) { return value == null ? "" : value; }

	/** Active students' levels, by student ID. */
	static Map<String, String> activeLevels () {

		Map<String, String> levels = new LinkedHashMap<>();
		for ( String id : students().getOrderedIDs() ) {
			Map<EntityField, String> s = students().getMapForID(id);
			if ( "active".equalsIgnoreCase(blank(s.get(ACTIVITY_STATUS)).strip()) ) levels.put(id, blank(s.get(LEVEL)));
		}
		return levels;

	}

	/** The studio's levels, lowest first. */
	static List<String> levelOrder () {

		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		List<String> order = new ArrayList<>(levels.getAllLevelNames());
		order.sort(( a, b ) -> a.equals(b) ? 0 : before(levels, a, b) ? -1 : 1);
		return order;

	}

	private static boolean before ( LevelsRegistry levels, String a, String b ) {

		try {
			return levels.isBefore(a, b);
		} catch ( Exception unknown ) {
			return false;
		}

	}

	/** Every class's admin changes: class name → student → enrolled. */
	static Map<String, Map<String, Boolean>> changes ( PostgresStore store ) throws SQLException {

		Map<String, Map<String, Boolean>> changes = new HashMap<>();
		if ( store == null ) return changes;
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select class_name, student_id, enrolled from roster_changes where studio_id = ?") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) changes.computeIfAbsent(r.getString(1), k -> new HashMap<>()).put(r.getString(2), r.getBoolean(3));
			}
		}
		return changes;

	}

	/** The students in a class: active ones at its levels, then the admin's changes. */
	static List<String> roster ( SchoolClass c, Map<String, String> activeLevels, Map<String, Map<String, Boolean>> changes ) {

		Map<String, Boolean> changed = changes.getOrDefault(c.name(), Map.of());
		List<String> roster = new ArrayList<>();
		for ( var s : activeLevels.entrySet() ) {
			Boolean own = changed.get(s.getKey());
			if ( own != null ? own : c.levels().contains(s.getValue()) ) roster.add(s.getKey());
		}
		return roster;

	}

	/** The classes a student is in. */
	static List<SchoolClass> classesOf ( PostgresStore store, String student ) throws SQLException {

		Map<String, String> levels = activeLevels();
		Map<String, Map<String, Boolean>> changes = changes(store);
		return classes().values().stream().filter(c -> roster(c, levels, changes).contains(student)).toList();

	}

	/** Takes a student out of a class, or puts them in. A change that matches what their level gives is just forgotten. */
	static void enroll ( PostgresStore store, SchoolClass c, String student, boolean in ) throws SQLException {

		String level = blank(students().getMapForID(student).get(LEVEL));
		boolean byLevel = c.levels().contains(level);
		try ( Connection db = store.database().getConnection(); PreparedStatement q = db.prepareStatement(byLevel == in
			   ? "delete from roster_changes where studio_id = ? and class_name = ? and student_id = ?"
			   : "insert into roster_changes (studio_id, class_name, student_id, enrolled) values (?, ?, ?, ?) on conflict (studio_id, class_name, student_id) do update set enrolled = excluded.enrolled, changed = now()") ) {
			q.setLong(1, store.studio());
			q.setString(2, c.name());
			q.setString(3, student);
			if ( byLevel != in ) q.setBoolean(4, in);
			q.executeUpdate();
		}

	}

	static Limits limits ( PostgresStore store ) throws SQLException {

		Map<String, Map<String, Integer>> byKind = new HashMap<>();
		if ( store == null ) return new Limits(byKind);
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select kind, name, most from class_limits where studio_id = ?") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) byKind.computeIfAbsent(r.getString(1), k -> new HashMap<>()).put(r.getString(2), r.getInt(3));
			}
		}
		return new Limits(byKind);

	}

	/** Sets a limit, or clears it when most is null. */
	static void limit ( PostgresStore store, String kind, String name, Integer most ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(most == null
			   ? "delete from class_limits where studio_id = ? and kind = ? and name = ?"
			   : "insert into class_limits (studio_id, kind, name, most) values (?, ?, ?, ?) on conflict (studio_id, kind, name) do update set most = excluded.most") ) {
			q.setLong(1, store.studio());
			q.setString(2, kind);
			q.setString(3, name);
			if ( most != null ) q.setInt(4, most);
			q.executeUpdate();
		}

	}

	/** How full a class is against its limit. */
	static Count count ( SchoolClass c, int enrolled, Limits limits ) {

		Integer own = limits.of(CLASS, c.name());
		if ( own != null ) return new Count(enrolled, own, "this class");
		Integer room = c.room().isBlank() ? null : limits.of(ROOM, c.room());
		if ( c.levels().size() == 1 ) { // one level: the smaller of the room's and the level's
			Integer level = limits.of(LEVEL_LIMIT, c.levels().getFirst());
			if ( level != null && (room == null || level < room) ) return new Count(enrolled, level, c.levels().getFirst());
		}
		return new Count(enrolled, room, room == null ? null : c.room());

	}

	/** True when the admin is one of the class's teachers (their linked teacher entry, by ID or full name). */
	static boolean teaches ( SchoolClass c, String admin ) {

		Entities.TopLevelEntities.TeachersRegistry teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
		String mine = admin == null ? null : teachers.linkedTo(admin);
		if ( mine == null ) return false;
		String name = teachers.getFieldValue(mine, FIRST_NAME) + " " + teachers.getFieldValue(mine, LAST_NAME);
		return SchedulesRegistry.teachers(c.teacher()).stream().anyMatch(t -> t.equals(mine) || t.equalsIgnoreCase(name));

	}

	/** The email of the first teacher (an ID or a full name, from a stored teacher field) who has one, or null. */
	static String teacherEmail ( String stored ) {

		Entities.TopLevelEntities.TeachersRegistry teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
		for ( String teacher : SchedulesRegistry.teachers(stored) )
			for ( String id : teachers.getOrderedIDs() ) {
				String name = teachers.getFieldValue(id, FIRST_NAME) + " " + teachers.getFieldValue(id, LAST_NAME), email = teachers.getFieldValue(id, EMAIL);
				if ( (id.equals(teacher) || name.equalsIgnoreCase(teacher)) && Mail.isAddress(email) ) return email;
			}
		return null;

	}

	static boolean inReview ( PostgresStore store, String student ) throws SQLException {

		if ( store == null ) return false;
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select 1 from promotion_reviews where studio_id = ? and student_id = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, student);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next();
			}
		}

	}

	static void review ( PostgresStore store, String student, boolean on ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(on
			   ? "insert into promotion_reviews (studio_id, student_id) values (?, ?) on conflict do nothing" : "delete from promotion_reviews where studio_id = ? and student_id = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, student);
			q.executeUpdate();
		}

	}

	/** The levels a student may take classes at: theirs and below, and the next one up while in review for promotion. */
	static List<String> allowedLevels ( String level, boolean inReview ) {

		List<String> order = levelOrder();
		int at = order.indexOf(level);
		if ( at < 0 ) return level == null || level.isBlank() ? List.of() : List.of(level);
		return order.subList(0, Math.min(order.size(), at + (inReview ? 2 : 1)));

	}

	/** Classes the student may join and isn't in, open ones first: for the "Add to a class" list and the suggestions when one is full. */
	static List<SchoolClass> open ( PostgresStore store, String student, boolean openOnly ) throws SQLException {

		Map<String, String> levels = activeLevels();
		Map<String, Map<String, Boolean>> changes = changes(store);
		Limits limits = limits(store);
		List<String> allowed = allowedLevels(blank(students().getMapForID(student).get(LEVEL)), inReview(store, student));
		List<SchoolClass> fit = new ArrayList<>(), full = new ArrayList<>();
		for ( SchoolClass c : classes().values() ) {
			List<String> roster = roster(c, levels, changes);
			if ( roster.contains(student) || c.levels().stream().noneMatch(allowed::contains) ) continue;
			(count(c, roster.size(), limits).full() ? full : fit).add(c);
		}
		if ( !openOnly ) fit.addAll(full);
		return fit;

	}

	/** The admin's changes, limits and promotion reviews, for the studio's data download. */
	static String csv ( PostgresStore store ) throws SQLException {

		StringBuilder csv = new StringBuilder("kind,class or name,student,value\n");
		try ( Connection c = store.database().getConnection() ) {
			for ( String sql : List.of("select 'roster', class_name, student_id, case when enrolled then 'added' else 'taken out' end from roster_changes where studio_id = ? order by 2, 3",
				   "select kind || ' limit', name, '', most::text from class_limits where studio_id = ? order by 1, 2",
				   "select 'promotion review', '', student_id, since::date::text from promotion_reviews where studio_id = ? order by 3") )
				try ( PreparedStatement q = c.prepareStatement(sql) ) {
					q.setLong(1, store.studio());
					try ( ResultSet r = q.executeQuery() ) {
						while ( r.next() ) csv.append(cell(r.getString(1))).append(',').append(cell(r.getString(2))).append(',').append(cell(r.getString(3))).append(',').append(cell(r.getString(4))).append('\n');
					}
				}
		}
		return csv.toString();

	}

	/** A CSV cell: quoted, and never read as a formula by a spreadsheet. */
	static String cell ( String value ) {

		String v = value == null ? "" : value;
		if ( !v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 ) v = "'" + v;
		return "\"" + v.replace("\"", "\"\"") + "\"";

	}

}
