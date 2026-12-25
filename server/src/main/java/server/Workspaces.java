package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Workspaces: the menu cut down to one kind of work (Front desk, Teaching…), so each person sees the pages they use.
 * A person's own choice wins, then their role's default (set by the top role), then Everything. A workspace only
 * hides: the menu also leaves out what the role can't open, and every page still checks its own permission.
 * New pages: add their href to the workspaces they belong to here, and give their menu item its permission in Web.
 */
final class Workspaces {

	private Workspaces () { }

	static final String EVERYTHING = "Everything";
	private static final String MENU = "pointehq.menu", CHOSEN = "pointehq.workspace";
	private static final Set<String> ALWAYS = Set.of("/", "/settings");
	private static final Map<String, Set<String>> PAGES = new LinkedHashMap<>();

	static {
		PAGES.put("Front desk", Set.of("/messages", "/students", "/students/families", "/trials", "/students/forms", "/students/pins", "/schedules", "/roll-call", "/substitutes", "/bookings",
			   "/masterclasses", "/meetings", "/students/absences", "/tuition", "/sales", "/sales/items", "/payroll/mine", "/print"));
		PAGES.put("Teaching", Set.of("/messages", "/students", "/schedules", "/roll-call", "/substitutes", "/meetings", "/stats", "/students/absences", "/students/injuries", "/students/strikes",
			   "/report-cards", "/productions", "/payroll/mine", "/print"));
		PAGES.put("Shows", Set.of("/messages", "/productions", "/auditions", "/costumes", "/tickets", "/volunteers", "/print"));
		PAGES.put("Costumes", Set.of("/productions", "/costumes", "/print"));
		PAGES.put("Money", Set.of("/messages", "/students/families", "/tuition", "/books", "/sales/report", "/payroll", "/stats", "/print"));
		PAGES.put(EVERYTHING, null);
	}

	static List<String> names () { return List.copyOf(PAGES.keySet()); }

	/** This person's workspace: their choice, else their role's default, else Everything (always Everything without the service). */
	static String current ( Context ctx ) throws Exception {

		if ( ctx.attribute(CHOSEN) instanceof String chosen ) return chosen;
		String chosen = EVERYTHING;
		PostgresStore store = Uploads.store();
		String admin = SignedIn.adminID();
		if ( store != null && admin != null ) {
			String role = EntityMapper.get(AdminRegistry.class).roleOf(admin);
			List<Object[]> rows = Sql.rows(store, "select owner, workspace from workspaces where studio_id = {studio} and owner in (?, ?)", "admin:" + admin, "role:" + role);
			String own = null, roleDefault = null;
			for ( Object[] r : rows ) {
				if ( ((String) r[0]).startsWith("admin:") ) own = (String) r[1];
				else roleDefault = (String) r[1];
			}
			chosen = own != null && PAGES.containsKey(own) ? own : roleDefault != null && PAGES.containsKey(roleDefault) ? roleDefault : EVERYTHING;
		}
		ctx.attribute(CHOSEN, chosen);
		return chosen;

	}

	/** The menu this person sees: what their role can open, in their workspace (Today and Settings always). */
	static List<Web.NavGroup> menu ( Context ctx ) throws Exception {

		if ( ctx.attribute(MENU) instanceof List<?> cached ) {
			@SuppressWarnings("unchecked") List<Web.NavGroup> menu = (List<Web.NavGroup>) cached;
			return menu;
		}
		List<Web.NavGroup> menu = filter(Web.Frame.STAFF, PAGES.get(current(ctx)));
		PostgresStore store = Uploads.store();
		if ( store != null && !Sql.rows(store, "select 1 from studio_setup where studio_id = {studio} and not shows").isEmpty() )
			menu = menu.stream().filter(g -> !g.label().equals("Shows")).toList(); // they said they don't put on any (Settings > About your studio); search still finds the pages
		ctx.attribute(MENU, menu);
		return menu;

	}

	/** Every page the role can open, whatever the workspace (for search). */
	static List<Web.NavGroup> allowed () { return filter(Web.Frame.STAFF, null); }

	private static List<Web.NavGroup> filter ( List<Web.NavGroup> nav, Set<String> pages ) {

		List<Web.NavGroup> out = new ArrayList<>();
		for ( Web.NavGroup g : nav ) {
			List<Web.NavItem> items = g.items().stream().filter(i -> i.shown().getAsBoolean() && (pages == null || pages.contains(i.href()) || ALWAYS.contains(i.href()))).toList();
			if ( !items.isEmpty() ) out.add(new Web.NavGroup(g.label(), g.icon(), items));
		}
		return out;

	}

	/** Whether href (a page or anything under one) is in this person's menu: Today shows only what their workspace is about. */
	static boolean shows ( Context ctx, String href ) throws Exception { return !Web.Frame.place(menu(ctx), href).isEmpty(); }

	static void register ( Web.Site site ) {

		site.post("/workspace", ctx -> { // anyone signed in picks their own
			String chosen = ctx.formParam("workspace");
			PostgresStore store = Uploads.store();
			if ( chosen == null || !PAGES.containsKey(chosen) || store == null ) {
				ctx.status(400).result("Choose one of the workspaces.");
				return;
			}
			save(store, "admin:" + SignedIn.adminID(), chosen);
			ctx.redirect("/");
		});
		site.get("/settings/roles/{id}/workspace", ctx -> {
			String role = role(ctx);
			if ( role == null ) return;
			String now = Sql.rows(Uploads.store(), "select workspace from workspaces where studio_id = {studio} and owner = ?", "role:" + role).stream().map(r -> (String) r[0]).findFirst().orElse(EVERYTHING);
			Web.render(ctx, new View("Default Workspace", "/settings").add(View.Block.form(EntityMapper.get(AdminRolesRegistry.class).getFieldValue(role, NAME),
				   "What this role's menu shows until each person picks their own workspace. It only hides pages: what the role may open is set under Edit.",
				   new View.Inline("/settings/roles/" + role + "/workspace", List.of(new View.Filter("workspace", "Workspace", now, names())), "Save"))));
		});
		site.post("/settings/roles/{id}/workspace", ctx -> {
			String role = role(ctx), chosen = ctx.formParam("workspace");
			if ( role == null ) return;
			if ( chosen == null || !PAGES.containsKey(chosen) ) {
				ctx.status(400).result("Choose one of the workspaces.");
				return;
			}
			save(Uploads.store(), "role:" + role, chosen);
			ctx.redirect("/settings");
		});

	}

	/** The role in the path, for the top role on the service; otherwise answers (403 or 404) and returns null. */
	private static String role ( Context ctx ) {

		if ( !Web.allowed(ctx, TOP_ROLE) ) return null;
		String role = Web.id(ctx.pathParam("id"));
		if ( role == null || Uploads.store() == null || !EntityMapper.get(AdminRolesRegistry.class).getOrderedIDs().contains(role) ) {
			Web.notFound(ctx);
			return null;
		}
		return role;

	}

	private static void save ( PostgresStore store, String owner, String workspace ) throws Exception {

		Sql.update(store, "insert into workspaces (studio_id, owner, workspace) values ({studio}, ?, ?) on conflict (studio_id, owner) do update set workspace = excluded.workspace",
			   owner, workspace);

	}

	/** For the role-editing pages: true while the signed-in admin may pick defaults. */
	static boolean canSetDefaults () { return Session.allows(TOP_ROLE) && Uploads.store() != null; }

}
