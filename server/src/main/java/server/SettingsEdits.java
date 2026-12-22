package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.CompanyRanksRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * The edits and removals Settings was missing, with the desktop's rules: levels move up and down (higher is more
 * advanced) and go only when no student or running class uses them; a studio goes only when no running class meets
 * there; teachers are edited, and removed only when they teach no running class; admins are removed (not yourself, not
 * the last with the top role); roles go when nobody has them; company ranks are listed, added and removed (not while a
 * student holds one). Anything still in use is refused with what to change first.
 */
final class SettingsEdits {

	private SettingsEdits () { }

	interface Change { void run () throws Exception; }

	static void register ( Web.Site site ) {

		site.post("/settings/levels/{id}/up", ctx -> change(ctx, PERM_SCHEDULES, () -> levels().swapUp(named(ctx, levels().getOrderedIDs(), id -> levels().getFieldValue(id, NAME)))));
		site.post("/settings/levels/{id}/down", ctx -> change(ctx, PERM_SCHEDULES, () -> levels().swapDown(named(ctx, levels().getOrderedIDs(), id -> levels().getFieldValue(id, NAME)))));
		site.post("/settings/levels/{id}/remove", ctx -> change(ctx, PERM_SCHEDULES, () -> {
			String id = named(ctx, levels().getOrderedIDs(), x -> levels().getFieldValue(x, NAME)), name = levels().getFieldValue(id, NAME);
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			long holding = students.getOrderedIDs().stream().filter(s -> name.equals(students.getFieldValue(s, LEVEL))).count();
			long classes = Rosters.classes().values().stream().filter(c -> c.levels().contains(name)).count();
			if ( holding > 0 || classes > 0 ) throw new AppWarning(name + " is still used by " + (holding > 0 ? holding + (holding == 1 ? " student" : " students") : "")
				   + (holding > 0 && classes > 0 ? " and " : "") + (classes > 0 ? classes + (classes == 1 ? " running class" : " running classes") : "") + ". Move them to another level first.");
			levels().deleteLevel(id);
		}));
		site.post("/settings/studios/{id}/remove", ctx -> change(ctx, PERM_SCHEDULES, () -> {
			StudiosRegistry studios = EntityMapper.get(StudiosRegistry.class);
			String id = id(ctx, studios.getOrderedIDs()), name = studios.getFieldValue(id, NAME);
			long classes = Rosters.classes().values().stream().filter(c -> name.equals(c.room())).count();
			if ( classes > 0 ) throw new AppWarning(classes + (classes == 1 ? " running class meets" : " running classes meet") + " in " + name + ". Move them to another studio first.");
			studios.deleteStudio(id);
			if ( Uploads.store() != null && !studios.getAllStudioNames().contains(name) ) Sql.update(Uploads.store(), "delete from room_campuses where studio_id = {studio} and room = ?", name);
		}));

		site.get("/settings/teachers/{id}", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
			String id = Web.id(ctx.pathParam("id"));
			if ( id == null || !teachers.getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Edit teacher", "/settings").add(View.Block.form(null, "Their name shows on the schedule and class rosters; the email gets birthday lists and meeting emails.",
				   new View.Inline("/settings/teachers/" + id, List.of(new View.Filter("first", "First name", text(teachers.getFieldValue(id, FIRST_NAME)), null),
					   new View.Filter("last", "Last name", text(teachers.getFieldValue(id, LAST_NAME)), null), new View.Filter("email", "Email", text(teachers.getFieldValue(id, EMAIL)), null)), "Save"))));
		});
		site.post("/settings/teachers/{id}", ctx -> change(ctx, PERM_SCHEDULES, () -> {
			TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
			String id = id(ctx, teachers.getOrderedIDs()), first = form(ctx, "first"), last = form(ctx, "last"), email = form(ctx, "email");
			if ( first.isEmpty() || last.isEmpty() || first.length() > 60 || last.length() > 60 || !email.isEmpty() && !Mail.isAddress(email) )
				throw new AppWarning("A teacher needs a first and last name (up to 60 characters each); the email, if any, must be a real address.");
			for ( EntityField f : new EntityField[]{ FIRST_NAME, LAST_NAME, EMAIL } )
				teachers.editTeacherData(id, f, f == FIRST_NAME ? first : f == LAST_NAME ? last : email);
		}));
		site.post("/settings/teachers/{id}/remove", ctx -> change(ctx, PERM_SCHEDULES, () -> {
			TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
			String id = id(ctx, teachers.getOrderedIDs()), name = teachers.getFullName(id);
			long classes = Rosters.classes().values().stream().filter(c -> Entities.TopLevelEntities.SchedulesRegistry.teachers(c.teacher()).stream().anyMatch(t -> id.equals(t) || name.equalsIgnoreCase(t))).count();
			if ( classes > 0 ) throw new AppWarning(name + " teaches " + classes + (classes == 1 ? " running class" : " running classes") + ". Give them another teacher first.");
			teachers.deleteTeacher(id);
		}));

		site.post("/settings/admins/{id}/remove", ctx -> change(ctx, PERM_ADMINS, () -> {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
			String id = id(ctx, admins.getOrderedIDs());
			if ( id.equals(SignedIn.adminID()) ) throw new AppWarning("You can't remove your own account.");
			if ( roles.isTopRole(admins.roleOf(id)) && !Session.allows(TOP_ROLE) )
				throw new AppWarning("Only an admin with the " + roles.getFieldValue(roles.topRoleID(), NAME) + " role can remove one who has it.");
			admins.deleteAdmin(id);
			forgetTwoStep(id); // IDs are reused: a new admin must not inherit this one's two-step
		}));
		site.post("/settings/roles/{id}/remove", ctx -> change(ctx, TOP_ROLE, () -> {
			AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
			AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
			String id = id(ctx, roles.getOrderedIDs());
			long using = admins.getOrderedIDs().stream().filter(a -> id.equals(admins.roleOf(a))).count();
			if ( using > 0 ) throw new AppWarning(using + (using == 1 ? " admin has" : " admins have") + " this role. Give them another role first.");
			roles.deleteRole(id);
		}));

		site.get("/settings/ranks", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			CompanyRanksRegistry ranks = EntityMapper.get(CompanyRanksRegistry.class);
			List<View.Row> rows = new ArrayList<>();
			for ( String id : ranks.getOrderedIDs() )
				rows.add(new View.Row(List.of(View.Cell.of(ranks.getFieldValue(id, NAME))), List.of(View.Action.post("Up", "/settings/ranks/" + id + "/up?name=" + enc(ranks.getFieldValue(id, NAME))),
					   View.Action.danger("Remove", "/settings/ranks/" + id + "/remove?name=" + enc(ranks.getFieldValue(id, NAME)), "Remove this rank? It's refused while a student holds it."))));
			Web.render(ctx, new View("Company ranks", "/settings").add(View.Block.table(null, new View.Table(List.of("Rank (highest first)"), rows, "No ranks yet."), List.of()))
				   .add(View.Block.form("Add a rank", null, new View.Inline("/settings/ranks", List.of(new View.Filter("name", "Rank", "", null)), "Add"))));
		});
		site.post("/settings/ranks", ctx -> change(ctx, PERM_AUDITIONS, "/settings/ranks", () -> EntityMapper.get(CompanyRanksRegistry.class).createRank(form(ctx, "name"))));
		site.post("/settings/ranks/{id}/up", ctx -> change(ctx, PERM_AUDITIONS, "/settings/ranks", () -> {
			CompanyRanksRegistry ranks = EntityMapper.get(CompanyRanksRegistry.class);
			ranks.swapUp(named(ctx, ranks.getOrderedIDs(), id -> ranks.getFieldValue(id, NAME)));
		}));
		site.post("/settings/ranks/{id}/remove", ctx -> change(ctx, PERM_AUDITIONS, "/settings/ranks", () -> {
			CompanyRanksRegistry ranks = EntityMapper.get(CompanyRanksRegistry.class);
			ranks.deleteRank(named(ctx, ranks.getOrderedIDs(), id -> ranks.getFieldValue(id, NAME)));
		}));

	}

	/** Runs a change with the permission, then back to Settings; a refusal (AppWarning) shows what to change first. */
	private static void forgetTwoStep ( String admin ) {

		PostgresStore store = Uploads.store();
		if ( store == null ) return;
		try {
			TwoStep.reset(store, admin);
		} catch ( java.sql.SQLException e ) {
			throw new IllegalStateException("Couldn't remove the admin's two-step", e);
		}

	}

	private static void change ( Context ctx, EntityField permission, Change change ) throws Exception { change(ctx, permission, "/settings", change); }

	private static void change ( Context ctx, EntityField permission, String back, Change change ) throws Exception {

		if ( !Web.allowed(ctx, permission) ) return;
		try {
			change.run();
		} catch ( Missing missing ) {
			Web.notFound(ctx);
			return;
		} catch ( AppWarning refused ) {
			ctx.status(400);
			Web.render(ctx, new View("Not changed", back).add(View.Block.note(null, refused.getMessage(), List.of(View.Action.link("Back", back)))));
			return;
		}
		ServerMain.LOG.info("Settings changed: studio=" + ServerMain.studioKey(ctx) + " " + ctx.path() + " admin=" + SignedIn.adminID());
		ctx.redirect(back);

	}

	/** The record in the path when it's one of ids; otherwise the request is answered 404. */
	private static String id ( Context ctx, List<String> ids ) {

		String id = Web.id(ctx.pathParam("id"));
		if ( id == null || !ids.contains(id) ) throw new Missing();
		return id;

	}

	/**
	 * As id, for registries whose IDs follow the order (moving swaps them): the name sent with the button must still be
	 * that record's, or a page opened before a move would act on the wrong one.
	 */
	private static String named ( Context ctx, List<String> ids, java.util.function.Function<String, String> name ) throws AppWarning {

		String id = id(ctx, ids);
		if ( !String.valueOf(name.apply(id)).equals(ctx.queryParam("name")) ) throw new AppWarning("The list changed since this page opened. Go back, reload, and try again.");
		return id;

	}

	static String enc ( String s ) { return java.net.URLEncoder.encode(s == null ? "" : s, java.nio.charset.StandardCharsets.UTF_8); }

	private static final class Missing extends RuntimeException { Missing () { super(null, null, false, false); } }

	private static LevelsRegistry levels () { return EntityMapper.get(LevelsRegistry.class); }

	private static String text ( Object value ) { return value == null || "-1".equals(String.valueOf(value)) ? "" : String.valueOf(value); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

}
