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

		if ( Setup.waiting() ) {
			ctx.redirect("/setup");
			return;
		}
		LocalDate today = Core.Utilities.Chronos.today();
		View view = new View(today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.ENGLISH)), null);

		View.Block start = Setup.checklist(ctx);
		if ( start != null ) view.add(start);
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
			waiting(ctx, waiting, SubstitutePages.askedOfMe(store), "class you're asked to substitute", "classes you're asked to substitute", SubstitutePages.BASE);
			if ( Session.allows(PERM_SCHEDULES) ) waiting(ctx, waiting, SubstitutePages.declined(store), "declined substitute to replace", "declined substitutes to replace", SubstitutePages.BASE);
			if ( Session.allows(PERM_SCHEDULES) )
				waiting(ctx, waiting, count(store, "select count(*) from masterclass_signups s join masterclasses m on m.id = s.masterclass_id where s.studio_id = {studio} and s.status = 'waitlist' and m.day >= current_date"),
					   "dancer on a masterclass waitlist", "dancers on masterclass waitlists", "/masterclasses");
			if ( Session.allows(PERM_AUDITIONS) )
				waiting(ctx, waiting, count(store, "select count(*) from intensive_applications i join auditioners a on a.id = i.auditioner_id where i.studio_id = {studio} and i.decision is null and a.paid"),
					   "summer intensive application to decide", "summer intensive applications to decide", "/intensives");
		}
		if ( store != null ) {
			List<View.Fact> tiles = tiles(ctx, store, today);
			if ( !tiles.isEmpty() ) view.add(View.Block.tiles(null, tiles, List.of()));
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
				   sc == null ? View.Cell.of(name) : View.Cell.link(name, "/schedules/classes/" + sc.id() + "/roster"), View.Cell.of(StudentPages.blank(c.get(LOCATION))), View.Cell.of(SchedulesRegistry.showTeachers(c.get(TEACHER)))), List.of()));
		}
		if ( store != null ) {
			List<GoalPages.Goal> goals = new ArrayList<>();
			for ( GoalPages.Goal g : GoalPages.visible(store, today) ) if ( Workspaces.shows(ctx, g.kind().page()) ) goals.add(g);
			if ( !goals.isEmpty() ) view.add(GoalPages.table(goals, today, false));
		}
		if ( Workspaces.shows(ctx, "/schedules") ) view.add(View.Block.table("Today's classes", new View.Table(List.of("Time", "Class", "Studio", "Teacher"), rows, "No classes today."),
			   Session.allows(PERM_STUDENTS) ? List.of(View.Action.link("Add a student", "/students/new").asMain(), View.Action.link("The full schedule", "/schedules"))
				   : List.of(View.Action.link("The full schedule", "/schedules"))));

		List<View.Row> rehearsals = new ArrayList<>();
		for ( String line : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(today.toString()) ) {
			String[] r = line.split(", "); // name, date, start, end, studio, teacher, roles
			rehearsals.add(new View.Row(List.of(View.Cell.of(r[2] + " – " + r[3]), View.Cell.of(r[0]), View.Cell.of(r.length > 4 ? r[4] : ""), View.Cell.of(r.length > 5 ? SchedulesRegistry.showTeachers(r[5]) : "")), List.of()));
		}
		if ( !rehearsals.isEmpty() && Workspaces.shows(ctx, "/productions") ) view.add(View.Block.table("Today's rehearsals", new View.Table(List.of("Time", "Rehearsal", "Studio", "Teacher"), rehearsals, ""), List.of()));
		Web.render(ctx, view);

	}

	/** A waiting line, when there's something and its page is in this person's workspace. */
	private static void waiting ( Context ctx, List<View.Row> rows, long n, String one, String many, String href ) throws Exception {

		if ( n > 0 && Workspaces.shows(ctx, href) ) rows.add(new View.Row(List.of(View.Cell.link(n == 1 ? "1 " + one : n + " " + many, href)), List.of()));

	}

	/** The headline numbers this person's role and workspace cover, each with how it moved. */
	static List<View.Fact> tiles ( Context ctx, PostgresStore store, LocalDate today ) throws Exception {

		List<View.Fact> tiles = new ArrayList<>();
		if ( Session.allows(PERM_STUDENTS) && Workspaces.shows(ctx, "/students") ) {
			int now = BillingPages.billableStudents();
			Integer before = Metrics.studentsMonthAgo(store, now, today);
			tiles.add(new View.Fact("Active students", String.valueOf(now), before == null ? null : Metrics.change("count", now, before) + " vs last month"));
			Double back = Metrics.retention(today.minusDays(29), today), earlier = Metrics.retention(today.minusDays(59), today.minusDays(30));
			if ( back != null ) tiles.add(new View.Fact("Came back this month", Charts.format("percent", back), earlier == null ? null : Metrics.change("percent", back, earlier) + " vs the month before"));
		}
		if ( Session.allows(PERM_STUDENTS) && Workspaces.shows(ctx, "/trials") ) {
			Double joined = Metrics.trials(store, today.minusDays(89), today), earlier = Metrics.trials(store, today.minusDays(179), today.minusDays(90));
			if ( joined != null ) tiles.add(new View.Fact("Trials who joined", Charts.format("percent", joined), earlier == null ? null : Metrics.change("percent", joined, earlier) + " vs the 90 days before"));
		}
		if ( Session.allows(PERM_FINANCES) && Workspaces.shows(ctx, "/tuition") ) {
			LocalDate lastMonth = today.minusMonths(1);
			long now = Metrics.income(store, today.withDayOfMonth(1), today), before = Metrics.income(store, lastMonth.withDayOfMonth(1), lastMonth);
			tiles.add(new View.Fact("Income this month", Ledger.money(now), Metrics.change("money", now, before) + " vs the same days last month"));
			long[] owed = Metrics.owedByAge(store, today);
			long all = java.util.Arrays.stream(owed).sum();
			tiles.add(new View.Fact("Families owe", Ledger.money(all), all == 0 ? null : Ledger.money(owed[2] + owed[3]) + " of it over 60 days old"));
		}
		if ( Session.allows(PERM_SCHEDULES) && Workspaces.shows(ctx, "/schedules") ) {
			Double fill = Metrics.fill(store);
			if ( fill != null ) tiles.add(new View.Fact("Class places taken", Charts.format("percent", fill)));
		}
		return tiles;

	}

	private static long count ( PostgresStore store, String sql ) throws Exception {

		Long n = Sql.one(store, sql);
		return n == null ? 0 : n;

	}

}
