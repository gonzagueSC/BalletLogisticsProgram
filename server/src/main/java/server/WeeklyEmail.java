package server;

import Core.Databases.EntityMapper;
import Core.Utilities.Chronos;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * Every Monday each director (top role, with an email) gets last week's numbers and the goals, as counts only. On by
 * default; each director turns it off or on for themselves under Settings.
 */
final class WeeklyEmail {

	private WeeklyEmail () { }

	static final String PATH = "/settings/weekly-email";

	/** On a Monday (studio time), queues each director's email once. Run hourly. origin gives a studio's web address. */
	static void send ( StudioDirectory studios, LocalDate today, Function<String, String> origin ) throws Exception {

		studios.each("Weekly emails", (store, key) -> {
			LocalDate here = Zones.local(today);
			if ( here.getDayOfWeek() == DayOfWeek.MONDAY ) send(store, here, origin.apply(key));
		});

	}

	static void send ( PostgresStore store, LocalDate monday, String origin ) throws Exception {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		String text = null;
		for ( String admin : admins.getOrderedIDs() ) {
			String email = admins.getFieldValue(admin, EMAIL);
			if ( !admins.isActive(admin) || !roles.isTopRole(admins.roleOf(admin)) || email == null || !email.contains("@") ) continue;
			String once = "weekly:" + admin + ":" + monday;
			if ( Sql.one(store, "select count(*) from weekly_email_off where studio_id = {studio} and admin_id = ?", admin) > 0
				   || Sql.one(store, "select count(*) from mail_outbox where studio_id = {studio} and once = ?", once) > 0 ) continue; // already sent: skip building it again
			if ( text == null ) text = text(store, monday, origin);
			Mail.queue(store, EntityMapper.get(ConfigEntity.class).studioName(), new Mail.Message(email, null, "Your week at the studio", text), once);
		}

	}

	/** Last week (Monday to Sunday before monday) in numbers, then the goals. */
	static String text ( PostgresStore store, LocalDate monday, String origin ) throws Exception {

		LocalDate from = monday.minusDays(7), to = monday.minusDays(1);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		long joined = students.getOrderedIDs().stream().map(id -> Chronos.birthDate(students.getFieldValue(id, DATE_JOINED)))
			   .filter(d -> d != null && !d.isBefore(from) && !d.isAfter(to)).count();
		int active = BillingPages.billableStudents();
		Integer monthAgo = Metrics.studentsMonthAgo(store, active, monday);
		long[] trials = Metrics.trialFunnel(store, from, to), owed = Metrics.owedByAge(store, monday);
		long income = Metrics.income(store, from, to), before = Metrics.income(store, from.minusDays(7), to.minusDays(7));
		Double fill = Metrics.fill(store);
		List<String> lines = new ArrayList<>(List.of(
			   "Active students: " + active + (monthAgo == null ? "" : " (" + Metrics.change("count", active, monthAgo) + " vs last month)"),
			   "New students: " + joined,
			   "Trial classes: " + trials[0] + " booked, " + trials[1] + " came, " + trials[2] + " joined",
			   "Check-ins: " + AttendanceRegistry.visits(from, to, null).size(),
			   "Income: " + Ledger.money(income) + " (" + Metrics.change("money", income, before) + " vs the week before)",
			   "Families owe: " + Ledger.money(java.util.Arrays.stream(owed).sum()) + " (" + Ledger.money(owed[2] + owed[3]) + " over 60 days old)"));
		if ( fill != null ) lines.add("Class places taken: " + Charts.format("percent", fill));
		StringBuilder out = new StringBuilder("Hello,\n\nLast week (" + from.format(StudentPages.DAY) + " to " + to.format(StudentPages.DAY) + "):\n\n");
		lines.forEach(l -> out.append("- ").append(l).append('\n'));
		List<GoalPages.Goal> goals = GoalPages.all(store, monday);
		if ( !goals.isEmpty() ) {
			out.append("\nGoals:\n\n");
			for ( GoalPages.Goal g : goals )
				out.append("- ").append(g.name()).append(": ").append(g.now() == null ? "nothing yet" : g.show(g.now())).append(" of ").append(g.show(g.target()))
					   .append(" by ").append(g.ends().format(StudentPages.DAY)).append(", ").append(Math.round(g.progress() * 100)).append("%, ").append(g.pace(monday).toLowerCase()).append('\n');
		}
		return out.append("\nToday's page: ").append(origin).append("/\nTo stop these emails: ").append(origin).append(PATH).append('\n').toString();

	}

	static void register ( Web.Site site ) {

		site.get(PATH, ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) || store(ctx) == null ) return;
			boolean on = Sql.one(store(ctx), "select count(*) from weekly_email_off where studio_id = {studio} and admin_id = ?", Session.adminID()) == 0;
			Web.render(ctx, new View("Weekly email", "/settings").add(View.Block.note(null, on
				   ? "Every Monday you get last week's numbers and your goals by email."
				   : "The weekly email is off for you.", List.of(View.Action.post(on ? "Turn it off" : "Turn it on", PATH).asMain()))));
		});
		site.post(PATH, ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) || store(ctx) == null ) return;
			if ( Sql.update(store(ctx), "delete from weekly_email_off where studio_id = {studio} and admin_id = ?", Session.adminID()) == 0 )
				Sql.update(store(ctx), "insert into weekly_email_off (studio_id, admin_id) values ({studio}, ?)", Session.adminID());
			ctx.redirect(PATH);
		});

	}

	private static PostgresStore store ( io.javalin.http.Context ctx ) {

		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Weekly email", "/settings").add(View.Block.note(null, "The weekly email needs the PointeHQ service.", List.of())));
		return store;

	}

}
