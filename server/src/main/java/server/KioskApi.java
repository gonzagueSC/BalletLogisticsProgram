package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.InboxRegistry;
import Entities.TopLevelEntities.KioskRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentPinsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Reports.PdfSchedule;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static Core.Utilities.DataConstants.*;

/**
 * The kiosk's API, at /kiosk/api/…, for paired kiosks only. A kiosk proves itself with its device key in the
 * Authorization header (never cookies, so an admin's session can't be borrowed through it). Students sign in with their
 * name and PIN and get a token good for five minutes on that kiosk. Check-ins a kiosk saved while offline arrive later
 * with their real time and the student's name and PIN, and each one counts once even if it's sent again.
 * shortcut: tokens and already-counted check-ins are kept in this server's memory; move them to the database before
 * running more than one server instance.
 */
final class KioskApi {

	private static final ObjectMapper JSON = new ObjectMapper();
	private static final SecureRandom RANDOM = new SecureRandom();

	private record Signed( Studio studio, String student, String kiosk, LocalDateTime expires ) { }

	// one set per server: attempt limits, sign-in tokens and check-ins already counted
	private final LoginLimiter LIMITER = new LoginLimiter();
	private final Map<String, Signed> TOKENS = new ConcurrentHashMap<>();
	private final Set<String> COUNTED = ConcurrentHashMap.newKeySet(); // studio|check-in id

	private static final Set<String> SAVES = Set.of("/kiosk/api/pair", "/kiosk/api/checkin", "/kiosk/api/checkout", "/kiosk/api/pin"); // refused while the studio is read-only

	private KioskApi () { }

	interface Call { void handle ( Context ctx, JsonNode body, String kiosk ) throws Exception; }

	static void register ( Web.Site site ) { new KioskApi().routes(site); }

	private void routes ( Web.Site site ) {

		site.config().routes.post("/kiosk/api/pair", inStudio(site, ( ctx, body, kiosk ) -> {
			String address = "pair@" + ServerMain.clientIp(ctx);
			if ( LIMITER.waitSeconds(address) > 0 ) {
				fail(ctx, HttpStatus.TOO_MANY_REQUESTS, "Too many wrong codes. Wait a few minutes and try again.");
				return;
			}
			String key = EntityMapper.get(KioskRegistry.class).pair(text(body, "code", 20));
			if ( key == null ) {
				LIMITER.failed(address);
				fail(ctx, HttpStatus.UNAUTHORIZED, "That code didn't work. Ask an admin for a new one.");
				return;
			}
			ServerMain.LOG.info("Kiosk paired: " + key.substring(0, key.indexOf('.')));
			ok(ctx, Map.of("key", key, "studio", EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).studioName()));
		}, false));

		site.config().routes.get("/kiosk/api/today", inStudio(site, ( ctx, body, kiosk ) -> {
			List<String> names = new ArrayList<>();
			java.util.function.Predicate<String> here = here(kiosk);
			for ( var c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(Core.Utilities.Chronos.today()) ) if ( !names.contains(c.get(NAME)) && here.test(c.get(NAME)) ) names.add(c.get(NAME));
			names.add(AttendanceRegistry.OPEN_PRACTICE);
			ok(ctx, Map.of("classes", names));
		}, true));

		site.config().routes.post("/kiosk/api/signin", inStudio(site, ( ctx, body, kiosk ) -> {
			String student = student(ctx, body, kiosk);
			if ( student == null ) return;
			byte[] bytes = new byte[24];
			RANDOM.nextBytes(bytes);
			String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
			TOKENS.put(token, new Signed(Studio.current(), student, kiosk, Core.Utilities.Chronos.now().plusMinutes(5)));
			TOKENS.values().removeIf(s -> s.expires().isBefore(Core.Utilities.Chronos.now()));
			String[] info = EntityMapper.get(StudentsRegistryEntity.class).getStudent(student).getInfo();
			Map<String, Object> reply = new LinkedHashMap<>();
			reply.put("token", token);
			reply.put("firstName", info[0]);
			reply.put("birthday", Core.Utilities.Chronos.isBirthday(Core.Utilities.Chronos.birthDate(EntityMapper.get(StudentsRegistryEntity.class).getFieldValue(student, DATE_OF_BIRTH)), Core.Utilities.Chronos.today()));
			reply.put("checkedIn", AttendanceRegistry.isStudentIn(student));
			reply.put("choosePin", EntityMapper.get(StudentPinsRegistry.class).isStarter(student)); // the studio's starting PIN: the kiosk asks for their own
			// their own classes first; the rest of today's at their level or below behind "Another class" (all of them if they're in none today)
			SchedulesRegistry schedules = EntityMapper.get(SchedulesRegistry.class);
			List<String> mine = Rosters.classesOf(Uploads.store(), student).stream().map(Rosters.SchoolClass::name).toList();
			java.util.function.Predicate<String> here = here(kiosk);
			List<String> classes = new ArrayList<>(schedules.getUpcomingClassNamesToday(null).stream().filter(mine::contains).filter(here).toList());
			List<String> others = new ArrayList<>(schedules.getUpcomingClassNamesToday(info[2]).stream().filter(c -> !classes.contains(c)).filter(here).toList());
			if ( classes.isEmpty() ) {
				classes.addAll(others);
				others.clear();
			}
			if ( Uploads.store() != null ) // today's private lessons come first
				classes.addAll(0, Lessons.of(Uploads.store(), student, Core.Utilities.Chronos.today(), Core.Utilities.Chronos.today()).stream().map(Lessons.Lesson::checkIn).toList());
			classes.add(AttendanceRegistry.OPEN_PRACTICE);
			reply.put("classes", classes);
			reply.put("others", others);
			ok(ctx, reply);
		}, true));

		site.config().routes.post("/kiosk/api/checkin", inStudio(site, ( ctx, body, kiosk ) -> attend(ctx, body, kiosk, true), true));
		site.config().routes.post("/kiosk/api/checkout", inStudio(site, ( ctx, body, kiosk ) -> attend(ctx, body, kiosk, false), true));

		site.config().routes.post("/kiosk/api/pin", inStudio(site, ( ctx, body, kiosk ) -> {
			String token = text(body, "token", 100), student = token == null ? null : fromToken(ctx, body, kiosk); // signed in just now with the starting PIN
			if ( token == null ) fail(ctx, HttpStatus.BAD_REQUEST, "Sign in first.");
			if ( student == null ) return;
			StudentPinsRegistry pins = EntityMapper.get(StudentPinsRegistry.class);
			if ( !pins.isStarter(student) ) {
				fail(ctx, HttpStatus.CONFLICT, "You already chose your PIN. Ask at the front desk to change it.");
				return;
			}
			java.time.LocalDate birthday;
			try {
				birthday = Core.Utilities.Chronos.getStandardizedDate(String.valueOf((Object) EntityMapper.get(StudentsRegistryEntity.class).getFieldValue(student, DATE_OF_BIRTH)));
			} catch ( Exception unknown ) {
				birthday = null;
			}
			try {
				pins.choose(student, text(body, "pin", 10), birthday);
			} catch ( Core.Utilities.FieldWarning e ) {
				fail(ctx, HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
				return;
			}
			ServerMain.LOG.info("Kiosk PIN chosen: studio=" + ServerMain.studioKey(ctx) + " student=" + student);
			ok(ctx, Map.of("chosen", true));
		}, true));

		site.config().routes.post("/kiosk/api/me", inStudio(site, ( ctx, body, kiosk ) -> {
			String student = fromToken(ctx, body, kiosk);
			if ( student == null ) return;
			List<Map<String, String>> schedule = week(student);
			InboxRegistry inbox = EntityMapper.get(InboxRegistry.class);
			List<Map<String, String>> messages = new ArrayList<>();
			for ( String id : inbox.forStudent(student).stream().limit(20).toList() )
				messages.add(Map.of("date", String.valueOf((Object) inbox.getFieldValue(id, DATE)), "kind", String.valueOf((Object) inbox.getFieldValue(id, INBOX_KIND)),
					   "text", String.valueOf((Object) inbox.getFieldValue(id, MESSAGE))));
			ok(ctx, Map.of("schedule", schedule, "messages", messages));
		}, true));

	}

	/** Which of today's classes this kiosk shows: all of them, or those in its campus's rooms. */
	private static java.util.function.Predicate<String> here ( String kiosk ) throws Exception {

		PostgresStore store = Uploads.store();
		Long campus = Locations.kioskCampus(store, kiosk);
		if ( campus == null ) return name -> true;
		Map<String, Long> rooms = Locations.roomCampus(store);
		java.util.Set<String> names = new java.util.HashSet<>();
		for ( var c : EntityMapper.get(SchedulesRegistry.class).getClassesOn(Core.Utilities.Chronos.today()) )
			if ( campus.equals(rooms.get(String.valueOf(c.get(LOCATION)).toLowerCase(java.util.Locale.ROOT))) ) names.add(c.get(NAME));
		return names::contains;

	}

	/** The rest of this week's classes for the student's level (day, time, name, note: a one-day change). */
	static List<Map<String, String>> week ( String student ) throws Exception {

		String level = EntityMapper.get(StudentsRegistryEntity.class).getStudent(student).getInfo()[2];
		java.time.LocalDate today = Core.Utilities.Chronos.today(), sunday = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));
		List<PdfSchedule.Slot> week = new ArrayList<>(PdfSchedule.slots(Map.of("date", today.format(StudentPages.DAY), "view", PdfSchedule.WEEK, "level", level, "show", PdfSchedule.CLASSES)));
		if ( Uploads.store() != null ) // and their private lessons
			for ( Lessons.Lesson l : Lessons.of(Uploads.store(), student, today, sunday) )
				week.add(new PdfSchedule.Slot(l.day(), l.starts(), l.ends(), "Private lesson in " + l.room(), PdfSchedule.LESSONS, l.room(), "", List.of(), "", ""));
		week.sort(java.util.Comparator.comparing(PdfSchedule.Slot::date).thenComparing(PdfSchedule.Slot::start, java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())));
		List<Map<String, String>> schedule = new ArrayList<>();
		for ( PdfSchedule.Slot s : week )
			if ( !s.date().isBefore(today) && s.start() != null )
				schedule.add(Map.of("day", s.date().format(java.time.format.DateTimeFormatter.ofPattern("EEE MM/dd", java.util.Locale.ENGLISH)),
					   "time", StudentPages.time(s.start()) + " – " + StudentPages.time(s.end()), "name", s.name(), "note", s.note()));
		return schedule;

	}

	/** Runs call inside the request's studio, with nobody signed in; paired is true when it needs a valid device key. */
	private static io.javalin.http.Handler inStudio ( Web.Site site, Call call, boolean paired ) {

		return ctx -> {
			String key = ServerMain.resolveKey(ctx, site.studios(), site.baseDomain());
			Studio studio = site.studios().find(key);
			if ( studio == null ) {
				ServerMain.notFound(ctx);
				return;
			}
			ctx.header("Cache-Control", "no-store");
			Accounts.Standing standing = Accounts.standing(site.studios().database(), key, java.time.Instant.now());
			if ( Setup.NOTICE.equals(standing.notice()) ) {
				fail(ctx, HttpStatus.PAYMENT_REQUIRED, "This studio isn't open yet.");
				return;
			}
			if ( SAVES.contains(ctx.path()) && standing.readOnly() ) {
				fail(ctx, HttpStatus.PAYMENT_REQUIRED, "Check-ins are paused: this studio's PointeHQ subscription needs attention. Please tell the front desk.");
				return;
			}
			synchronized ( studio ) { studio.run(() -> SignedIn.run(null, () -> { // one request at a time per studio (ServerMain.inStudio)
				JsonNode body = ctx.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(ctx.body());
				String kiosk = null;
				if ( paired ) {
					String auth = ctx.header("Authorization");
					kiosk = auth != null && auth.startsWith("Kiosk ") ? EntityMapper.get(KioskRegistry.class).kioskFor(auth.substring(6).strip()) : null;
					if ( kiosk == null ) {
						fail(ctx, HttpStatus.UNAUTHORIZED, "This kiosk isn't paired. Ask an admin to pair it again.");
						return null;
					}
					EntityMapper.get(KioskRegistry.class).seen(kiosk);
				}
				call.handle(ctx, body, kiosk);
				return null;
			})); }
		};

	}

	/** The student from name + PIN, with attempts limited per student and per kiosk; answers the request itself on failure. */
	private String student ( Context ctx, JsonNode body, String kiosk ) {

		String name = text(body, "name", 100), pin = text(body, "pin", 10);
		if ( name == null || pin == null ) {
			fail(ctx, HttpStatus.BAD_REQUEST, "Type your name and PIN.");
			return null;
		}
		String studio = Studio.current().folder().getName(), byName = "pin|" + studio + "|" + name.strip().toLowerCase(), byKiosk = "pin|" + studio + "|" + kiosk;
		// runs inside the studio's one-at-a-time lock (inStudio), so a burst of guesses can't outrun the limit
		if ( LIMITER.waitSeconds(byName, byKiosk) > 0 ) {
			fail(ctx, HttpStatus.TOO_MANY_REQUESTS, "Too many wrong PINs. Wait a few minutes or ask at the front desk.");
			return null;
		}
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		StudentPinsRegistry pins = EntityMapper.get(StudentPinsRegistry.class);
		for ( String id : students.getOrderedIDs() )
			if ( students.getDisplay(id).equalsIgnoreCase(name.strip()) && pins.matches(id, pin) ) {
				LIMITER.succeeded(byName);
				return id;
			}
		LIMITER.failed(byName, byKiosk);
		fail(ctx, HttpStatus.UNAUTHORIZED, "That name and PIN don't match. Ask at the front desk if you need a PIN.");
		return null;

	}

	/** The student from a sign-in token (on this kiosk, not expired), or from name + PIN for check-ins saved offline. */
	private String fromToken ( Context ctx, JsonNode body, String kiosk ) {

		String token = text(body, "token", 100);
		if ( token == null ) return student(ctx, body, kiosk);
		Signed signed = TOKENS.get(token);
		if ( signed == null || signed.studio() != Studio.current() || !signed.kiosk().equals(kiosk) || signed.expires().isBefore(Core.Utilities.Chronos.now()) ) {
			fail(ctx, HttpStatus.UNAUTHORIZED, "Please sign in again.");
			return null;
		}
		return signed.student();

	}

	private void attend ( Context ctx, JsonNode body, String kiosk, boolean in ) throws Exception {

		String student = fromToken(ctx, body, kiosk);
		if ( student == null ) return;
		String id = text(body, "id", 64);
		LocalDateTime at = Core.Utilities.Chronos.now();
		String sent = text(body, "token", 100) == null ? text(body, "at", 40) : null; // only check-ins saved offline bring their own time
		if ( sent != null ) {
			try {
				at = LocalDateTime.parse(sent);
			} catch ( Exception e ) {
				fail(ctx, HttpStatus.BAD_REQUEST, "That time isn't readable.");
				return;
			}
			if ( at.isAfter(Core.Utilities.Chronos.now().plusMinutes(5)) || at.isBefore(Core.Utilities.Chronos.now().minusDays(7)) ) {
				fail(ctx, HttpStatus.BAD_REQUEST, "That check-in is too old or in the future.");
				return;
			}
		}
		String className = text(body, "className", 100);
		LocalDateTime when = at;
		if ( in && !(AttendanceRegistry.OPEN_PRACTICE.equals(className) || className != null && (EntityMapper.get(SchedulesRegistry.class).getClassesOn(at.toLocalDate()).stream()
			   .anyMatch(c -> c.get(NAME).equals(className)) || Uploads.store() != null && Lessons.of(Uploads.store(), student, when.toLocalDate(), when.toLocalDate()).stream()
			   .anyMatch(l -> l.checkIn().equals(className)))) ) {
			fail(ctx, HttpStatus.BAD_REQUEST, "Choose one of today's classes or Open Practice.");
			return;
		}
		String counted = id == null ? null : Studio.current().folder().getName() + "|" + id;
		if ( counted != null && !COUNTED.add(counted) ) {
			ok(ctx, Map.of("ok", true, "already", true)); // sent again after a dropped answer: counted once
			return;
		}
		try {
			if ( in ) AttendanceRegistry.checkIn(student, className, at);
			else AttendanceRegistry.checkOut(student, at);
		} catch ( Exception e ) {
			if ( counted != null ) COUNTED.remove(counted); // not saved, so a resend must still count
			throw e;
		}
		if ( in ) ServerMain.LOG.info("Kiosk check-in: kiosk=" + kiosk + " student=" + student);
		ok(ctx, Map.of("ok", true));

	}

	private static String text ( JsonNode body, String field, int most ) {

		JsonNode value = body.get(field);
		if ( value == null || !value.isTextual() ) return null;
		String text = value.asText();
		return text.isBlank() || text.length() > most ? null : text;

	}

	private static void ok ( Context ctx, Object reply ) throws Exception { ctx.contentType("application/json").result(JSON.writeValueAsString(reply)); }

	private static void fail ( Context ctx, HttpStatus status, String message ) {

		try {
			ctx.status(status).contentType("application/json").result(JSON.writeValueAsString(Map.of("error", Words.say(message))));
		} catch ( Exception e ) {
			ctx.status(status);
		}

	}

}
