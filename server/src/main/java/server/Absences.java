package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static Core.Utilities.DataConstants.*;

/**
 * Excused absences: a date range a student isn't expected in class, so those days don't count against the compliance
 * score (AttendanceRegistry.excused reads the approved ones). Staff with Attendance record them on the student's
 * attendance page; families request them in the portal and staff approve or decline on the Absences page.
 */
final class Absences {

	private Absences () { }

	private static final String BASE = "/students/absences", ROW = "select id, student, first_day, last_day, reason, status, asked_by from absences where studio_id = {studio}";

	record Absence( long id, String student, LocalDate first, LocalDate last, String reason, String status, String askedBy ) {

		String days () { return first.equals(last) ? first.format(StudentPages.DAY) : first.format(StudentPages.DAY) + " – " + last.format(StudentPages.DAY); }

	}

	interface Work { String run ( PostgresStore store ) throws Exception; }

	/** Approved ranges per student, per studio, kept a few seconds so a stats page reading hundreds of scores asks once. */
	private record Cached( Instant at, Map<String, List<LocalDate[]>> ranges ) { }

	private static final Map<Long, Cached> CACHE = new ConcurrentHashMap<>(); // shortcut: per server; another server sees a change up to 10 seconds late

	static void register ( Web.Site site ) {

		Entities.TopLevelEntities.AttendanceRegistry.excused = Absences::ranges;

		site.get(BASE, Absences::list);
		site.post(BASE + "/{a}/approve", ctx -> staff(ctx, store -> decide(store, ctx, "approved")));
		site.post(BASE + "/{a}/decline", ctx -> staff(ctx, store -> decide(store, ctx, "declined")));
		site.post("/students/{id}/absences", ctx -> staff(ctx, store -> {
			String id = StudentPages.student(ctx);
			if ( id == null ) return null;
			String problem = save(store, id, ctx, "approved", SignedIn.adminID());
			return problem == null ? "/students/" + id + "/attendance" : refuse(ctx, "/students/" + id + "/attendance", problem);
		}));
		site.get("/students/{id}/absences/{a}", ctx -> staff(ctx, store -> {
			String id = StudentPages.student(ctx);
			Absence a = id == null ? null : absence(store, ctx.pathParam("a"));
			if ( a == null || !a.student().equals(id) ) return null;
			Web.render(ctx, new View("Edit absence", "/students/" + id + "/attendance").add(View.Block.form(null, "Dates as MM/DD/YYYY.", new View.Inline("/students/" + id + "/absences/" + a.id(),
				   List.of(new View.Filter("first", "From", a.first().format(StudentPages.DAY), null), new View.Filter("last", "To", a.last().format(StudentPages.DAY), null),
					   new View.Filter("reason", "Reason", a.reason(), null)), "Save"))));
			return "";
		}));
		site.post("/students/{id}/absences/{a}", ctx -> staff(ctx, store -> {
			String id = StudentPages.student(ctx);
			Absence a = id == null ? null : absence(store, ctx.pathParam("a"));
			if ( a == null || !a.student().equals(id) ) return null;
			LocalDate first = StudentPages.date(ctx.formParam("first"), null), last = StudentPages.date(ctx.formParam("last"), null);
			String reason = ctx.formParam("reason") == null ? "" : ctx.formParam("reason").strip();
			if ( first == null || last == null || last.isBefore(first) || ChronoUnit.DAYS.between(first, last) > 365 || reason.isEmpty() || reason.length() > 500 )
				return refuse(ctx, "/students/" + id + "/absences/" + a.id(), "An absence needs a first and last day (MM/DD/YYYY, at most a year apart) and a reason of up to 500 characters.");
			Sql.update(store, "update absences set first_day = ?, last_day = ?, reason = ? where studio_id = {studio} and id = ?", java.sql.Date.valueOf(first), java.sql.Date.valueOf(last),
				   store.seal(reason.getBytes(StandardCharsets.UTF_8), "absence"), a.id());
			changed(store);
			return "/students/" + id + "/attendance";
		}));
		site.post("/students/{id}/absences/{a}/remove", ctx -> staff(ctx, store -> {
			String id = StudentPages.student(ctx);
			Absence a = id == null ? null : absence(store, ctx.pathParam("a"));
			if ( a == null || !a.student().equals(id) ) return null;
			Sql.update(store, "delete from absences where studio_id = {studio} and id = ?", a.id());
			changed(store);
			return "/students/" + id + "/attendance";
		}));

		site.config().routes.get("/parent/children/{id}/absences", ParentPages.parentPage(site, false, Absences::portal));
		site.config().routes.post("/parent/children/{id}/absences", ParentPages.parentPage(site, true, ctx -> {
			if ( !ParentPages.ownChild(ctx) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			String id = ctx.pathParam("id"), problem = save(store, id, ctx, "requested", ParentPages.signedIn(ctx));
			if ( problem != null ) {
				ctx.status(400);
				Web.render(ctx, new View("Not sent", ParentPages.back(ctx) + "/absences").add(View.Block.note(null, problem, List.of(View.Action.link("Back", ParentPages.back(ctx) + "/absences")))));
				return;
			}
			ctx.redirect(ParentPages.back(ctx) + "/absences");
		}));

	}

	/** Roll call's Excused: an approved absence for that one day, recorded by the signed-in admin (the caller checked Attendance). */
	static void excuse ( PostgresStore store, String student, LocalDate day ) throws Exception { add(store, student, day, day, "Excused at roll call", "approved", SignedIn.adminID()); }

	/** Approved absences of one student, each {first day, last day}; none outside a request (the desktop) or without a database. */
	static List<LocalDate[]> ranges ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return List.of();
		Cached c = CACHE.get(store.studio());
		if ( c == null || c.at().isBefore(Instant.now().minusSeconds(10)) ) {
			Map<String, List<LocalDate[]>> all = new HashMap<>();
			for ( Object[] r : Sql.rows(store, "select student, first_day, last_day from absences where studio_id = {studio} and status = 'approved'") )
				all.computeIfAbsent((String) r[0], k -> new ArrayList<>()).add(new LocalDate[]{ ((java.sql.Date) r[1]).toLocalDate(), ((java.sql.Date) r[2]).toLocalDate() });
			c = new Cached(Instant.now(), all);
			CACHE.put(store.studio(), c);
		}
		return c.ranges().getOrDefault(student, List.of());

	}

	/** The student's absences for their attendance page: what's on record, and a form to add one. */
	static List<View.Block> forStudent ( String id ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return List.of();
		List<View.Row> rows = new ArrayList<>();
		for ( Absence a : absences(store, " and student = ? order by first_day desc", id) )
			rows.add(new View.Row(List.of(View.Cell.of(a.days()), View.Cell.of(a.reason()), View.Cell.of(label(a.status()))),
				   List.of(View.Action.link("Edit", "/students/" + id + "/absences/" + a.id()), View.Action.danger("Remove", "/students/" + id + "/absences/" + a.id() + "/remove", "Remove this absence? Those days count toward compliance again."))));
		return List.of(View.Block.table("Excused absences", new View.Table(List.of("Days", "Reason", "Status"), rows, "None. Days inside an approved absence don't count against compliance."), List.of()),
			   View.Block.form("Excuse an absence", "From and to (MM/DD/YYYY; the same day for one day). Billing doesn't change: a missed class still becomes a make-up.",
				   new View.Inline("/students/" + id + "/absences", List.of(new View.Filter("first", "From", "", null), new View.Filter("last", "To", "", null),
					   new View.Filter("reason", "Reason", "", null)), "Excuse")));

	}

	/** Requests waiting for a decision, for Today. */
	static long waiting ( PostgresStore store ) throws Exception {

		Long n = Sql.one(store, "select count(*) from absences where studio_id = {studio} and status = 'requested'");
		return n == null ? 0 : n;

	}

	/** Every absence, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("student,first_day,last_day,reason,status\n");
		for ( Absence a : absences(store, " order by student, first_day") )
			csv.append(String.join(",", java.util.stream.Stream.of(a.student(), a.first().toString(), a.last().toString(), a.reason(), a.status()).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	private static void list ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> waiting = new ArrayList<>(), recent = new ArrayList<>();
			for ( Absence a : absences(store, " and (status = 'requested' or last_day >= current_date - 30) order by first_day") ) {
				View.Cell who = View.Cell.link(students.getOrderedIDs().contains(a.student()) ? students.getDisplay(a.student()) : a.student(), "/students/" + a.student() + "/attendance");
				if ( a.status().equals("requested") )
					waiting.add(new View.Row(List.of(who, View.Cell.of(a.days()), View.Cell.of(a.reason())),
						   List.of(View.Action.post("Approve", BASE + "/" + a.id() + "/approve"), View.Action.danger("Decline", BASE + "/" + a.id() + "/decline", "Decline this request? The family sees it was declined."))));
				else recent.add(new View.Row(List.of(who, View.Cell.of(a.days()), View.Cell.of(a.reason()), View.Cell.of(label(a.status()))), List.of()));
			}
			Web.render(ctx, new View("Excused absences", null)
				   .add(View.Block.table("Requests from families", new View.Table(List.of("Student", "Days", "Reason"), waiting, "No requests waiting."), List.of()))
				   .add(View.Block.table("Recent and upcoming", new View.Table(List.of("Student", "Days", "Reason", "Status"), recent, "None in the last 30 days."), List.of())));
			return "";
		});

	}

	private static void portal ( Context ctx ) throws Exception {

		if ( !ParentPages.ownChild(ctx) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String id = ctx.pathParam("id");
		String[] info = StudentPages.info(id);
		List<View.Row> rows = new ArrayList<>();
		for ( Absence a : absences(store, " and student = ? order by first_day desc", id) )
			rows.add(new View.Row(List.of(View.Cell.of(a.days()), View.Cell.of(a.reason()), View.Cell.of(label(a.status()))), List.of()));
		Web.render(ctx, new View("Absences for " + info[0], ParentPages.back(ctx))
			   .add(View.Block.form("Ask to excuse an absence", "For a trip, a family event or anything else planned. The studio approves it, and those days won't count against "
				   + info[0] + "'s attendance. Dates as MM/DD/YYYY; the same day twice for one day.",
				   new View.Inline(ParentPages.back(ctx) + "/absences", List.of(new View.Filter("first", "From", "", null), new View.Filter("last", "To", "", null),
					   new View.Filter("reason", "Reason", "", null)), "Send request")))
			   .add(View.Block.table("Requests and excused absences", new View.Table(List.of("Days", "Reason", "Status"), rows, "None yet."), List.of())));

	}

	/** Saves an absence from the form; the problem to show, or null when saved. */
	private static String save ( PostgresStore store, String student, Context ctx, String status, String by ) throws Exception {

		LocalDate first = StudentPages.date(ctx.formParam("first"), null), last = StudentPages.date(ctx.formParam("last"), null);
		String reason = ctx.formParam("reason") == null ? "" : ctx.formParam("reason").strip();
		if ( first == null || last == null || last.isBefore(first) || ChronoUnit.DAYS.between(first, last) > 365 || reason.isEmpty() || reason.length() > 500 )
			return "An absence needs a first and last day (MM/DD/YYYY, at most a year apart, the last not before the first) and a reason of up to 500 characters.";
		add(store, student, first, last, reason, status, by);
		return null;

	}

	private static void add ( PostgresStore store, String student, LocalDate first, LocalDate last, String reason, String status, String by ) throws Exception {

		Sql.update(store, "insert into absences (studio_id, student, first_day, last_day, reason, status, asked_by, decided_by, decided_at) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?)",
			   student, java.sql.Date.valueOf(first), java.sql.Date.valueOf(last), store.seal(reason.getBytes(StandardCharsets.UTF_8), "absence"), status, by,
			   status.equals("approved") ? by : null, status.equals("approved") ? java.sql.Timestamp.from(Instant.now()) : null);
		changed(store);

	}

	private static String decide ( PostgresStore store, Context ctx, String status ) throws Exception {

		Absence a = absence(store, ctx.pathParam("a"));
		if ( a == null ) return null;
		Sql.update(store, "update absences set status = ?, decided_by = ?, decided_at = now() where studio_id = {studio} and id = ? and status = 'requested'", status, SignedIn.adminID(), a.id());
		changed(store);
		return BASE;

	}

	private static void changed ( PostgresStore store ) { CACHE.remove(store.studio()); }

	private static String label ( String status ) { return switch ( status ) { case "requested" -> "Waiting for the studio"; case "approved" -> "Excused"; default -> "Declined"; }; }

	private static List<Absence> absences ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Absence> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, ROW + where, values) )
			list.add(new Absence(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), ((java.sql.Date) r[3]).toLocalDate(),
				   new String(store.open((byte[]) r[4], "absence"), StandardCharsets.UTF_8), (String) r[5], (String) r[6]));
		return list;

	}

	private static Absence absence ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Absence> found = absences(store, " and id = ?", Long.parseLong(id));
		return found.isEmpty() ? null : found.getFirst();

	}

	private static void staff ( Context ctx, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_ATTENDANCE) ) return;
		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

}
