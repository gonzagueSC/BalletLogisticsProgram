package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static Core.Utilities.DataConstants.PERM_FINANCES;

/**
 * Families (Students > Families, Finances permission): who is billed together, what each family owes, its statement,
 * and moving a student into a sibling's family (their balance goes along). Students who share a parent account but
 * not a family are suggested to be put together.
 */
final class FamilyPages {

	private FamilyPages () { }

	private static final ObjectMapper JSON = new ObjectMapper();
	private static final String BASE = "/students/families";

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			StudentsRegistryEntity students = students();
			for ( String id : students.getOrderedIDs() ) Families.of(store, id); // everyone has a family
			List<View.Row> rows = new ArrayList<>();
			for ( Families.Family f : Families.all(store) )
				rows.add(new View.Row(List.of(View.Cell.link(name(f), BASE + "/" + f.id()), View.Cell.of(String.join(", ", f.students().stream().map(students::getDisplay).toList())),
					   owes(Families.owes(store, f.id()))), List.of()));
			View view = new View("Families", null).add(View.Block.table(null, new View.Table(List.of("Family", "Students", "Balance"), rows, "No students yet."), Session.allows(Core.Utilities.DataConstants.PERM_STUDENTS) ? List.of(View.Action.link("Invite families", FamilyInvites.PATH)) : List.of()));
			List<View.Row> suggested = new ArrayList<>();
			for ( List<String> pair : suggestions(store) )
				suggested.add(new View.Row(List.of(View.Cell.of(students.getDisplay(pair.get(0)) + " and " + students.getDisplay(pair.get(1)))),
					   List.of(View.Action.post("Put " + students.getDisplay(pair.get(1)) + " in the same family", BASE + "/" + Families.of(store, pair.get(0)) + "/add?student=" + pair.get(1)))));
			if ( !suggested.isEmpty() ) view.add(View.Block.table("Suggested: same parent, different families", new View.Table(List.of("Students"), suggested, ""), List.of()));
			Web.render(ctx, view);
		});
		site.get(BASE + "/{family}", ctx -> {
			PostgresStore store = store(ctx);
			Families.Family f = store == null ? null : family(ctx, store);
			if ( f == null ) return;
			StudentsRegistryEntity students = students();
			long account = Ledger.familyAccount(store, Families.key(f.id()));
			List<View.Row> lines = new ArrayList<>();
			for ( Ledger.Movement m : Ledger.movements(store, account, 200) )
				lines.add(new View.Row(List.of(View.Cell.of(m.on().format(StudentPages.DAY)), View.Cell.of(m.student() == null ? "" : students.getDisplay(m.student())),
					   View.Cell.of(describe(m.memo())), View.Cell.of((m.cents() > 0 ? "owes " : "paid / credit ") + Ledger.money(Math.abs(m.cents())))), List.of()));
			List<String> others = new ArrayList<>();
			for ( String id : students.getOrderedIDs() ) if ( !f.students().contains(id) ) others.add(students.getDisplay(id) + " · " + id);
			List<View.Row> members = new ArrayList<>();
			for ( String s : f.students() )
				members.add(new View.Row(List.of(View.Cell.link(students.getDisplay(s), "/students/" + s)), f.students().size() < 2 ? List.of()
					   : List.of(View.Action.danger("Take out", BASE + "/" + f.id() + "/remove?student=" + s, "Take " + students.getDisplay(s) + " out into a family of their own? What they owe (or their credit) goes with them."))));
			int year = Core.Utilities.Chronos.today().getYear();
			View view = new View(name(f), BASE).add(View.Block.facts(null, List.of(new View.Fact("Balance", owes(Families.owes(store, f.id())).text())),
					   List.of(View.Action.link((year - 1) + " payment statement", YearStatements.link(f.id(), year - 1, false)), View.Action.link(year + " so far", YearStatements.link(f.id(), year, false)))))
				   .add(View.Block.table("Students", new View.Table(List.of("Student"), members, ""), List.of()))
				   .add(View.Block.table("Statement", new View.Table(List.of("Date", "Student", "What", "Amount"), lines, "Nothing yet."), List.of()));
			Autopay.Running autopay = Autopay.running(store, f.id());
			if ( autopay != null ) view.add(View.Block.note("Auto-pay", "On: " + autopay.label() + ", set up by " + ParentPages.parents().name(autopay.parent()) + " on "
				   + autopay.started().format(StudentPages.DAY) + ". The family's balance is charged each month.", List.of(View.Action.danger("Turn off auto-pay", BASE + "/" + f.id() + "/autopay/off",
				   "Turn off auto-pay for this family? Their parent can set it up again."))));
			if ( !others.isEmpty() ) view.add(View.Block.form("Add a student", "Moves the student into this family; what they owe (or their credit) comes along.",
				   new View.Inline(BASE + "/" + f.id() + "/add", List.of(new View.Filter("student", "Student", "", others)), "Add to this family")));
			view.add(View.Block.form("Name", "Leave blank to name it after its students.", new View.Inline(BASE + "/" + f.id() + "/name",
				   List.of(new View.Filter("name", "Family name", f.name() == null ? "" : f.name(), null)), "Save")));
			Web.render(ctx, view);
		});
		site.post(BASE + "/{family}/autopay/off", ctx -> {
			PostgresStore store = store(ctx);
			Families.Family f = store == null ? null : family(ctx, store);
			if ( f == null ) return;
			if ( Autopay.end(store, f.id(), "admin:" + SignedIn.adminID()) ) ServerMain.LOG.info("Auto-pay turned off by an admin: studio=" + ServerMain.studioKey(ctx) + " family=" + f.id());
			ctx.redirect(BASE + "/" + f.id());
		});
		site.post(BASE + "/{family}/add", ctx -> {
			PostgresStore store = store(ctx);
			Families.Family f = store == null ? null : family(ctx, store);
			if ( f == null ) return;
			String chosen = ctx.formParam("student") != null ? ctx.formParam("student") : ctx.queryParam("student");
			String student = chosen == null ? null : Web.id(chosen.contains(" · ") ? chosen.substring(chosen.lastIndexOf(" · ") + 3) : chosen);
			if ( student == null || !students().getOrderedIDs().contains(student) ) {
				Web.notFound(ctx);
				return;
			}
			Families.move(store, student, f.id(), SignedIn.adminID());
			ServerMain.LOG.info("Student moved to a family: studio=" + ServerMain.studioKey(ctx) + " student=" + student + " family=" + f.id() + " admin=" + Session.adminName());
			ctx.redirect(BASE + "/" + f.id());
		});
		site.post(BASE + "/{family}/name", ctx -> {
			PostgresStore store = store(ctx);
			Families.Family f = store == null ? null : family(ctx, store);
			if ( f == null ) return;
			String name = ctx.formParam("name");
			if ( name != null && name.strip().length() <= 100 ) Families.rename(store, f.id(), name);
			ctx.redirect(BASE + "/" + f.id());
		});

	}

	/** A family's name: its own, or after its students' last names ("Lopez family"). */
	static String name ( Families.Family f ) {

		if ( f.name() != null ) return f.name();
		Set<String> last = new LinkedHashSet<>();
		for ( String id : f.students() ) {
			Object name = students().getFieldValue(id, Core.Utilities.DataConstants.LAST_NAME);
			if ( name != null ) last.add(String.valueOf(name));
		}
		return (last.isEmpty() ? "New" : String.join(" & ", last)) + " family";

	}

	/** What a family owes, flagged when it owes; a credit says so. */
	static View.Cell owes ( long cents ) {

		if ( cents == 0 ) return View.Cell.of(Ledger.money(0));
		return cents > 0 ? new View.Cell("owes " + Ledger.money(cents), null, true) : View.Cell.of(Ledger.money(-cents) + " credit");

	}

	/** A ledger note for people: a tuition entry's kind and note, or the note as typed. */
	static String describe ( String memo ) {

		if ( !memo.startsWith("{") ) return memo;
		try {
			JsonNode m = JSON.readTree(memo);
			String note = m.path("notes").asText("");
			return m.path("kind").asText("") + (note.isBlank() ? "" : ": " + note);
		} catch ( Exception unreadable ) {
			return memo;
		}

	}

	/** Pairs of students linked to the same parent account but in different families. */
	private static List<List<String>> suggestions ( PostgresStore store ) throws Exception {

		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		List<String> current = students().getOrderedIDs();
		Map<String, List<String>> seen = new TreeMap<>();
		List<List<String>> pairs = new ArrayList<>();
		for ( String parent : parents.getOrderedIDs() ) {
			List<String> kids = parents.children(parent).stream().filter(current::contains).toList();
			for ( int i = 1; i < kids.size(); i++ ) {
				String a = kids.get(0), b = kids.get(i);
				if ( Families.of(store, a) != Families.of(store, b) && seen.putIfAbsent(a + "|" + b, List.of()) == null ) pairs.add(List.of(a, b));
			}
		}
		return pairs;

	}

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	private static PostgresStore store ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Families", null).add(View.Block.note(null, "Families need the PointeHQ service.", List.of())));
		return store;

	}

	private static Families.Family family ( Context ctx, PostgresStore store ) throws Exception {

		String id = ctx.pathParam("family");
		Families.Family f = id.matches("\\d{1,18}") ? Families.find(store, Long.parseLong(id)) : null;
		if ( f == null ) Web.notFound(ctx);
		return f;

	}

}
