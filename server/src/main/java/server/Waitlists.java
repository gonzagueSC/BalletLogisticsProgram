package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * Class waitlists. Staff with Students add a dancer (or offer a spot out of order); a family asks from their child's
 * page when a class they can take is full. When a spot opens (hourly, and right after staff free one), the first
 * waiting is offered it by email and in the portal, with 48 hours to say yes; then it goes to the next. Joining is free.
 */
final class Waitlists {

	private Waitlists () { }

	static final int HOURS = 48;
	private static final DateTimeFormatter UNTIL = DateTimeFormatter.ofPattern("MM/dd h:mm a", Locale.US);

	record Entry( long id, String className, String student, String status, Instant offeredAt ) {

		Instant until () { return offeredAt == null ? null : offeredAt.plusSeconds(HOURS * 3600L); }

	}

	private static final String ROW = "select id, class_name, student_id, status, offered_at from waitlist where studio_id = {studio}";

	static void register ( Web.Site site ) {

		// staff
		site.post("/schedules/classes/{id}/waitlist", ctx -> staff(ctx, ( store, c ) -> {
			String student = ctx.queryParam("student") != null ? Web.id(ctx.queryParam("student")) : RosterPages.choices(c).get(ctx.formParam("student"));
			if ( student == null || !Rosters.activeLevels().containsKey(student) || Rosters.roster(c, Rosters.activeLevels(), Rosters.changes(store)).contains(student) ) return "";
			if ( waiting(store, c.name(), student) ) return name(student) + " is already on the waitlist.";
			Sql.update(store, "insert into waitlist (studio_id, class_name, student_id, added_by) values ({studio}, ?, ?, ?)", c.name(), student, SignedIn.adminID());
			return null;
		}));
		site.post("/schedules/classes/{id}/waitlist/{entry}/offer", ctx -> staff(ctx, ( store, c ) -> {
			Entry e = entry(store, ctx.pathParam("entry"), c.name(), "waiting");
			if ( e == null ) return "";
			offer(store, e, site.origin(ctx));
			return null;
		}));
		site.post("/schedules/classes/{id}/waitlist/{entry}/remove", ctx -> staff(ctx, ( store, c ) -> {
			Entry e = entry(store, ctx.pathParam("entry"), c.name(), null);
			if ( e == null ) return "";
			close(store, e, "removed");
			tick(store, site.origin(ctx));
			return null;
		}));

		// families, from their child's page
		site.config().routes.post("/parent/children/{id}/waitlist", ParentPages.parentPage(site, true, ctx -> family(ctx, store -> {
			String student = ctx.pathParam("id");
			Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.queryParam("class")));
			if ( c == null || !joinable(store, student).contains(c) ) return "That class isn't full, or isn't one they can take.";
			if ( waiting(store, c.name(), student) ) return null;
			Sql.update(store, "insert into waitlist (studio_id, class_name, student_id, added_by) values ({studio}, ?, ?, 'family')", c.name(), student);
			return null;
		})));
		site.config().routes.post("/parent/children/{id}/waitlist/{entry}/{answer}", ParentPages.parentPage(site, true, ctx -> family(ctx, store -> {
			String answer = ctx.pathParam("answer");
			Entry e = entry(store, ctx.pathParam("entry"), null, null);
			boolean fits = e != null && e.student().equals(ctx.pathParam("id")) && switch ( answer ) {
				case "yes", "no" -> "offered".equals(e.status());
				case "leave" -> List.of("waiting", "offered").contains(e.status());
				default -> false;
			};
			if ( !fits ) return e != null && e.student().equals(ctx.pathParam("id")) && "expired".equals(e.status()) ? "That offer ran out after " + HOURS + " hours, so the spot went to the next on the list." : "";
			if ( "yes".equals(answer) ) {
				Rosters.SchoolClass c = Rosters.classes().get(e.className());
				if ( c == null ) return "That class has ended.";
				Rosters.enroll(store, c, e.student(), true);
				close(store, e, "accepted");
				ServerMain.LOG.info("Waitlist spot taken: studio=" + ServerMain.studioKey(ctx) + " student=" + e.student());
				return null;
			}
			close(store, e, "no".equals(answer) ? "declined" : "removed");
			tick(store, site.origin(ctx));
			return null;
		})));

	}

	// ---- spots opening ----

	/** Every studio, hourly: offers past 48 hours lapse, and open spots are offered. */
	static void hourly ( StudioDirectory studios, Function<String, String> origin ) throws Exception {

		studios.each("Waitlists", ( store, key ) -> tick(store, origin.apply(key)));

	}

	/** Lapses old offers, closes entries for dancers now in the class, and offers each open spot to the next waiting. */
	static void tick ( PostgresStore store, String origin ) throws Exception {

		Sql.update(store, "update waitlist set status = 'expired', decided = now() where studio_id = {studio} and status = 'offered' and offered_at < now() - make_interval(hours => " + HOURS + ")");
		List<Entry> open = entries(store, " and status in ('waiting', 'offered') order by added, id");
		if ( open.isEmpty() ) return;
		Map<String, String> levels = Rosters.activeLevels();
		Map<String, Map<String, Boolean>> changes = Rosters.changes(store);
		Rosters.Limits limits = Rosters.limits(store);
		for ( String name : open.stream().map(Entry::className).distinct().toList() ) {
			Rosters.SchoolClass c = Rosters.classes().get(name);
			List<String> roster = c == null ? List.of() : Rosters.roster(c, levels, changes);
			int offered = 0;
			List<Entry> waiting = new ArrayList<>();
			for ( Entry e : open ) {
				if ( !e.className().equals(name) ) continue;
				if ( c == null || roster.contains(e.student()) || !levels.containsKey(e.student()) ) close(store, e, c != null && roster.contains(e.student()) ? "accepted" : "removed");
				else if ( "offered".equals(e.status()) ) offered++;
				else waiting.add(e);
			}
			if ( c == null ) continue;
			Rosters.Count count = Rosters.count(c, roster.size(), limits);
			int spots = count.most() == null ? waiting.size() : count.most() - roster.size() - offered;
			for ( int i = 0; i < Math.min(spots, waiting.size()); i++ ) offer(store, waiting.get(i), origin);
		}

	}

	/** Offers a spot: 48 hours from now, with an email to the child's family. */
	private static void offer ( PostgresStore store, Entry e, String origin ) throws Exception {

		if ( Sql.update(store, "update waitlist set status = 'offered', offered_at = now() where studio_id = {studio} and id = ? and status = 'waiting'", e.id()) == 0 ) return;
		String child = name(e.student()), studio = EntityMapper.get(ConfigEntity.class).studioName();
		for ( String parent : ParentPages.parents().parentsOf(e.student()) ) {
			String email = ParentPages.parents().getFieldValue(parent, EMAIL);
			if ( ParentPages.parents().isActive(parent) && Mail.isAddress(email) )
				Mail.queue(store, studio, new Mail.Message(email, null, "A spot opened in " + e.className(), "Hello,\n\nA spot opened in " + e.className() + " for " + child
					   + ". It's held for " + HOURS + " hours: say yes or no on their page: " + origin + "/parent/children/" + e.student() + "\n\nAfter that it goes to the next dancer on the waitlist.\n"),
					   "waitlist:" + e.id() + ":" + parent);
		}

	}

	// ---- pages ----

	/** The class page's waitlist: who's waiting in order, offers and their deadline; staff with Students add and offer. */
	static View.Block forRoster ( PostgresStore store, Rosters.SchoolClass c, boolean full, boolean edit ) throws Exception {

		List<Entry> list = entries(store, " and class_name = ? and status in ('waiting', 'offered') order by added, id", c.name());
		if ( list.isEmpty() && !(full && edit) ) return null;
		String path = "/schedules/classes/" + c.id() + "/waitlist";
		List<View.Row> rows = new ArrayList<>();
		int n = 0;
		for ( Entry e : list ) {
			List<View.Action> actions = new ArrayList<>();
			if ( edit && "waiting".equals(e.status()) ) actions.add(View.Action.post("Offer now", path + "/" + e.id() + "/offer"));
			if ( edit ) actions.add(View.Action.danger("Remove", path + "/" + e.id() + "/remove", "Take " + name(e.student()) + " off the waitlist?"));
			rows.add(new View.Row(List.of(View.Cell.of(String.valueOf(++n)), View.Cell.link(name(e.student()), "/students/" + e.student()),
				   View.Cell.of("offered".equals(e.status()) ? "Offered, until " + when(e.until()) : "Waiting")), actions));
		}
		List<String> options = edit ? new ArrayList<>(RosterPages.choices(c).keySet()) : List.of();
		return new View.Block("Waitlist", "When a spot opens, the first waiting is offered it for " + HOURS + " hours by email and in the portal. \"Offer now\" skips the order.",
			   List.of(), List.of(), List.of(), new View.Table(List.of("#", "Student", "Status"), rows, "Nobody's waiting."),
			   options.isEmpty() ? null : new View.Inline(path, List.of(new View.Filter("student", "Add to the waitlist", options.getFirst(), options)), "Add"));

	}

	/** The child's page in the portal: offers to answer, where they are on lists, and full classes to wait for. */
	static View.Block forPortal ( PostgresStore store, String student ) throws Exception {

		if ( store == null ) return null;
		String path = "/parent/children/" + student + "/waitlist";
		List<View.Row> rows = new ArrayList<>();
		for ( Entry e : entries(store, " and student_id = ? and status in ('waiting', 'offered') order by added", student) ) {
			if ( "offered".equals(e.status()) ) {
				rows.add(new View.Row(List.of(View.Cell.of(e.className()), new View.Cell("A spot is yours until " + when(e.until()), null, true)),
					   List.of(View.Action.post("Take the spot", path + "/" + e.id() + "/yes").asMain(), View.Action.danger("No thanks", path + "/" + e.id() + "/no", "Give up the spot in " + e.className() + "?"))));
				continue;
			}
			Long ahead = Sql.one(store, "select count(*) from waitlist where studio_id = {studio} and class_name = ? and status = 'waiting' and (added, id) < (select added, id from waitlist where id = ?)", e.className(), e.id());
			rows.add(new View.Row(List.of(View.Cell.of(e.className()), View.Cell.of("Waiting: number " + (ahead + 1) + " on the list")),
				   List.of(View.Action.danger("Leave the list", path + "/" + e.id() + "/leave", "Leave the waitlist for " + e.className() + "?"))));
		}
		for ( Rosters.SchoolClass c : joinable(store, student) )
			if ( !waiting(store, c.name(), student) )
				rows.add(new View.Row(List.of(View.Cell.of(c.name() + " (" + c.when() + ")"), View.Cell.of("Full")), List.of(View.Action.post("Join the waitlist", path + "?class=" + c.id()))));
		return rows.isEmpty() ? null : View.Block.table("Waitlists", new View.Table(List.of("Class", ""), rows, ""), List.of());

	}

	// ---- helpers ----

	/** Full classes the student may take and isn't in (a spot held for someone's offer counts as taken). */
	private static List<Rosters.SchoolClass> joinable ( PostgresStore store, String student ) throws Exception {

		Map<String, String> levels = Rosters.activeLevels();
		Map<String, Map<String, Boolean>> changes = Rosters.changes(store);
		Rosters.Limits limits = Rosters.limits(store);
		Map<String, Long> held = new java.util.HashMap<>();
		for ( Object[] r : Sql.rows(store, "select class_name, count(*) from waitlist where studio_id = {studio} and status = 'offered' group by class_name") ) held.put((String) r[0], ((Number) r[1]).longValue());
		return Rosters.open(store, student, false).stream()
			   .filter(c -> Rosters.count(c, Rosters.roster(c, levels, changes).size() + held.getOrDefault(c.name(), 0L).intValue(), limits).full()).toList();

	}

	private static boolean waiting ( PostgresStore store, String className, String student ) throws Exception {

		return Sql.one(store, "select count(*) from waitlist where studio_id = {studio} and class_name = ? and student_id = ? and status in ('waiting', 'offered')", className, student) > 0;

	}

	private static void close ( PostgresStore store, Entry e, String status ) throws Exception {

		Sql.update(store, "update waitlist set status = ?, decided = now() where studio_id = {studio} and id = ?", status, e.id());

	}

	/** The entry with this ID (in this class and status, when given), or null. */
	private static Entry entry ( PostgresStore store, String id, String className, String status ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		return entries(store, " and id = ?", Long.parseLong(id)).stream()
			   .filter(e -> (className == null || e.className().equals(className)) && (status == null || e.status().equals(status))).findFirst().orElse(null);

	}

	private static List<Entry> entries ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Entry> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, ROW + where, values) )
			list.add(new Entry(((Number) r[0]).longValue(), (String) r[1], (String) r[2], (String) r[3], r[4] == null ? null : ((Timestamp) r[4]).toInstant()));
		return list;

	}

	private static String when ( Instant at ) { return LocalDateTime.ofInstant(at, Core.Utilities.Chronos.zone()).format(UNTIL); }

	private static String name ( String student ) {

		var s = EntityMapper.get(StudentsRegistryEntity.class).getMapForID(student);
		return s.get(FIRST_NAME) + " " + s.get(LAST_NAME);

	}

	interface StaffChange { String run ( PostgresStore store, Rosters.SchoolClass c ) throws Exception; }

	interface FamilyChange { String run ( PostgresStore store ) throws Exception; }

	/** A staff change on a class's waitlist: null is done (back to the class), "" not found, else what's wrong. */
	private static void staff ( Context ctx, StaffChange change ) throws Exception {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
		Rosters.SchoolClass c = Rosters.byId(Web.id(ctx.pathParam("id")));
		PostgresStore store = Uploads.store();
		String back = c == null ? "/schedules" : "/schedules/classes/" + c.id() + "/roster";
		answer(ctx, c == null || store == null ? "" : change.run(store, c), back);

	}

	private static void family ( Context ctx, FamilyChange change ) throws Exception {

		if ( !ParentPages.ownChild(ctx) ) return;
		PostgresStore store = Uploads.store();
		answer(ctx, store == null ? "" : change.run(store), ParentPages.back(ctx));

	}

	private static void answer ( Context ctx, String problem, String back ) {

		if ( problem == null ) ctx.redirect(back);
		else if ( problem.isEmpty() ) Web.notFound(ctx);
		else {
			ctx.status(HttpStatus.BAD_REQUEST);
			Web.render(ctx, new View("Not done", back).add(View.Block.note(null, problem, List.of(View.Action.link("Back", back)))));
		}

	}

}
