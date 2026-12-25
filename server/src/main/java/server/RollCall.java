package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TeachersRegistry;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import Reports.PdfSchedule;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static Core.Utilities.DataConstants.*;

/**
 * Roll call: a teacher marks who came to their class, for studios (or days) without the kiosk. Marking someone here
 * saves a visit from the class's start to its end and charges it the way a kiosk check-in is; taking it back removes the
 * visit and gives the charge back. Attendance permission sees every class; a teacher sees the classes they teach.
 * Up to a week back, never ahead, the same window the kiosk accepts. Late, Left early and In observation are marks on that
 * visit (it still counts and charges). A student on leave or with an approved absence shows as Excused: Here and In
 * observation are the only marks for them, since they didn't have to come. Attendance staff can excuse the day from here.
 */
final class RollCall {

	private RollCall () { }

	static final String BASE = "/roll-call";
	private static final int DAYS_BACK = 7;
	private static final Map<String, EntityField> MARKS = Map.of("late", LATE, "left", LEFT_EARLY, "observe", OBSERVED);
	private static final Map<String, String> LABELS = Map.of("late", "Late", "left", "Left early", "observe", "In observation");

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> {
			LocalDate day = day(ctx.queryParam("day"));
			if ( day == null ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = new ArrayList<>();
			for ( PdfSchedule.Slot s : classes(day) ) {
				Rosters.SchoolClass c = Rosters.classes().get(s.name());
				if ( c == null || !mayTake(s) ) continue;
				long here = present(day, s.name()).size();
				rows.add(new View.Row(List.of(View.Cell.link(s.name(), page(day, c)), View.Cell.of(s.start().format(SchedulesRegistry.DISPLAY_TIME) + " – " + s.end().format(SchedulesRegistry.DISPLAY_TIME)),
					   View.Cell.of(s.studio() == null ? "" : s.studio()), View.Cell.of(here + " of " + roster(c).size() + " here")), List.of()));
			}
			List<View.Action> days = new ArrayList<>();
			if ( day.isAfter(today().minusDays(DAYS_BACK)) ) days.add(View.Action.link("‹ " + day.minusDays(1).format(StudentPages.DAY), BASE + "?day=" + day.minusDays(1)));
			if ( day.isBefore(today()) ) days.add(View.Action.link(day.plusDays(1).format(StudentPages.DAY) + " ›", BASE + "?day=" + day.plusDays(1)));
			Web.render(ctx, new View("Roll call", null).add(View.Block.table(day.equals(today()) ? "Today" : day.format(StudentPages.DAY),
				   new View.Table(List.of("Class", "Time", "Room", "Here"), rows, Session.allows(PERM_ATTENDANCE) ? "No classes this day." : "None of your classes this day."), days)));
		});
		site.get(BASE + "/{day}/{class}", ctx -> onClass(ctx, ( day, s, c ) -> {
			Map<String, List<AttendanceRegistry.Visit>> present = present(day, s.name());
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> rows = new ArrayList<>();
			List<String> roster = roster(c), everyone = new ArrayList<>(roster);
			present.keySet().stream().filter(id -> !roster.contains(id)).forEach(everyone::add); // a drop-in who checked in at the kiosk
			everyone.sort((a, b) -> students.getDisplay(a).compareToIgnoreCase(students.getDisplay(b)));
			var injured = Injuries.current(); // empty for someone who may not see them
			int missing = 0;
			for ( String id : everyone ) {
				boolean here = present.containsKey(id), excused = AttendanceRegistry.away(id, day);
				if ( !here && !excused ) missing++;
				List<String> marks = marks(present, id);
				String url = page(day, c) + "/" + id + "/", status = !marks.isEmpty() ? String.join(", ", marks) : here ? "Here" : excused ? "Excused" : "Not marked";
				List<View.Action> more = new ArrayList<>();
				if ( marks.contains("Late") ) more.add(View.Action.post("Not late", url + "not-late"));
				else if ( !excused ) more.add(View.Action.post("Late", url + "late"));
				if ( marks.contains("Left early") ) more.add(View.Action.post("Didn't leave early", url + "not-left"));
				else if ( here && !excused ) more.add(View.Action.post("Left early", url + "left"));
				more.add(marks.contains("In observation") ? View.Action.post("Not observing", url + "not-observe") : View.Action.post("In observation", url + "observe"));
				if ( !here && Session.allows(PERM_ATTENDANCE) ) more.add(excused ? View.Action.link("See absences", "/students/" + id + "/attendance") : View.Action.post("Excused", url + "excuse"));
				String modifications = injured.getOrDefault(id, List.of()).stream().map(i -> i.area() + ": " + i.modifications()).collect(Collectors.joining(" · "));
				rows.add(new View.Row(List.of(View.Cell.warned(students.getDisplay(id) + (roster.contains(id) ? "" : " (not on the roster)"), modifications), View.Cell.of(status)),
					   List.of(here ? View.Action.danger("Not here", url + "away", "Take back " + students.getDisplay(id) + "'s attendance? Any class charge or punch for it is given back.")
						   : View.Action.post("Here", url + "here")), more));
			}
			List<View.Action> actions = new ArrayList<>();
			if ( missing > 0 ) actions.add(View.Action.post("Mark the other " + missing + " here", page(day, c) + "/all"));
			actions.add(View.Action.link("Back to " + (day.equals(today()) ? "today's" : "that day's") + " classes", BASE + "?day=" + day));
			Web.render(ctx, new View(s.name() + ", " + day.format(StudentPages.DAY), BASE + "?day=" + day)
				   .add(View.Block.note(null, s.start().format(SchedulesRegistry.DISPLAY_TIME) + " – " + s.end().format(SchedulesRegistry.DISPLAY_TIME) + (s.studio() == null || s.studio().isBlank() ? "" : " in " + s.studio())
					   + ". Kiosk check-ins show here too. Marking someone here counts the class for them (and charges it, as a check-in would), also when they're late, leave early or only observe. "
					   + "Tapped during the class, Late and Left early save the time.", List.of()))
				   .add(View.Block.table(present.size() + " of " + everyone.size() + " here", new View.Table(List.of("Student", ""), rows, "Nobody is on this class's roster."), actions)));
			return null;
		}));
		site.post(BASE + "/{day}/{class}/all", ctx -> onClass(ctx, ( day, s, c ) -> {
			var present = present(day, s.name());
			int marked = 0;
			for ( String id : roster(c) )
				if ( !present.containsKey(id) && !AttendanceRegistry.away(id, day) ) {
					AttendanceRegistry.markPresent(id, s.name(), day, s.start(), s.end());
					marked++;
				}
			ServerMain.LOG.info("Roll call: studio=" + ServerMain.studioKey(ctx) + " class=" + c.id() + " day=" + day + " marked=" + marked + " admin=" + SignedIn.adminID());
			return page(day, c);
		}));
		site.post(BASE + "/{day}/{class}/{student}/{mark}", ctx -> onClass(ctx, ( day, s, c ) -> {
			String student = Web.id(ctx.pathParam("student")), mark = ctx.pathParam("mark");
			var present = present(day, s.name());
			boolean clear = mark.startsWith("not-");
			EntityField field = MARKS.get(clear ? mark.substring(4) : mark);
			if ( student == null || field == null && !List.of("here", "away", "excuse").contains(mark) || !roster(c).contains(student) && !present.containsKey(student) ) return null;
			boolean here = present.containsKey(student), excused = AttendanceRegistry.away(student, day);
			if ( excused && (mark.equals("late") || mark.equals("left")) || !here && (clear || mark.equals("left")) ) return null;
			if ( mark.equals("excuse") ) {
				if ( here || !Session.allows(PERM_ATTENDANCE) || Uploads.store() == null ) return null;
				if ( !excused ) Absences.excuse(Uploads.store(), student, day);
			}
			if ( !here && (mark.equals("here") || field != null) ) AttendanceRegistry.markPresent(student, s.name(), day, s.start(), s.end());
			if ( clear ) AttendanceRegistry.mark(student, s.name(), day, field, null);
			else if ( field != null && !marks(present, student).contains(LABELS.get(mark)) ) AttendanceRegistry.mark(student, s.name(), day, field, tapped(mark, s, day, present.get(student)));
			if ( mark.equals("away") && AttendanceRegistry.unmark(student, s.name(), day) ) {
				EntityMapper.get(TuitionEntriesRegistry.class).unchargeClass(student, s.name(), day, Session.adminName());
				if ( Uploads.store() != null ) PunchCards.giveBack(Uploads.store(), student, day, s.name());
			}
			ServerMain.LOG.info("Roll call: studio=" + ServerMain.studioKey(ctx) + " class=" + c.id() + " day=" + day + " student=" + student + " " + mark + " admin=" + SignedIn.adminID());
			return page(day, c);
		}));

	}

	/** The menu shows Roll call to Attendance and to anyone linked to a teacher. */
	static boolean visible () { return Session.allows(PERM_ATTENDANCE) || me() != null; }

	// ---- helpers ----

	private interface OnClass { String apply ( LocalDate day, PdfSchedule.Slot slot, Rosters.SchoolClass c ) throws Exception; }

	/** The class that day (it must meet that day and the signed-in person may take it), else a 404. Returns where to go next. */
	private static void onClass ( Context ctx, OnClass then ) throws Exception {

		LocalDate day = day(ctx.pathParam("day"));
		Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("class")));
		PdfSchedule.Slot s = day == null || c == null ? null : classes(day).stream().filter(x -> x.name().equals(c.name())).findFirst().orElse(null);
		if ( s == null || !mayTake(s) ) {
			Web.notFound(ctx);
			return;
		}
		String next = then.apply(day, s, c);
		if ( next == null && ctx.method().name().equals("POST") ) Web.notFound(ctx);
		else if ( next != null ) ctx.redirect(next);

	}

	/** A day from yyyy-mm-dd (today when missing), within the last week and not ahead; else null. */
	private static LocalDate day ( String text ) {

		LocalDate day;
		try {
			day = text == null || text.isBlank() ? today() : LocalDate.parse(text);
		} catch ( java.time.format.DateTimeParseException e ) {
			return null;
		}
		return day.isAfter(today()) || day.isBefore(today().minusDays(DAYS_BACK)) ? null : day;

	}

	/** That day's classes that meet (not cancelled), in time order. */
	private static List<PdfSchedule.Slot> classes ( LocalDate day ) throws Exception {

		return CalendarFeed.slots(day, day).stream().filter(s -> !s.cancelled() && s.start() != null && s.end() != null && PdfSchedule.CLASSES.equals(s.kind())).toList();

	}

	private static boolean mayTake ( PdfSchedule.Slot s ) {

		if ( Session.allows(PERM_ATTENDANCE) ) return true;
		String me = me();
		return me != null && SchedulesRegistry.teachers(s.teacher()).stream().anyMatch(me::equalsIgnoreCase);

	}

	/** The signed-in person's name in the Teachers list, when their account is linked to one. */
	private static String me () {

		String admin = SignedIn.adminID();
		if ( admin == null ) return null;
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		String id = teachers.linkedTo(admin);
		return id == null ? null : teachers.getFullName(id);

	}

	private static List<String> roster ( Rosters.SchoolClass c ) throws Exception { return Rosters.roster(c, Rosters.activeLevels(), Rosters.changes(Uploads.store())); }

	/** What a mark saves: the time now while the class is on, else "yes". A kiosk check-in after the start already says when a late student came. */
	private static String tapped ( String mark, PdfSchedule.Slot s, LocalDate day, List<AttendanceRegistry.Visit> visits ) {

		LocalTime now = Chronos.now().toLocalTime();
		boolean during = day.equals(today()) && now.isAfter(s.start()) && now.isBefore(s.end()), known = visits != null && visits.getFirst().in().isAfter(s.start());
		return mark.equals("observe") || !during || mark.equals("late") && known ? "yes" : Chronos.standardizeTime(now);

	}

	private static List<String> marks ( Map<String, List<AttendanceRegistry.Visit>> present, String student ) {

		return present.getOrDefault(student, List.of()).stream().flatMap(v -> v.marks().stream()).distinct().toList();

	}

	/** The visits to that class that day (from the kiosk or a roll call), by student. */
	private static Map<String, List<AttendanceRegistry.Visit>> present ( LocalDate day, String className ) throws Exception {

		return AttendanceRegistry.visits(day, day, null).stream().filter(v -> className.equals(v.className())).collect(Collectors.groupingBy(AttendanceRegistry.Visit::studentID));

	}

	private static String page ( LocalDate day, Rosters.SchoolClass c ) { return BASE + "/" + day + "/" + c.id(); }

	private static LocalDate today () { return Chronos.today(); }

}
