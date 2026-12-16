package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Strikes: staff with Students (or a teacher role) give one with a reason from the studio's list and an optional note.
 * They count per term, so a new term starts at zero, and strikes for a summer intensive count on their own for that
 * intensive. At the studio's limit the student is flagged on their profile and on Today; nothing else happens on its
 * own. Staff with Students remove one with a reason, kept in the student's log. Families see strikes and reasons.
 */
final class Strikes {

	private Strikes () { }

	private static final String SETTINGS = "/settings/strikes", REGULAR = "Regular classes";
	private static final String ROW = "select s.id, s.student, s.reason, s.note, s.intensive_id, i.name, s.given_by, s.given_at from strikes s left join intensives i on i.id = s.intensive_id "
		   + "where s.studio_id = {studio} and s.removed_at is null";

	record Settings( int threshold, List<String> reasons ) { }

	record Strike( long id, String student, String reason, String note, Long intensive, String intensiveName, String givenBy, Timestamp givenAt ) {

		LocalDate day () { return givenAt.toInstant().atZone(Core.Utilities.Chronos.zone()).toLocalDate(); }

	}

	/** What a student's strikes count toward now: this term's regular strikes, and each current intensive's. */
	record Count( String label, int strikes, List<Strike> list ) { }

	interface Work { String run ( PostgresStore store, String student ) throws Exception; }

	static void register ( Web.Site site ) {

		site.get(SETTINGS, ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			Settings s = settings(store);
			Web.render(ctx, new View("Strikes", "/settings").add(View.Block.form(null, "Reaching the limit flags the student on their profile and on Today. Strikes start again "
				   + "at zero each term (set terms in Settings > Terms), and a summer intensive's strikes count on their own.", new View.Inline(SETTINGS,
				   List.of(new View.Filter("threshold", "Limit (strikes in a term)", String.valueOf(s.threshold()), null),
					   new View.Filter("reasons", "Reasons, separated by commas", String.join(", ", s.reasons()), null)), "Save"))));
		});
		site.post(SETTINGS, ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			String threshold = form(ctx, "threshold");
			List<String> reasons = Arrays.stream(form(ctx, "reasons").split(",")).map(String::strip).filter(r -> !r.isEmpty()).distinct().toList();
			if ( store == null || !threshold.matches("\\d{1,2}") || Integer.parseInt(threshold) < 1 || Integer.parseInt(threshold) > 20 || reasons.isEmpty() || reasons.size() > 20
				   || reasons.stream().anyMatch(r -> r.length() > 40 || r.contains("|")) ) {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", SETTINGS).add(View.Block.note(null, "The limit is 1 to 20, with 1 to 20 reasons of up to 40 characters each.", List.of(View.Action.link("Back", SETTINGS)))));
				return;
			}
			Sql.update(store, "insert into strike_settings (studio_id, threshold, reasons) values ({studio}, ?, ?) on conflict (studio_id) do update set threshold = excluded.threshold, reasons = excluded.reasons",
				   Integer.parseInt(threshold), String.join("|", reasons));
			ctx.redirect(SETTINGS);
		});

		site.get("/students/strikes", ctx -> { // who's at the limit now (Today links here)
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			int threshold = settings(store).threshold();
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> rows = new ArrayList<>();
			for ( String student : Rosters.activeLevels().keySet() )
				for ( Count c : counts(store, student) )
					if ( c.strikes() > 0 ) rows.add(new View.Row(List.of(new View.Cell(students.getDisplay(student), page(student), c.strikes() >= threshold), View.Cell.of(c.label()),
						   View.Cell.of(c.strikes() + " of " + threshold + (c.strikes() >= threshold ? " (at the limit)" : ""))), List.of()));
			rows.sort(java.util.Comparator.comparing(( View.Row r ) -> !r.cells().getFirst().flagged()).thenComparing(r -> r.cells().getFirst().text()));
			Web.render(ctx, new View("Strikes", null).add(View.Block.table("This term", new View.Table(List.of("Student", "For", "Strikes"), rows, "Nobody has a strike this term."),
				   Session.allows(PERM_ADMINS) ? List.of(View.Action.link("Strike settings", SETTINGS)) : List.of())));
		});
		site.get("/students/{id}/strikes", Strikes::page);
		site.post("/students/{id}/strikes", ctx -> giver(ctx, ( store, id ) -> {
			Settings s = settings(store);
			String reason = form(ctx, "reason"), note = form(ctx, "note"), forWhat = form(ctx, "for");
			Long intensive = null;
			if ( !forWhat.isEmpty() && !forWhat.equals(REGULAR) ) {
				intensive = currentIntensives(store).entrySet().stream().filter(e -> e.getValue().equals(forWhat)).map(Map.Entry::getKey).findFirst().orElse(null);
				if ( intensive == null ) return refuse(ctx, page(id), "Choose regular classes or a summer intensive that's running now.");
			}
			if ( !s.reasons().contains(reason) || note.length() > 500 ) return refuse(ctx, page(id), "Choose one of the studio's reasons; the note is up to 500 characters.");
			Sql.update(store, "insert into strikes (studio_id, student, reason, note, intensive_id, given_by) values ({studio}, ?, ?, ?, ?, ?)",
				   id, reason, note.isEmpty() ? null : store.seal(note.getBytes(StandardCharsets.UTF_8), "strike"), intensive, Session.adminName());
			Session.logDecision(id, Entities.ObjectEntities.StudentEntity.PROFILEDATA, "Strike given: " + reason + (intensive == null ? "" : " (" + forWhat + ")"), null);
			return page(id);
		}));
		site.get("/students/{id}/strikes/{s}/remove", ctx -> remover(ctx, ( store, id ) -> {
			Strike strike = strike(store, ctx.pathParam("s"), id);
			if ( strike == null ) return null;
			Web.render(ctx, new View("Remove a strike", page(id)).add(View.Block.form(strike.reason() + ", " + strike.day().format(StudentPages.DAY),
				   "The reason stays in the student's log.", new View.Inline(page(id) + "/" + strike.id() + "/remove", List.of(new View.Filter("why", "Why it's removed", "", null)), "Remove"))));
			return "";
		}));
		site.post("/students/{id}/strikes/{s}/remove", ctx -> remover(ctx, ( store, id ) -> {
			Strike strike = strike(store, ctx.pathParam("s"), id);
			String why = form(ctx, "why");
			if ( strike == null ) return null;
			if ( why.isEmpty() || why.length() > 200 ) return refuse(ctx, page(id) + "/" + strike.id() + "/remove", "Say why the strike is removed (up to 200 characters).");
			Sql.update(store, "update strikes set removed_at = now(), removed_by = ?, removed_reason = ? where studio_id = {studio} and id = ?", Session.adminName(), why, strike.id());
			Session.logDecision(id, Entities.ObjectEntities.StudentEntity.PROFILEDATA, "Strike removed: " + strike.reason() + " of " + strike.day().format(StudentPages.DAY), why);
			return page(id);
		}));

	}

	/** The count a student's strikes are measured by: this term's (or every regular strike, with no term now) and each current intensive's. */
	static List<Count> counts ( PostgresStore store, String student ) throws Exception {

		List<Strike> all = strikes(store, " and s.student = ? order by s.given_at", student);
		Terms.Term term = Terms.at(store, Core.Utilities.Chronos.today());
		List<Count> counts = new ArrayList<>();
		List<Strike> regular = all.stream().filter(s -> s.intensive() == null && (term == null || term.has(s.day()))).toList();
		counts.add(new Count(term == null ? "Regular classes" : term.name(), regular.size(), regular));
		for ( var e : currentIntensives(store).entrySet() ) {
			List<Strike> theirs = all.stream().filter(s -> e.getKey().equals(s.intensive())).toList();
			if ( !theirs.isEmpty() ) counts.add(new Count(e.getValue(), theirs.size(), theirs));
		}
		return counts;

	}

	/** The profile's card; null for a student without strikes now (or for someone who may not see them). */
	static View.Block forProfile ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null || !(Session.allows(PERM_STUDENTS) || Injuries.canSee()) ) return null;
		int threshold = settings(store).threshold();
		List<Count> counts = counts(store, student);
		boolean any = counts.stream().anyMatch(c -> c.strikes() > 0), atLimit = counts.stream().anyMatch(c -> c.strikes() >= threshold);
		List<View.Fact> facts = counts.stream().filter(c -> c.strikes() > 0).map(c -> new View.Fact(c.label(), c.strikes() + " of " + threshold)).toList();
		return any ? View.Block.facts(atLimit ? "Strikes: at the limit" : "Strikes", facts, List.of(View.Action.link("Strikes", page(student))))
			   : View.Block.note("Strikes", "None this term.", List.of(View.Action.link("Give a strike", page(student))));

	}

	/** The family's view in the portal: this term's strikes and their reasons (not staff notes). */
	static View.Block forPortal ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return null;
		List<View.Row> rows = new ArrayList<>();
		for ( Count c : counts(store, student) )
			for ( Strike s : c.list() ) rows.add(new View.Row(List.of(View.Cell.of(s.day().format(StudentPages.DAY)), View.Cell.of(s.reason()), View.Cell.of(c.label())), List.of()));
		return rows.isEmpty() ? null : View.Block.table("Strikes this term", new View.Table(List.of("Date", "Reason", "For"), rows, ""), List.of());

	}

	/** Students at or past the limit now, for Today. */
	static long atLimit ( PostgresStore store ) throws Exception {

		int threshold = settings(store).threshold();
		long n = 0;
		for ( String student : Rosters.activeLevels().keySet() ) if ( counts(store, student).stream().anyMatch(c -> c.strikes() >= threshold) ) n++;
		return n;

	}

	/** Every strike, removed ones too, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("student,reason,note,intensive,given_by,given_at,removed_by,removed_reason\n");
		for ( Object[] r : Sql.rows(store, "select s.student, s.reason, s.note, i.name, s.given_by, s.given_at, s.removed_by, s.removed_reason from strikes s left join intensives i on i.id = s.intensive_id "
			   + "where s.studio_id = {studio} order by s.student, s.given_at") )
			csv.append(String.join(",", java.util.stream.Stream.of((String) r[0], (String) r[1], r[2] == null ? "" : new String(store.open((byte[]) r[2], "strike"), StandardCharsets.UTF_8),
				   r[3] == null ? "" : (String) r[3], (String) r[4], ((Timestamp) r[5]).toInstant().toString(), r[6] == null ? "" : (String) r[6], r[7] == null ? "" : (String) r[7]).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	static Settings settings ( PostgresStore store ) throws Exception {

		List<Object[]> rows = Sql.rows(store, "select threshold, reasons from strike_settings where studio_id = {studio}");
		return rows.isEmpty() ? new Settings(3, List.of("Late", "Missing dress code", "No-show", "Behavior"))
			   : new Settings(((Number) rows.getFirst()[0]).intValue(), Arrays.asList(((String) rows.getFirst()[1]).split("\\|")));

	}

	private static void page ( Context ctx ) throws Exception {

		if ( !(Session.allows(PERM_STUDENTS) || Injuries.canSee()) && !Web.allowed(ctx, PERM_STUDENTS) ) return;
		String id = StudentPages.student(ctx);
		PostgresStore store = Uploads.store();
		if ( id == null || store == null ) {
			Web.notFound(ctx);
			return;
		}
		Settings s = settings(store);
		boolean remove = Session.allows(PERM_STUDENTS);
		String[] info = StudentPages.info(id);
		View view = new View(info[0] + " " + info[1] + ": Strikes", "/students/" + id);
		for ( Count c : counts(store, id) ) {
			List<View.Row> rows = new ArrayList<>();
			for ( Strike st : c.list() )
				rows.add(new View.Row(List.of(View.Cell.of(st.day().format(StudentPages.DAY)), View.Cell.of(st.reason()), View.Cell.of(st.note()), View.Cell.of(st.givenBy())),
					   remove ? List.of(View.Action.link("Remove", page(id) + "/" + st.id() + "/remove")) : List.of()));
			view.add(View.Block.table(c.label() + ": " + c.strikes() + " of " + s.threshold() + (c.strikes() >= s.threshold() ? " (at the limit)" : ""),
				   new View.Table(List.of("Date", "Reason", "Note", "Given by"), rows, "None."), List.of()));
		}
		List<String> forWhat = new ArrayList<>(List.of(REGULAR));
		forWhat.addAll(currentIntensives(store).values());
		List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("reason", "Reason", s.reasons().getFirst(), s.reasons())));
		if ( forWhat.size() > 1 ) fields.add(new View.Filter("for", "For", REGULAR, forWhat));
		fields.add(new View.Filter("note", "Note (staff only, optional)", "", null));
		view.add(View.Block.form("Give a strike", "The family sees the strike and its reason in the portal; the note stays with staff.", new View.Inline(page(id), fields, "Give strike")));
		Web.render(ctx, view);

	}

	/** Intensives running today, by ID. */
	private static Map<Long, String> currentIntensives ( PostgresStore store ) throws Exception {

		Map<Long, String> map = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select id, name from intensives where studio_id = {studio} and starts <= current_date and ends >= current_date order by starts") )
			map.put(((Number) r[0]).longValue(), (String) r[1]);
		return map;

	}

	private static List<Strike> strikes ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Strike> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, ROW + where, values) )
			list.add(new Strike(((Number) r[0]).longValue(), (String) r[1], (String) r[2], r[3] == null ? "" : new String(store.open((byte[]) r[3], "strike"), StandardCharsets.UTF_8),
				   r[4] == null ? null : ((Number) r[4]).longValue(), (String) r[5], (String) r[6], (Timestamp) r[7]));
		return list;

	}

	private static Strike strike ( PostgresStore store, String id, String student ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Strike> found = strikes(store, " and s.id = ? and s.student = ?", Long.parseLong(id), student);
		return found.isEmpty() ? null : found.getFirst();

	}

	/** Giving needs Students or a teacher role. */
	private static void giver ( Context ctx, Work work ) throws Exception {

		if ( !Session.allows(PERM_STUDENTS) && !Injuries.canSee() && !Web.allowed(ctx, PERM_STUDENTS) ) return;
		run(ctx, work);

	}

	/** Removing needs Students. */
	private static void remover ( Context ctx, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
		run(ctx, work);

	}

	private static void run ( Context ctx, Work work ) throws Exception {

		String id = StudentPages.student(ctx);
		PostgresStore store = Uploads.store();
		String next = id == null || store == null ? null : work.run(store, id);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static String page ( String student ) { return "/students/" + student + "/strikes"; }

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

}
