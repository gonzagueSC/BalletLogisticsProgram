package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Reports.PdfSchedule;
import Reports.Report;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Costume fittings, for staff with Costumes (a seamstress included). A fitting is for one role of a production: the
 * whole role (its cast and covers) or the dancers chosen. Each dancer gets an outcome and notes; the page lists who
 * hasn't been fitted for which role, and roles never fitted. Families are emailed the date and time. Fittings show on
 * the schedule and its printout in a column of their own, filtered by production.
 */
final class Fittings {

	private Fittings () { }

	static final List<String> OUTCOMES = List.of("Fits", "Needs alterations", "Ready");

	interface Change { String run ( PostgresStore store, ProductionEntity p, String name ) throws Exception; }

	private static final String SHOWN = "shown";

	static void register ( Web.Site site ) {

		PdfSchedule.extra = ( dates, f ) -> slots(dates[0], dates[1], f);
		site.get("/productions/{name}/fittings", ctx -> fittings(ctx, ( store, p, name ) -> {
			list(ctx, store, p, name);
			return SHOWN;
		}));
		site.post("/productions/{name}/fittings", ctx -> fittings(ctx, ( store, p, name ) -> {
			String role = ctx.formParam("role"), room = blank(ctx.formParam("room")), seamstress = blank(ctx.formParam("seamstress")), notes = blank(ctx.formParam("notes"));
			LocalDate day = StudentPages.date(ctx.formParam("day"), null);
			LocalTime starts = time(ctx.formParam("starts")), ends = time(ctx.formParam("ends"));
			if ( role == null || !p.getAllRoles().contains(role) || day == null || starts == null || ends == null || !ends.isAfter(starts) || room.length() > 60 || seamstress.length() > 100 || notes.length() > 500 )
				return "Choose the role, the date, and times like 4:30 PM (ending after they start).";
			List<String> everyone = dancers(store, p, name, role);
			List<String> chosen = ctx.formParams("dancers").stream().map(Reports.ReportCatalog::idOf).distinct().toList();
			if ( !everyone.containsAll(chosen) ) return "Choose dancers from the role's cast and covers.";
			List<String> who = chosen.isEmpty() ? everyone : chosen;
			if ( who.isEmpty() ) return "Nobody is cast in " + role + " yet.";
			Long id = Sql.one(store, "insert into fittings (studio_id, production, role, day, starts, ends, room, seamstress, notes, created_by) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
				   name, role, day, starts, ends, room, seamstress, notes, SignedIn.adminID());
			for ( String s : who ) Sql.update(store, "insert into fitting_dancers (studio_id, fitting_id, student_id) values ({studio}, ?, ?)", id, s);
			email(store, id, name, role, day, starts, ends, room, who);
			ServerMain.LOG.info("Fitting scheduled: studio=" + ServerMain.studioKey(ctx) + " fitting=" + id + " dancers=" + who.size() + " admin=" + Session.adminName());
			return null;
		}));
		site.get("/productions/{name}/fittings/{id}", ctx -> fittings(ctx, ( store, p, name ) -> {
			Object[] f = fitting(store, ctx, name);
			if ( f == null ) return "";
			String at = base(name) + "/" + f[0];
			List<View.Row> rows = new ArrayList<>();
			for ( Object[] d : Sql.rows(store, "select student_id, outcome, notes from fitting_dancers where studio_id = {studio} and fitting_id = ? order by student_id", f[0]) ) {
				List<View.Action> actions = new ArrayList<>();
				for ( String o : OUTCOMES ) if ( !o.equals(d[1]) ) actions.add(View.Action.post(o, at + "/dancers/" + SettingsEdits.enc((String) d[0]) + "?outcome=" + SettingsEdits.enc(o)));
				rows.add(new View.Row(List.of(View.Cell.of(students().getDisplay((String) d[0])), d[1] == null ? new View.Cell("Not yet", null, true) : View.Cell.of((String) d[1]), View.Cell.of((String) d[2])), actions));
			}
			List<String> dancers = rows.isEmpty() ? List.of() : Sql.rows(store, "select student_id from fitting_dancers where studio_id = {studio} and fitting_id = ?", f[0]).stream()
				   .map(r -> students().getDisplay((String) r[0]) + " · " + r[0]).toList();
			Web.render(ctx, new View(f[2] + " fitting, " + day(f[3]), base(name)).add(View.Block.facts(null, List.of(new View.Fact("Role", (String) f[2]),
					   new View.Fact("When", day(f[3]) + ", " + time(f[4]) + " – " + time(f[5])), new View.Fact("Room", blank((String) f[6])), new View.Fact("Seamstress", blank((String) f[7])),
					   new View.Fact("Notes", blank((String) f[8]))), List.of(View.Action.danger("Remove", at + "/remove", "Remove this fitting? Its outcomes go with it."))))
				   .add(View.Block.table("Dancers", new View.Table(List.of("Dancer", "Outcome", "Notes"), rows, ""), List.of()))
				   .add(View.Block.form("Notes for a dancer", null, new View.Inline(at + "/notes", List.of(new View.Filter("dancer", "Dancer", "", dancers),
					   new View.Filter("notes", "Notes", "", null)), "Save"))));
			return SHOWN;
		}));
		site.post("/productions/{name}/fittings/{id}/dancers/{student}", ctx -> fittings(ctx, ( store, p, name ) -> {
			Object[] f = fitting(store, ctx, name);
			String outcome = ctx.queryParam("outcome");
			if ( f == null || !OUTCOMES.contains(outcome) ) return "";
			return Sql.update(store, "update fitting_dancers set outcome = ? where studio_id = {studio} and fitting_id = ? and student_id = ?", outcome, f[0], ctx.pathParam("student")) == 0 ? "" : back(name, f);
		}));
		site.post("/productions/{name}/fittings/{id}/notes", ctx -> fittings(ctx, ( store, p, name ) -> {
			Object[] f = fitting(store, ctx, name);
			String notes = blank(ctx.formParam("notes"));
			if ( f == null ) return "";
			if ( notes.length() > 300 ) return "Keep notes to 300 characters.";
			return Sql.update(store, "update fitting_dancers set notes = ? where studio_id = {studio} and fitting_id = ? and student_id = ?", notes, f[0],
				   Reports.ReportCatalog.idOf(blank(ctx.formParam("dancer")))) == 0 ? "Choose one of the fitting's dancers." : back(name, f);
		}));
		site.post("/productions/{name}/fittings/{id}/remove", ctx -> fittings(ctx, ( store, p, name ) -> {
			Object[] f = fitting(store, ctx, name);
			if ( f == null ) return "";
			Sql.update(store, "delete from fittings where studio_id = {studio} and id = ?", f[0]);
			return null;
		}));

	}

	private static void list ( Context ctx, PostgresStore store, ProductionEntity p, String name ) throws Exception {

		List<View.Row> history = new ArrayList<>();
		for ( Object[] f : Sql.rows(store, "select f.id, f.role, f.day, f.starts, f.ends, f.seamstress, count(d.student_id), count(d.outcome) from fittings f "
			   + "left join fitting_dancers d on d.fitting_id = f.id where f.studio_id = {studio} and f.production = ? group by f.id order by f.day desc, f.starts desc", name) )
			history.add(new View.Row(List.of(View.Cell.link(day(f[2]) + ", " + time(f[3]), base(name) + "/" + f[0]), View.Cell.of((String) f[1]), View.Cell.of(blank((String) f[5])),
				   View.Cell.of(f[7] + " of " + f[6] + " seen")), List.of()));
		Map<String, Set<String>> fitted = new LinkedHashMap<>(); // role -> dancers with an outcome
		Set<String> scheduled = new LinkedHashSet<>();
		for ( Object[] r : Sql.rows(store, "select f.role, d.student_id, d.outcome from fittings f join fitting_dancers d on d.fitting_id = f.id where f.studio_id = {studio} and f.production = ?", name) ) {
			scheduled.add((String) r[0]);
			if ( r[2] != null ) fitted.computeIfAbsent((String) r[0], k -> new LinkedHashSet<>()).add((String) r[1]);
		}
		List<View.Row> waiting = new ArrayList<>();
		List<String> never = new ArrayList<>();
		for ( String role : p.getAllRoles() ) {
			List<String> dancers = dancers(store, p, name, role);
			if ( !scheduled.contains(role) && !dancers.isEmpty() ) never.add(role);
			for ( String s : dancers )
				if ( !fitted.getOrDefault(role, Set.of()).contains(s) ) waiting.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(students().getDisplay(s))), List.of()));
		}
		List<String> people = new ArrayList<>();
		for ( String s : ProductionCostumes.everyone(store, p, name) ) people.add(students().getDisplay(s) + " · " + s);
		View view = new View(name + ": Fittings", ProductionCostumes.base(name));
		if ( !never.isEmpty() ) view.add(View.Block.note("Roles never fitted", String.join(", ", never) + ".", List.of()));
		view.add(View.Block.table("Not fitted yet", new View.Table(List.of("Role", "Dancer"), waiting, "Everyone has been fitted."), List.of()))
			   .add(View.Block.table("Fittings", new View.Table(List.of("When", "Role", "Seamstress", "Seen"), history, "No fittings yet."), List.of()))
			   .add(View.Block.form("Schedule a fitting", "For the whole role (its cast and covers), or tick the dancers coming. Their families get an email with the date and time.",
				   new View.Inline(base(name), List.of(new View.Filter("role", "Role", "", p.getAllRoles()), new View.Filter("day", "Date", "", null, "date"),
					   new View.Filter("starts", "From (like 4:30 PM)", "", null), new View.Filter("ends", "To", "", null), new View.Filter("room", "Room (optional)", "", null),
					   new View.Filter("seamstress", "Seamstress", "", null), new View.Filter("notes", "Notes", "", null, "textarea"),
					   new View.Filter("dancers", "Only these dancers (none ticked: the whole role)", "", people, "checks")), "Schedule")));
		Web.render(ctx, view);

	}

	/** Fittings in these dates for the schedule, of the productions picked (none picked: all). Run inside the studio's turn. */
	static List<PdfSchedule.Slot> slots ( LocalDate from, LocalDate to, Map<String, String> f ) {

		PostgresStore store = Uploads.store();
		List<PdfSchedule.Slot> found = new ArrayList<>();
		if ( store == null ) return found;
		try {
			for ( Object[] r : Sql.rows(store, "select production, role, day, starts, ends, room from fittings where studio_id = {studio} and day between ? and ? order by day, starts", from, to) ) {
				if ( !Report.allows(f, "fittings", (String) r[0]) ) continue;
				String room = blank((String) r[5]);
				found.add(new PdfSchedule.Slot(((java.sql.Date) r[2]).toLocalDate(), ((java.sql.Time) r[3]).toLocalTime(), ((java.sql.Time) r[4]).toLocalTime(),
					   "Fitting: " + r[0] + ", " + r[1] + (room.isEmpty() ? "" : " (" + room + ")"), PdfSchedule.FITTINGS, PdfSchedule.FITTING_COLUMN, "", List.of(), "", (String) r[0]));
			}
		} catch ( java.sql.SQLException unreadable ) {
			ServerMain.LOG.warning("Fittings left off the schedule: " + unreadable.getMessage());
		}
		return found;

	}

	private static void email ( PostgresStore store, long id, String production, String role, LocalDate day, LocalTime starts, LocalTime ends, String room, List<String> who ) throws Exception {

		String studio = EntityMapper.get(ConfigEntity.class).studioName(), when = day.format(StudentPages.DAY) + ", " + time(starts) + " – " + time(ends);
		for ( String s : who )
			for ( String parent : ParentPages.parents().parentsOf(s) ) {
				String email = ParentPages.parents().getFieldValue(parent, EMAIL);
				if ( !ParentPages.parents().isActive(parent) || !Mail.isAddress(email) ) continue;
				String child = students().getDisplay(s);
				Mail.queue(store, studio, new Mail.Message(email, null, "Costume fitting for " + child + ": " + when, "Hello,\n\n" + child + " has a costume fitting for " + production
					   + " (" + role + ") on " + when + (room.isEmpty() ? "" : " in " + room) + ".\n"), "fitting:" + id + ":" + s + ":" + parent);
			}

	}

	/** The role's cast and covers. */
	private static List<String> dancers ( PostgresStore store, ProductionEntity p, String name, String role ) throws Exception {

		Set<String> all = new LinkedHashSet<>(List.of(p.getStudentsByRole(role)));
		all.addAll(Covers.of(store, name, role));
		all.retainAll(students().getOrderedIDs());
		return new ArrayList<>(all);

	}

	/** {id} as one of this production's fittings: id, production, role, day, starts, ends, room, seamstress, notes; or null. */
	private static Object[] fitting ( PostgresStore store, Context ctx, String name ) throws Exception {

		String id = ctx.pathParam("id");
		if ( !id.matches("\\d{1,18}") ) return null;
		List<Object[]> r = Sql.rows(store, "select id, production, role, day, starts, ends, room, seamstress, notes from fittings where studio_id = {studio} and production = ? and id = ?", name, Long.parseLong(id));
		return r.isEmpty() ? null : r.getFirst();

	}

	private static void fittings ( Context ctx, Change change ) throws Exception {

		if ( !Web.allowed(ctx, PERM_COSTUMES) ) return;
		String name = ctx.pathParam("name");
		PostgresStore store = Uploads.store();
		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		String problem = name == null || store == null || !productions.productionExists(name) ? "" : change.run(store, productions.getProduction(name), name);
		if ( problem == SHOWN ) return;
		if ( problem == null ) ctx.redirect(base(name));
		else if ( problem.isEmpty() ) Web.notFound(ctx);
		else if ( problem.startsWith("/") ) ctx.redirect(problem);
		else {
			ctx.status(HttpStatus.BAD_REQUEST);
			Web.render(ctx, new View("Not saved", base(name)).add(View.Block.note(null, problem, List.of(View.Action.link("Back", base(name))))));
		}

	}

	private static String back ( String name, Object[] f ) { return base(name) + "/" + f[0]; }

	static String base ( String name ) { return ProductionEdits.base(name) + "/fittings"; }

	private static LocalTime time ( String text ) {

		try {
			return text == null || text.isBlank() ? null : Core.Utilities.Chronos.getStandardizedTime(text.strip());
		} catch ( Exception e ) {
			return null;
		}

	}

	private static String time ( Object t ) {

		LocalTime time = t instanceof java.sql.Time s ? s.toLocalTime() : (LocalTime) t;
		return time.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US));

	}

	private static String day ( Object d ) { return ((java.sql.Date) d).toLocalDate().format(StudentPages.DAY); }

	private static String blank ( String value ) { return value == null ? "" : value.strip(); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

}
