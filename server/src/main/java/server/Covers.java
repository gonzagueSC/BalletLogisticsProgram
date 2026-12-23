package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.AppWarning;
import Reports.ReportCatalog;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Covers: per role of a production, the dancers who learn it to step in, in order. Staff with Productions keep the
 * list and record, per performance, who was replaced by which cover. A cover with no costume for the role is flagged;
 * covers appear on rehearsal call lists, marked as cover. Families of covers aren't told anything.
 */
final class Covers {

	private Covers () { }

	static void register ( Web.Site site ) {

		site.get("/productions/{name}/covers", ctx -> ProductionEdits.production(ctx, ( p, name ) -> {
			page(ctx, p, name);
			return "";
		}));
		site.post("/productions/{name}/covers", ctx -> ProductionEdits.production(ctx, ( p, name ) -> {
			String role = ctx.formParam("role"), student = ReportCatalog.idOf(blank(ctx.formParam("dancer")));
			if ( role == null || !p.getAllRoles().contains(role) || student == null || !students().getOrderedIDs().contains(student) ) throw new AppWarning("Choose a role and a dancer.");
			PostgresStore store = store();
			if ( of(store, name, role).contains(student) ) throw new AppWarning(students().getDisplay(student) + " already covers " + role + ".");
			Sql.update(store, "insert into covers (studio_id, production, role, student_id, position) values ({studio}, ?, ?, ?, "
				   + "(select coalesce(max(position), 0) + 1 from covers where studio_id = {studio} and production = ? and role = ?))", name, role, student, name, role);
			return page(name);
		}));
		site.post("/productions/{name}/covers/remove", ctx -> ProductionEdits.production(ctx, ( p, name ) -> {
			String role = ProductionEdits.role(ctx, p);
			if ( Sql.update(store(), "delete from covers where studio_id = {studio} and production = ? and role = ? and student_id = ?", name, role, blank(ctx.queryParam("student"))) == 0 )
				throw new ProductionEdits.Missing();
			return page(name);
		}));
		site.post("/productions/{name}/covers/up", ctx -> ProductionEdits.production(ctx, ( p, name ) -> { // swaps the cover with the one before
			String role = ProductionEdits.role(ctx, p), student = blank(ctx.queryParam("student"));
			List<String> order = of(store(), name, role);
			int at = order.indexOf(student);
			if ( at < 0 ) throw new ProductionEdits.Missing();
			if ( at > 0 ) {
				order.set(at, order.get(at - 1));
				order.set(at - 1, student);
				for ( int i = 0; i < order.size(); i++ )
					Sql.update(store(), "update covers set position = ? where studio_id = {studio} and production = ? and role = ? and student_id = ?", i + 1, name, role, order.get(i));
			}
			return page(name);
		}));
		site.post("/productions/{name}/covers/used", ctx -> ProductionEdits.production(ctx, ( p, name ) -> {
			String performance = ctx.formParam("performance"), role = ctx.formParam("role");
			String replaced = ReportCatalog.idOf(blank(ctx.formParam("replaced"))), cover = ReportCatalog.idOf(blank(ctx.formParam("cover")));
			if ( performance == null || !p.getAllPerformances().contains(performance) || role == null || !p.getAllRoles().contains(role)
				   || !Arrays.asList(p.getStudentsByRole(role)).contains(replaced) || !of(store(), name, role).contains(cover) )
				throw new AppWarning("Choose a performance, a role, a dancer cast in it, and one of its covers.");
			Sql.update(store(), "insert into cover_uses (studio_id, production, performance, role, replaced, cover, marked_by) values ({studio}, ?, ?, ?, ?, ?, ?) "
				   + "on conflict (studio_id, production, performance, role, replaced) do update set cover = excluded.cover, marked_by = excluded.marked_by, at = now()",
				   name, performance, role, replaced, cover, SignedIn.adminID());
			return page(name);
		}));
		site.post("/productions/{name}/covers/used/{id}/remove", ctx -> ProductionEdits.production(ctx, ( p, name ) -> {
			String id = ctx.pathParam("id");
			if ( !id.matches("\\d{1,18}") || Sql.update(store(), "delete from cover_uses where studio_id = {studio} and production = ? and id = ?", name, Long.parseLong(id)) == 0 )
				throw new ProductionEdits.Missing();
			return page(name);
		}));

	}

	private static void page ( Context ctx, ProductionEntity p, String name ) throws Exception {

		PostgresStore store = store();
		String base = page(name);
		List<View.Row> rows = new ArrayList<>();
		List<String> dancers = students().getOrderedIDs().stream().map(id -> students().getDisplay(id) + " · " + id).toList();
		Map<String, List<String>> all = all(store, name);
		for ( String role : p.getAllRoles() ) {
			List<String> covers = all.getOrDefault(role, List.of());
			for ( int i = 0; i < covers.size(); i++ ) {
				String student = covers.get(i), q = "?role=" + SettingsEdits.enc(role) + "&student=" + SettingsEdits.enc(student);
				boolean dressed = !p.getCostumeAssignments().forStudent(role, student).isEmpty();
				List<View.Action> actions = new ArrayList<>();
				if ( i > 0 ) actions.add(View.Action.post("Move up", base + "/up" + q));
				actions.add(View.Action.danger("Remove", base + "/remove" + q, "Take " + students().getDisplay(student) + " off the covers of " + role + "?"));
				rows.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(String.valueOf(i + 1)), View.Cell.of(students().getDisplay(student)),
					   dressed ? View.Cell.of("Has a costume") : new View.Cell("No costume for this role", null, true)), actions));
			}
		}
		List<View.Row> uses = new ArrayList<>();
		for ( Object[] u : Sql.rows(store, "select id, performance, role, replaced, cover from cover_uses where studio_id = {studio} and production = ? order by performance, role", name) )
			uses.add(new View.Row(List.of(View.Cell.of((String) u[1]), View.Cell.of((String) u[2]), View.Cell.of(students().getDisplay((String) u[3])), View.Cell.of(students().getDisplay((String) u[4]))),
				   List.of(View.Action.danger("Remove", base + "/used/" + u[0] + "/remove", "Remove this replacement?"))));
		View view = new View(name + ": Covers", ProductionEdits.base(name))
			   .add(View.Block.table("Covers", new View.Table(List.of("Role", "Order", "Cover", "Costume"), rows, "No covers yet."), List.of()))
			   .add(View.Block.form("Add a cover", "Covers learn the role and are called to its rehearsals, marked as cover. Their families aren't told.",
				   new View.Inline(base, List.of(new View.Filter("role", "Role", "", p.getAllRoles()), new View.Filter("dancer", "Dancer", "", dancers)), "Add")))
			   .add(View.Block.table("Who stepped in", new View.Table(List.of("Performance", "Role", "Replaced", "By"), uses, "No replacements recorded."), List.of()));
		List<String> coverNames = all.values().stream().flatMap(List::stream).distinct().map(id -> students().getDisplay(id) + " · " + id).toList();
		List<String> cast = p.getAllRoles().stream().flatMap(r -> Arrays.stream(p.getStudentsByRole(r))).distinct().map(id -> students().getDisplay(id) + " · " + id).toList();
		if ( !coverNames.isEmpty() && !p.getAllPerformances().isEmpty() )
			view.add(View.Block.form("Record a replacement", null, new View.Inline(base + "/used", List.of(new View.Filter("performance", "Performance", "", p.getAllPerformances()),
				   new View.Filter("role", "Role", "", p.getAllRoles()), new View.Filter("replaced", "Dancer replaced", "", cast), new View.Filter("cover", "Cover", "", coverNames)), "Save")));
		Web.render(ctx, view);

	}

	/** The role's covers, in order. */
	static List<String> of ( PostgresStore store, String production, String role ) throws Exception {

		return new ArrayList<>(all(store, production).getOrDefault(role, List.of()));

	}

	/** Every role's covers, in order. */
	static Map<String, List<String>> all ( PostgresStore store, String production ) throws Exception {

		Map<String, List<String>> found = new LinkedHashMap<>();
		if ( store == null ) return found;
		for ( Object[] r : Sql.rows(store, "select role, student_id from covers where studio_id = {studio} and production = ? order by role, position", production) )
			found.computeIfAbsent((String) r[0], k -> new ArrayList<>()).add((String) r[1]);
		return found;

	}

	static void renameRole ( PostgresStore store, String production, String from, String to ) throws Exception {

		for ( String table : List.of("covers", "cover_uses", "production_fees", "fittings") ) // every table keyed by a production's role
			Sql.update(store, "update " + table + " set role = ? where studio_id = {studio} and production = ? and role = ?", to, production, from);

	}

	static void removeRole ( PostgresStore store, String production, String role ) throws Exception {

		for ( String table : List.of("covers", "cover_uses", "production_fees", "fittings") ) Sql.update(store, "delete from " + table + " where studio_id = {studio} and production = ? and role = ?", production, role);

	}

	/** A rehearsal's call list: for each role called, its dancers, then its covers (marked). Row is as the schedule lists it. */
	static View.Block callList ( String row ) throws Exception {

		String[] r = row.split(", "); // production, name, date, start, end, studio, teacher, roles joined with |
		ProductionEntity p = EntityMapper.get(ProductionsRegistryEntity.class).getProduction(r[0]);
		Map<String, List<String>> covers = all(Uploads.store(), r[0]);
		List<View.Row> rows = new ArrayList<>();
		for ( String role : r.length > 7 ? r[7].split("\\|") : new String[0] ) {
			if ( role.isBlank() || !p.roleExists(role) ) continue;
			for ( String s : p.getStudentsByRole(role) ) rows.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(students().getDisplay(s)), View.Cell.of("")), List.of()));
			for ( String s : covers.getOrDefault(role, List.of()) ) rows.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(students().getDisplay(s)), View.Cell.of("Cover")), List.of()));
		}
		return View.Block.table("Called", new View.Table(List.of("Role", "Dancer", ""), rows, "No dancers in the roles called."), List.of());

	}

	private static String page ( String name ) { return ProductionEdits.base(name) + "/covers"; }

	private static PostgresStore store () {

		PostgresStore store = Uploads.store();
		if ( store == null ) throw new ProductionEdits.Missing();
		return store;

	}

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	private static String blank ( String value ) { return value == null ? "" : value.strip(); }

}
