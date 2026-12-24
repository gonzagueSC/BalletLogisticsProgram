package server;

import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The operator's outreach list (/ops/outreach): studios to write to, each marked as emailed, followed up, replied or
 * closed with one click, or as not interested on its own page. Nothing is sent from here. The outreach sheet comes in as a CSV file; studios already
 * on the list are left as they are.
 */
final class OutreachPages {

	private OutreachPages () { }

	static final String PANEL = "/ops/outreach";
	static final List<String> STAGES = List.of("To contact", "Emailed", "Replied", "Closed", "Not interested");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);
	private static final int MAX_ROWS = 5000;

	/** A text field: its column, its label, the sheet's name for it, and the most it holds (as in V53). */
	private record Field( String column, String label, String sheet, int max ) { }

	private static final List<Field> FIELDS = List.of(new Field("name", "Studio", "studio", 150), new Field("location", "Location", "location", 200),
		   new Field("website", "Website", "website", 300), new Field("contact", "Contact", "contact", 300), new Field("email", "Email or contact form", "email / route", 300),
		   new Field("tools", "What they use now", "what they use now", 300), new Field("notes", "Notes", "flags", 4000));

	static void register ( Web.Site site ) {

		DataSource db = site.studios().database();
		site.config().routes.get(PANEL, ctx -> {
			if ( ReportPages.operator(site, ctx) ) list(db, ctx, null);
		});
		site.config().routes.get(PANEL + "/new", ctx -> {
			if ( ReportPages.operator(site, ctx) ) edit(ctx, null, blank(), null);
		});
		site.config().routes.post(PANEL + "/new", ctx -> {
			if ( ReportPages.operator(site, ctx) && ServerMain.csrfMatches(ctx) ) save(db, ctx, null);
		});
		site.config().routes.post(PANEL + "/import", ctx -> {
			if ( ReportPages.operator(site, ctx) && ServerMain.csrfMatches(ctx) ) list(db, ctx, bringIn(db, ctx));
		});
		site.config().routes.get(PANEL + "/{id}", ctx -> {
			if ( !ReportPages.operator(site, ctx) ) return;
			Map<String, String> prospect = find(db, ctx);
			if ( prospect != null ) edit(ctx, Long.valueOf(prospect.get("id")), prospect, null);
		});
		site.config().routes.post(PANEL + "/{id}", ctx -> {
			if ( !ReportPages.operator(site, ctx) || !ServerMain.csrfMatches(ctx) ) return;
			Map<String, String> prospect = find(db, ctx);
			if ( prospect != null ) save(db, ctx, Long.valueOf(prospect.get("id")));
		});
		site.config().routes.post(PANEL + "/{id}/{step}", ctx -> {
			if ( !ReportPages.operator(site, ctx) || !ServerMain.csrfMatches(ctx) ) return;
			Map<String, String> prospect = find(db, ctx);
			if ( prospect == null ) return;
			if ( step(db, Long.parseLong(prospect.get("id")), ctx.pathParam("step"), ctx.queryParam("was")) ) ctx.redirect(PANEL + shown(ctx));
			else ServerMain.notFound(ctx);
		});

	}

	// ---- the list ----

	private static void list ( DataSource db, Context ctx, String result ) throws SQLException {

		String stage = asked(ctx, "stage"), q = asked(ctx, "q");
		Map<String, Long> counts = new HashMap<>();
		long followUps = 0;
		for ( Object[] r : OpsPages.rows(db, "select stage, count(*), sum(follow_ups) from prospects group by stage") ) {
			counts.put((String) r[0], (Long) r[1]);
			followUps += (Long) r[2];
		}
		String sent = followUps + (followUps == 1 ? " follow-up sent" : " follow-ups sent");
		List<View.Fact> facts = STAGES.stream().map(s -> new View.Fact(s, String.valueOf(counts.getOrDefault(s, 0L)), s.equals("Emailed") ? sent : null)).toList();

		// shortcut: every matching studio on one page; fine for a few thousand, add pages past that
		List<View.Row> rows = new ArrayList<>();
		for ( Object[] r : OpsPages.rows(db, """
			   select id, name, stage, follow_ups, last_contact, notes from prospects
			   where (? = '' or stage = ?) and (? = '' or position(lower(?) in lower(name || ' ' || contact || ' ' || email || ' ' || location || ' ' || notes)) > 0)
			   order by array_position(array['Replied', 'Emailed', 'To contact', 'Closed', 'Not interested'], stage), last_contact nulls first, id""", stage, stage, q, q) ) {
			String notes = (String) r[5];
			rows.add(new View.Row(List.of(View.Cell.link((String) r[1], PANEL + "/" + r[0]), View.Cell.of((String) r[2]), View.Cell.of(String.valueOf(r[3])), View.Cell.of(day(r[4])),
				   View.Cell.of(notes.length() > 60 ? notes.substring(0, 60).strip() + "…" : notes)), actions((Long) r[0], (String) r[2], (Integer) r[3], query(stage, q))));
		}
		ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
		View view = new View("Outreach", "/ops");
		if ( result != null ) view.add(View.Block.note(null, result, List.of()));
		Web.render(ctx, view.add(View.Block.tiles(null, facts, List.of(View.Action.link("Add a studio", PANEL + "/new").asMain())))
			   .add(View.Block.filtered("Studios", List.of(new View.Filter("stage", "Stage", stage, all()), new View.Filter("q", "Search", q, null)),
				   new View.Table(List.of("Studio", "Stage", "Follow-ups", "Last contact", "Notes"), rows, "No studios here yet."), List.of()))
			   .add(View.Block.form("Import the outreach sheet", "Download the Outreach sheet as a CSV file and choose it here. New studios are added with the status they have in the sheet; "
				   + "studios already on this list (same name and location) stay as they are, and rows marked Skip are left out.",
				   new View.Inline(PANEL + "/import", List.of(View.Filter.file("sheet", "CSV file", ".csv,text/csv")), "Import"))));

	}

	private static List<String> all () {

		List<String> all = new ArrayList<>(List.of(""));
		all.addAll(STAGES);
		return all;

	}

	/** What can happen next at a stage. Someone not interested (set on the studio's page) gets no more follow-ups. */
	private static List<View.Action> actions ( long id, String stage, int followUps, String query ) {

		String at = PANEL + "/" + id + "/", and = query.isEmpty() ? "" : "&" + query.substring(1);
		View.Action followUp = View.Action.post("Followed up", at + "followed-up?was=" + followUps + and);
		return switch ( stage ) {
			case "To contact" -> List.of(View.Action.post("Emailed", at + "emailed" + query));
			case "Emailed" -> List.of(followUp, View.Action.post("Replied", at + "replied" + query));
			case "Replied" -> List.of(followUp, View.Action.post("Closed", at + "closed" + query));
			default -> List.of();
		};

	}

	/** Moves a studio on. Only from a stage where the step makes sense, and a follow-up only from the count the page showed, so a double click counts once. False: no such step. */
	private static boolean step ( DataSource db, long id, String step, String was ) throws SQLException {

		LocalDate today = Core.Utilities.Chronos.today();
		switch ( step ) {
			case "emailed" -> Accounts.update(db, "update prospects set stage = 'Emailed', emailed_on = ?, last_contact = ? where id = ? and stage = 'To contact'", today, today, id);
			case "followed-up" -> {
				if ( was == null || !was.matches("\\d{1,2}") ) return false;
				Accounts.update(db, "update prospects set follow_ups = follow_ups + 1, last_contact = ? where id = ? and stage in ('Emailed', 'Replied') and follow_ups = ? and follow_ups < 99", today, id, Integer.parseInt(was));
			}
			case "replied" -> Accounts.update(db, "update prospects set stage = 'Replied', replied_on = ? where id = ? and stage = 'Emailed'", today, id);
			case "closed" -> Accounts.update(db, "update prospects set stage = 'Closed', closed_on = ? where id = ? and stage = 'Replied'", today, id);
			case "remove" -> Accounts.update(db, "delete from prospects where id = ?", id);
			default -> { return false; }
		}
		return true;

	}

	/** The list's filter, carried through a click so the page comes back as it was. */
	private static String shown ( Context ctx ) {

		return query(asked(ctx, "stage"), asked(ctx, "q"));

	}

	/** A filter from the address, "" when missing or not a real stage. */
	private static String asked ( Context ctx, String name ) {

		String value = ctx.queryParam(name) == null ? "" : ctx.queryParam(name).strip();
		return name.equals("stage") && !STAGES.contains(value) ? "" : value;

	}

	private static String query ( String stage, String q ) {

		return stage.isEmpty() && q.isEmpty() ? "" : "?stage=" + URLEncoder.encode(stage, StandardCharsets.UTF_8) + "&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);

	}

	private static String day ( Object date ) { return date == null ? "" : DAY.format(((java.sql.Date) date).toLocalDate()); }

	// ---- one studio ----

	private static Map<String, String> blank () {

		Map<String, String> blank = new HashMap<>(Map.of("stage", "To contact", "follow_ups", "0"));
		FIELDS.forEach(f -> blank.put(f.column(), ""));
		return blank;

	}

	/** The studio in the address, or null after answering 404. */
	private static Map<String, String> find ( DataSource db, Context ctx ) throws SQLException {

		String id = ctx.pathParam("id");
		List<Object[]> found = !id.matches("\\d{1,18}") ? List.of() : OpsPages.rows(db, "select id, name, location, website, contact, email, tools, notes, stage, follow_ups, emailed_on, last_contact, replied_on, closed_on "
			   + "from prospects where id = ?", Long.parseLong(id));
		if ( found.isEmpty() ) {
			ServerMain.notFound(ctx);
			return null;
		}
		Object[] r = found.getFirst();
		Map<String, String> prospect = new HashMap<>();
		List<String> columns = List.of("id", "name", "location", "website", "contact", "email", "tools", "notes", "stage", "follow_ups", "emailed_on", "last_contact", "replied_on", "closed_on");
		for ( int i = 0; i < columns.size(); i++ ) prospect.put(columns.get(i), i >= 10 ? day(r[i]) : String.valueOf(r[i]));
		return prospect;

	}

	private static void edit ( Context ctx, Long id, Map<String, String> p, String problem ) {

		ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
		View view = new View(id == null ? "Add a Studio" : p.get("name"), PANEL);
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		if ( id != null && problem == null ) {
			List<View.Fact> dates = new ArrayList<>();
			for ( String[] d : new String[][]{ { "emailed_on", "First email" }, { "last_contact", "Last contact" }, { "replied_on", "Replied" }, { "closed_on", "Closed" } } )
				if ( !p.get(d[0]).isEmpty() ) dates.add(new View.Fact(d[1], p.get(d[0])));
			if ( !dates.isEmpty() ) view.add(View.Block.facts("Dates", dates, List.of()));
		}
		List<View.Filter> fields = new ArrayList<>();
		for ( Field f : FIELDS ) fields.add(new View.Filter(f.column(), f.label(), p.get(f.column()), null, f.column().equals("notes") ? "notes" : null));
		fields.add(new View.Filter("stage", "Stage", p.get("stage"), STAGES));
		fields.add(new View.Filter("follow_ups", "Follow-ups sent", p.get("follow_ups"), null));
		view.add(View.Block.form(null, null, new View.Inline(PANEL + "/" + (id == null ? "new" : id), fields, id == null ? "Add" : "Save")));
		if ( id != null ) view.add(View.Block.note("Remove", "For a studio added by mistake. If they asked not to be contacted, mark them Not interested instead, so an import can't bring them back.",
			   List.of(View.Action.danger("Remove from the list", PANEL + "/" + id + "/remove", "Remove " + p.get("name") + " from the outreach list? This can't be undone."))));
		Web.render(ctx, view);

	}

	private static void save ( DataSource db, Context ctx, Long id ) throws SQLException {

		Map<String, String> sent = blank();
		for ( String name : List.copyOf(sent.keySet()) ) sent.put(name, ctx.formParam(name) == null ? "" : ctx.formParam(name).strip());
		String problem = sent.get("name").isEmpty() ? "Enter the studio's name." : !STAGES.contains(sent.get("stage")) ? "Choose a stage."
			   : !sent.get("follow_ups").matches("\\d{1,2}") ? "Enter how many follow-ups were sent, from 0 to 99." : null;
		for ( Field f : FIELDS ) if ( problem == null && sent.get(f.column()).length() > f.max() ) problem = "Shorten \"" + f.label() + "\" (up to " + f.max() + " characters).";
		if ( problem == null && Accounts.exists(db, "select 1 from prospects where lower(name) = lower(?) and lower(location) = lower(?) and id <> ?", sent.get("name"), sent.get("location"), id == null ? 0L : id) )
			problem = "A studio with this name and location is already on the list.";
		if ( problem != null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			edit(ctx, id, sent, problem);
			return;
		}
		if ( id == null ) insert(db, List.of(sent));
		else {
			LocalDate today = Core.Utilities.Chronos.today();
			Accounts.update(db, """
				   update prospects set name = ?, location = ?, website = ?, contact = ?, email = ?, tools = ?, notes = ?, follow_ups = ?,
				          replied_on = case when ? = 'Replied' then coalesce(replied_on, ?) else replied_on end,
				          closed_on = case when ? = 'Closed' then coalesce(closed_on, ?) else null end, stage = ? where id = ?""",
				   sent.get("name"), sent.get("location"), sent.get("website"), sent.get("contact"), sent.get("email"), sent.get("tools"), sent.get("notes"), Integer.parseInt(sent.get("follow_ups")),
				   sent.get("stage"), today, sent.get("stage"), today, sent.get("stage"), id);
		}
		ctx.redirect(PANEL);

	}

	/** Adds the ones not on the list yet, all or none; how many were added. */
	private static int insert ( DataSource db, List<Map<String, String>> prospects ) throws SQLException {

		int added = 0;
		try ( Connection c = db.getConnection() ) {
			c.setAutoCommit(false);
			try ( PreparedStatement q = c.prepareStatement("insert into prospects (name, location, website, contact, email, tools, notes, stage, follow_ups) values (?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing") ) {
				for ( Map<String, String> p : prospects ) {
					for ( int i = 0; i < FIELDS.size(); i++ ) q.setString(i + 1, p.get(FIELDS.get(i).column()));
					q.setString(8, p.get("stage"));
					q.setInt(9, Integer.parseInt(p.get("follow_ups")));
					added += q.executeUpdate();
				}
				c.commit();
			} catch ( SQLException e ) {
				c.rollback();
				throw e;
			}
		}
		return added;

	}

	// ---- the sheet ----

	/** Adds the sheet's studios; what happened, in words. */
	private static String bringIn ( DataSource db, Context ctx ) throws Exception {

		byte[] file = Uploads.bytes(ctx.uploadedFile("sheet"));
		List<List<String>> rows = file == null ? List.of() : Csv.parse(new String(file, StandardCharsets.UTF_8));
		List<String> head = rows.isEmpty() ? List.of() : rows.getFirst().stream().map(h -> h.strip().toLowerCase(Locale.ROOT)).toList();
		String problem = !head.contains("studio") || !head.contains("status") ? "That isn't the Outreach sheet as a CSV file: its first row needs the columns Studio and Status."
			   : rows.size() > MAX_ROWS + 1 ? "That file has more than " + MAX_ROWS + " studios. Split it and import the parts." : null;
		if ( problem != null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			return problem;
		}
		List<Map<String, String>> prospects = new ArrayList<>();
		int skipped = 0;
		for ( List<String> row : rows.subList(1, rows.size()) ) {
			Map<String, String> p = blank();
			for ( Field f : FIELDS ) {
				String text = cell(row, head.indexOf(f.sheet()));
				p.put(f.column(), text.length() > f.max() ? text.substring(0, f.max()) : text);
			}
			String status = cell(row, head.indexOf("status"));
			if ( p.get("name").isEmpty() ) continue;
			if ( status.equals("Skip") ) {
				skipped++;
				continue;
			}
			place(p, status);
			prospects.add(p);
		}
		int added = insert(db, prospects);
		return "Added " + added + (added == 1 ? " studio. " : " studios. ") + (prospects.size() - added) + " already on the list, " + skipped + " marked Skip.";

	}

	/** The sheet's status as a stage and a follow-up count; one with no stage of its own (Hold, Find contact, Contact form) goes first in the notes. */
	private static void place ( Map<String, String> p, String status ) {

		switch ( status ) {
			case "Replied", "Closed", "Not interested" -> p.put("stage", status);
			case "Sent", "Follow-up 1 sent", "Follow-up 2 sent" -> {
				p.put("stage", "Emailed");
				p.put("follow_ups", status.equals("Sent") ? "0" : status.substring(10, 11));
			}
			case "To send", "" -> { }
			default -> {
				String notes = status + (p.get("notes").isEmpty() ? "" : ": " + p.get("notes"));
				p.put("notes", notes.length() > 4000 ? notes.substring(0, 4000) : notes);
			}
		}

	}

	private static String cell ( List<String> row, int i ) { return i < 0 || i >= row.size() ? "" : row.get(i).strip(); }

}
