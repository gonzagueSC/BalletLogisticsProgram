package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.PieceTypesRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import io.javalin.http.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * Productions, costumes and piece types, the edits the web was missing (Productions): a production's date changes; an
 * empty production (no roles, casts, performances, rehearsals, nor anything elsewhere under its name, like tickets or
 * volunteers) is deleted, while one with history stays and moves to the past by its date; roles are renamed or removed
 * (the recital wizard's piece roles follow), casts and performances removed (not a performance with tickets). Costumes
 * are removed when assigned to nobody, piece types when no costume is of that type.
 */
final class ProductionEdits {

	private ProductionEdits () { }

	interface Change { String run ( ProductionEntity p, String name ) throws Exception; }

	static void register ( Web.Site site ) {

		site.get("/productions/{name}/date", ctx -> production(ctx, ( p, name ) -> {
			String id = registryId(name);
			Web.render(ctx, new View("Change the date", base(name)).add(View.Block.form(name, "The date the production is listed under (past productions move to Past).",
				   new View.Inline(base(name) + "/date", List.of(new View.Filter("date", "Date (MM/DD/YYYY)", StudentPages.day(String.valueOf((Object) productions().getFieldValue(id, END_DATE))), null)), "Save"))));
			return "";
		}));
		site.post("/productions/{name}/date", ctx -> production(ctx, ( p, name ) -> {
			java.time.LocalDate day;
			try {
				day = Chronos.getStandardizedDate(form(ctx, "date"));
			} catch ( Exception e ) {
				throw new AppWarning("Enter the date as MM/DD/YYYY.");
			}
			productions().changeRegisterValue(registryId(name), END_DATE, day.toString(), false);
			return base(name);
		}));
		site.post("/productions/{name}/delete", ctx -> production(ctx, ( p, name ) -> {
			List<String> held = new ArrayList<>();
			if ( !p.getAllRoles().isEmpty() ) held.add("roles");
			if ( !p.getAllCasts().isEmpty() ) held.add("casts");
			if ( !p.getAllPerformances().isEmpty() ) held.add("performances");
			if ( !p.getRehearsalLines().isEmpty() ) held.add("rehearsals");
			PostgresStore store = Uploads.store();
			if ( store != null ) // every table that keeps something under a production's name: tickets, volunteers, the show's pieces...
				for ( Object[] t : Sql.rows(store, "select table_name from information_schema.columns where table_schema = current_schema() and column_name = 'production' "
					   + "and table_name in (select table_name from information_schema.columns where table_schema = current_schema() and column_name = 'studio_id')") ) {
					Long n = Sql.one(store, "select count(*) from " + t[0] + " where studio_id = {studio} and production = ?", name); // the table name comes from the schema, never a request
					if ( n != null && n > 0 && !held.contains("tickets, volunteers or show pieces") ) held.add("tickets, volunteers or show pieces");
				}
			if ( !held.isEmpty() ) throw new AppWarning(name + " has " + String.join(", ", held) + ", so it stays (past productions move to Past by their date). Remove those first to delete it.");
			String id = registryId(name);
			productions().deleteRegister(id);
			delete(new File(FilePaths.productionsFolder(), id));
			ServerMain.LOG.info("Production deleted: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			return "/productions";
		}));
		site.get("/productions/{name}/roles/rename", ctx -> production(ctx, ( p, name ) -> {
			String role = role(ctx, p);
			Web.render(ctx, new View("Rename " + role, base(name)).add(View.Block.form(null, "Casting, casts, performances, rehearsals, costumes and the show's pieces keep it under the new name.",
				   new View.Inline(base(name) + "/roles/rename?role=" + SettingsEdits.enc(role), List.of(new View.Filter("name", "New name", role, null)), "Rename"))));
			return "";
		}));
		site.post("/productions/{name}/roles/rename", ctx -> production(ctx, ( p, name ) -> {
			String role = role(ctx, p), to = form(ctx, "name");
			if ( to.isEmpty() || to.length() > 60 || to.contains("|") || p.getAllRoles().contains(to) ) throw new AppWarning("Choose a new name of up to 60 characters that the production doesn't already have.");
			p.changeRoleName(role, to);
			PostgresStore store = Uploads.store();
			if ( store != null ) Sql.update(store, "update piece_roles set role = ? where role = ? and piece_id in (select id from show_pieces where studio_id = {studio} and production = ?)", to, role, name);
			if ( store != null ) Covers.renameRole(store, name, role, to);
			return base(name);
		}));
		site.post("/productions/{name}/roles/remove", ctx -> production(ctx, ( p, name ) -> {
			String role = role(ctx, p);
			p.removeRole(role);
			PostgresStore store = Uploads.store();
			if ( store != null ) Sql.update(store, "delete from piece_roles where role = ? and piece_id in (select id from show_pieces where studio_id = {studio} and production = ?)", role, name);
			if ( store != null ) Covers.removeRole(store, name, role);
			return base(name);
		}));
		site.post("/productions/{name}/casts/remove", ctx -> production(ctx, ( p, name ) -> {
			String cast = ctx.queryParam("cast");
			if ( cast == null || !p.getAllCasts().contains(cast) ) throw new Missing();
			p.removeCast(cast);
			return base(name);
		}));
		site.post("/productions/{name}/performances/remove", ctx -> production(ctx, ( p, name ) -> {
			String performance = ctx.queryParam("performance");
			if ( performance == null || !p.getAllPerformances().contains(performance) ) throw new Missing();
			PostgresStore store = Uploads.store();
			Long sold = store == null ? 0L : Sql.one(store, "select count(*) from ticket_performances t join ticket_events e on e.id = t.event_id where e.studio_id = {studio} and e.production = ? and t.performance = ?", name, performance);
			if ( sold != null && sold > 0 ) throw new AppWarning(performance + " has tickets set up, so it stays. Remove it from the ticketed event first.");
			p.removePerformance(performance);
			return base(name);
		}));

		site.post("/auditions/{id}/delete", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			var auditions = EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class);
			String id = Web.id(ctx.pathParam("id"));
			if ( id == null || !auditions.getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			if ( !EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class).forAudition(id).isEmpty() ) {
				refuse(ctx, "/auditions/" + id, "This audition has dancers, so it stays as a record.");
				return;
			}
			auditions.deleteRegister(id);
			ctx.redirect("/auditions");
		});
		site.post("/costumes/{id}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_COSTUMES) ) return;
			CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
			String id = ctx.pathParam("id");
			if ( !costumes.getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			List<String> places = costumes.whereAssigned(id);
			if ( !places.isEmpty() ) {
				refuse(ctx, "/costumes", id + " is assigned to " + String.join("; ", places) + ". Take it off them first.");
				return;
			}
			String out = Uploads.store() == null ? null : CostumePages.busy(Uploads.store(), id, Core.Utilities.Chronos.today(), Core.Utilities.Chronos.today());
			if ( out != null ) {
				refuse(ctx, "/costumes", id + " is " + out + ". Mark it back first.");
				return;
			}
			costumes.deleteCostume(id);
			if ( Uploads.store() != null ) CostumePages.forget(Uploads.store(), id);
			ctx.redirect("/costumes");
		});
		site.post("/costumes/types/{id}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_COSTUMES) ) return;
			PieceTypesRegistry types = EntityMapper.get(PieceTypesRegistry.class);
			String id = ctx.pathParam("id");
			if ( !types.getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			String name = types.getFieldValue(id, NAME);
			long used = EntityMapper.get(CostumesRegistry.class).countOfType(name);
			if ( used > 0 ) {
				refuse(ctx, "/costumes", used + (used == 1 ? " costume is a " : " costumes are a ") + name + ". Change or remove those first.");
				return;
			}
			types.deleteType(id);
			ctx.redirect("/costumes");
		});

	}

	/** The costumes page's manage cards: each costume with Edit and Remove, and each piece type with Remove. */
	static List<View.Block> manage () {

		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
		PieceTypesRegistry types = EntityMapper.get(PieceTypesRegistry.class);
		List<View.Row> rows = new ArrayList<>(), typeRows = new ArrayList<>();
		for ( String id : costumes.getOrderedIDs() )
			rows.add(new View.Row(List.of(View.Cell.of(costumes.label(id))), List.of(View.Action.link("Edit", "/costumes/" + SettingsEdits.enc(id) + "/edit"),
				   View.Action.danger("Remove", "/costumes/" + SettingsEdits.enc(id) + "/remove", "Remove " + id + "? It's refused while it's assigned to a dancer."))));
		for ( String id : types.getOrderedIDs() )
			typeRows.add(new View.Row(List.of(View.Cell.of(types.getFieldValue(id, NAME))), List.of(View.Action.danger("Remove", "/costumes/types/" + id + "/remove", "Remove this piece type? It's refused while a costume is of it."))));
		return List.of(View.Block.table("Edit or remove a costume", new View.Table(List.of("Costume"), rows, "No costumes yet."), List.of()),
			   View.Block.table("Piece types", new View.Table(List.of("Type"), typeRows, "No piece types yet."), List.of()));

	}

	/** Runs a change on the production in the path (Productions); a refusal shows why, a missing one is 404. */
	static void production ( Context ctx, Change change ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		String name = ctx.pathParam("name");
		if ( name == null || !productions().productionExists(name) ) {
			Web.notFound(ctx);
			return;
		}
		try {
			String next = change.run(productions().getProduction(name), name);
			if ( !next.isEmpty() ) ctx.redirect(next);
		} catch ( Missing missing ) {
			Web.notFound(ctx);
		} catch ( AppWarning refused ) {
			refuse(ctx, base(name), refused.getMessage());
		}

	}

	static String role ( Context ctx, ProductionEntity p ) throws Exception {

		String role = ctx.queryParam("role");
		if ( role == null || !p.getAllRoles().contains(role) ) throw new Missing();
		return role;

	}

	private static String registryId ( String name ) {

		return productions().getOrderedIDs().stream().filter(id -> name.equals(productions().getFieldValue(id, NAME))).findFirst().orElseThrow(Missing::new);

	}

	/** Deletes a file, or a folder and everything in it. */
	private static void delete ( File file ) throws java.io.IOException {

		var store = Studio.current().store();
		if ( store.isFolder(file) ) for ( File child : store.children(file) ) delete(child);
		if ( store.exists(file) ) store.delete(file);

	}

	static final class Missing extends RuntimeException { Missing () { super(null, null, false, false); } }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	static String base ( String name ) { return "/productions/" + ProductionPages.seg(name); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not changed", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

}
