package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/** System settings: levels, studios (and their rates), teachers, admins, roles, pricing and studio info. */
final class SettingsPages {

	private SettingsPages () { }

	static void register ( Web.Site site ) {

		site.get("/settings", SettingsPages::settings);
		site.form("/settings/new-level", PERM_SCHEDULES, ctx -> FormDialogs.capture(FormDialogs::newLevel), ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/new-studio", PERM_SCHEDULES, ctx -> FormDialogs.capture(FormDialogs::newStudio), ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/new-teacher", PERM_SCHEDULES, ctx -> FormDialogs.capture(FormDialogs::newTeacher), ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/studios/{id}/rate", PERM_SCHEDULES, ctx -> {
			String id = Web.id(ctx.pathParam("id"));
			return id != null && EntityMapper.get(StudiosRegistry.class).getOrderedIDs().contains(id) ? FormDialogs.capture(() -> FormDialogs.studioRate(id)) : null;
		}, ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/admins/{id}", PERM_ADMINS, ctx -> {
			String id = Web.id(ctx.pathParam("id"));
			return id != null && EntityMapper.get(AdminRegistry.class).getOrderedIDs().contains(id) ? FormDialogs.capture(() -> FormDialogs.editAdmin(id)) : null;
		}, ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/new-role", TOP_ROLE, ctx -> FormDialogs.capture(FormDialogs::newAdminRole), ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/roles/{id}", TOP_ROLE, ctx -> {
			String id = Web.id(ctx.pathParam("id"));
			return id != null && EntityMapper.get(AdminRolesRegistry.class).getOrderedIDs().contains(id) ? FormDialogs.capture(() -> FormDialogs.editAdminRole(id)) : null;
		}, ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/pricing", PERM_FINANCES, ctx -> FormDialogs.capture(FormDialogs::pricing), ctx -> "/settings", ctx -> "/settings");
		site.form("/settings/studio-info", PERM_ADMINS, ctx -> studioInfo(), ctx -> "/settings", ctx -> "/settings");
		site.get("/settings/adult-age", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Web.render(ctx, new View("Adult Age", "/settings").add(View.Block.form(null, "From this age, students can have their own account: they sign their own forms "
				   + "and upload their own medical documents. Parents can still sign for them.", new View.Inline("/settings/adult-age",
				   List.of(new View.Filter("age", "Age", String.valueOf(EntityMapper.get(ConfigEntity.class).adultAge()), List.of("16", "17", "18", "19", "20", "21"))), "Save"))));
		});
		site.post("/settings/adult-age", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			String age = ctx.formParam("age");
			if ( age != null && age.matches("1[6-9]|2[01]") ) EntityMapper.get(ConfigEntity.class).setAdultAge(Integer.parseInt(age));
			ctx.redirect("/settings");
		});
		site.post("/settings/admins/{id}/two-step/reset", ctx -> { // a lost phone: only the top role, so nobody turns off a colleague's second step
			if ( !Web.allowed(ctx, TOP_ROLE) ) return;
			String id = Web.id(ctx.pathParam("id"));
			PostgresStore store = Uploads.store();
			if ( id != null && store != null && EntityMapper.get(AdminRegistry.class).getOrderedIDs().contains(id) ) {
				TwoStep.reset(store, id);
				ServerMain.LOG.info("Two-step reset: studio=" + ServerMain.studioKey(ctx) + " admin=" + id + " by=" + Core.Databases.SignedIn.adminID());
			}
			ctx.redirect("/settings");
		});

	}

	/** actions, plus "Reset two-step" when store is given (the viewer has the top role) and admin has it set up. */
	private static List<View.Action> resetTwoStep ( String admin, PostgresStore store, List<View.Action> actions ) throws java.sql.SQLException {

		if ( store == null || !TwoStep.enrolled(store, admin) ) return actions;
		List<View.Action> all = new ArrayList<>(actions);
		all.add(all.size() - 1, View.Action.danger("Reset two-step", "/settings/admins/" + admin + "/two-step/reset",
			   "Reset two-step sign-in? Use this when they've lost their phone: they'll set it up again the next time they sign in."));
		return all;

	}

	private static void settings ( Context ctx ) throws Exception {

		View view = new View("Settings", null);
		boolean schedules = Session.allows(PERM_SCHEDULES), limits = schedules && Uploads.store() != null;
		Rosters.Limits most = Rosters.limits(Uploads.store());
		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		List<View.Row> levelRows = new ArrayList<>();
		for ( String id : levels.getOrderedIDs() ) {
			String name = levels.getFieldValue(id, NAME);
			List<View.Action> actions = new ArrayList<>();
			if ( limits ) actions.add(View.Action.link("Class size…", "/settings/levels/" + id + "/limit"));
			String n = "?name=" + SettingsEdits.enc(name);
			if ( schedules ) actions.addAll(List.of(View.Action.post("Up", "/settings/levels/" + id + "/up" + n), View.Action.post("Down", "/settings/levels/" + id + "/down" + n),
				   View.Action.danger("Remove", "/settings/levels/" + id + "/remove" + n, "Remove " + name + "? It's refused while a student or running class uses it.")));
			levelRows.add(new View.Row(List.of(View.Cell.of(name), View.Cell.of(most.of(Rosters.LEVEL_LIMIT, name) == null ? "None" : String.valueOf(most.of(Rosters.LEVEL_LIMIT, name)))), actions));
		}
		view.add(View.Block.table("Levels (most advanced last)", new View.Table(List.of("Level", "Class size limit"), levelRows, "No levels yet."),
			   schedules ? List.of(View.Action.link("Add a level", "/settings/new-level")) : List.of()));

		StudiosRegistry studios = EntityMapper.get(StudiosRegistry.class);
		List<View.Row> studioRows = new ArrayList<>();
		for ( String id : studios.getOrderedIDs() ) {
			String name = studios.getFieldValue(id, NAME);
			List<View.Action> actions = new ArrayList<>();
			if ( schedules ) actions.add(View.Action.link("Hourly rate…", "/settings/studios/" + id + "/rate"));
			if ( limits ) actions.add(View.Action.link("Room limit…", "/settings/studios/" + id + "/limit"));
			if ( schedules ) actions.add(View.Action.danger("Remove", "/settings/studios/" + id + "/remove", "Remove " + name + "? It's refused while a running class meets there."));
			studioRows.add(new View.Row(List.of(View.Cell.of(name), View.Cell.of(most.of(Rosters.ROOM, name) == null ? "None" : String.valueOf(most.of(Rosters.ROOM, name)))), actions));
		}
		List<View.Action> studioActions = new ArrayList<>();
		if ( schedules ) studioActions.add(View.Action.link("Add a studio", "/settings/new-studio"));
		if ( Uploads.store() != null && (schedules || Session.allows(PERM_ADMINS)) ) studioActions.add(View.Action.link("Campuses and locations…", Locations.PAGE));
		view.add(View.Block.table("Studios", new View.Table(List.of("Studio", "Room limit"), studioRows, "No studios yet."), studioActions));
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		List<View.Row> teacherRows = new ArrayList<>();
		for ( String id : teachers.getOrderedIDs() )
			teacherRows.add(new View.Row(List.of(View.Cell.of(teachers.getFullName(id)), View.Cell.of(String.valueOf(java.util.Objects.requireNonNullElse(teachers.getFieldValue(id, EMAIL), "")).replace("-1", ""))),
				   schedules ? List.of(View.Action.link("Edit…", "/settings/teachers/" + id), View.Action.danger("Remove", "/settings/teachers/" + id + "/remove",
					   "Remove " + teachers.getFullName(id) + "? It's refused while they teach a running class.")) : List.of()));
		view.add(View.Block.table("Teachers", new View.Table(List.of("Teacher", "Email"), teacherRows, "No teachers yet."),
			   schedules ? List.of(View.Action.link("Add a teacher", "/settings/new-teacher")) : List.of()));

		if ( Session.allows(PERM_ADMINS) ) {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
			List<View.Row> adminRows = new ArrayList<>();
			for ( String id : admins.getOrderedIDs() ) {
				String role = admins.roleOf(id);
				adminRows.add(new View.Row(List.of(View.Cell.of(admins.getFieldValue(id, USERNAME)), View.Cell.of(role == null ? "" : roles.getFieldValue(role, NAME)),
					   View.Cell.of(admins.isActive(id) ? "Active" : "Inactive")), resetTwoStep(id, Session.allows(TOP_ROLE) ? Uploads.store() : null, List.of(View.Action.link("Edit…", "/settings/admins/" + id),
					   View.Action.danger("Remove", "/settings/admins/" + id + "/remove", "Remove " + admins.getFieldValue(id, USERNAME) + "? They can't sign in again. To pause someone instead, mark them inactive under Edit.")))));
			}
			view.add(View.Block.table("Admins", new View.Table(List.of("Username", "Role", "Status"), adminRows, "No admins."), List.of(View.Action.link("Add an admin", "/settings/new-admin"))));
		}
		if ( Session.allows(TOP_ROLE) ) {
			AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
			List<View.Row> roleRows = new ArrayList<>();
			for ( String id : roles.getOrderedIDs() ) {
				List<View.Action> actions = new ArrayList<>(List.of(View.Action.link("Edit…", "/settings/roles/" + id)));
				if ( Workspaces.canSetDefaults() ) actions.add(View.Action.link("Workspace…", "/settings/roles/" + id + "/workspace"));
				if ( !roles.isTopRole(id) ) actions.add(View.Action.danger("Remove", "/settings/roles/" + id + "/remove", "Remove this role? It's refused while an admin has it."));
				roleRows.add(new View.Row(List.of(View.Cell.of(roles.getFieldValue(id, NAME))), actions));
			}
			view.add(View.Block.table("Roles", new View.Table(List.of("Role"), roleRows, "No roles."), List.of(View.Action.link("Add a role", "/settings/new-role"))));
			if ( Uploads.store() != null ) view.add(View.Block.note("Weekly email", "Last week's numbers and your goals, every Monday.", List.of(View.Action.link("Weekly email…", WeeklyEmail.PATH))));
		}
		ConfigEntity config = EntityMapper.get(ConfigEntity.class);
		boolean admins = Session.allows(PERM_ADMINS), finances = Session.allows(PERM_FINANCES);
		view.add(View.Block.facts("Studio", List.of(new View.Fact("Name", config.studioName()), new View.Fact("Address", config.studioAddress()), new View.Fact("Tax ID", config.taxID().isEmpty() ? "Not set" : config.taxID()), new View.Fact("Report color", config.studioColor()),
			   new View.Fact("Adult age", String.valueOf(config.adultAge()))), admins ? List.of(View.Action.link("Studio info", "/settings/studio-info"), View.Action.link("Logo", "/settings/logo"), View.Action.link("Adult age", "/settings/adult-age")) : List.of()));
		List<View.Action> money = new ArrayList<>();
		if ( finances ) money.add(View.Action.link("Prices and billing", Uploads.store() != null ? "/tuition/pricing" : "/settings/pricing"));
		if ( finances && Uploads.store() != null ) money.add(View.Action.link("Punch cards", "/tuition/punch-cards"));
		if ( admins ) money.addAll(List.of(View.Action.link("Card payments", "/settings/card-payments"), View.Action.link("PointeHQ subscription", "/settings/billing")));
		Setup.Row setup = Setup.row(Uploads.store());
		if ( setup != null && Session.allows(TOP_ROLE) ) view.add(View.Block.note("About your studio", "Whether you put on shows or have a company (it changes what the menu shows), and the language of our emails to you.",
			   List.of(View.Action.link("About your studio", "/setup/about"))));
		if ( Session.allows(PERM_AUDITIONS) && (setup == null || setup.company()) ) view.add(View.Block.note("Company ranks", "The ranks company dancers are placed in, highest first.", List.of(View.Action.link("Company ranks", "/settings/ranks"))));
		if ( admins && Uploads.store() != null ) view.add(View.Block.note("Time zone and currency", "Today here is " + Core.Utilities.Chronos.today().format(StudentPages.DAY)
			   + ", and amounts show in " + Zones.currency().toUpperCase(java.util.Locale.ROOT) + ".", List.of(View.Action.link("Time zone and currency", "/settings/locale"))));
		if ( admins && Uploads.store() != null ) view.add(View.Block.note("Terms and strikes", "The studio's terms, like Fall 2026 (strikes reset each term and report cards are written per term), and the strike limit and reasons.",
			   List.of(View.Action.link("Terms", "/settings/terms"), View.Action.link("Strikes", "/settings/strikes"))));
		if ( !money.isEmpty() ) view.add(View.Block.note("Money", "Tuition prices, taking payments online, and the studio's PointeHQ subscription.", money));
		if ( admins ) view.add(View.Block.note("Website and kiosks", "The check-in kiosks and the schedule and trial booking on your website.",
			   List.of(View.Action.link("Kiosks", "/settings/kiosks"), View.Action.link("Website embeds", "/settings/embeds"))));
		if ( Session.allows(TOP_ROLE) ) view.add(View.Block.note("Close the studio", "Delete the studio and everything in it, after a 30-day wait you can cancel.", List.of(View.Action.link("Delete the studio…", "/settings/delete"))));
		Web.render(ctx, view);

	}

	/** Name, address and report color; the logo is uploaded separately (pictures don't travel through forms). */
	private static FormDialogs.Spec studioInfo () {

		ConfigEntity config = EntityMapper.get(ConfigEntity.class);
		String[] colors = Arrays.stream(STUDIO_COLORS).map(c -> c[0]).toArray(String[]::new);
		return FormDialogs.form("Studio Info")
			   .field("Studio Name").value("Studio Name", config.studioName())
			   .optional("Address", null).value("Address", config.studioAddress())
			   .optional("Tax ID", "Your EIN or tax number, printed on year-end payment statements").value("Tax ID", config.taxID())
			   .choice("Report Color", colors).value("Report Color", config.studioColor())
			   .save(v -> {
				   config.setTaxID(v.get("Tax ID"));
				   config.setStudio(v.get("Studio Name"), v.get("Address"));
				   config.setStudioLook(v.get("Report Color"), config.studioLogo());
			   });

	}

	private static String join ( List<String> names ) { return names.isEmpty() ? "None yet" : String.join(", ", names); }

}
