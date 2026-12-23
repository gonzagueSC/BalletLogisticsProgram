package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TeachersRegistry;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import Reports.PdfSchedule;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static Core.Utilities.DataConstants.PERM_ATTENDANCE;

/**
 * Roll call: a teacher marks who came to their class, for studios (or days) without the kiosk. Marking someone here
 * saves a visit from the class's start to its end and charges it the way a kiosk check-in is; taking it back removes the
 * visit and gives the charge back. Attendance permission sees every class; a teacher sees the classes they teach.
 * Up to a week back, never ahead, the same window the kiosk accepts.
 */
final class RollCall {

	private RollCall () { }

	static final String BASE = "/roll-call";
	private static final int DAYS_BACK = 7;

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
			List<String> present = present(day, s.name());
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> rows = new ArrayList<>();
			List<String> roster = roster(c), everyone = new ArrayList<>(roster);
			present.stream().filter(id -> !roster.contains(id)).forEach(everyone::add); // a drop-in who checked in at the kiosk
			everyone.sort((a, b) -> students.getDisplay(a).compareToIgnoreCase(students.getDisplay(b)));
			for ( String id : everyone ) {
				boolean here = present.contains(id);
				rows.add(new View.Row(List.of(View.Cell.of(students.getDisplay(id) + (roster.contains(id) ? "" : " (not on the roster)")), View.Cell.of(here ? "Here" : "Not marked")),
					   List.of(here ? View.Action.danger("Not here", page(day, c) + "/" + id + "/away", "Take back " + students.getDisplay(id) + "'s attendance? Any class charge for it is given back.")
						   : View.Action.post("Here", page(day, c) + "/" + id + "/here"))));
			}
			long missing = roster.stream().filter(id -> !present.contains(id)).count();
			List<View.Action> actions = new ArrayList<>();
			if ( missing > 0 ) actions.add(View.Action.post("Mark the other " + missing + " here", page(day, c) + "/all"));
			actions.add(View.Action.link("Back to " + (day.equals(today()) ? "today's" : "that day's") + " classes", BASE + "?day=" + day));
			Web.render(ctx, new View(s.name() + ", " + day.format(StudentPages.DAY), BASE + "?day=" + day)
				   .add(View.Block.note(null, s.start().format(SchedulesRegistry.DISPLAY_TIME) + " – " + s.end().format(SchedulesRegistry.DISPLAY_TIME) + (s.studio() == null || s.studio().isBlank() ? "" : " in " + s.studio())
					   + ". Kiosk check-ins show here too. Marking someone here counts the class for them (and charges it, as a check-in would).", List.of()))
				   .add(View.Block.table(present.size() + " of " + everyone.size() + " here", new View.Table(List.of("Student", ""), rows, "Nobody is on this class's roster."), actions)));
			return null;
		}));
		site.post(BASE + "/{day}/{class}/all", ctx -> onClass(ctx, ( day, s, c ) -> {
			List<String> present = present(day, s.name());
			int marked = 0;
			for ( String id : roster(c) )
				if ( !present.contains(id) ) {
					AttendanceRegistry.markPresent(id, s.name(), day, s.start(), s.end());
					marked++;
				}
			ServerMain.LOG.info("Roll call: studio=" + ServerMain.studioKey(ctx) + " class=" + c.id() + " day=" + day + " marked=" + marked + " admin=" + SignedIn.adminID());
			return page(day, c);
		}));
		site.post(BASE + "/{day}/{class}/{student}/{mark}", ctx -> onClass(ctx, ( day, s, c ) -> {
			String student = Web.id(ctx.pathParam("student")), mark = ctx.pathParam("mark");
			List<String> present = present(day, s.name());
			if ( student == null || !List.of("here", "away").contains(mark) || !roster(c).contains(student) && !present.contains(student) ) return null;
			if ( mark.equals("here") && !present.contains(student) ) AttendanceRegistry.markPresent(student, s.name(), day, s.start(), s.end());
			if ( mark.equals("away") && AttendanceRegistry.unmark(student, s.name(), day) )
				EntityMapper.get(TuitionEntriesRegistry.class).unchargeClass(student, s.name(), day, Session.adminName());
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

	/** Who has a visit to that class that day (from the kiosk or a roll call). */
	private static List<String> present ( LocalDate day, String className ) throws Exception {

		Set<String> ids = AttendanceRegistry.visits(day, day, null).stream().filter(v -> className.equals(v.className())).map(AttendanceRegistry.Visit::studentID).collect(Collectors.toCollection(java.util.LinkedHashSet::new));
		return List.copyOf(ids);

	}

	private static String page ( LocalDate day, Rosters.SchoolClass c ) { return BASE + "/" + day + "/" + c.id(); }

	private static LocalDate today () { return Core.Utilities.Chronos.today(); }

}
