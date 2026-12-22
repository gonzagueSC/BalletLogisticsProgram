package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.StudiosRegistry;
import control.Session;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Meetings between families and teachers: a teacher (a role that counts as teacher, or the top role) opens slots for
 * themself; staff with Schedules open conference slots for several teachers at once. Families book an open slot in the
 * portal for one of their children, with a note. Either side cancels up to 24 hours before, which opens the slot again.
 * Both are emailed on booking and cancelling, and reminded the day before (the hourly job). A room, when given, isn't
 * double-booked by another meeting.
 */
final class Meetings {

	private Meetings () { }

	private static final String BASE = "/meetings", PORTAL = "/parent/meetings", ANY_ROOM = "No room";
	private static final DateTimeFormatter TIME = new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("h:mm a").toFormatter(Locale.US);
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE, MMMM d 'at' h:mm a", Locale.US);
	private static final String ROW = "select id, teacher, starts, minutes, mode, link, room, account, student, note from meeting_slots where studio_id = {studio}";

	record Slot( long id, String teacher, Instant starts, int minutes, String mode, String link, String room, String account, String student, String note ) {

		boolean open () { return account == null; }

		String when () { return starts.atZone(Core.Utilities.Chronos.zone()).format(WHEN) + " (" + minutes + " min)"; }

		String where () { return mode.equals("video") ? "Video" + (link == null || link.isBlank() ? "" : ": " + link) : "In person" + (room == null || room.isBlank() ? "" : ", " + room); }

		boolean cancellable () { return starts.isAfter(Instant.now().plus(24, ChronoUnit.HOURS)); }

	}

	interface Work { String run ( PostgresStore store ) throws Exception; }

	static void register ( Web.Site site ) {

		site.get(BASE, Meetings::staffPage);
		site.post(BASE + "/slots", ctx -> staff(ctx, store -> {
			LocalDate first = StudentPages.date(form(ctx, "first"), null), last = form(ctx, "last").isEmpty() ? first : StudentPages.date(form(ctx, "last"), null);
			LocalTime from = time(form(ctx, "from")), to = time(form(ctx, "to"));
			String length = form(ctx, "minutes"), mode = "Video".equals(form(ctx, "mode")) ? "video" : "in_person", link = form(ctx, "link"), room = form(ctx, "room");
			List<String> teachers = Session.allows(PERM_SCHEDULES) && !ctx.formParams("teachers").isEmpty()
				   ? teachers().entrySet().stream().filter(e -> ctx.formParams("teachers").contains(e.getValue())).map(Map.Entry::getKey).toList() : List.of(SignedIn.adminID());
			if ( first == null || last == null || last.isBefore(first) || ChronoUnit.DAYS.between(first, last) > 31 || from == null || to == null || !to.isAfter(from) || !length.matches("\\d{1,3}")
				   || Integer.parseInt(length) < 5 || Integer.parseInt(length) > 240 || link.length() > 300 || !link.isEmpty() && !link.startsWith("https://")
				   || !room.isEmpty() && !room.equals(ANY_ROOM) && !rooms().contains(room) || teachers.isEmpty() )
				return refuse(ctx, "Slots need a first day (and a last day within a month), from and to times like 4:00 PM, a length of 5 to 240 minutes, and a video link starting https:// if any.");
			if ( !Session.allows(PERM_SCHEDULES) && !teachers().containsKey(SignedIn.adminID()) ) return refuse(ctx, "Only teachers open their own meeting slots.");
			int minutes = Integer.parseInt(length), made = 0;
			for ( LocalDate day = first; !day.isAfter(last); day = day.plusDays(1) )
				for ( LocalTime t = from; !t.plusMinutes(minutes).isAfter(to) && t.isAfter(from.minusMinutes(1)); t = t.plusMinutes(minutes) ) {
					Instant starts = LocalDateTime.of(day, t).atZone(Core.Utilities.Chronos.zone()).toInstant();
					if ( starts.isBefore(Instant.now()) ) continue;
					for ( String teacher : teachers ) {
						boolean clash = Sql.one(store, "select count(*) from meeting_slots where studio_id = {studio} and starts < ? and starts + make_interval(mins => minutes) > ? and (teacher = ?"
							   + (room.isEmpty() || room.equals(ANY_ROOM) ? "" : " or room = ?") + ")", room.isEmpty() || room.equals(ANY_ROOM)
							   ? new Object[]{ Timestamp.from(starts.plus(minutes, ChronoUnit.MINUTES)), Timestamp.from(starts), teacher }
							   : new Object[]{ Timestamp.from(starts.plus(minutes, ChronoUnit.MINUTES)), Timestamp.from(starts), teacher, room }) > 0;
						if ( clash ) continue; // the teacher (or the room) is already taken then
						Sql.update(store, "insert into meeting_slots (studio_id, teacher, starts, minutes, mode, link, room, created_by) values ({studio}, ?, ?, ?, ?, ?, ?, ?)", teacher, Timestamp.from(starts),
							   minutes, mode, link.isEmpty() ? null : link, room.isEmpty() || room.equals(ANY_ROOM) ? null : room, SignedIn.adminID());
						made++;
					}
					if ( t.plusMinutes(minutes).isBefore(t) ) break; // past midnight
				}
			ServerMain.LOG.info("Meeting slots opened: studio=" + ServerMain.studioKey(ctx) + " slots=" + made + " admin=" + SignedIn.adminID());
			return BASE;
		}));
		site.get(BASE + "/slots/{s}/edit", ctx -> staff(ctx, store -> {
			Slot s = slot(store, ctx.pathParam("s"));
			if ( s == null || !mine(s) ) return null;
			List<String> roomChoices = new ArrayList<>(List.of(ANY_ROOM));
			roomChoices.addAll(rooms());
			Web.render(ctx, new View("Edit meeting slot", BASE).add(View.Block.form(s.when(), s.open() ? null : "Booked: the family is emailed the change.", new View.Inline(BASE + "/slots/" + s.id() + "/edit",
				   List.of(new View.Filter("mode", "How", s.mode().equals("video") ? "Video" : "In person", List.of("In person", "Video")),
					   new View.Filter("link", "Video link", s.link() == null ? "" : s.link(), null), new View.Filter("room", "Room (in person)", s.room() == null ? ANY_ROOM : s.room(), roomChoices)), "Save"))));
			return "";
		}));
		site.post(BASE + "/slots/{s}/edit", ctx -> staff(ctx, store -> {
			Slot s = slot(store, ctx.pathParam("s"));
			if ( s == null || !mine(s) ) return null;
			String mode = "Video".equals(form(ctx, "mode")) ? "video" : "in_person", link = form(ctx, "link"), room = form(ctx, "room");
			if ( link.length() > 300 || !link.isEmpty() && !link.startsWith("https://") || !room.isEmpty() && !room.equals(ANY_ROOM) && !rooms().contains(room) )
				return refuse(ctx, "A video link starts with https://, and the room is one of the studio's.");
			boolean roomTaken = !room.isEmpty() && !room.equals(ANY_ROOM) && Sql.one(store, "select count(*) from meeting_slots where studio_id = {studio} and id <> ? and room = ? and starts < ? and starts + make_interval(mins => minutes) > ?",
				   s.id(), room, Timestamp.from(s.starts().plus(s.minutes(), ChronoUnit.MINUTES)), Timestamp.from(s.starts())) > 0;
			if ( roomTaken ) return refuse(ctx, room + " already has a meeting then.");
			Sql.update(store, "update meeting_slots set mode = ?, link = ?, room = ? where studio_id = {studio} and id = ?", mode, link.isEmpty() ? null : link, room.isEmpty() || room.equals(ANY_ROOM) ? null : room, s.id());
			if ( !s.open() ) tell(site, ctx, store, slot(store, String.valueOf(s.id())), "changed", "Meeting details changed");
			return BASE;
		}));
		site.post(BASE + "/slots/{s}/remove", ctx -> staff(ctx, store -> {
			Slot s = slot(store, ctx.pathParam("s"));
			if ( s == null || !mine(s) ) return null;
			if ( !s.open() ) return refuse(ctx, "This slot is booked: cancel the meeting first.");
			Sql.update(store, "delete from meeting_slots where studio_id = {studio} and id = ? and account is null", s.id());
			return BASE;
		}));
		site.post(BASE + "/slots/{s}/cancel", ctx -> staff(ctx, store -> {
			Slot s = slot(store, ctx.pathParam("s"));
			if ( s == null || !mine(s) || s.open() ) return null;
			if ( !s.cancellable() ) return refuse(ctx, "A meeting can be cancelled up to 24 hours before it starts. Message the family instead.");
			cancel(site, ctx, store, s, "the teacher");
			return BASE;
		}));

		site.config().routes.get(PORTAL, ParentPages.parentPage(site, false, Meetings::portal));
		site.config().routes.get(PORTAL + "/{s}", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			Slot s = store == null ? null : slot(store, ctx.pathParam("s"));
			if ( s == null || !s.open() || s.starts().isBefore(Instant.now()) ) {
				Web.notFound(ctx);
				return;
			}
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<String> kids = ParentPages.parents().children(ParentPages.signedIn(ctx)).stream().filter(students.getOrderedIDs()::contains).map(k -> students.getDisplay(k) + " · " + k).toList();
			if ( kids.isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Book a meeting", PORTAL).add(View.Block.form(teacherName(s.teacher()) + ", " + s.when(), s.where() + ". You can cancel up to 24 hours before.",
				   new View.Inline(PORTAL + "/" + s.id(), List.of(new View.Filter("student", "About", kids.getFirst(), kids), View.Filter.textarea("note", "What you'd like to talk about (optional)", "")), "Book"))));
		}));
		site.config().routes.post(PORTAL + "/{s}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			Slot s = store == null ? null : slot(store, ctx.pathParam("s"));
			String picked = form(ctx, "student"), student = picked.contains(" · ") ? picked.substring(picked.lastIndexOf(" · ") + 3) : "", note = form(ctx, "note"), account = ParentPages.signedIn(ctx);
			if ( s == null || s.starts().isBefore(Instant.now()) || !ParentPages.parents().children(account).contains(student) || note.length() > 1000 ) {
				Web.notFound(ctx);
				return;
			}
			int booked = Sql.update(store, "update meeting_slots set account = ?, student = ?, note = ?, booked_at = now() where studio_id = {studio} and id = ? and account is null",
				   account, student, note.isEmpty() ? null : store.seal(note.getBytes(StandardCharsets.UTF_8), "meeting"), s.id());
			if ( booked == 0 ) { // someone else took it a moment ago
				ctx.status(409);
				Web.render(ctx, new View("Already taken", PORTAL).add(View.Block.note(null, "Someone booked this time a moment ago. Please choose another.", List.of(View.Action.link("Back", PORTAL)))));
				return;
			}
			Slot mine = slot(store, String.valueOf(s.id()));
			tell(site, ctx, store, mine, "booked", "Meeting booked");
			ctx.redirect(PORTAL);
		}));
		site.config().routes.post(PORTAL + "/{s}/cancel", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			Slot s = store == null ? null : slot(store, ctx.pathParam("s"));
			if ( s == null || !ParentPages.signedIn(ctx).equals(s.account()) ) {
				Web.notFound(ctx);
				return;
			}
			if ( !s.cancellable() ) {
				ctx.status(400);
				Web.render(ctx, new View("Not cancelled", PORTAL).add(View.Block.note(null, "A meeting can be cancelled up to 24 hours before it starts. Please message the studio instead.", List.of(View.Action.link("Back", PORTAL)))));
				return;
			}
			cancel(site, ctx, store, s, "the family");
			ctx.redirect(PORTAL);
		}));

	}

	/** Reminders for tomorrow's meetings, to the family and the teacher, once each (the hourly job). */
	static void remind ( StudioDirectory studios, LocalDate today, java.util.function.Function<String, String> origin ) throws Exception {

		if ( studios.database() == null ) return;
		List<String> keys = new ArrayList<>();
		try ( Connection c = studios.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select distinct s.subdomain from studios s join meeting_slots m on m.studio_id = s.id where m.account is not null and m.starts > now()"); ResultSet r = q.executeQuery() ) {
			while ( r.next() ) keys.add(r.getString(1));
		}
		for ( String key : keys ) {
			Studio studio = studios.find(key);
			if ( studio == null ) continue;
			try {
				synchronized ( studio ) {
					studio.run(() -> SignedIn.run(null, () -> {
						PostgresStore store = (PostgresStore) studio.store();
						LocalDate tomorrow = Zones.local(today).plusDays(1);
						for ( Slot s : slots(store, " and account is not null and starts >= ? and starts < ?", Timestamp.from(tomorrow.atStartOfDay(Core.Utilities.Chronos.zone()).toInstant()),
							   Timestamp.from(tomorrow.plusDays(1).atStartOfDay(Core.Utilities.Chronos.zone()).toInstant())) )
							send(store, s, "reminder", "Reminder: meeting tomorrow", origin.apply(key));
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Meeting reminders failed for a studio: studio=" + key, e);
			}
		}

	}

	private static void staffPage ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			boolean schedules = Session.allows(PERM_SCHEDULES);
			Map<String, String> teachers = teachers();
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> rows = new ArrayList<>();
			for ( Slot s : slots(store, " and starts > now() - interval '1 hour'" + (schedules ? "" : " and teacher = ?") + " order by starts", schedules ? new Object[0] : new Object[]{ SignedIn.adminID() }) ) {
				List<View.Action> actions = new ArrayList<>();
				if ( mine(s) ) {
					actions.add(View.Action.link("Edit", BASE + "/slots/" + s.id() + "/edit"));
					if ( s.open() ) actions.add(View.Action.danger("Remove", BASE + "/slots/" + s.id() + "/remove", "Remove this open slot?"));
					else if ( s.cancellable() ) actions.add(View.Action.danger("Cancel meeting", BASE + "/slots/" + s.id() + "/cancel", "Cancel this meeting? The family is emailed and the slot opens again."));
				}
				String who = s.open() ? "Open" : ParentPages.parents().name(s.account()) + (s.student() == null || !students.getOrderedIDs().contains(s.student()) ? "" : ", about " + students.getDisplay(s.student()));
				rows.add(new View.Row(List.of(View.Cell.of(s.when()), View.Cell.of(teacherName(s.teacher())), View.Cell.of(s.where()), View.Cell.of(who), View.Cell.of(s.note())), actions));
			}
			List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("first", "Day (MM/DD/YYYY)", "", null), new View.Filter("last", "Through (optional, for several days)", "", null),
				   new View.Filter("from", "From", "4:00 PM", null), new View.Filter("to", "To", "6:00 PM", null), new View.Filter("minutes", "Each meeting (minutes)", "15", null),
				   new View.Filter("mode", "How", "In person", List.of("In person", "Video")), new View.Filter("link", "Video link (your Zoom or Meet, if video)", "", null)));
			List<String> roomChoices = new ArrayList<>(List.of(ANY_ROOM));
			roomChoices.addAll(rooms());
			fields.add(new View.Filter("room", "Room (in person)", ANY_ROOM, roomChoices));
			if ( schedules && !teachers.isEmpty() ) fields.add(new View.Filter("teachers", "For these teachers (conference slots; none ticked: just you)", "", new ArrayList<>(teachers.values()), "checks"));
			Web.render(ctx, new View("Meetings", null)
				   .add(View.Block.table(schedules ? "Upcoming slots and meetings" : "Your slots and meetings", new View.Table(List.of("When", "Teacher", "Where", "With", "Note"), rows,
					   "No slots yet. Open some below and families can book them in the portal."), List.of()))
				   .add(View.Block.form("Open meeting slots", "Families book these in the portal. Times overlapping the teacher's other slots, or the room's, are skipped.",
					   new View.Inline(BASE + "/slots", fields, "Open slots"))));
			return "";
		});

	}

	private static void portal ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String account = ParentPages.signedIn(ctx);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> mine = new ArrayList<>(), open = new ArrayList<>();
		for ( Slot s : slots(store, " and account = ? and starts > now() order by starts", account) )
			mine.add(new View.Row(List.of(View.Cell.of(s.when()), View.Cell.of(teacherName(s.teacher())), View.Cell.of(s.where()),
				   View.Cell.of(s.student() == null || !students.getOrderedIDs().contains(s.student()) ? "" : students.getDisplay(s.student()))),
				   s.cancellable() ? List.of(View.Action.danger("Cancel", PORTAL + "/" + s.id() + "/cancel", "Cancel this meeting? The teacher is emailed.")) : List.of()));
		for ( Slot s : slots(store, " and account is null and starts > now() + interval '1 hour' order by starts limit 200") )
			open.add(new View.Row(List.of(View.Cell.of(s.when()), View.Cell.of(teacherName(s.teacher())), View.Cell.of(s.where())), List.of(View.Action.link("Book", PORTAL + "/" + s.id()))));
		Web.render(ctx, new View("Meetings with teachers", null)
			   .add(View.Block.table("Your meetings", new View.Table(List.of("When", "With", "Where", "About"), mine, "None booked."), List.of()))
			   .add(View.Block.table("Open times", new View.Table(List.of("When", "Teacher", "Where"), open, "No open times right now. Teachers open them before conferences."), List.of())));

	}

	private static void cancel ( Web.Site site, Context ctx, PostgresStore store, Slot s, String by ) throws Exception {

		tell(site, ctx, store, s, "cancelled", "Meeting cancelled by " + by);
		Sql.update(store, "update meeting_slots set account = null, student = null, note = null, booked_at = null where studio_id = {studio} and id = ?", s.id());

	}

	private static void tell ( Web.Site site, Context ctx, PostgresStore store, Slot s, String what, String subject ) throws Exception {

		send(store, s, what + ":" + System.currentTimeMillis(), subject, site.origin(ctx));

	}

	/** Emails the family and the teacher about the meeting, once per what. */
	private static void send ( PostgresStore store, Slot s, String what, String subject, String origin ) throws Exception {

		String studio = EntityMapper.get(ConfigEntity.class).studioName(), body = subject + ": " + s.when() + ", " + s.where() + ".\n";
		String family = ParentPages.parents().getOrderedIDs().contains(s.account()) ? ParentPages.parents().getFieldValue(s.account(), EMAIL) : null;
		String teacher = EntityMapper.get(AdminRegistry.class).getFieldValue(s.teacher(), EMAIL);
		if ( Mail.isAddress(family) ) Mail.queue(store, studio, new Mail.Message(family, null, subject, "Hello,\n\n" + body + "With " + teacherName(s.teacher()) + ".\n\nYour meetings: " + origin + PORTAL + "\n"),
			   "meeting:" + s.id() + ":" + what + ":family");
		if ( Mail.isAddress(teacher) ) Mail.queue(store, studio, new Mail.Message(teacher, null, subject, "Hello,\n\n" + body + "With " + ParentPages.parents().name(s.account()) + ".\n\n"
			   + (s.note().isEmpty() ? "" : "Their note: " + s.note() + "\n\n") + "Your meetings: " + origin + BASE + "\n"), "meeting:" + s.id() + ":" + what + ":teacher");

	}

	/** Every booked meeting, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("starts,minutes,teacher,mode,room,account,student,note\n");
		for ( Slot s : slots(store, " and account is not null order by starts") )
			csv.append(String.join(",", java.util.stream.Stream.of(s.starts().toString(), String.valueOf(s.minutes()), teacherName(s.teacher()), s.mode(), s.room() == null ? "" : s.room(),
				   s.account(), s.student() == null ? "" : s.student(), s.note()).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	/** Admins who can meet families: roles that count as teacher, and the top role; by ID, with their names. */
	static Map<String, String> teachers () {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		Map<String, String> map = new LinkedHashMap<>();
		for ( String id : admins.getOrderedIDs() ) {
			String role = admins.roleOf(id);
			if ( admins.isActive(id) && (roles.countsAsTeacher(role) || roles.isTopRole(role)) ) map.put(id, teacherName(id));
		}
		return map;

	}

	private static String teacherName ( String admin ) {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		String first = admins.getFieldValue(admin, FIRST_NAME), last = admins.getFieldValue(admin, LAST_NAME), user = admins.getFieldValue(admin, USERNAME);
		String name = ((first == null ? "" : first) + " " + (last == null ? "" : last)).strip();
		return name.isEmpty() ? user == null ? "A teacher" : user : name;

	}

	/** The signed-in admin may change the slot: it's theirs, or they have Schedules. */
	private static boolean mine ( Slot s ) { return s.teacher().equals(SignedIn.adminID()) || Session.allows(PERM_SCHEDULES); }

	private static List<Slot> slots ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Slot> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, ROW + where, values) )
			list.add(new Slot(((Number) r[0]).longValue(), (String) r[1], ((Timestamp) r[2]).toInstant(), ((Number) r[3]).intValue(), (String) r[4], (String) r[5], (String) r[6], (String) r[7], (String) r[8],
				   r[9] == null ? "" : new String(store.open((byte[]) r[9], "meeting"), StandardCharsets.UTF_8)));
		return list;

	}

	private static Slot slot ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Slot> found = slots(store, " and id = ?", Long.parseLong(id));
		return found.isEmpty() ? null : found.getFirst();

	}

	/** Teachers, the top role and Schedules see the meetings pages. */
	private static void staff ( Context ctx, Work work ) throws Exception {

		if ( !teachers().containsKey(SignedIn.adminID()) && !Session.allows(PERM_SCHEDULES) && !Web.allowed(ctx, PERM_SCHEDULES) ) return;
		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	/** Where an in-person meeting can be: the studio's rooms and meeting areas. */
	private static List<String> rooms () throws Exception {

		List<String> rooms = new ArrayList<>(Locations.rooms());
		if ( Uploads.store() != null ) for ( Locations.Place p : Locations.places(Uploads.store(), "meeting") ) if ( !rooms.contains(p.name()) ) rooms.add(p.name());
		return rooms;

	}

	private static LocalTime time ( String text ) {

		try {
			return LocalTime.parse(text.strip().toUpperCase(Locale.US).replaceAll("\\s+", " "), TIME);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static String refuse ( Context ctx, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", BASE).add(View.Block.note(null, why, List.of(View.Action.link("Back", BASE)))));
		return "";

	}

}
