package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * The recital wizard, in three steps under /productions/{name}/show: the pieces (dances, scenes, the intermission; which
 * are long enough for a quick change; their roles), their order (dragged, or moved up and down; pinned pieces stay), and
 * the show menu (casting, the quick-change conflicts with overrides, N, and the printouts: the program, the backstage
 * chain and the quick-change list). Anyone signed in sees it; changing it needs the Productions permission.
 */
final class ShowPages {

	private ShowPages () { }

	static void register ( Web.Site site ) {

		site.get("/productions/{name}/show", ctx -> pieces(ctx));
		site.get("/productions/{name}/show/order", ShowPages::order);
		site.get("/productions/{name}/show/menu", ShowPages::menu);
		site.get("/productions/{name}/show/pieces/{piece}", ShowPages::piece);
		site.get("/productions/{name}/show/print/{kind}", ShowPages::print);

		site.post("/productions/{name}/show/pieces", ctx -> edit(ctx, ( store, name ) -> {
			String piece = ctx.formParam("name") == null ? "" : ctx.formParam("name").strip();
			if ( piece.isEmpty() || piece.length() > 100 ) return refuse(ctx, name, "A piece needs a name of up to 100 characters.");
			ShowOrder.add(store, name, piece, "Intermission".equals(ctx.formParam("kind")), "Yes".equals(ctx.formParam("long")));
			return base(name);
		}));
		site.post("/productions/{name}/show/pieces/{piece}/long", ctx -> withPiece(ctx, ( store, name, p ) -> {
			ShowOrder.change(store, p.id(), "update show_pieces set long_enough = ? where studio_id = ? and id = ?", !p.longEnough());
			return base(name);
		}));
		site.post("/productions/{name}/show/pieces/{piece}/remove", ctx -> withPiece(ctx, ( store, name, p ) -> {
			ShowOrder.change(store, p.id(), "delete from show_pieces where studio_id = ? and id = ?", null);
			return base(name);
		}));
		site.post("/productions/{name}/show/pieces/{piece}/roles", ctx -> withPiece(ctx, ( store, name, p ) -> {
			ProductionEntity production = production(name);
			String role = ctx.formParam("new") != null ? ctx.formParam("new").strip() : ctx.formParam("role");
			if ( role == null || role.isEmpty() || role.length() > 100 ) return refuse(ctx, name, "Choose a role, or type a new one of up to 100 characters.");
			if ( ctx.formParam("new") != null && !production.roleExists(role) ) production.addRole(role); // a new role in the production, as "Add a role" makes
			if ( !production.roleExists(role) ) return refuse(ctx, name, "\"" + role + "\" isn't a role in " + name + ".");
			roles(store, p, role, true);
			return base(name) + "/pieces/" + p.id();
		}));
		site.post("/productions/{name}/show/pieces/{piece}/roles/remove", ctx -> withPiece(ctx, ( store, name, p ) -> {
			roles(store, p, ctx.queryParam("role"), false);
			return base(name) + "/pieces/" + p.id();
		}));
		site.post("/productions/{name}/show/order", ctx -> edit(ctx, ( store, name ) -> {
			List<Long> order = new ArrayList<>(ShowOrder.pieces(store, name).stream().map(ShowOrder.Piece::id).toList());
			String move = ctx.formParam("move"), pin = ctx.formParam("pin");
			if ( pin != null && pin.matches("\\d{1,18}") && order.contains(Long.parseLong(pin)) ) {
				ShowOrder.Piece p = ShowOrder.piece(store, name, Long.parseLong(pin));
				ShowOrder.change(store, p.id(), "update show_pieces set pinned = ? where studio_id = ? and id = ?", !p.pinned());
				return base(name) + "/order";
			}
			if ( move != null && move.matches("\\d{1,18}:(up|down)") ) {
				long id = Long.parseLong(move.substring(0, move.indexOf(':')));
				int at = order.indexOf(id), to = at + (move.endsWith("up") ? -1 : 1);
				if ( at >= 0 && to >= 0 && to < order.size() ) java.util.Collections.swap(order, at, to);
			} else {
				order.clear();
				for ( String id : ctx.formParams("order") ) if ( id.matches("\\d{1,18}") ) order.add(Long.parseLong(id));
			}
			ShowOrder.order(store, name, order);
			ServerMain.LOG.info("Show order changed: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			return base(name) + "/order";
		}));
		site.post("/productions/{name}/show/gap", ctx -> edit(ctx, ( store, name ) -> {
			String sent = ctx.formParam("gap");
			if ( sent == null || !sent.strip().matches("\\d{1,2}") || Integer.parseInt(sent.strip()) > 20 ) return refuse(ctx, name, "N is a whole number of pieces from 0 to 20.");
			ShowOrder.gap(store, name, Integer.parseInt(sent.strip()));
			return base(name) + "/menu";
		}));
		site.post("/productions/{name}/show/override", ctx -> edit(ctx, ( store, name ) -> {
			String student = Web.id(ctx.queryParam("student")), from = ctx.queryParam("from"), to = ctx.queryParam("to");
			List<ShowOrder.Piece> pieces = ShowOrder.pieces(store, name);
			if ( student == null || from == null || to == null || !from.matches("\\d{1,18}") || !to.matches("\\d{1,18}")
				   || pieces.stream().noneMatch(p -> p.id() == Long.parseLong(from)) || pieces.stream().noneMatch(p -> p.id() == Long.parseLong(to)) ) return null;
			ShowOrder.override(store, name, student, Long.parseLong(from), Long.parseLong(to), SignedIn.adminID(), !"undo".equals(ctx.queryParam("do")));
			ServerMain.LOG.info("Quick change " + ("undo".equals(ctx.queryParam("do")) ? "override undone" : "overridden") + ": studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			return base(name) + "/menu";
		}));

	}

	interface Edit { String run ( PostgresStore store, String production ) throws Exception; }

	interface PieceEdit { String run ( PostgresStore store, String production, ShowOrder.Piece piece ) throws Exception; }

	/** A change to the show: Productions permission, a production and the PointeHQ service; the edit says where to go next (null: not found). */
	private static void edit ( Context ctx, Edit edit ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		String name = name(ctx);
		PostgresStore store = Uploads.store();
		if ( name == null || store == null ) {
			Web.notFound(ctx);
			return;
		}
		String next = edit.run(store, name);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static void withPiece ( Context ctx, PieceEdit edit ) throws Exception {

		edit(ctx, ( store, name ) -> {
			ShowOrder.Piece p = piece(ctx, store, name);
			return p == null ? null : edit.run(store, name, p);
		});

	}

	/** Shows why a change was refused; "" so nothing else happens. */
	private static String refuse ( Context ctx, String name, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", base(name)).add(View.Block.note(null, why, List.of(View.Action.link("Back", base(name))))));
		return "";

	}

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static ProductionEntity production ( String name ) throws Exception { return productions().getProduction(name); }

	private static String name ( Context ctx ) {

		String name = ctx.pathParam("name");
		return name != null && name.length() <= 200 && productions().productionExists(name) ? name : null;

	}

	static String base ( String name ) { return "/productions/" + ProductionPages.seg(name) + "/show"; }

	private static ShowOrder.Piece piece ( Context ctx, PostgresStore store, String name ) throws Exception {

		String id = ctx.pathParam("piece");
		return id != null && id.matches("\\d{1,18}") ? ShowOrder.piece(store, name, Long.parseLong(id)) : null;

	}

	/** Adds or takes off a role from a piece (only one the production has); true when it changed. */
	private static boolean roles ( PostgresStore store, ShowOrder.Piece p, String role, boolean add ) throws Exception {

		if ( role == null ) return false;
		try ( var c = store.database().getConnection(); var q = c.prepareStatement(add
			   ? "insert into piece_roles (studio_id, piece_id, role) values (?, ?, ?) on conflict do nothing"
			   : "delete from piece_roles where studio_id = ? and piece_id = ? and role = ?") ) {
			q.setLong(1, store.studio());
			q.setLong(2, p.id());
			q.setString(3, role);
			return q.executeUpdate() > 0;
		}

	}

	/** The page's production and store, or answers (not found, or the service missing) and null. */
	private static Object[] open ( Context ctx ) throws Exception {

		String name = name(ctx);
		PostgresStore store = Uploads.store();
		if ( name == null ) {
			Web.notFound(ctx);
			return null;
		}
		if ( store == null ) {
			Web.render(ctx, new View("Show order", "/productions").add(View.Block.note(null, "The recital wizard needs the PointeHQ service.", List.of())));
			return null;
		}
		return new Object[]{ name, store };

	}

	/** The wizard's steps, as links, the current one first in the sentence. */
	private static View.Block steps ( String name, String now ) {

		return View.Block.note(null, "Step " + now + ". Pieces, then their order, then the show menu for casting, quick changes and printouts.",
			   List.of(View.Action.link("1 · Pieces", base(name)), View.Action.link("2 · Order", base(name) + "/order"), View.Action.link("3 · Show menu", base(name) + "/menu")));

	}

	private static String kind ( ShowOrder.Piece p ) { return p.intermission() ? "Intermission" : p.longEnough() ? "Long enough for a change" : "Dance or scene"; }

	// ---- 1: pieces ----

	private static void pieces ( Context ctx ) throws Exception {

		Object[] at = open(ctx);
		if ( at == null ) return;
		String name = (String) at[0];
		PostgresStore store = (PostgresStore) at[1];
		boolean edit = Session.allows(PERM_PRODUCTIONS);
		List<View.Row> rows = new ArrayList<>();
		for ( ShowOrder.Piece p : ShowOrder.pieces(store, name) ) {
			List<View.Action> actions = !edit ? List.of() : new ArrayList<>(List.of(View.Action.link("Roles…", base(name) + "/pieces/" + p.id())));
			if ( edit && !p.intermission() ) actions.add(View.Action.post(p.longEnough() ? "Not long enough" : "Long enough for a change", base(name) + "/pieces/" + p.id() + "/long"));
			if ( edit ) actions.add(View.Action.danger("Remove", base(name) + "/pieces/" + p.id() + "/remove", "Remove " + p.name() + " from the show? Its roles stay in the production."));
			rows.add(new View.Row(List.of(View.Cell.of(String.valueOf(p.position() + 1)), View.Cell.of(p.name()), View.Cell.of(kind(p)), View.Cell.of(String.join(", ", p.roles()))), actions));
		}
		View view = new View(name + ": the show", "/productions/" + ProductionPages.seg(name)).add(steps(name, "1, the pieces"))
			   .add(View.Block.table("Pieces", new View.Table(List.of("#", "Piece", "Kind", "Roles"), rows, "No pieces yet. Add the dances and scenes, in any order."),
				   List.of(View.Action.link("Next: put them in order", base(name) + "/order"))));
		if ( edit ) view.add(View.Block.form("Add a piece", "A dance or a scene; mark it long enough when a dancer can do a full costume change during it.",
			   new View.Inline(base(name) + "/pieces", List.of(new View.Filter("name", "Name", "", null), new View.Filter("kind", "Kind", "Dance or scene", List.of("Dance or scene", "Intermission")),
				   new View.Filter("long", "Long enough for a quick change during it", "No", List.of("No", "Yes"))), "Add")));
		Web.render(ctx, view);

	}

	private static void piece ( Context ctx ) throws Exception {

		Object[] at = open(ctx);
		if ( at == null ) return;
		String name = (String) at[0];
		PostgresStore store = (PostgresStore) at[1];
		ShowOrder.Piece p = piece(ctx, store, name);
		if ( p == null ) {
			Web.notFound(ctx);
			return;
		}
		ProductionEntity production = production(name);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		boolean edit = Session.allows(PERM_PRODUCTIONS);
		List<View.Row> rows = new ArrayList<>();
		for ( String role : p.roles() )
			rows.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(production.roleExists(role) ? String.join(", ", java.util.Arrays.stream(production.getStudentsByRole(role)).map(students::getDisplay).toList())
				   : "(no longer a role in the production)")), edit ? List.of(View.Action.danger("Take off", base(name) + "/pieces/" + p.id() + "/roles/remove?role=" + StudentPages.enc(role),
				   "Take " + role + " off " + p.name() + "?")) : List.of()));
		View view = new View(p.name(), base(name)).add(View.Block.table("Roles in this piece", new View.Table(List.of("Role", "Dancers (every cast)"), rows, "No roles yet."),
			   edit ? List.of(View.Action.link("Cast dancers", "/productions/" + ProductionPages.seg(name) + "/casting")) : List.of()));
		if ( edit ) {
			List<String> others = production.getAllRoles().stream().filter(r -> !p.roles().contains(r)).toList();
			if ( !others.isEmpty() ) view.add(View.Block.form("Add a role", "One of the production's roles.",
				   new View.Inline(base(name) + "/pieces/" + p.id() + "/roles", List.of(new View.Filter("role", "Role", others.getFirst(), others)), "Add")));
			view.add(View.Block.form("New role", "Makes the role in the production and puts it in this piece.",
				   new View.Inline(base(name) + "/pieces/" + p.id() + "/roles", List.of(new View.Filter("new", "Role", "", null)), "Add")));
		}
		Web.render(ctx, view);

	}

	// ---- 2: order ----

	private static void order ( Context ctx ) throws Exception {

		Object[] at = open(ctx);
		if ( at == null ) return;
		String name = (String) at[0];
		PostgresStore store = (PostgresStore) at[1];
		List<ShowOrder.Change> changes = ShowOrder.changes(store, name, production(name));
		long conflicts = changes.stream().filter(c -> c.conflict() && !c.overridden()).count();
		Map<String, Object> values = new HashMap<>();
		values.put("frame", Web.frame(ctx));
		values.put("name", name);
		values.put("base", base(name));
		values.put("pieces", ShowOrder.pieces(store, name));
		values.put("edit", Session.allows(PERM_PRODUCTIONS));
		values.put("check", conflicts == 0 ? (changes.isEmpty() ? "No quick changes are tight in this order." : changes.size() + " quick " + (changes.size() == 1 ? "change is" : "changes are")
			   + " tight but have a long piece between (or an override). They're on the quick-change list for volunteers.")
			   : conflicts + " quick " + (conflicts == 1 ? "change is" : "changes are") + " very tight in this order. See them in the show menu.");
		values.put("warn", conflicts > 0);
		Web.html(ctx, "show-order.jte", values);

	}

	// ---- 3: the show menu ----

	private static void menu ( Context ctx ) throws Exception {

		Object[] at = open(ctx);
		if ( at == null ) return;
		String name = (String) at[0];
		PostgresStore store = (PostgresStore) at[1];
		ProductionEntity production = production(name);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		boolean edit = Session.allows(PERM_PRODUCTIONS);
		int gap = ShowOrder.gap(store, name);
		List<View.Row> problems = new ArrayList<>();
		for ( ShowOrder.Change c : ShowOrder.changes(store, name, production) ) {
			if ( !c.conflict() ) continue;
			String query = "?student=" + c.student() + "&from=" + c.from().id() + "&to=" + c.to().id();
			problems.add(new View.Row(List.of(View.Cell.of(students.getDisplay(c.student())), View.Cell.of(c.from().name() + " · " + c.fromRole()), View.Cell.of(c.to().name() + " · " + c.toRole()),
				   View.Cell.of(String.valueOf(c.between())), View.Cell.of(String.join(", ", c.occasions())), new View.Cell(c.overridden() ? "Overridden" : "Too tight", null, !c.overridden())),
				   !edit ? List.of() : c.overridden() ? List.of(View.Action.post("Undo override", base(name) + "/override" + query + "&do=undo"))
					   : List.of(View.Action.danger("Override", base(name) + "/override" + query, "This leaves a very tight quick change for " + students.getDisplay(c.student())
						   + ". Override anyway (say, they leave " + c.from().name() + " early)?"))));
		}
		List<View.Row> show = new ArrayList<>();
		for ( ShowOrder.Piece p : ShowOrder.pieces(store, name) ) {
			Set<String> dancers = new LinkedHashSet<>();
			for ( String role : p.roles() ) if ( production.roleExists(role) ) for ( String s : production.getStudentsByRole(role) ) dancers.add(students.getDisplay(s));
			show.add(new View.Row(List.of(View.Cell.of(String.valueOf(p.position() + 1)), View.Cell.of(p.name() + (p.pinned() ? " (pinned)" : "")), View.Cell.of(String.join(", ", p.roles())),
				   View.Cell.of(String.join(", ", dancers))), edit ? List.of(View.Action.link("Roles…", base(name) + "/pieces/" + p.id())) : List.of()));
		}
		String productionPage = "/productions/" + ProductionPages.seg(name);
		View view = new View(name + ": the show menu", base(name)).add(steps(name, "3, the show menu"))
			   .add(View.Block.table("Quick changes that are too tight", new View.Table(List.of("Dancer", "From", "To", "Pieces between", "In", "Status"), problems,
				   "None: every dancer has at least " + gap + " pieces, or a long one, between costume changes."), List.of()))
			   .add(View.Block.table("The show", new View.Table(List.of("#", "Piece", "Roles", "Dancers (every cast)"), show, "No pieces yet."),
				   edit ? List.of(View.Action.link("Change the order", base(name) + "/order"), View.Action.link("Cast dancers", productionPage + "/casting"),
					   View.Action.link("Add a cast", productionPage + "/cast")) : List.of()))
			   .add(View.Block.note("Printouts", "Print from your browser; each opens for one performance (or cast) at a time.", List.of(View.Action.link("Program", base(name) + "/print/program"),
				   View.Action.link("Backstage chain", base(name) + "/print/chain"), View.Action.link("Quick-change list", base(name) + "/print/changes"))));
		if ( edit ) view.add(View.Block.form("How tight is too tight", "A quick change is tight when fewer than N pieces lie between a dancer's appearances in different costumes, and too tight "
			   + "when none of those pieces is long enough for it.", new View.Inline(base(name) + "/gap", List.of(new View.Filter("gap", "N (pieces)", String.valueOf(gap), null)), "Save")));
		Web.render(ctx, view);

	}

	// ---- printouts ----

	private static void print ( Context ctx ) throws Exception {

		Object[] at = open(ctx);
		if ( at == null ) return;
		String name = (String) at[0], kind = ctx.pathParam("kind");
		PostgresStore store = (PostgresStore) at[1];
		if ( !List.of("program", "chain", "changes").contains(kind) ) {
			Web.notFound(ctx);
			return;
		}
		ProductionEntity production = production(name);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<ShowOrder.Piece> pieces = ShowOrder.pieces(store, name);
		Map<String, Map<String, List<String>>> occasions = ShowOrder.dancers(production, pieces.stream().flatMap(p -> p.roles().stream()).filter(r -> roleExists(production, r)).distinct().toList());
		List<String> names = new ArrayList<>(occasions.keySet());
		String occasion = names.contains(ctx.queryParam("for")) ? ctx.queryParam("for") : names.isEmpty() ? null : names.getFirst();
		Map<String, List<String>> cast = occasion == null ? Map.of() : occasions.get(occasion);
		List<View.Filter> pick = names.size() > 1 ? List.of(new View.Filter("for", "For", occasion, names)) : List.of();
		String sub = occasion == null ? "" : " · " + occasion;
		View view;
		if ( kind.equals("program") ) {
			List<View.Row> rows = new ArrayList<>();
			for ( ShowOrder.Piece p : pieces ) {
				if ( p.intermission() ) rows.add(new View.Row(List.of(View.Cell.of(String.valueOf(p.position() + 1)), View.Cell.of(p.name()), View.Cell.of(""), View.Cell.of("")), List.of()));
				for ( String role : p.roles() )
					rows.add(new View.Row(List.of(View.Cell.of(String.valueOf(p.position() + 1)), View.Cell.of(p.name()), View.Cell.of(role),
						   View.Cell.of(String.join(", ", cast.getOrDefault(role, List.of()).stream().map(students::getDisplay).toList()))), List.of()));
			}
			view = new View(name + ": program" + sub, base(name) + "/menu").add(View.Block.filtered(null, pick, new View.Table(List.of("#", "Piece", "Role", "Dancers"), rows, "No pieces yet."), List.of()));
		} else {
			List<ShowOrder.Change> changes = ShowOrder.changes(store, name, production).stream().filter(c -> occasion == null || c.occasions().contains(occasion)).toList();
			if ( kind.equals("chain") ) {
				List<View.Row> rows = new ArrayList<>();
				for ( ShowOrder.Piece p : pieces ) {
					List<String> on = new ArrayList<>();
					for ( String role : p.roles() ) for ( String s : cast.getOrDefault(role, List.of()) ) on.add(students.getDisplay(s) + " (" + role + ")");
					List<String> changing = changes.stream().filter(c -> c.from().id() == p.id()).map(c -> students.getDisplay(c.student()) + ": into " + ShowOrder.wearing(production, c.toRole(), c.student())
						   + " for " + c.to().name() + " (" + c.between() + " between)").toList();
					rows.add(new View.Row(List.of(View.Cell.of(String.valueOf(p.position() + 1)), View.Cell.of(p.name()), View.Cell.of(String.join(", ", on)), View.Cell.of(String.join("; ", changing))), List.of()));
				}
				view = new View(name + ": backstage chain" + sub, base(name) + "/menu").add(View.Block.filtered(null, pick,
					   new View.Table(List.of("#", "Piece", "On stage", "Changing after it"), rows, "No pieces yet."), List.of()));
			} else {
				List<View.Row> rows = new ArrayList<>();
				for ( ShowOrder.Change c : changes )
					rows.add(new View.Row(List.of(View.Cell.of(students.getDisplay(c.student())), View.Cell.of(c.from().name() + " · " + ShowOrder.wearing(production, c.fromRole(), c.student())),
						   View.Cell.of(c.to().name() + " · " + ShowOrder.wearing(production, c.toRole(), c.student())), View.Cell.of(String.valueOf(c.between())),
						   new View.Cell(c.overridden() ? "Overridden: help needed" : c.conflict() ? "Too tight: help needed" : "Long piece between", null, c.conflict() && !c.overridden())), List.of()));
				view = new View(name + ": quick changes" + sub, base(name) + "/menu").add(View.Block.filtered(null, pick,
					   new View.Table(List.of("Dancer", "From", "Into", "Pieces between", "Note"), rows, "No tight quick changes."), List.of()));
			}
		}
		Web.render(ctx, view);

	}

	private static boolean roleExists ( ProductionEntity p, String role ) {

		try {
			return p.roleExists(role);
		} catch ( Exception e ) {
			return false;
		}

	}

}
