package server;

import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.BookingsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Today, the staff home: what's waiting for someone (only what this person's role can act on), then the day's classes
 * and rehearsals, each only when its page is in the person's workspace. The menu is in the sidebar, so this page doesn't repeat it.
 */
final class TodayPages {

	private TodayPages () { }

	static void home ( Context ctx ) throws Exception {

		LocalDate today = Core.Utilities.Chronos.today();
		View view = new View(today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.ENGLISH)), null);

		List<View.Row> waiting = new ArrayList<>();
		if ( Session.allows(PERM_BOOKINGS) ) waiting(ctx, waiting, EntityMapper.get(BookingsRegistry.class).pendingCount(), "room booking request", "room booking requests", "/bookings");
		PostgresStore store = Uploads.store();
		if ( store != null ) {
			if ( Session.allows(PERM_FINANCES) ) waiting(ctx, waiting, PunchCards.usedUp(store), "punch card used up", "punch cards used up", "/tuition/punch-cards");
			if ( Session.allows(PERM_STUDENTS) ) waiting(ctx, waiting, Strikes.atLimit(store), "student at the strike limit", "students at the strike limit", "/students/strikes");
			if ( Session.allows(PERM_ATTENDANCE) ) waiting(ctx, waiting, Absences.waiting(store), "absence request to decide", "absence requests to decide", "/students/absences");
			if ( MessageReports.isDirector() ) waiting(ctx, waiting, MessageReports.waiting(store), "reported message to review", "reported messages to review", "/messages/reports");
			if ( Session.allows(PERM_MESSAGES) ) waiting(ctx, waiting, MessagePages.unreadConversations(store), "family message to answer", "family messages to answer", "/messages");
			if ( Session.allows(PERM_STUDENTS) )
				waiting(ctx, waiting, count(store, "select count(*) from trials where studio_id = {studio} and status = 'booked' and outcome is null and class_date <= current_date"),
					   "trial class to follow up", "trial classes to follow up", "/trials");
			if ( Session.allows(PERM_PRODUCTIONS) ) {
				waiting(ctx, waiting, count(store, "select count(*) from ticket_orders where studio_id = {studio} and status = 'paid' and seat_request is not null and seat_reply is null"),
					   "seat request to answer", "seat requests to answer", "/tickets");
				waiting(ctx, waiting, count(store, "select count(*) from volunteers where studio_id = {studio} and status = 'pending'"), "volunteer to approve", "volunteers to approve", "/volunteers");
			}
			if ( Session.allows(PERM_SCHEDULES) )
				waiting(ctx, waiting, count(store, "select count(*) from masterclass_signups s join masterclasses m on m.id = s.masterclass_id where s.studio_id = {studio} and s.status = 'waitlist' and m.day >= current_date"),
					   "dancer on a masterclass waitlist", "dancers on masterclass waitlists", "/masterclasses");
			if ( Session.allows(PERM_AUDITIONS) )
				waiting(ctx, waiting, count(store, "select count(*) from intensive_applications i join auditioners a on a.id = i.auditioner_id where i.studio_id = {studio} and i.decision is null and a.paid"),
					   "summer intensive application to decide", "summer intensive applications to decide", "/intensives");
		}
		if ( waiting.isEmpty() ) view.add(View.Block.note("Waiting for you", "Nothing is waiting. You're all caught up.", List.of()));
		else view.add(View.Block.table("Waiting for you", new View.Table(List.of("What"), waiting, ""), List.of()));

		List<Map<EntityField, String>> held = new ArrayList<>(EntityMapper.get(SchedulesRegistry.class).getClassesOn(today));
		held.sort(Comparator.comparing(c -> String.valueOf(c.get(START_TIME))));
		Map<String, Rosters.SchoolClass> classes = Rosters.classes();
		List<View.Row> rows = new ArrayList<>();
		for ( var c : held ) {
			Rosters.SchoolClass sc = classes.get(c.get(NAME));
			String name = c.get(NAME) + (c.get(CHANGE_NOTE) == null || c.get(CHANGE_NOTE).isBlank() ? "" : " (" + c.get(CHANGE_NOTE) + ")");
			rows.add(new View.Row(List.of(View.Cell.of(SchedulesRegistry.displayTime(c.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(c.get(END_TIME))),
				   sc == null ? View.Cell.of(name) : View.Cell.link(name, "/schedules/classes/" + sc.id() + "/roster"), View.Cell.of(StudentPages.blank(c.get(LOCATION))), View.Cell.of(StudentPages.blank(c.get(TEACHER)))), List.of()));
		}
		if ( Workspaces.shows(ctx, "/schedules") ) view.add(View.Block.table("Today's classes", new View.Table(List.of("Time", "Class", "Studio", "Teacher"), rows, "No classes today."),
			   Session.allows(PERM_STUDENTS) ? List.of(View.Action.link("Add a student", "/students/new").asMain(), View.Action.link("The full schedule", "/schedules"))
				   : List.of(View.Action.link("The full schedule", "/schedules"))));

		List<View.Row> rehearsals = new ArrayList<>();
		for ( String line : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(today.toString()) ) {
			String[] r = line.split(", "); // name, date, start, end, studio, teacher, roles
			rehearsals.add(new View.Row(List.of(View.Cell.of(r[2] + " – " + r[3]), View.Cell.of(r[0]), View.Cell.of(r.length > 4 ? r[4] : ""), View.Cell.of(r.length > 5 ? r[5] : "")), List.of()));
		}
		if ( !rehearsals.isEmpty() && Workspaces.shows(ctx, "/productions") ) view.add(View.Block.table("Today's rehearsals", new View.Table(List.of("Time", "Rehearsal", "Studio", "Teacher"), rehearsals, ""), List.of()));
		Web.render(ctx, view);

	}

	/** A waiting line, when there's something and its page is in this person's workspace. */
	private static void waiting ( Context ctx, List<View.Row> rows, long n, String one, String many, String href ) throws Exception {

		if ( n > 0 && Workspaces.shows(ctx, href) ) rows.add(new View.Row(List.of(View.Cell.link(n == 1 ? "1 " + one : n + " " + many, href)), List.of()));

	}

	private static long count ( PostgresStore store, String sql ) throws Exception {

		Long n = Sql.one(store, sql);
		return n == null ? 0 : n;

	}

}
