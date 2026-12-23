package server;

import Core.Databases.EntityMapper;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.KioskRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import Reports.PdfSchedule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Campuses and the places in them: rooms (the Studios list) belong to a campus, meeting areas too, and storage
 * locations are in a campus or outside one. The studio types the travel minutes between each pair of campuses once;
 * saving a class or rehearsal warns (never blocks) when a teacher's next commitment that day is at another campus with
 * less time between than the trip takes. Adding or removing a campus is for staff who manage the bill (Admins); the
 * rest is Schedules.
 */
final class Locations {

	private Locations () { }

	static final String PAGE = "/settings/locations";
	static final String OUTSIDE = "Outside a campus", ALL = "All campuses";
	static final int CAMPUS_DOLLARS = 60;

	record Campus( long id, String name ) { }

	record Place( long id, String kind, String name, Long campus ) { }

	static void register ( Web.Site site ) {

		PdfSchedule.campusRooms = picked -> {
			try {
				return Uploads.store() == null ? null : roomsIn(Uploads.store(), picked);
			} catch ( Exception e ) {
				throw new IllegalStateException(e);
			}
		};
		PdfSchedule.campusNames = () -> {
			try {
				return Uploads.store() == null ? List.of() : campuses(Uploads.store()).stream().map(Campus::name).toList();
			} catch ( Exception e ) {
				throw new IllegalStateException(e);
			}
		};

		site.get(PAGE, Locations::page);
		site.post(PAGE + "/campuses", ctx -> change(ctx, PERM_ADMINS, store -> {
			String name = text(ctx, "name");
			if ( name == null ) return "A campus needs a name (up to 60 characters).";
			if ( find(campuses(store), name) != null ) return "There's already a campus called " + name + ".";
			Sql.update(store, "insert into campuses (studio_id, name) values ({studio}, ?)", name);
			ServerMain.LOG.info("Campus added: admin=" + Core.Databases.SignedIn.adminID());
			return null;
		}));
		site.post(PAGE + "/campuses/{id}/rename", ctx -> change(ctx, PERM_ADMINS, store -> {
			Campus c = campus(store, ctx.pathParam("id"));
			String name = text(ctx, "name");
			if ( c == null ) return "";
			if ( name == null ) return "A campus needs a name (up to 60 characters).";
			Campus same = find(campuses(store), name);
			if ( same != null && same.id() != c.id() ) return "There's already a campus called " + name + ".";
			Sql.update(store, "update campuses set name = ? where studio_id = {studio} and id = ?", name, c.id());
			return null;
		}));
		site.post(PAGE + "/campuses/{id}/remove", ctx -> change(ctx, PERM_ADMINS, store -> {
			Campus c = campus(store, ctx.pathParam("id"));
			if ( c == null ) return "";
			List<Campus> all = campuses(store);
			if ( all.size() == 1 ) return "A studio has at least one campus.";
			boolean used = roomCampus(store).values().stream().anyMatch(id -> id == c.id())
				   || Sql.one(store, "select count(*) from locations where studio_id = {studio} and campus_id = ?", c.id()) > 0
				   || Sql.one(store, "select count(*) from kiosk_campuses where studio_id = {studio} and campus_id = ?", c.id()) > 0;
			if ( used ) return c.name() + " still has studios, meeting areas, storage or kiosks in it. Move them first.";
			Sql.update(store, "delete from travel_times where studio_id = {studio} and (a = ? or b = ?)", c.id(), c.id());
			Sql.update(store, "delete from campuses where studio_id = {studio} and id = ?", c.id());
			ServerMain.LOG.info("Campus removed: admin=" + Core.Databases.SignedIn.adminID());
			return null;
		}));
		site.post(PAGE + "/rooms", ctx -> change(ctx, PERM_SCHEDULES, store -> {
			String room = ctx.formParam("room");
			Campus c = find(campuses(store), ctx.formParam("campus"));
			if ( room == null || !rooms().contains(room) || c == null ) return "Pick one of the studio's rooms and a campus.";
			Sql.update(store, "insert into room_campuses (studio_id, room, campus_id) values ({studio}, ?, ?) on conflict (studio_id, room) do update set campus_id = excluded.campus_id", room, c.id());
			return null;
		}));
		site.post(PAGE + "/places", ctx -> change(ctx, PERM_SCHEDULES, store -> {
			String kind = "storage".equals(ctx.formParam("kind")) ? "storage" : "meeting".equals(ctx.formParam("kind")) ? "meeting" : null, name = text(ctx, "name");
			String where = ctx.formParam("campus");
			Campus c = find(campuses(store), where);
			if ( kind == null || name == null ) return "A place needs a name (up to 60 characters).";
			if ( c == null && !("storage".equals(kind) && OUTSIDE.equals(where)) ) return "Pick the campus it's in" + ("storage".equals(kind) ? ", or " + OUTSIDE + "." : ".");
			if ( Sql.one(store, "select count(*) from locations where studio_id = {studio} and kind = ? and lower(name) = lower(?)", kind, name) > 0 ) return "There's already one called " + name + ".";
			Sql.update(store, "insert into locations (studio_id, kind, name, campus_id) values ({studio}, ?, ?, ?)", kind, name, c == null ? null : c.id());
			return null;
		}));
		site.post(PAGE + "/places/{id}/remove", ctx -> change(ctx, PERM_SCHEDULES, store -> {
			String id = ctx.pathParam("id");
			if ( id.matches("\\d{1,18}") && Sales.inUse(store, Long.parseLong(id)) ) return "This place holds stock or has sales, so it stays. Move its stock elsewhere first; places with sales stay for the records.";
			return id.matches("\\d{1,18}") && Sql.update(store, "delete from locations where studio_id = {studio} and id = ?", Long.parseLong(id)) == 1 ? null : "";
		}));
		site.post(PAGE + "/travel", ctx -> change(ctx, PERM_SCHEDULES, store -> {
			List<Campus> all = campuses(store);
			Campus from = find(all, ctx.formParam("from")), to = find(all, ctx.formParam("to"));
			String typed = ctx.formParam("minutes") == null ? "" : ctx.formParam("minutes").strip();
			if ( from == null || to == null || from.id() == to.id() || !typed.matches("\\d{1,3}") || Integer.parseInt(typed) > 600 )
				return "Pick two different campuses and the minutes between them (0 to 600).";
			Sql.update(store, "insert into travel_times (studio_id, a, b, minutes) values ({studio}, ?, ?, ?) on conflict (studio_id, a, b) do update set minutes = excluded.minutes",
				   Math.min(from.id(), to.id()), Math.max(from.id(), to.id()), Integer.parseInt(typed));
			return null;
		}));
		site.post("/settings/kiosks/campus", ctx -> change(ctx, PERM_ADMINS, store -> {
			KioskRegistry kiosks = EntityMapper.get(KioskRegistry.class);
			String picked = ctx.formParam("kiosk") == null ? "" : ctx.formParam("kiosk"), where = ctx.formParam("campus");
			String kiosk = picked.substring(picked.lastIndexOf(' ') + 1); // "Front desk · KIOSK-0001"
			Campus c = find(campuses(store), where);
			if ( !kiosks.devices().contains(kiosk) || c == null && !ALL.equals(where) ) return "Pick a kiosk and a campus.";
			if ( c == null ) Sql.update(store, "delete from kiosk_campuses where studio_id = {studio} and kiosk = ?", kiosk);
			else Sql.update(store, "insert into kiosk_campuses (studio_id, kiosk, campus_id) values ({studio}, ?, ?) on conflict (studio_id, kiosk) do update set campus_id = excluded.campus_id", kiosk, c.id());
			return null;
		}, "/settings/kiosks"));

	}

	// ---- reading ----

	/** The studio's campuses, oldest first; the first is made (named after the studio) when there are none. */
	static List<Campus> campuses ( PostgresStore store ) throws Exception {

		List<Campus> all = read(store);
		if ( !all.isEmpty() ) return all;
		String name = EntityMapper.get(ConfigEntity.class).studioName();
		name = name == null || name.isBlank() ? "Main campus" : name.strip();
		Sql.update(store, "insert into campuses (studio_id, name) values ({studio}, ?) on conflict do nothing", name.length() > 60 ? name.substring(0, 60) : name);
		return read(store);

	}

	/** Each room (lower case) and its campus's id; a room not placed is in the first campus. */
	static Map<String, Long> roomCampus ( PostgresStore store ) throws Exception {

		long first = campuses(store).getFirst().id();
		Map<String, Long> placed = new HashMap<>(), all = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select room, campus_id from room_campuses where studio_id = {studio}") ) placed.put(((String) r[0]).toLowerCase(Locale.ROOT), ((Number) r[1]).longValue());
		for ( String room : rooms() ) all.put(room.toLowerCase(Locale.ROOT), placed.getOrDefault(room.toLowerCase(Locale.ROOT), first));
		return all;

	}

	/** The rooms in any of these campuses (by name), for filtering schedules. */
	static List<String> roomsIn ( PostgresStore store, List<String> campusNames ) throws Exception {

		List<Campus> all = campuses(store);
		List<Long> ids = campusNames.stream().map(n -> find(all, n)).filter(java.util.Objects::nonNull).map(Campus::id).toList();
		Map<String, Long> map = roomCampus(store);
		return rooms().stream().filter(r -> ids.contains(map.get(r.toLowerCase(Locale.ROOT)))).toList();

	}

	/** The places of one kind (storage or meeting), by name. */
	static List<Place> places ( PostgresStore store, String kind ) throws Exception {

		List<Place> places = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, kind, name, campus_id from locations where studio_id = {studio} and kind = ? order by lower(name)", kind) )
			places.add(new Place(((Number) r[0]).longValue(), (String) r[1], (String) r[2], r[3] == null ? null : ((Number) r[3]).longValue()));
		return places;

	}

	/** The campus a kiosk shows, or null for all of them. */
	static Long kioskCampus ( PostgresStore store, String kiosk ) throws Exception {

		return store == null || kiosk == null ? null : Sql.one(store, "select campus_id from kiosk_campuses where studio_id = {studio} and kiosk = ?", kiosk);

	}

	/** Campuses past the first, which the PointeHQ bill charges for. */
	static int extraCampuses ( PostgresStore store ) throws Exception { return store == null ? 0 : Math.max(0, campuses(store).size() - 1); }

	// ---- travel ----

	/**
	 * A warning when one of these teachers (a stored teacher field) can't get between this commitment (in room, start to
	 * end) and their next or previous one at another campus that day; null when every trip fits or no times are set.
	 * ignore is the class or rehearsal being saved.
	 */
	static String travel ( PostgresStore store, LocalDate date, LocalTime start, LocalTime end, String room, String teachers, String ignore ) throws Exception {

		if ( store == null || teachers == null || teachers.isBlank() ) return null;
		List<Campus> all = campuses(store);
		if ( all.size() < 2 ) return null;
		Map<String, Long> rooms = roomCampus(store);
		Map<String, Integer> minutes = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select a, b, minutes from travel_times where studio_id = {studio}") ) minutes.put(r[0] + "-" + r[1], ((Number) r[2]).intValue());
		Long here = rooms.get(room == null ? "" : room.toLowerCase(Locale.ROOT));
		if ( here == null || minutes.isEmpty() ) return null;

		List<String[]> others = new ArrayList<>(); // name, start, end, room, teacher
		for ( Map<EntityField, String> c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(date) )
			others.add(new String[]{ c.get(NAME), c.get(START_TIME), c.get(END_TIME), c.get(LOCATION), c.get(TEACHER) });
		for ( String line : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(date.toString()) ) {
			String[] r = line.split(", "); // name, date, start, end, studio, teacher, roles
			if ( r.length > 5 ) others.add(new String[]{ r[0], r[2], r[3], r[4], r[5] });
		}
		for ( String[] o : others ) {
			String who = SchedulesRegistry.sharedTeacher(teachers, o[4]);
			Long there = rooms.get(o[3] == null ? "" : o[3].toLowerCase(Locale.ROOT));
			if ( who == null || o[0].equals(ignore) || there == null || there.equals(here) ) continue;
			LocalTime oStart = Chronos.getStandardizedTime(o[1]), oEnd = Chronos.getStandardizedTime(o[2]);
			long gap = !oStart.isBefore(end) ? ChronoUnit.MINUTES.between(end, oStart) : !oEnd.isAfter(start) ? ChronoUnit.MINUTES.between(oEnd, start) : -1;
			Integer trip = minutes.get(Math.min(here, there) + "-" + Math.max(here, there));
			if ( gap >= 0 && trip != null && gap < trip )
				return who + " has " + gap + " minutes between this and " + o[0] + " (" + name(all, there) + ") on " + date.format(StudentPages.DAY) + ", and the trip from "
					   + name(all, here) + " takes " + trip + ". It's saved; change it if they can't make it.";
		}
		return null;

	}

	/** As travel, for a weekly class: checked on the next date of each of its days ("Mon"). */
	static String travelWeekly ( PostgresStore store, String[] days, LocalTime start, LocalTime end, String room, String teachers, String ignore ) throws Exception {

		for ( String day : days )
			for ( DayOfWeek d : DayOfWeek.values() )
				if ( d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).equalsIgnoreCase(day) ) {
					String warning = travel(store, Chronos.today().with(TemporalAdjusters.nextOrSame(d)), start, end, room, teachers, ignore);
					if ( warning != null ) return warning;
				}
		return null;

	}


	// ---- the page ----

	private static void page ( Context ctx ) throws Exception {

		boolean admins = Session.allows(PERM_ADMINS), schedules = Session.allows(PERM_SCHEDULES);
		if ( !admins && !schedules ) {
			Web.allowed(ctx, PERM_SCHEDULES);
			return;
		}
		PostgresStore store = Uploads.store();
		View view = new View("Campuses and locations", "/settings");
		if ( store == null ) {
			Web.render(ctx, view.add(View.Block.note(null, "Campuses need the PointeHQ service.", List.of())));
			return;
		}
		List<Campus> all = campuses(store);
		List<String> names = all.stream().map(Campus::name).toList();
		Map<String, Long> rooms = roomCampus(store);
		List<View.Row> campusRows = new ArrayList<>();
		for ( Campus c : all ) {
			long n = rooms.values().stream().filter(id -> id == c.id()).count();
			campusRows.add(new View.Row(List.of(View.Cell.of(c.name()), View.Cell.of(n + (n == 1 ? " studio" : " studios"))),
				   admins && all.size() > 1 ? List.of(View.Action.danger("Remove", PAGE + "/campuses/" + c.id() + "/remove", "Remove " + c.name() + "? Each campus past the first is on your PointeHQ bill; removing it takes it off from your next renewal.")) : List.of()));
		}
		view.add(View.Block.table("Campuses", new View.Table(List.of("Campus", "Studios"), campusRows, ""), List.of()));
		if ( admins ) {
			view.add(View.Block.form("Add a campus", "Each campus past the first adds $" + CAMPUS_DOLLARS + " a month to your PointeHQ bill, from your next renewal.",
				   new View.Inline(PAGE + "/campuses", List.of(new View.Filter("name", "Campus name", "", null)), "Add campus")));
			for ( Campus c : all )
				view.aside(View.Block.form("Rename " + c.name(), null, new View.Inline(PAGE + "/campuses/" + c.id() + "/rename", List.of(new View.Filter("name", "New name", c.name(), null)), "Rename")));
		}

		if ( schedules ) {
			List<View.Row> roomRows = new ArrayList<>();
			for ( String room : rooms() ) roomRows.add(new View.Row(List.of(View.Cell.of(room), View.Cell.of(name(all, rooms.get(room.toLowerCase(Locale.ROOT))))), List.of()));
			view.add(View.Block.table("Studios (rooms)", new View.Table(List.of("Studio", "Campus"), roomRows, "No studios yet. Add them in Settings."), List.of()));
			if ( all.size() > 1 && !rooms().isEmpty() )
				view.add(View.Block.form("Move a studio", null, new View.Inline(PAGE + "/rooms", List.of(new View.Filter("room", "Studio", "", rooms()), new View.Filter("campus", "Campus", "", names)), "Move")));

			for ( String kind : List.of("meeting", "storage") ) {
				boolean storage = kind.equals("storage");
				List<View.Row> rows = new ArrayList<>();
				for ( Place p : places(store, kind) )
					rows.add(new View.Row(List.of(View.Cell.of(p.name()), View.Cell.of(p.campus() == null ? OUTSIDE : name(all, p.campus()))),
						   List.of(View.Action.danger("Remove", PAGE + "/places/" + p.id() + "/remove", "Remove " + p.name() + "?"))));
				view.add(View.Block.table(storage ? "Storage (stock and costumes)" : "Meeting areas (fittings and meetings)", new View.Table(List.of("Name", "Where"), rows,
					   storage ? "No storage yet: a closet, a costume room or a rented unit." : "No meeting areas yet: a lobby corner or an office."), List.of()));
				List<String> where = new ArrayList<>(names);
				if ( storage ) where.add(OUTSIDE);
				view.add(View.Block.form(storage ? "Add storage" : "Add a meeting area", null, new View.Inline(PAGE + "/places", List.of(new View.Filter("kind", "", kind, null, "hidden"),
					   new View.Filter("name", "Name", "", null), new View.Filter("campus", "Where", "", where)), "Add")));
			}

			if ( all.size() > 1 ) {
				Map<String, Integer> minutes = new HashMap<>();
				for ( Object[] r : Sql.rows(store, "select a, b, minutes from travel_times where studio_id = {studio}") ) minutes.put(r[0] + "-" + r[1], ((Number) r[2]).intValue());
				List<View.Row> rows = new ArrayList<>();
				for ( int i = 0; i < all.size(); i++ )
					for ( int j = i + 1; j < all.size(); j++ ) {
						Integer m = minutes.get(Math.min(all.get(i).id(), all.get(j).id()) + "-" + Math.max(all.get(i).id(), all.get(j).id()));
						rows.add(new View.Row(List.of(View.Cell.of(all.get(i).name() + " – " + all.get(j).name()), View.Cell.of(m == null ? "Not set" : m + " min")), List.of()));
					}
				view.add(View.Block.table("Travel time", new View.Table(List.of("Between", "Minutes"), rows, ""), List.of()));
				view.add(View.Block.form("Set a travel time", "Saving a class or rehearsal warns when a teacher has less time than this to get to their next one at another campus.",
					   new View.Inline(PAGE + "/travel", List.of(new View.Filter("from", "From", "", names), new View.Filter("to", "To", "", names), new View.Filter("minutes", "Minutes", "", null)), "Save")));
			}
		}
		Web.render(ctx, view);

	}

	// ---- helpers ----

	interface Change { String run ( PostgresStore store ) throws Exception; }

	private static void change ( Context ctx, EntityField permission, Change change ) throws Exception { change(ctx, permission, change, PAGE); }

	/** Runs a change: null means done (back to the page), "" not found, anything else is what to fix. */
	private static void change ( Context ctx, EntityField permission, Change change, String back ) throws Exception {

		if ( !Web.allowed(ctx, permission) ) return;
		PostgresStore store = Uploads.store();
		String problem = store == null ? "" : change.run(store);
		if ( problem == null ) ctx.redirect(back);
		else if ( problem.isEmpty() ) Web.notFound(ctx);
		else {
			ctx.status(HttpStatus.BAD_REQUEST);
			Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, problem, List.of(View.Action.link("Back", back)))));
		}

	}

	private static List<Campus> read ( PostgresStore store ) throws Exception {

		List<Campus> all = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name from campuses where studio_id = {studio} order by id") ) all.add(new Campus(((Number) r[0]).longValue(), (String) r[1]));
		return all;

	}

	private static Campus campus ( PostgresStore store, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : campuses(store).stream().filter(c -> c.id() == Long.parseLong(id)).findFirst().orElse(null);

	}

	private static Campus find ( List<Campus> all, String name ) {

		return name == null ? null : all.stream().filter(c -> c.name().equalsIgnoreCase(name.strip())).findFirst().orElse(null);

	}

	static String name ( List<Campus> all, Long id ) { return all.stream().filter(c -> id != null && c.id() == id).map(Campus::name).findFirst().orElse(""); }

	private static String text ( Context ctx, String field ) {

		String v = ctx.formParam(field) == null ? "" : ctx.formParam(field).strip();
		return v.isEmpty() || v.length() > 60 ? null : v;

	}

	static List<String> rooms () { return EntityMapper.get(StudiosRegistry.class).getAllStudioNames().stream().distinct().toList(); }

}
