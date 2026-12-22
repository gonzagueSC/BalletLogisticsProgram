package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Reports.PdfSchedule;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A calendar link (iCalendar) per parent and per staff member, for Google Calendar, Apple Calendar, Outlook and the
 * rest. Families get their children's classes, rehearsals, shows and meetings; staff get what they teach and the
 * meetings booked with them. The link is long and secret (only its hash finds it; the link itself is kept sealed so
 * the page can show it again) and can be reset if it leaks. Titles are the class or show name only: no medical or
 * money details. Covers 30 days back to 6 months ahead.
 */
final class CalendarFeed {

	private CalendarFeed () { }

	static final String PARENT = "/parent/calendar", STAFF = "/calendar-feed", FEED = "/feeds/";
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"), DATE = DateTimeFormatter.ofPattern("yyyyMMdd"),
		   SLOT_DAY = DateTimeFormatter.ofPattern("MM/dd/yyyy");

	/** One event; who lists the dancers it's for (a parent with several children), empty otherwise. */
	private record Event( String key, LocalDate date, LocalTime start, LocalTime end, Instant at, int minutes, String title, String where, String about, boolean cancelled,
	                      List<String> who ) { }

	static void register ( Web.Site site ) {

		site.config().routes.get(FEED + "{file}", ServerMain.inStudio(site.studios(), site.baseDomain(), CalendarFeed::feed));
		site.config().routes.get(PARENT, ParentPages.parentPage(site, false, ctx -> page(ctx, site, "parent:" + ParentPages.signedIn(ctx), PARENT)));
		site.config().routes.post(PARENT + "/reset", ParentPages.parentPage(site, true, ctx -> reset(ctx, "parent:" + ParentPages.signedIn(ctx), PARENT)));
		site.get(STAFF, ctx -> page(ctx, site, "admin:" + SignedIn.adminID(), STAFF));
		site.post(STAFF + "/reset", ctx -> reset(ctx, "admin:" + SignedIn.adminID(), STAFF));

	}

	// ---- the page with the link ----

	private static void page ( Context ctx, Web.Site site, String owner, String base ) throws Exception {

		PostgresStore store = Uploads.store();
		View view = new View("Calendar feed", null);
		if ( store == null ) {
			Web.render(ctx, view.add(View.Block.note(null, "The calendar feed needs the PointeHQ service.", List.of())));
			return;
		}
		String token = token(store, owner);
		if ( token == null ) token = reset(store, owner);
		String link = site.origin(ctx) + FEED + token + ".ics";
		view.add(View.Block.facts("Your calendar link", List.of(new View.Fact("Link", link), new View.Fact("Apple Calendar", link.replaceFirst("^https?://", "webcal://"))),
			   List.of(View.Action.danger("Reset the link", base + "/reset", "Reset the link? Calendars using the old one stop updating until you add the new one."))));
		view.add(View.Block.note("How to add it", (base.equals(PARENT) ? "Your children's classes, rehearsals, shows and meetings" : "The classes and rehearsals you teach and the meetings booked with you")
			   + " show in your own calendar. Google Calendar: Other calendars, +, From URL, and paste the link. Apple Calendar: File, New Calendar Subscription. Outlook: Add calendar, Subscribe from web."
			   + " Google refreshes it every few hours; Apple and Outlook sooner. Keep the link private: anyone with it can see the schedule. If it gets out, reset it.", List.of()));
		Web.render(ctx, view);

	}

	private static void reset ( Context ctx, String owner, String base ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		reset(store, owner);
		ServerMain.LOG.info("Calendar link reset: studio=" + ServerMain.studioKey(ctx) + " owner=" + owner);
		ctx.redirect(base);

	}

	/** A new secret link for owner, replacing any old one. */
	private static String reset ( PostgresStore store, String owner ) throws Exception {

		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		Sql.update(store, """
			   insert into calendar_feeds (studio_id, owner, token_hash, token) values ({studio}, ?, ?, ?)
			   on conflict (studio_id, owner) do update set token_hash = excluded.token_hash, token = excluded.token, created = now()""",
			   owner, hash(token), store.seal(token.getBytes(StandardCharsets.UTF_8), "calendar:" + owner));
		return token;

	}

	private static String token ( PostgresStore store, String owner ) throws Exception {

		List<Object[]> r = Sql.rows(store, "select token from calendar_feeds where studio_id = {studio} and owner = ?", owner);
		return r.isEmpty() ? null : new String(store.open((byte[]) r.getFirst()[0], "calendar:" + owner), StandardCharsets.UTF_8);

	}

	private static String hash ( String token ) { return Uploads.sha256(token.getBytes(StandardCharsets.UTF_8)); }

	// ---- the feed ----

	/** No session: the secret link is the key. Errors are logged here, without the path, so the link stays out of the log. */
	private static void feed ( Context ctx ) {

		try {
			PostgresStore store = Uploads.store();
			String file = ctx.pathParam("file"), token = file.endsWith(".ics") ? file.substring(0, file.length() - 4) : file;
			List<Object[]> found = store == null || !token.matches("[A-Za-z0-9_-]{43}") ? List.of()
				   : Sql.rows(store, "select owner from calendar_feeds where studio_id = {studio} and token_hash = ?", hash(token));
			List<Event> events = found.isEmpty() ? null : events(store, (String) found.getFirst()[0]);
			if ( events == null ) {
				ctx.status(404).result("Not found.");
				return;
			}
			ctx.header("Cache-Control", "private, max-age=900").header("X-Robots-Tag", "noindex").contentType("text/calendar; charset=utf-8")
			   .result(ics(EntityMapper.get(ConfigEntity.class).studioName(), ServerMain.studioKey(ctx), events));
		} catch ( Exception e ) {
			ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Calendar feed failed: studio=" + ServerMain.studioKey(ctx), e);
			ctx.status(500).result("Something went wrong.");
		}

	}

	/** What owner's calendar holds, or null when the owner is gone (an inactive parent or staff member). */
	private static List<Event> events ( PostgresStore store, String owner ) throws Exception {

		LocalDate today = Core.Utilities.Chronos.today(), from = today.minusDays(30), to = today.plusMonths(6);
		Map<String, Event> events = new LinkedHashMap<>();
		String id = owner.substring(owner.indexOf(':') + 1);
		if ( owner.startsWith("parent:") ) {
			if ( !ParentPages.parents().isActive(id) ) return null;
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<String> kids = ParentPages.parents().children(id).stream().filter(students.getOrderedIDs()::contains).toList();
			List<PdfSchedule.Slot> all = slots(from, to);
			for ( String kid : kids ) {
				String[] info = StudentPages.info(kid);
				for ( PdfSchedule.Slot s : ParentPages.childSlots(kid, info[2], all) ) add(events, slot(s), info[0]);
			}
			for ( Meetings.Slot m : Meetings.slots(store, " and account = ? and starts >= ? and starts < ?", id, java.sql.Timestamp.from(start(from)), java.sql.Timestamp.from(start(to))) )
				add(events, meeting(m, "Meeting with " + Meetings.teacherName(m.teacher())), kids.size() > 1 && students.getOrderedIDs().contains(m.student()) ? StudentPages.info(m.student())[0] : null);
			if ( kids.size() < 2 ) events.replaceAll(( k, e ) -> new Event(e.key(), e.date(), e.start(), e.end(), e.at(), e.minutes(), e.title(), e.where(), e.about(), e.cancelled(), List.of()));
		} else {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			if ( !admins.getOrderedIDs().contains(id) || !admins.isActive(id) ) return null;
			String me = teacherOf(id);
			if ( me != null )
				for ( PdfSchedule.Slot s : slots(from, to) ) if ( SchedulesRegistry.teachers(s.teacher()).stream().anyMatch(me::equalsIgnoreCase) ) add(events, slot(s), null);
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			for ( Meetings.Slot m : Meetings.slots(store, " and teacher = ? and account is not null and starts >= ? and starts < ?", id, java.sql.Timestamp.from(start(from)), java.sql.Timestamp.from(start(to))) )
				add(events, meeting(m, "Meeting" + (m.student() != null && students.getOrderedIDs().contains(m.student()) ? ": " + students.getDisplay(m.student()) : "")), null);
		}
		return new ArrayList<>(events.values());

	}

	private static String teacherOf ( String admin ) {

		var teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
		String mine = teachers.linkedTo(admin);
		return mine == null ? null : teachers.getFullName(mine);

	}

	/** The schedule's slots from one day to another, a month at a time (how the schedule reads them). */
	static List<PdfSchedule.Slot> slots ( LocalDate from, LocalDate to ) {

		List<PdfSchedule.Slot> all = new ArrayList<>();
		for ( LocalDate m = from.withDayOfMonth(1); !m.isAfter(to); m = m.plusMonths(1) )
			for ( PdfSchedule.Slot s : PdfSchedule.slots(Map.of("view", PdfSchedule.MONTH, "date", m.format(SLOT_DAY))) )
				if ( !s.date().isBefore(from) && !s.date().isAfter(to) ) all.add(s);
		return all;

	}

	private static Event slot ( PdfSchedule.Slot s ) {

		String teachers = SchedulesRegistry.showTeachers(s.teacher());
		return new Event(s.kind() + "|" + s.name() + "|" + s.date() + "|" + s.start(), s.date(), s.start(), s.end(), null, 0, s.name(), s.studio(),
			   (teachers == null || teachers.isBlank() ? "" : "With " + teachers + ". ") + singular(s.kind()), s.cancelled(), List.of());

	}

	private static Event meeting ( Meetings.Slot m, String title ) {

		return new Event("meeting|" + m.id(), null, null, null, m.starts(), m.minutes(), title, m.mode().equals("video") ? "Video call" : m.room() == null ? "" : m.room(), "", false, List.of());

	}

	/** Adds e, or adds who to the event already there (two children in one class are one event). */
	private static void add ( Map<String, Event> events, Event e, String who ) {

		Event had = events.get(e.key());
		List<String> names = new ArrayList<>(had == null ? List.of() : had.who());
		if ( who != null && !names.contains(who) ) names.add(who);
		events.put(e.key(), new Event(e.key(), e.date(), e.start(), e.end(), e.at(), e.minutes(), e.title(), e.where(), e.about(), e.cancelled(), names));

	}

	private static String singular ( String kind ) {

		return switch ( kind ) {
			case PdfSchedule.CLASSES -> "Class";
			case PdfSchedule.ONE_OFF -> "One-off class";
			case PdfSchedule.REHEARSALS -> "Rehearsal";
			case PdfSchedule.PERFORMANCES -> "Show";
			default -> kind;
		};

	}

	private static Instant start ( LocalDate day ) { return day.atStartOfDay(Core.Utilities.Chronos.zone()).toInstant(); }

	// ---- iCalendar (RFC 5545) ----

	static String ics ( String studio, String key, List<Event> events ) {

		StringBuilder out = new StringBuilder();
		line(out, "BEGIN:VCALENDAR");
		line(out, "VERSION:2.0");
		line(out, "PRODID:-//PointeHQ//Calendar feed//EN");
		line(out, "CALSCALE:GREGORIAN");
		line(out, "METHOD:PUBLISH");
		line(out, "X-WR-CALNAME:" + text(studio));
		line(out, "REFRESH-INTERVAL;VALUE=DURATION:PT3H"); // shortcut: each fetch rebuilds ~7 months of schedule; cache per studio if fetches pile up
		line(out, "X-PUBLISHED-TTL:PT3H");
		String stamp = UTC.format(Instant.now().atOffset(ZoneOffset.UTC));
		for ( Event e : events ) {
			line(out, "BEGIN:VEVENT");
			line(out, "UID:" + Uploads.sha256((key + "|" + e.key()).getBytes(StandardCharsets.UTF_8)).substring(0, 32) + "@pointehq");
			line(out, "DTSTAMP:" + stamp);
			if ( e.at() != null ) {
				line(out, "DTSTART:" + utc(e.at()));
				line(out, "DTEND:" + utc(e.at().plusSeconds(60L * Math.max(e.minutes(), 1))));
			} else if ( e.start() == null ) {
				line(out, "DTSTART;VALUE=DATE:" + DATE.format(e.date()));
				line(out, "DTEND;VALUE=DATE:" + DATE.format(e.date().plusDays(1)));
			} else {
				ZonedDateTime start = e.date().atTime(e.start()).atZone(Core.Utilities.Chronos.zone());
				line(out, "DTSTART:" + utc(start.toInstant()));
				line(out, "DTEND:" + utc(e.end() == null || !e.end().isAfter(e.start()) ? start.plusHours(1).toInstant() : e.date().atTime(e.end()).atZone(Core.Utilities.Chronos.zone()).toInstant()));
			}
			line(out, "SUMMARY:" + text((e.cancelled() ? "Cancelled: " : "") + (e.who().isEmpty() ? "" : String.join(", ", e.who()) + ": ") + e.title()));
			if ( e.where() != null && !e.where().isBlank() ) line(out, "LOCATION:" + text(e.where()));
			if ( !e.about().isBlank() ) line(out, "DESCRIPTION:" + text(e.about()));
			if ( e.cancelled() ) line(out, "STATUS:CANCELLED");
			line(out, "END:VEVENT");
		}
		line(out, "END:VCALENDAR");
		return out.toString();

	}

	private static String utc ( Instant at ) { return UTC.format(at.atOffset(ZoneOffset.UTC)); }

	private static String text ( String s ) { return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n"); }

	/** A content line, folded at 75 bytes as the standard asks (never inside a character). */
	private static void line ( StringBuilder out, String content ) {

		int bytes = 0, limit = 75;
		for ( int i = 0; i < content.length(); ) {
			int cp = content.codePointAt(i), n = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
			if ( bytes + n > limit ) {
				out.append("\r\n ");
				bytes = 1;
				limit = 75;
			}
			out.appendCodePoint(cp);
			bytes += n;
			i += Character.charCount(cp);
		}
		out.append("\r\n");

	}

}
