package server;

import Core.Databases.EntityMapper;
import Core.Utilities.AppWarning;
import Entities.ObjectEntities.ProductionCostumesRegistry;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import Reports.ReportCatalog;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * A production's costumes, for staff with Costumes (a seamstress included): per role, the cast and covers with the
 * pieces each wears, assigning a single piece or a whole set (with best fits suggested), and the dancers' measurements.
 * Also the production fee (staff with Productions): charged to a dancer's family once, when they're first cast.
 */
final class ProductionCostumes {

	private ProductionCostumes () { }

	interface Change { String run ( PostgresStore store, ProductionEntity p, String name ) throws Exception; }

	private static final String SHOWN = "shown"; // a page was rendered

	static void register ( Web.Site site ) {

		site.get("/productions/{name}/costumes", ctx -> costumes(ctx, ( store, p, name ) -> {
			page(ctx, store, p, name);
			return SHOWN;
		}));
		site.post("/productions/{name}/costumes", ctx -> costumes(ctx, ( store, p, name ) -> {
			String role = ctx.formParam("role"), student = ReportCatalog.idOf(blank(ctx.formParam("dancer"))), piece = blank(ctx.formParam("piece")), set = blank(ctx.formParam("set"));
			if ( role == null || !p.getAllRoles().contains(role) || !dancers(store, p, name, role).contains(student) || piece.isEmpty() == set.isEmpty() )
				return "Choose a role, one of its dancers or covers, and a piece or a set (not both).";
			List<String> pieces = piece.isEmpty() ? CostumePages.setPieces(store, set) : List.of(ReportCatalog.idOf(piece));
			if ( pieces == null || pieces.isEmpty() || !costumes().getOrderedIDs().containsAll(pieces) ) return "That set has no pieces, or that piece isn't in the inventory.";
			LocalDate day = date(name);
			for ( String id : pieces ) {
				if ( "Retired".equals(CostumePages.condition(store, id)) ) return id + " is retired.";
				String busy = day == null ? null : CostumePages.busy(store, id, day, day);
				if ( busy != null ) return id + " is " + busy + " on the production's date.";
			}
			List<String> done = new ArrayList<>();
			try {
				for ( String id : pieces ) {
					if ( !p.getCostumeAssignments().forStudent(role, student).stream().map(a -> p.getCostumeAssignments().getFieldValue(a, COSTUME)).toList().contains(id) )
						done.add(p.assignCostume(role, student, id, ""));
				}
			} catch ( AppWarning clash ) { // nothing half-done: take back what this request assigned
				for ( String a : done ) p.getCostumeAssignments().unassign(a);
				return clash.getMessage();
			}
			return null;
		}));
		site.post("/productions/{name}/costumes/{assignment}/remove", ctx -> costumes(ctx, ( store, p, name ) -> {
			ProductionCostumesRegistry a = p.getCostumeAssignments();
			String id = ctx.pathParam("assignment");
			if ( !a.getOrderedIDs().contains(id) ) return "";
			a.unassign(id);
			return null;
		}));
		site.get("/productions/{name}/measurements", ctx -> costumes(ctx, ( store, p, name ) -> {
			List<String> headers = new ArrayList<>(List.of("Dancer", "Roles"));
			headers.addAll(List.of(MEASUREMENT_LABELS));
			List<View.Row> rows = new ArrayList<>();
			Map<String, List<String>> covers = Covers.all(store, name);
			for ( String student : everyone(store, p, name) ) {
				List<String> roles = p.getAllRoles().stream().filter(r -> Arrays.asList(p.getStudentsByRole(r)).contains(student) || covers.getOrDefault(r, List.of()).contains(student)).toList();
				Map<Core.Utilities.EntityField, Double> m = CostumesRegistry.measurementsOf(students().getStudent(student));
				List<View.Cell> cells = new ArrayList<>(List.of(View.Cell.of(students().getDisplay(student)), View.Cell.of(String.join(", ", roles))));
				for ( var field : MEASUREMENT_FIELDS ) cells.add(View.Cell.of(m.containsKey(field) ? CostumePages.measure(m.get(field)) : ""));
				rows.add(new View.Row(cells, List.of()));
			}
			Web.render(ctx, new View(name + ": Measurements", base(name)).add(View.Block.table("The cast and covers", new View.Table(headers, rows, "Nobody is cast yet."), List.of())));
			return SHOWN;
		}));

		site.post("/productions/{name}/fee", ctx -> ProductionEdits.production(ctx, ( p, name ) -> {
			PostgresStore store = Uploads.store();
			if ( store == null ) throw new ProductionEdits.Missing();
			String role = blank(ctx.formParam("role"));
			Long cents = MasterclassPages.cents(blank(ctx.formParam("amount")));
			if ( cents == null || !role.isEmpty() && !p.getAllRoles().contains(role) ) throw new AppWarning("Enter an amount like 40 or 40.50 (blank or 0 takes the fee away).");
			if ( cents == 0 ) Sql.update(store, "delete from production_fees where studio_id = {studio} and production = ? and role = ?", name, role);
			else Sql.update(store, "insert into production_fees (studio_id, production, role, cents) values ({studio}, ?, ?, ?) on conflict (studio_id, production, role) do update set cents = excluded.cents",
				   name, role, cents);
			return ProductionEdits.base(name);
		}));

	}

	/** The production page's fee block, for staff with Productions. */
	static View.Block feeBlock ( String name, ProductionEntity p ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return null;
		List<View.Row> rows = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select role, cents from production_fees where studio_id = {studio} and production = ? order by role", name) )
			rows.add(new View.Row(List.of(View.Cell.of(((String) r[0]).isEmpty() ? "Every dancer" : (String) r[0]), View.Cell.of(Ledger.money(((Number) r[1]).longValue()))), List.of()));
		List<String> roles = new ArrayList<>(List.of(""));
		roles.addAll(p.getAllRoles());
		return new View.Block("Production fee", "Charged to a dancer's family once, when they're first cast: their roles' largest amount, or the amount for every dancer.",
			   List.of(), List.of(), List.of(), new View.Table(List.of("For", "Amount"), rows, "No fee."),
			   new View.Inline(ProductionEdits.base(name) + "/fee", List.of(new View.Filter("role", "Role (blank: every dancer)", "", roles), new View.Filter("amount", "Amount (0 takes it away)", "", null)), "Save"));

	}

	/** Charges the production fee for a dancer just cast, once per production. Run inside the studio's turn. */
	static void charge ( String production, String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null || Sql.one(store, "select count(*) from production_fee_charges where studio_id = {studio} and production = ? and student_id = ?", production, student) > 0 ) return;
		ProductionEntity p = EntityMapper.get(ProductionsRegistryEntity.class).getProduction(production);
		long cents = 0;
		Long everyone = null;
		for ( Object[] r : Sql.rows(store, "select role, cents from production_fees where studio_id = {studio} and production = ?", production) ) {
			String role = (String) r[0];
			long amount = ((Number) r[1]).longValue();
			if ( role.isEmpty() ) everyone = amount;
			else if ( Arrays.asList(p.getStudentsByRole(role)).contains(student) ) cents = Math.max(cents, amount);
		}
		if ( cents == 0 && everyone != null ) cents = everyone;
		if ( cents == 0 ) return;
		String entry = EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, BigDecimal.valueOf(cents, 2).toPlainString(), "Production fee: " + production, "production fee");
		Sql.update(store, "insert into production_fee_charges (studio_id, production, student_id, cents, entry) values ({studio}, ?, ?, ?, ?)", production, student, cents, entry);

	}

	private static void page ( Context ctx, PostgresStore store, ProductionEntity p, String name ) throws Exception {

		ProductionCostumesRegistry a = p.getCostumeAssignments();
		Map<String, List<String>> covers = Covers.all(store, name);
		List<View.Row> rows = new ArrayList<>();
		for ( String role : p.getAllRoles() ) {
			List<String> dancers = new ArrayList<>(List.of(p.getStudentsByRole(role)));
			for ( String s : dancers ) addRows(rows, a, role, s, "", name);
			for ( String s : covers.getOrDefault(role, List.of()) ) if ( !dancers.contains(s) ) addRows(rows, a, role, s, " (cover)", name);
		}
		Set<String> retired = new LinkedHashSet<>();
		CostumePages.details(store).forEach(( id, d ) -> { if ( "Retired".equals(d.condition()) ) retired.add(id); });
		List<String> pieces = costumes().getOrderedIDs().stream().filter(id -> !retired.contains(id)).toList();
		List<String> people = everyone(store, p, name).stream().map(s -> students().getDisplay(s) + " · " + s).toList();
		List<String> pieceChoices = new ArrayList<>(List.of(""));
		pieces.forEach(id -> pieceChoices.add(costumes().label(id)));
		List<String> setChoices = new ArrayList<>(List.of(""));
		setChoices.addAll(CostumePages.sets(store).values());
		View view = new View(name + ": Costumes", base(name)).add(View.Block.table("Who wears what", new View.Table(List.of("Role", "Dancer", "Piece"), rows, "Nobody is cast yet."),
			   List.of(View.Action.link("Measurements", ProductionEdits.base(name) + "/measurements"), View.Action.link("Fittings", Fittings.base(name)))));

		String fit = ReportCatalog.idOf(blank(ctx.queryParam("fit")));
		List<View.Row> best = new ArrayList<>();
		if ( !fit.isEmpty() && students().getOrderedIDs().contains(fit) ) {
			Map<Core.Utilities.EntityField, Double> body = CostumesRegistry.measurementsOf(students().getStudent(fit));
			for ( String id : costumes().rankByFit(pieces, body).stream().limit(8).toList() ) {
				Double d = costumes().fitDistance(id, body);
				best.add(new View.Row(List.of(View.Cell.link(costumes().label(id), CostumePages.at(id)), View.Cell.of(d == null ? "Can't compare" : String.format("%.1f off on average", d))), List.of()));
			}
		}
		view.add(View.Block.filtered("Best fits", List.of(new View.Filter("fit", "For", blank(ctx.queryParam("fit")), anyOf(people))),
			   new View.Table(List.of("Piece", "Fit"), best, fit.isEmpty() ? "Choose a dancer to see the pieces closest to their measurements." : "No pieces to compare."), List.of()));
		view.add(View.Block.form("Assign", "A single piece, or every piece of a set. Retired pieces aren't offered.", new View.Inline(base(name),
			   List.of(new View.Filter("role", "Role", "", p.getAllRoles()), new View.Filter("dancer", "Dancer", "", people), new View.Filter("piece", "Piece", "", pieceChoices),
				   new View.Filter("set", "Or a whole set", "", setChoices)), "Assign")));
		Web.render(ctx, view);

	}

	private static void addRows ( List<View.Row> rows, ProductionCostumesRegistry a, String role, String student, String mark, String name ) {

		List<String> worn = a.forStudent(role, student);
		if ( worn.isEmpty() ) rows.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(students().getDisplay(student) + mark), new View.Cell("Nothing yet", null, true)), List.of()));
		for ( String id : worn ) {
			String piece = a.getFieldValue(id, COSTUME);
			rows.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(students().getDisplay(student) + mark), View.Cell.link(costumes().getOrderedIDs().contains(piece) ? costumes().label(piece) : piece, CostumePages.at(piece))),
				   List.of(View.Action.danger("Take off", base(name) + "/" + SettingsEdits.enc(id) + "/remove", "Take " + piece + " off " + students().getDisplay(student) + "?"))));
		}

	}

	/** The role's cast and covers. */
	static List<String> dancers ( PostgresStore store, ProductionEntity p, String name, String role ) throws Exception {

		Set<String> all = new LinkedHashSet<>(List.of(p.getStudentsByRole(role)));
		all.addAll(Covers.of(store, name, role));
		all.retainAll(students().getOrderedIDs()); // not students removed since
		return new ArrayList<>(all);

	}

	/** Everyone cast or covering in the production. */
	static List<String> everyone ( PostgresStore store, ProductionEntity p, String name ) throws Exception {

		Set<String> all = new LinkedHashSet<>();
		for ( String role : p.getAllRoles() ) all.addAll(dancers(store, p, name, role));
		return new ArrayList<>(all);

	}

	/** The production's date, or null. */
	static LocalDate date ( String name ) {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		return productions.getOrderedIDs().stream().filter(id -> name.equals(productions.getFieldValue(id, NAME))).findFirst()
			   .map(id -> StudentPages.date(String.valueOf((Object) productions.getFieldValue(id, END_DATE)), null)).orElse(null);

	}

	/** A costume change on a production: null is done (back to its costumes page), "" not found, else what's wrong. */
	private static void costumes ( Context ctx, Change change ) throws Exception {

		if ( !Web.allowed(ctx, PERM_COSTUMES) ) return;
		String name = ctx.pathParam("name");
		PostgresStore store = Uploads.store();
		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		String problem = name == null || store == null || !productions.productionExists(name) ? "" : change.run(store, productions.getProduction(name), name);
		if ( problem == SHOWN ) return;
		if ( problem == null ) ctx.redirect(base(name));
		else if ( problem.isEmpty() ) Web.notFound(ctx);
		else {
			ctx.status(HttpStatus.BAD_REQUEST);
			Web.render(ctx, new View("Not saved", base(name)).add(View.Block.note(null, problem, List.of(View.Action.link("Back", base(name))))));
		}

	}

	static String base ( String name ) { return ProductionEdits.base(name) + "/costumes"; }

	private static List<String> anyOf ( List<String> values ) {

		List<String> all = new ArrayList<>(List.of(""));
		all.addAll(values);
		return all;

	}

	private static String blank ( String value ) { return value == null ? "" : value.strip(); }

	private static CostumesRegistry costumes () { return EntityMapper.get(CostumesRegistry.class); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

}
