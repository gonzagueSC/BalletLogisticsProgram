package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static Core.Utilities.DataConstants.*;

/**
 * Injuries and modifications: what a student can and can't do while injured, shown before class. Staff with Injuries
 * (PTs, chosen teachers) record, edit and clear them; anyone with Injuries or a role that counts as teacher reads them,
 * on the student's profile (a banner), the class roster (a tag and a card), roll call and the Injuries list. Parents don't see them.
 */
final class Injuries {

	private Injuries () { }

	private static final String LIST = "/students/injuries", ROW = "select id, student, area, what, modifications, started, expected_back, cleared, entered_by from injuries where studio_id = {studio}";

	record Injury( long id, String student, String area, String what, String modifications, LocalDate started, LocalDate expectedBack, LocalDate cleared, String enteredBy ) {

		boolean current () { return cleared == null || cleared.isAfter(Core.Utilities.Chronos.today()); }

		String since () { return started.format(StudentPages.DAY) + (expectedBack == null ? "" : ", back about " + expectedBack.format(StudentPages.DAY)); }

	}

	interface Work { String run ( PostgresStore store ) throws Exception; }

	static void register ( Web.Site site ) {

		site.get(LIST, Injuries::list);
		site.get("/students/{id}/injuries", Injuries::forStudentPage);
		site.post("/students/{id}/injuries", ctx -> editor(ctx, ( store, id ) -> {
			String problem = save(store, ctx, id, null);
			return problem == null ? page(id) : refuse(ctx, page(id), problem);
		}));
		site.get("/students/{id}/injuries/{i}/edit", Injuries::editPage);
		site.post("/students/{id}/injuries/{i}", ctx -> editor(ctx, ( store, id ) -> {
			Injury injury = injury(store, ctx.pathParam("i"), id);
			if ( injury == null ) return null;
			String problem = save(store, ctx, id, injury.id());
			return problem == null ? page(id) : refuse(ctx, page(id) + "/" + injury.id() + "/edit", problem);
		}));
		site.post("/students/{id}/injuries/{i}/remove", ctx -> editor(ctx, ( store, id ) -> {
			Injury injury = injury(store, ctx.pathParam("i"), id);
			if ( injury == null ) return null;
			Sql.update(store, "delete from injuries where studio_id = {studio} and id = ?", injury.id());
			return page(id);
		}));
		site.post("/students/{id}/injuries/{i}/clear", ctx -> editor(ctx, ( store, id ) -> {
			Injury injury = injury(store, ctx.pathParam("i"), id);
			if ( injury == null ) return null;
			Sql.update(store, "update injuries set cleared = current_date where studio_id = {studio} and id = ? and cleared is null", injury.id());
			return page(id);
		}));

	}

	/** True when the signed-in admin may read injuries: the Injuries permission, or a role that counts as teacher. */
	static boolean canSee () {

		if ( Session.allows(PERM_INJURIES) ) return true;
		String role = SignedIn.adminID() == null ? null : EntityMapper.get(AdminRegistry.class).roleOf(SignedIn.adminID());
		return EntityMapper.get(AdminRolesRegistry.class).countsAsTeacher(role);

	}

	/** Current injuries by student, for rosters; empty for someone who may not see them. */
	static Map<String, List<Injury>> current () throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null || !canSee() ) return Map.of();
		return injuries(store, " and (cleared is null or cleared > current_date) order by started").stream().collect(Collectors.groupingBy(Injury::student));

	}

	/** The profile's banner while a student is on modifications; null when there's nothing to show (or it isn't allowed). */
	static View.Block forProfile ( String id ) throws Exception {

		List<Injury> now = current().getOrDefault(id, List.of());
		if ( now.isEmpty() ) return Session.allows(PERM_INJURIES) ? View.Block.note("Injuries", "Not injured.", List.of(View.Action.link("Injuries", page(id)))) : null;
		String text = now.stream().map(i -> i.area() + ": " + i.modifications() + " (since " + i.since() + ")").collect(Collectors.joining(" · "));
		return View.Block.note("On modifications", text, List.of(View.Action.link(Session.allows(PERM_INJURIES) ? "Injuries" : "Details", page(id))));

	}

	/** The roster's card: everyone in the class who's on modifications, and what to do instead. */
	static View.Block forRoster ( List<String> roster ) throws Exception {

		Map<String, List<Injury>> now = current();
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> rows = new ArrayList<>();
		for ( String s : roster )
			for ( Injury i : now.getOrDefault(s, List.of()) )
				rows.add(new View.Row(List.of(View.Cell.link(students.getDisplay(s), page(s)), View.Cell.of(i.area()), View.Cell.of(i.modifications())), List.of()));
		return rows.isEmpty() ? null : View.Block.table("On modifications", new View.Table(List.of("Student", "Area", "Modifications"), rows, ""), List.of());

	}

	/** Every injury, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("student,area,what,modifications,started,expected_back,cleared,entered_by\n");
		for ( Injury i : injuries(store, " order by student, started") )
			csv.append(String.join(",", java.util.stream.Stream.of(i.student(), i.area(), i.what(), i.modifications(), i.started().toString(), i.expectedBack() == null ? "" : i.expectedBack().toString(),
				   i.cleared() == null ? "" : i.cleared().toString(), i.enteredBy()).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	private static void list ( Context ctx ) throws Exception {

		if ( !readable(ctx) ) return;
		PostgresStore store = Uploads.store();
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> rows = new ArrayList<>();
		for ( var e : current().entrySet() )
			for ( Injury i : e.getValue() )
				rows.add(new View.Row(List.of(View.Cell.link(students.getOrderedIDs().contains(i.student()) ? students.getDisplay(i.student()) : i.student(), page(i.student())),
					   View.Cell.of(i.area()), View.Cell.of(i.modifications()), View.Cell.of(i.since())), List.of()));
		rows.sort(java.util.Comparator.comparing(r -> r.cells().getFirst().text()));
		Web.render(ctx, new View("Injuries", null).add(View.Block.table("On modifications now", new View.Table(List.of("Student", "Area", "Modifications", "Since"), rows,
			   store == null ? "Injuries need the studio's database." : "Nobody is on modifications."), List.of())));

	}

	private static void forStudentPage ( Context ctx ) throws Exception {

		if ( !readable(ctx) ) return;
		String id = StudentPages.student(ctx);
		PostgresStore store = Uploads.store();
		if ( id == null || store == null ) {
			Web.notFound(ctx);
			return;
		}
		boolean edit = Session.allows(PERM_INJURIES);
		List<View.Row> rows = new ArrayList<>();
		for ( Injury i : injuries(store, " and student = ? order by started desc", id) ) {
			List<View.Action> actions = !edit ? List.of() : i.current() ? List.of(View.Action.link("Edit", page(id) + "/" + i.id() + "/edit"),
				   View.Action.danger("Cleared", page(id) + "/" + i.id() + "/clear", "Mark this injury cleared as of today? Teachers stop seeing the modifications."),
				   View.Action.danger("Delete", page(id) + "/" + i.id() + "/remove", "Delete this injury record, entered by mistake? To end a real injury, mark it cleared instead: that keeps the history."))
				   : List.of(View.Action.link("Edit", page(id) + "/" + i.id() + "/edit"));
			rows.add(new View.Row(List.of(View.Cell.of(i.area()), View.Cell.of(i.what()), View.Cell.of(i.modifications()), View.Cell.of(i.since()),
				   View.Cell.of(i.current() ? "Current" : "Cleared " + i.cleared().format(StudentPages.DAY)), View.Cell.of(i.enteredBy())), actions));
		}
		String[] info = StudentPages.info(id);
		View view = new View(info[0] + " " + info[1] + ": Injuries", "/students/" + id)
			   .add(View.Block.table(null, new View.Table(List.of("Area", "What happened", "Modifications", "Since", "Status", "Entered by"), rows, "No injuries recorded."), List.of()));
		if ( edit ) view.add(View.Block.form("Record an injury", "Teachers see the modifications on roll call, the roster and the profile until it's marked cleared. It doesn't put the student "
			   + "on medical leave; change their status for that. Dates as MM/DD/YYYY.", new View.Inline(page(id), fields(null), "Save")));
		Web.render(ctx, view);

	}

	private static void editPage ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_INJURIES) ) return;
		String id = StudentPages.student(ctx);
		PostgresStore store = Uploads.store();
		Injury injury = id == null || store == null ? null : injury(store, ctx.pathParam("i"), id);
		if ( injury == null ) {
			Web.notFound(ctx);
			return;
		}
		Web.render(ctx, new View("Edit injury", page(id)).add(View.Block.form(null, null, new View.Inline(page(id) + "/" + injury.id(), fields(injury), "Save"))));

	}

	private static List<View.Filter> fields ( Injury i ) {

		return List.of(new View.Filter("area", "Body area", i == null ? "" : i.area(), null),
			   new View.Filter("started", "Since", i == null ? Core.Utilities.Chronos.today().format(StudentPages.DAY) : i.started().format(StudentPages.DAY), null),
			   new View.Filter("back", "Expected back (optional)", i == null || i.expectedBack() == null ? "" : i.expectedBack().format(StudentPages.DAY), null),
			   View.Filter.textarea("what", "What happened", i == null ? "" : i.what()), View.Filter.textarea("modifications", "Modifications (what to do instead)", i == null ? "" : i.modifications()));

	}

	/** Saves the form as a new injury, or over injury when it's given; the problem to show, or null. */
	private static String save ( PostgresStore store, Context ctx, String student, Long injury ) throws Exception {

		String area = form(ctx, "area"), what = form(ctx, "what"), mods = form(ctx, "modifications"), backText = form(ctx, "back");
		LocalDate started = StudentPages.date(form(ctx, "started"), null), back = backText.isEmpty() ? null : StudentPages.date(backText, null);
		if ( area.isEmpty() || area.length() > 100 || what.isEmpty() || what.length() > 2000 || mods.isEmpty() || mods.length() > 2000 || started == null || !backText.isEmpty() && (back == null || back.isBefore(started)) )
			return "An injury needs the body area, what happened, the modifications, and the date it started (MM/DD/YYYY); the expected return, if given, comes after it.";
		byte[] sealedWhat = seal(store, what), sealedMods = seal(store, mods);
		if ( injury == null )
			Sql.update(store, "insert into injuries (studio_id, student, area, what, modifications, started, expected_back, entered_by) values ({studio}, ?, ?, ?, ?, ?, ?, ?)",
				   student, area, sealedWhat, sealedMods, java.sql.Date.valueOf(started), back == null ? null : java.sql.Date.valueOf(back), Session.adminName());
		else Sql.update(store, "update injuries set area = ?, what = ?, modifications = ?, started = ?, expected_back = ? where studio_id = {studio} and id = ?",
			   area, sealedWhat, sealedMods, java.sql.Date.valueOf(started), back == null ? null : java.sql.Date.valueOf(back), injury);
		return null;

	}

	interface StudentWork { String run ( PostgresStore store, String student ) throws Exception; }

	/** For changes: the Injuries permission, a real student and the database; 404 when either is missing. */
	private static void editor ( Context ctx, StudentWork work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_INJURIES) ) return;
		String id = StudentPages.student(ctx);
		PostgresStore store = Uploads.store();
		String next = id == null || store == null ? null : work.run(store, id);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	/** Reading needs Injuries or a teacher role; anyone else gets the usual "not allowed" page. */
	private static boolean readable ( Context ctx ) {

		if ( canSee() ) return true;
		return Web.allowed(ctx, PERM_INJURIES);

	}

	private static List<Injury> injuries ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Injury> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, ROW + where, values) )
			list.add(new Injury(((Number) r[0]).longValue(), (String) r[1], (String) r[2], open(store, r[3]), open(store, r[4]), ((java.sql.Date) r[5]).toLocalDate(),
				   r[6] == null ? null : ((java.sql.Date) r[6]).toLocalDate(), r[7] == null ? null : ((java.sql.Date) r[7]).toLocalDate(), (String) r[8]));
		return list;

	}

	private static Injury injury ( PostgresStore store, String id, String student ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Injury> found = injuries(store, " and id = ? and student = ?", Long.parseLong(id), student);
		return found.isEmpty() ? null : found.getFirst();

	}

	private static byte[] seal ( PostgresStore store, String text ) { return store.seal(text.getBytes(StandardCharsets.UTF_8), "injury"); }

	private static String open ( PostgresStore store, Object sealed ) { return new String(store.open((byte[]) sealed, "injury"), StandardCharsets.UTF_8); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static String page ( String student ) { return "/students/" + student + "/injuries"; }

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

}
