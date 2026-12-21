package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Quick search (⌘K or Ctrl K, or Search in the menu): the pages this person's role can open, in any workspace, and
 * students by name (every admin can open a student's page). It finds nothing the person couldn't reach from the menu.
 */
final class Search {

	private Search () { }

	private static final ObjectMapper JSON = new ObjectMapper();
	private static final int MOST = 12;

	static void register ( Web.Site site ) {

		site.get("/search", ctx -> {
			String q = ctx.queryParamAsClass("q", String.class).getOrDefault("").strip().toLowerCase(Locale.ROOT);
			List<Map<String, String>> found = q.isEmpty() || q.length() > 80 ? List.of() : find(q);
			ctx.contentType("application/json").result(JSON.writeValueAsString(found));
		});

	}

	/** Pages first (by their name or their group's), then students whose name contains q. */
	static List<Map<String, String>> find ( String q ) {

		List<Map<String, String>> found = new ArrayList<>();
		for ( Web.NavGroup g : Workspaces.allowed() )
			for ( Web.NavItem i : g.items() )
				if ( i.label().toLowerCase(Locale.ROOT).contains(q) || g.label().toLowerCase(Locale.ROOT).contains(q) )
					found.add(Map.of("label", i.label(), "detail", g.label().equals(i.label()) ? "Page" : g.label(), "href", i.href()));
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		for ( String id : students.getOrderedIDs() ) {
			if ( found.size() >= MOST ) break;
			String name = students.getDisplay(id);
			if ( name.toLowerCase(Locale.ROOT).contains(q) ) found.add(Map.of("label", name, "detail", "Student", "href", "/students/" + id));
		}
		return found.size() > MOST ? found.subList(0, MOST) : found;

	}

}
