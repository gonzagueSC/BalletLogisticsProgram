package server;

import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.StudiosRegistry;
import control.Session;
import Core.Databases.SignedIn;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Class rosters on the web: a class's roster (who's in it, by level or added by hand, against its limit), a student's
 * classes, adding and taking out (a full class asks first and suggests open ones), limits for rooms, levels and single
 * classes, and the "in review for promotion" mark. Teachers (attendance) see rosters; changing them needs Students,
 * limits need Schedules.
 */
final class RosterPages {

	private RosterPages () { }

	static void register ( Web.Site site ) {

		site.get("/schedules/classes/{id}/roster", RosterPages::roster);
		site.post("/schedules/classes/{id}/roster/add", ctx -> {
			Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("id")));
			if ( !Web.allowed(ctx, PERM_STUDENTS) || missing(ctx, c) || noService(ctx) ) return;
			String student = ctx.queryParam("student") != null ? active(ctx.queryParam("student")) : choices(c).get(ctx.formParam("student"));
			if ( student == null ) {
				Web.notFound(ctx);
				return;
			}
			add(ctx, c, student, "/schedules/classes/" + c.id() + "/roster");
		});
		site.post("/schedules/classes/{id}/roster/{student}/remove", ctx -> {
			Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("id")));
			String student = active(ctx.pathParam("student"));
			if ( !Web.allowed(ctx, PERM_STUDENTS) || missing(ctx, c) || noService(ctx) ) return;
			if ( student == null ) {
				Web.notFound(ctx);
				return;
			}
			Rosters.enroll(Uploads.store(), c, student, false);
			Waitlists.tick(Uploads.store(), site.origin(ctx)); // a spot may have opened
			ctx.redirect("/schedules/classes/" + c.id() + "/roster");
		});
		site.post("/schedules/classes/{id}/limit", ctx -> {
			Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("id")));
			if ( !Web.allowed(ctx, PERM_SCHEDULES) || missing(ctx, c) || noService(ctx) ) return;
			Integer most = most(ctx);
			if ( most != null && most < 0 ) {
				refused(ctx, "A limit is a whole number of students, 1 or more (leave it empty for no limit).", "/schedules/classes/" + c.id() + "/roster");
				return;
			}
			Rosters.limit(Uploads.store(), Rosters.CLASS, c.name(), most);
			Waitlists.tick(Uploads.store(), site.origin(ctx));
			ctx.redirect("/schedules/classes/" + c.id() + "/roster");
		});

		site.post("/students/{id}/classes/add", ctx -> {
			String student = StudentPages.student(ctx);
			if ( !Web.allowed(ctx, PERM_STUDENTS) || noService(ctx) ) return;
			Rosters.SchoolClass c = ctx.queryParam("class") != null ? Rosters.byId(Web.id(ctx.queryParam("class"))) : Rosters.classes().get(ctx.formParam("class"));
			if ( student == null || c == null ) {
				Web.notFound(ctx);
				return;
			}
			add(ctx, c, student, "/students/" + student);
		});
		site.post("/students/{id}/classes/{class}/remove", ctx -> {
			String student = StudentPages.student(ctx);
			Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("class")));
			if ( !Web.allowed(ctx, PERM_STUDENTS) || noService(ctx) ) return;
			if ( student == null || c == null ) {
				Web.notFound(ctx);
				return;
			}
			Rosters.enroll(Uploads.store(), c, student, false);
			Waitlists.tick(Uploads.store(), site.origin(ctx));
			ctx.redirect("/students/" + student);
		});
		site.post("/students/{id}/promotion-review", ctx -> {
			String student = StudentPages.student(ctx);
			if ( !Web.allowed(ctx, PERM_STUDENTS) || noService(ctx) ) return;
			if ( student == null ) {
				Web.notFound(ctx);
				return;
			}
			Rosters.review(Uploads.store(), student, !Rosters.inReview(Uploads.store(), student));
			ctx.redirect("/students/" + student);
		});

		for ( String kind : List.of(Rosters.ROOM, Rosters.LEVEL_LIMIT) ) {
			String path = "/settings/" + (kind.equals(Rosters.ROOM) ? "studios" : "levels") + "/{id}/limit";
			site.get(path, ctx -> {
				String name = limitName(kind, ctx.pathParam("id"));
				if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
				if ( name == null ) {
					Web.notFound(ctx);
					return;
				}
				Integer most = Rosters.limits(Uploads.store()).of(kind, name);
				Web.render(ctx, new View(name + ": class size limit", "/settings").add(View.Block.form(null, kind.equals(Rosters.ROOM)
					   ? "The most students this room holds. Every class in it is checked against this, and a class of several levels only against this."
					   : "The most students in a class of this level alone (the room's limit still applies if it's smaller). Leave it empty for no limit.",
					   new View.Inline(path.replace("{id}", ctx.pathParam("id")), List.of(new View.Filter("limit", "Most students", most == null ? "" : String.valueOf(most), null)), "Save"))));
			});
			site.post(path, ctx -> {
				String name = limitName(kind, ctx.pathParam("id"));
				if ( !Web.allowed(ctx, PERM_SCHEDULES) || noService(ctx) ) return;
				if ( name == null ) {
					Web.notFound(ctx);
					return;
				}
				Integer most = most(ctx);
				if ( most != null && most < 0 ) {
					refused(ctx, "A limit is a whole number of students, 1 or more (leave it empty for no limit).", "/settings");
					return;
				}
				Rosters.limit(Uploads.store(), kind, name, most);
				ctx.redirect("/settings");
			});
		}

	}

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	private static boolean missing ( Context ctx, Rosters.SchoolClass c ) {

		if ( c != null ) return false;
		Web.notFound(ctx);
		return true;

	}

	/** Rosters can't be changed without the PointeHQ service (where they're kept): says so and answers true. */
	private static boolean noService ( Context ctx ) {

		if ( Uploads.store() != null ) return false;
		Web.render(ctx, new View("Not available", "/").add(View.Block.note(null, "Class rosters need the PointeHQ service.", List.of())));
		return true;

	}

	private static void refused ( Context ctx, String why, String back ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

	/** The limit sent: null when empty (no limit), -1 when it isn't a whole number of 1 or more. */
	private static Integer most ( Context ctx ) {

		String sent = ctx.formParam("limit");
		if ( sent == null || sent.isBlank() ) return null;
		try {
			int most = Integer.parseInt(sent.strip());
			return most >= 1 && most <= 10_000 ? most : -1;
		} catch ( NumberFormatException e ) {
			return -1;
		}

	}

	/** The room or level with this ID, by name, or null. */
	private static String limitName ( String kind, String id ) {

		String clean = Web.id(id);
		if ( clean == null ) return null;
		if ( kind.equals(Rosters.ROOM) ) {
			StudiosRegistry rooms = EntityMapper.get(StudiosRegistry.class);
			return rooms.getOrderedIDs().contains(clean) ? rooms.getFieldValue(clean, NAME) : null;
		}
		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		return levels.getOrderedIDs().contains(clean) ? levels.getFieldValue(clean, NAME) : null;

	}

	/** An active student's ID as sent, or null. */
	private static String active ( String sent ) {

		String id = Web.id(sent);
		return id != null && Rosters.activeLevels().containsKey(id) ? id : null;

	}

	private static String name ( String student ) {

		Map<EntityField, String> s = students().getMapForID(student);
		return s.get(FIRST_NAME) + " " + s.get(LAST_NAME);

	}

	/** Active students not in the class, as "Last, First (Level)" → ID (the ID added when two would read the same). */
	static Map<String, String> choices ( Rosters.SchoolClass c ) throws Exception {

		Map<String, String> levels = Rosters.activeLevels();
		List<String> in = Rosters.roster(c, levels, Rosters.changes(Uploads.store()));
		Map<String, String> byLabel = new LinkedHashMap<>();
		List<String[]> rows = new ArrayList<>();
		for ( var s : levels.entrySet() ) {
			if ( in.contains(s.getKey()) ) continue;
			Map<EntityField, String> f = students().getMapForID(s.getKey());
			rows.add(new String[]{ f.get(LAST_NAME) + ", " + f.get(FIRST_NAME) + (s.getValue().isBlank() ? "" : " (" + s.getValue() + ")"), s.getKey() });
		}
		rows.sort((a, b) -> a[0].compareToIgnoreCase(b[0]));
		for ( String[] r : rows ) byLabel.put(rows.stream().filter(o -> o[0].equals(r[0])).count() > 1 ? r[0] + " · " + r[1] : r[0], r[1]);
		return byLabel;

	}

	/** Adds a student to a class; a full class asks first ("Enroll anyway") and suggests open classes they can take. */
	private static void add ( Context ctx, Rosters.SchoolClass c, String student, String back ) throws Exception {

		PostgresStore store = Uploads.store();
		Rosters.Count count = Rosters.count(c, Rosters.roster(c, Rosters.activeLevels(), Rosters.changes(store)).size(), Rosters.limits(store));
		if ( count.full() && ctx.queryParam("anyway") == null ) {
			ctx.status(409);
			View view = new View(c.name() + " is full", back).add(View.Block.note(null, c.name() + " is at its limit: " + count.text() + " students ("
				   + (count.from().equals("this class") ? "set for this class" : "the limit for " + count.from()) + "). Enroll " + name(student) + " anyway?", List.of(View.Action.post("Enroll anyway", ctx.path() + "?student=" + student + "&class=" + c.id() + "&anyway=1"),
				   View.Action.post("Add to the waitlist", "/schedules/classes/" + c.id() + "/waitlist?student=" + student), View.Action.link("Cancel", back))));
			List<View.Row> open = new ArrayList<>();
			for ( Rosters.SchoolClass o : Rosters.open(store, student, true) )
				open.add(new View.Row(List.of(View.Cell.of(o.name()), View.Cell.of(o.when()), View.Cell.of(String.join(", ", o.levels()))),
					   List.of(View.Action.post("Enroll here instead", "/students/" + student + "/classes/add?class=" + o.id()))));
			view.add(View.Block.table("Open classes " + name(student) + " can take", new View.Table(List.of("Class", "When", "Levels"), open, "No open classes at their level or below."), List.of()));
			Web.render(ctx, view);
			return;
		}
		Rosters.enroll(store, c, student, true);
		ServerMain.LOG.info("Roster changed: studio=" + ServerMain.studioKey(ctx) + " class added student=" + student + (count.full() ? " over the limit" : "") + " admin=" + SignedIn.adminID());
		ctx.redirect(back);

	}

	private static void roster ( Context ctx ) throws Exception {

		Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("id")));
		if ( !(Session.allows(PERM_SCHEDULES) || Session.allows(PERM_STUDENTS) || Session.allows(PERM_ATTENDANCE)) ) {
			Web.allowed(ctx, PERM_ATTENDANCE);
			return;
		}
		if ( missing(ctx, c) ) return;
		PostgresStore store = Uploads.store();
		Map<String, String> levels = Rosters.activeLevels();
		Map<String, Map<String, Boolean>> changes = Rosters.changes(store);
		List<String> roster = Rosters.roster(c, levels, changes);
		Rosters.Limits limits = Rosters.limits(store);
		Rosters.Count count = Rosters.count(c, roster.size(), limits);
		boolean edit = Session.allows(PERM_STUDENTS) && store != null, limit = Session.allows(PERM_SCHEDULES) && store != null;

		String path = "/schedules/classes/" + c.id() + "/roster";
		View view = new View(c.name(), "/schedules").add(View.Block.facts(null, List.of(new View.Fact("When", c.when()), new View.Fact("Studio", c.room()),
			   new View.Fact("Teacher", Entities.TopLevelEntities.SchedulesRegistry.showTeachers(c.teacher())), new View.Fact("Levels", String.join(", ", c.levels())),
			   new View.Fact("Students", count.text()), new View.Fact("Limit", count.most() == null ? "None" : count.most() + " (from " + count.from() + ")")),
			   Session.allows(PERM_SCHEDULES) ? List.of(View.Action.link("Edit…", "/schedules/classes/" + c.id() + "/edit"), View.Action.link("Change one day…", "/schedules/classes/" + c.id() + "/change"), View.Action.link("Find a substitute…", "/schedules/classes/" + c.id() + "/substitute"), View.Action.link("Pause…", "/schedules/classes/" + c.id() + "/pause"),
				   View.Action.danger("End the class", "/schedules/classes/" + c.id() + "/end", "End " + c.name() + " from today? Past attendance is kept.")) : List.of()));
		if ( count.over() ) view.add(View.Block.note("Over the limit", c.name() + " has " + count.enrolled() + " students, " + (count.enrolled() - count.most()) + " over its limit of " + count.most()
			   + ". Students can be moved to another class from their page.", List.of()));

		List<View.Row> rows = new ArrayList<>();
		Map<String, Boolean> changed = changes.getOrDefault(c.name(), Map.of());
		Map<String, List<Injuries.Injury>> injured = Injuries.current();
		View.Block modifications = Injuries.forRoster(new ArrayList<>(roster));
		if ( modifications != null ) view.add(modifications);
		List<String[]> sorted = new ArrayList<>();
		for ( String s : roster ) {
			Map<EntityField, String> f = students().getMapForID(s);
			boolean birthday = Core.Utilities.Chronos.isBirthday(Core.Utilities.Chronos.birthDate(students().getFieldValue(s, DATE_OF_BIRTH)), Core.Utilities.Chronos.today());
			sorted.add(new String[]{ s, f.get(LAST_NAME) + ", " + f.get(FIRST_NAME) + (birthday ? " · Birthday today" : "") + (injured.containsKey(s) ? " · On modifications" : ""), levels.get(s) });
		}
		sorted.sort((a, b) -> a[1].compareToIgnoreCase(b[1]));
		for ( String[] s : sorted )
			rows.add(new View.Row(List.of(View.Cell.link(s[1], "/students/" + s[0]), View.Cell.of(s[2]), View.Cell.of(changed.containsKey(s[0]) ? "Added by hand" : "By level")),
				   edit ? List.of(View.Action.danger("Take out", path + "/" + s[0] + "/remove", "Take " + s[1] + " out of " + c.name() + "?")) : List.of()));
		view.add(View.Block.table("Roster", new View.Table(List.of("Student", "Level", "How"), rows, "No students in this class."), List.of()));
		View.Block waitlist = store == null ? null : Waitlists.forRoster(store, c, count.full(), edit);
		if ( waitlist != null ) view.add(waitlist);
		if ( store != null ) view.add(TrialPages.forRoster(store, c.name()));
		if ( Session.allows(PERM_ATTENDANCE) ) view.add(StatsPages.forClass(ctx, c, roster.size()));
		if ( edit ) {
			List<String> options = new ArrayList<>(choices(c).keySet());
			if ( !options.isEmpty() ) view.add(View.Block.form("Add a student", "Students are in every class of their level already; add one from another level here.",
				   new View.Inline(path + "/add", List.of(new View.Filter("student", "Student", options.getFirst(), options)), "Add")));
		}
		if ( limit ) view.add(View.Block.form("Limit for this class", "Overrides the room's and level's limits for this class only. Leave it empty to use theirs.",
			   new View.Inline("/schedules/classes/" + c.id() + "/limit", List.of(new View.Filter("limit", "Most students", limits.of(Rosters.CLASS, c.name()) == null ? "" : String.valueOf(limits.of(Rosters.CLASS, c.name())), null)), "Save")));
		Web.render(ctx, view);

	}

	/** The student page's classes: each with its roster against its limit, taking out, adding, and the promotion review. */
	static List<View.Block> forStudent ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		Map<String, String> levels = Rosters.activeLevels();
		Map<String, Map<String, Boolean>> changes = Rosters.changes(store);
		Rosters.Limits limits = Rosters.limits(store);
		boolean edit = Session.allows(PERM_STUDENTS) && store != null, review = Rosters.inReview(store, student);
		List<View.Row> rows = new ArrayList<>();
		boolean over = false;
		for ( Rosters.SchoolClass c : Rosters.classes().values() ) {
			List<String> roster = Rosters.roster(c, levels, changes);
			if ( !roster.contains(student) ) continue;
			Rosters.Count count = Rosters.count(c, roster.size(), limits);
			over |= count.over();
			rows.add(new View.Row(List.of(View.Cell.link(c.name(), "/schedules/classes/" + c.id() + "/roster"), View.Cell.of(c.when()), View.Cell.of(c.room()),
				   new View.Cell(count.text(), null, count.over())), edit ? List.of(View.Action.danger("Take out", "/students/" + student + "/classes/" + c.id() + "/remove",
				   "Take " + name(student) + " out of " + c.name() + "?")) : List.of()));
		}
		List<View.Action> actions = edit ? List.of(View.Action.post(review ? "End promotion review" : "Mark in review for promotion", "/students/" + student + "/promotion-review")) : List.of();
		List<View.Block> blocks = new ArrayList<>(List.of(new View.Block("Classes", review ? "In review for promotion: can join classes one level up." : null, List.of(), actions, List.of(),
			   new View.Table(List.of("Class", "When", "Studio", "Students"), rows, levels.containsKey(student) ? "Not in any class." : "Only active students are in classes."), null)));
		if ( over && edit ) {
			List<String> open = Rosters.open(store, student, true).stream().map(c -> c.name() + " (" + c.when() + ")").toList();
			blocks.add(View.Block.note("A class is over its limit", open.isEmpty() ? "No open class at their level or below right now."
				   : "Open classes they can take instead: " + String.join("; ", open) + ".", List.of()));
		}
		if ( edit && levels.containsKey(student) ) {
			List<String> options = Rosters.open(store, student, false).stream().map(Rosters.SchoolClass::name).toList();
			if ( !options.isEmpty() ) blocks.add(View.Block.form("Add to a class", "Classes at their level or below" + (review ? ", and one level up" : "") + ".",
				   new View.Inline("/students/" + student + "/classes/add", List.of(new View.Filter("class", "Class", options.getFirst(), options)), "Add")));
		}
		return blocks;

	}

}
