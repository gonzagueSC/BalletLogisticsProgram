package server;

import Core.Databases.EntityMapper;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.AuditionScoresRegistry;
import Entities.TopLevelEntities.AuditionsRegistry;
import Entities.TopLevelEntities.PieceTypesRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Reports.ReportCatalog;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/** Productions (roles, casting, casts, performances), the costume inventory, and auditions with scoring and publishing. */
final class ProductionPages {

	private ProductionPages () { }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static AuditionsRegistry auditions () { return EntityMapper.get(AuditionsRegistry.class); }

	private static AuditionScoresRegistry scores () { return EntityMapper.get(AuditionScoresRegistry.class); }

	/** A path segment for a production name ("Swan Lake" -> Swan%20Lake). */
	static String seg ( String name ) { return StudentPages.enc(name).replace("+", "%20"); }

	static void register ( Web.Site site ) {

		// fixed paths before the {name} and {id} ones, or "new" would be taken for a name or ID
		site.form("/productions/new", PERM_PRODUCTIONS, ctx -> FormDialogs.capture(FormDialogs::newProduction), ctx -> "/productions", ctx -> "/productions");
		site.get("/productions", ProductionPages::productions);
		site.get("/productions/{name}", ProductionPages::production);
		site.form("/productions/{name}/cast", PERM_PRODUCTIONS, ctx -> withProduction(ctx, n -> FormDialogs.capture(() -> FormDialogs.newCast(n))), ProductionPages::back, ProductionPages::back);
		site.form("/productions/{name}/role", PERM_PRODUCTIONS, ctx -> withProduction(ctx, n -> FormDialogs.capture(() -> FormDialogs.newRole(n))), ProductionPages::back, ProductionPages::back);
		site.form("/productions/{name}/performance", PERM_PRODUCTIONS, ctx -> withProduction(ctx, n -> FormDialogs.capture(() -> FormDialogs.newPerformance(n, () -> { }))), ProductionPages::back, ProductionPages::back);
		site.form("/productions/{name}/casting", PERM_PRODUCTIONS, ctx -> withProduction(ctx, ProductionPages::casting), ProductionPages::back, ProductionPages::back);

		site.get("/costumes", ProductionPages::costumes);
		site.get("/costumes/add", ctx -> { // the first step of adding a costume: what kind it is
			if ( !Web.allowed(ctx, PERM_COSTUMES) ) return;
			List<View.Action> kinds = EntityMapper.get(PieceTypesRegistry.class).getTypeNames().stream().map(t -> View.Action.link(t, "/costumes/new?type=" + StudentPages.enc(t))).toList();
			Web.render(ctx, new View("Add a costume", "/costumes").add(View.Block.note("What kind of piece is it?", null, kinds)));
		});
		site.form("/costumes/new", PERM_COSTUMES, ctx -> {
			String type = ctx.queryParam("type");
			return type != null && EntityMapper.get(PieceTypesRegistry.class).getTypeNames().contains(type) ? FormDialogs.capture(() -> FormDialogs.costumeForm(type, null)) : null;
		}, ctx -> "/costumes", ctx -> "/costumes");
		site.form("/costumes/{id}/edit", PERM_COSTUMES, ctx -> {
			String id = Web.id(ctx.pathParam("id"));
			return id != null && EntityMapper.get(Entities.TopLevelEntities.CostumesRegistry.class).idTaken(id) ? FormDialogs.capture(() -> FormDialogs.editCostume(id)) : null;
		}, ctx -> "/costumes", ctx -> "/costumes");
		site.form("/costumes/new-type", PERM_COSTUMES, ctx -> FormDialogs.capture(FormDialogs::newPieceType), ctx -> "/costumes", ctx -> "/costumes");

		site.form("/auditions/new", PERM_AUDITIONS, ctx -> FormDialogs.capture(() -> FormDialogs.newAudition(() -> { })), ctx -> "/auditions", ctx -> "/auditions");
		site.get("/auditions", ProductionPages::auditionList);
		site.get("/auditions/{id}", ProductionPages::audition);
		site.form("/auditions/{id}/category", PERM_AUDITIONS, ctx -> withAudition(ctx, a -> FormDialogs.capture(() -> FormDialogs.editCategory(a, null, () -> { }))), ProductionPages::auditionBack, ProductionPages::auditionBack);
		site.form("/auditions/{id}/participant", PERM_AUDITIONS, ctx -> withAudition(ctx, ProductionPages::participant), ProductionPages::auditionBack, ProductionPages::auditionBack);
		site.form("/auditions/{id}/scores/{row}", PERM_AUDITIONS, ctx -> withAudition(ctx, a -> {
			String row = Web.id(ctx.pathParam("row"));
			return row != null && scores().forAudition(a).contains(row) ? scoreForm(a, row) : null;
		}), ProductionPages::auditionBack, ProductionPages::auditionBack);
		site.post("/auditions/{id}/publish", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			String id = auditionId(ctx);
			if ( id == null ) {
				Web.notFound(ctx);
				return;
			}
			auditions().publish(id, Session.adminName());
			ctx.redirect("/auditions/" + id);
		});

	}

	// ---- productions ----

	private static String productionName ( Context ctx ) {

		String name = ctx.pathParam("name");
		return name != null && name.length() <= 200 && productions().productionExists(name) ? name : null;

	}

	private static String back ( Context ctx ) { return "/productions/" + seg(ctx.pathParam("name")); }

	private static FormDialogs.Spec withProduction ( Context ctx, java.util.function.Function<String, FormDialogs.Spec> form ) {

		String name = productionName(ctx);
		return name == null ? null : form.apply(name);

	}

	private static void productions ( Context ctx ) {

		List<View.Row> rows = new ArrayList<>();
		for ( String row : productions().getProductionList(false, false) ) {
			String name = row.substring(0, row.length() - 11);
			rows.add(new View.Row(List.of(View.Cell.link(name, "/productions/" + seg(name)), View.Cell.of(row.substring(row.length() - 10))), List.of()));
		}
		Web.render(ctx, new View("Productions", null).add(View.Block.table(null, new View.Table(List.of("Production", "Date"), rows, "No productions yet."),
			   Session.allows(PERM_PRODUCTIONS) ? List.of(View.Action.link("Add a production", "/productions/new").asMain()) : List.of())));

	}

	private static void production ( Context ctx ) throws Exception {

		String name = productionName(ctx);
		if ( name == null ) {
			Web.notFound(ctx);
			return;
		}
		ProductionEntity p = productions().getProduction(name);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		boolean edit = Session.allows(PERM_PRODUCTIONS);
		List<View.Row> roles = new ArrayList<>();
		String at = back(ctx);
		for ( String role : p.getAllRoles() )
			roles.add(new View.Row(List.of(View.Cell.of(role), View.Cell.of(String.join(", ", Arrays.stream(p.getStudentsByRole(role)).map(students::getDisplay).toList()))),
				   edit ? List.of(View.Action.link("Rename", at + "/roles/rename?role=" + SettingsEdits.enc(role)), View.Action.danger("Remove", at + "/roles/remove?role=" + SettingsEdits.enc(role),
					   "Remove the role " + role + "? Its casting, costumes and place in the show's pieces go with it.")) : List.of()));
		List<View.Row> performances = new ArrayList<>();
		for ( String line : p.getPerformanceLines() ) {
			String performance = p.getAllPerformances().stream().filter(n -> line.equals(n) || line.startsWith(n + ", ")).findFirst().orElse(null);
			performances.add(new View.Row(List.of(View.Cell.of(line)), edit && performance != null
				   ? List.of(View.Action.danger("Remove", at + "/performances/remove?performance=" + SettingsEdits.enc(performance), "Remove the performance " + performance + "?")) : List.of()));
		}
		List<View.Row> casts = new ArrayList<>();
		for ( String cast : p.getAllCasts() )
			casts.add(new View.Row(List.of(View.Cell.of(cast)), edit ? List.of(View.Action.danger("Remove", at + "/casts/remove?cast=" + SettingsEdits.enc(cast), "Remove the cast " + cast + "? Dancers in it leave it.")) : List.of()));
		Web.render(ctx, new View(name, "/productions")
			   .add(View.Block.table("Roles and casting", new View.Table(List.of("Role", "Dancers"), roles, "No roles yet."),
				   edit ? List.of(View.Action.link("Add a role", back(ctx) + "/role"), View.Action.link("Cast a dancer", back(ctx) + "/casting"), View.Action.link("Add a cast", back(ctx) + "/cast"),
					   View.Action.link("Copy to a new production", back(ctx) + "/copy")) : List.of()))
			   .add(View.Block.table("Casts", new View.Table(List.of("Cast"), casts, "None yet."), List.of()))
			   .add(View.Block.table("Performances", new View.Table(List.of("Performance"), performances, "No performances yet."),
				   edit ? List.of(View.Action.link("Add a performance", back(ctx) + "/performance")) : List.of()))
			   .add(View.Block.note("The show", "The recital wizard: the pieces, their running order, quick changes and the printouts.",
				   List.of(View.Action.link("Open the recital wizard", ShowPages.base(name)), View.Action.link("Volunteers", "/productions/" + seg(name) + "/volunteers"), View.Action.link("Backstage", BackstagePages.base(name)), View.Action.link("Covers", "/productions/" + seg(name) + "/covers"))))
			   .add(View.Block.note("The production", null, edit ? List.of(View.Action.link("Change the date", at + "/date"),
				   View.Action.danger("Delete…", at + "/delete", "Delete " + name + "? Only an empty production can be deleted; one with roles, performances, tickets or volunteers stays.")) : List.of())));

	}

	/** Casting one dancer in a role (and casts), as the desktop's casting screen does. */
	private static FormDialogs.Spec casting ( String name ) {

		try {
			ProductionEntity p = productions().getProduction(name);
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			String[] dancers = students.getOrderedIDs().stream().map(id -> students.getDisplay(id) + " · " + id).toArray(String[]::new);
			return FormDialogs.form("Cast a Dancer in " + name)
				   .choice("Role", p.getAllRoles().toArray(String[]::new)).choice("Dancer", dancers).optional("Casts", "e.g. Cast A, Cast B")
				   .save(v -> {
					   String dancer = ReportCatalog.idOf(v.get("Dancer"));
					   String[] casts = Arrays.stream(v.get("Casts").split(",")).map(String::strip).filter(c -> !c.isEmpty()).toArray(String[]::new);
					   for ( String c : casts ) if ( !p.castExists(c) ) throw new Core.Utilities.FieldWarning("Casts", "\"" + c + "\" isn't a cast of " + name + ".");
					   p.addStudentToRole(dancer, v.get("Role"), casts);
				   });
		} catch ( Exception e ) {
			throw new IllegalStateException(e);
		}

	}

	// ---- costumes ----

	private static void costumes ( Context ctx ) {

		var report = ReportCatalog.REPORTS.get("costumes");
		View.Table table = PrintPages.table(report.table(report.defaultSettings()), "No costumes yet.");
		List<View.Action> actions = new ArrayList<>();
		if ( Session.allows(PERM_COSTUMES) ) {
			actions.add(View.Action.link("Add a costume", "/costumes/add").asMain());
			actions.add(View.Action.link("Add a piece type", "/costumes/new-type"));
		}
		View view = new View("Costumes", null).add(View.Block.table("Inventory", table, actions));
		if ( Session.allows(PERM_COSTUMES) ) ProductionEdits.manage().forEach(view::add);
		Web.render(ctx, view);

	}

	// ---- auditions ----

	private static String auditionId ( Context ctx ) {

		String id = Web.id(ctx.pathParam("id"));
		return id != null && auditions().getOrderedIDs().contains(id) ? id : null;

	}

	private static String auditionBack ( Context ctx ) { return "/auditions/" + ctx.pathParam("id"); }

	private static FormDialogs.Spec withAudition ( Context ctx, java.util.function.Function<String, FormDialogs.Spec> form ) {

		String id = auditionId(ctx);
		return id == null || auditions().isPublished(id) ? null : form.apply(id); // published results don't change
	}

	private static void auditionList ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		List<View.Row> rows = new ArrayList<>();
		for ( String id : auditions().newestFirst() )
			rows.add(new View.Row(List.of(View.Cell.link(auditions().label(id), "/auditions/" + id), View.Cell.of(auditions().isPublished(id) ? "Published" : "Open")), List.of()));
		Web.render(ctx, new View("Auditions", null).add(View.Block.table(null, new View.Table(List.of("Audition", "Results"), rows, "No auditions yet."),
			   List.of(View.Action.link("New audition", "/auditions/new").asMain(), View.Action.link("Show auditions", "/auditions/shows"), View.Action.link("Summer intensives", "/intensives")))));

	}

	private static void audition ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		String id = auditionId(ctx);
		if ( id == null ) {
			Web.notFound(ctx);
			return;
		}
		boolean open = !auditions().isPublished(id);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> rows = new ArrayList<>();
		for ( String row : scores().forAudition(id) ) {
			boolean done = scores().isComplete(row);
			rows.add(new View.Row(List.of(View.Cell.of(students.getDisplay(scores().getFieldValue(row, STUDENT))),
				   View.Cell.of(done ? (int) scores().total(row) + " / " + auditions().maxTotal(id) : "not scored yet"), View.Cell.of(done ? String.valueOf(scores().place(row)) : "")),
				   open ? List.of(View.Action.link("Scores…", "/auditions/" + id + "/scores/" + row)) : List.of()));
		}
		List<View.Fact> rubric = new ArrayList<>();
		for ( AuditionsRegistry.Category c : auditions().rubric(id) )
			rubric.add(new View.Fact(c.name() + " (out of " + c.max() + ")", String.join("; ", c.bands().stream().map(b -> b.from() + "–" + b.to() + ": " + b.text()).toList())));
		View view = new View(auditions().label(id), "/auditions")
			   .add(View.Block.table("Dancers", new View.Table(List.of("Dancer", "Total", "Place"), rows, "No dancers added yet."),
				   open ? List.of(View.Action.link("Add a dancer", "/auditions/" + id + "/participant"),
					   View.Action.danger("Publish results", "/auditions/" + id + "/publish", "Publish these results? Dancers will see them, and the scores can't change after.")) : List.of()))
			   .add(View.Block.facts("Rubric", rubric, Session.allows(PERM_AUDITIONS) ? (open ? List.of(View.Action.link("Add a category", "/auditions/" + id + "/category"),
				   View.Action.link("Copy to a new audition", "/auditions/" + id + "/copy")) : List.of(View.Action.link("Copy to a new audition", "/auditions/" + id + "/copy"))) : List.of()));
		if ( !open ) view.add(View.Block.note(null, "Results are published, so this audition can no longer change.", List.of()));
		if ( Session.allows(PERM_AUDITIONS) ) view.add(EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class).forAudition(id).isEmpty()
			   ? View.Block.note("Delete", null, List.of(View.Action.danger("Delete this audition", "/auditions/" + id + "/delete", "Delete this audition? Nobody is in it yet.")))
			   : View.Block.note("Delete", "This audition has dancers, so it stays as a record.", List.of()));
		Web.render(ctx, view);

	}

	private static FormDialogs.Spec participant ( String audition ) {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<String> already = scores().forAudition(audition).stream().map(r -> (String) scores().getFieldValue(r, STUDENT)).toList();
		String[] dancers = students.getOrderedIDs().stream().filter(id -> !already.contains(id)).map(id -> students.getDisplay(id) + " · " + id).toArray(String[]::new);
		return FormDialogs.form("Add a Dancer").choice("Dancer", dancers)
			   .save(v -> scores().addParticipants(audition, List.of(ReportCatalog.idOf(v.get("Dancer")))));

	}

	/** One score per rubric category, and each judge's notes, as the desktop's scoring and notes dialogs save them. */
	private static FormDialogs.Spec scoreForm ( String audition, String row ) {

		Map<String, Double> current = scores().scores(row);
		Map<String, String> notes = scores().comments(row);
		FormDialogs.Spec form = FormDialogs.form("Scores: " + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(scores().getFieldValue(row, STUDENT)));
		for ( AuditionsRegistry.Category c : auditions().rubric(audition) )
			form.optional(c.name() + " (out of " + c.max() + ")", null).value(c.name() + " (out of " + c.max() + ")", current.containsKey(c.name()) ? String.valueOf(current.get(c.name()).intValue()) : null);
		for ( String judge : auditions().judges(audition) ) form.optional(judge + "'s notes", null).value(judge + "'s notes", notes.get(judge));
		return form.save(v -> {
			Map<String, String> typed = new LinkedHashMap<>(), comments = new LinkedHashMap<>();
			for ( AuditionsRegistry.Category c : auditions().rubric(audition) ) typed.put(c.name(), v.get(c.name() + " (out of " + c.max() + ")"));
			for ( String judge : auditions().judges(audition) ) comments.put(judge, v.get(judge + "'s notes"));
			scores().setScores(row, typed, comments);
		});

	}

}
