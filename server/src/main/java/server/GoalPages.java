package server;

import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * Goals: a number to reach by a date (active students, income, students who came back, trials who joined, class fill,
 * tickets for a show). The director (top role) sets and removes them; everyone whose role covers the number's area sees
 * them, with a progress bar and whether it's on pace, here, on Today and in the weekly email.
 */
final class GoalPages {

	private GoalPages () { }

	private static final String BASE = "/goals";

	/** A goal with where it stands now (null: nothing to measure yet). */
	record Goal( long id, Metrics.Kind kind, String production, double target, double start, LocalDate starts, LocalDate ends, Double now ) {

		String name () { return kind.key().equals("tickets") ? kind.label() + " for " + production : kind.label(); }

		/** The share of the way from where it started to the target, 0 to 1. */
		double progress () {

			if ( now == null ) return 0;
			if ( target == start ) return now >= target ? 1 : 0;
			return Math.max(0, Math.min(1, (now - start) / (target - start)));

		}

		/** "On pace", "Behind", "Reached" or "Missed": progress against the share of time gone. */
		String pace ( LocalDate today ) {

			if ( progress() >= 1 ) return "Reached";
			if ( today.isAfter(ends) ) return "Missed";
			double gone = (double) ChronoUnit.DAYS.between(starts, today) / ChronoUnit.DAYS.between(starts, ends);
			return progress() + 1e-9 >= gone ? "On pace" : "Behind";

		}

		String show ( double v ) { return Charts.format(kind.unit(), v); }

	}

	/** The goals the signed-in admin may see, newest end date last, measured now. */
	static List<Goal> visible ( PostgresStore store, LocalDate today ) throws Exception {

		return all(store, today).stream().filter(g -> Session.allows(g.kind().permission())).toList();

	}

	/** Every goal, measured now (for the director's weekly email). */
	static List<Goal> all ( PostgresStore store, LocalDate today ) throws Exception {

		List<Goal> goals = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, kind, production, target, start_value, starts, ends from goals where studio_id = {studio} order by ends, id") ) {
			Metrics.Kind kind = Metrics.Kind.of((String) r[1]);
			if ( kind == null ) continue;
			goals.add(new Goal(((Number) r[0]).longValue(), kind, (String) r[2], ((BigDecimal) r[3]).doubleValue(), ((BigDecimal) r[4]).doubleValue(),
				   ((java.sql.Date) r[5]).toLocalDate(), ((java.sql.Date) r[6]).toLocalDate(), Metrics.now(store, kind.key(), (String) r[2], today)));
		}
		return goals;

	}

	/** The goals as a table; with actions, the director's Remove on each. */
	static View.Block table ( List<Goal> goals, LocalDate today, boolean actions ) {

		List<View.Row> rows = new ArrayList<>();
		for ( Goal g : goals )
			rows.add(new View.Row(List.of(View.Cell.of(g.name()), View.Cell.meter(Math.round(g.progress() * 100) + "%", g.progress()),
				   View.Cell.of(g.now() == null ? "Nothing yet" : g.show(g.now())), View.Cell.of(g.show(g.target())), View.Cell.of(g.ends().format(StudentPages.DAY)),
				   new View.Cell(g.pace(today), null, g.pace(today).equals("Behind") || g.pace(today).equals("Missed"))),
				   actions ? List.of(View.Action.danger("Remove", BASE + "/" + g.id() + "/remove", "Remove this goal?")) : List.of()));
		return View.Block.table("Goals", new View.Table(List.of("Goal", "Progress", "Now", "Target", "By", "Pace"), rows, "No goals yet."),
			   actions ? List.of() : List.of(View.Action.link("All goals", BASE)));

	}

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			LocalDate today = Core.Utilities.Chronos.today();
			boolean director = Session.allows(TOP_ROLE);
			View view = new View("Goals", "/").add(table(visible(store, today), today, director));
			if ( director ) view.add(form(store));
			else view.add(View.Block.note(null, "The director sets goals. You see the ones your role covers.", List.of()));
			Web.render(ctx, view);
		});
		site.post(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null || !Web.allowed(ctx, TOP_ROLE) ) return;
			String refused = add(store, ctx);
			if ( refused == null ) ctx.redirect(BASE);
			else {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				Web.render(ctx, new View("Goal not saved", BASE).add(View.Block.note(null, refused, List.of(View.Action.link("Back", BASE)))));
			}
		});
		site.post(BASE + "/{id}/remove", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null || !Web.allowed(ctx, TOP_ROLE) ) return;
			if ( ctx.pathParam("id").matches("\\d{1,18}") ) Sql.update(store, "delete from goals where studio_id = {studio} and id = ?", Long.parseLong(ctx.pathParam("id")));
			ctx.redirect(BASE);
		});

	}

	private static PostgresStore store ( Context ctx ) {

		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Goals", "/").add(View.Block.note(null, "Goals need the PointeHQ service.", List.of())));
		return store;

	}

	private static View.Block form ( PostgresStore store ) throws Exception {

		List<String> kinds = new ArrayList<>(), shows = new ArrayList<>(List.of(""));
		Metrics.KINDS.forEach(k -> kinds.add(k.label()));
		for ( Object[] r : Sql.rows(store, "select production from ticket_events where studio_id = {studio} order by production") ) if ( !shows.contains((String) r[0]) ) shows.add((String) r[0]);
		return View.Block.form("Set a goal", "Money in dollars, percents as a number (75 for 75%). Progress counts from where the number stands today.",
			   new View.Inline(BASE, List.of(new View.Filter("kind", "Number", kinds.getFirst(), kinds), new View.Filter("production", "Show (for tickets)", "", shows),
				   new View.Filter("target", "Target", "", null), new View.Filter("ends", "By", "", null, "date")), "Set goal"));

	}

	/** Saves the goal from the form; returns why it was refused, or null. */
	private static String add ( PostgresStore store, Context ctx ) throws Exception {

		Metrics.Kind kind = Metrics.KINDS.stream().filter(k -> k.label().equals(ctx.formParam("kind"))).findFirst().orElse(null);
		if ( kind == null ) return "Pick which number the goal is for.";
		String production = null;
		if ( kind.key().equals("tickets") ) {
			production = ctx.formParam("production");
			if ( production == null || Sql.one(store, "select count(*) from ticket_events where studio_id = {studio} and production = ?", production) == 0 ) return "Pick the show the tickets are for.";
		}
		String sent = ctx.formParam("target") == null ? "" : ctx.formParam("target").strip().replace(",", "").replace("$", "").replace("%", "");
		double target;
		try {
			target = kind.unit().equals("money") ? Ledger.cents(sent) : Double.parseDouble(sent);
		} catch ( RuntimeException e ) {
			return "Type the target as a number.";
		}
		if ( !(target > 0) || target > 1e12 || kind.unit().equals("percent") && target > 100 ) return kind.unit().equals("percent") ? "A percent target is between 0 and 100." : "The target must be more than zero.";
		LocalDate today = Core.Utilities.Chronos.today(), ends;
		try {
			ends = LocalDate.parse(ctx.formParam("ends") == null ? "" : ctx.formParam("ends"));
		} catch ( RuntimeException e ) {
			return "Pick the date the goal is for.";
		}
		if ( !ends.isAfter(today) || ends.isAfter(today.plusYears(3)) ) return "Pick a date after today and within three years.";
		Double now = Metrics.now(store, kind.key(), production, today);
		if ( now != null && target <= now ) return "It's already at " + Charts.format(kind.unit(), now) + ". Pick a higher target.";
		Sql.update(store, "insert into goals (studio_id, kind, production, target, start_value, starts, ends) values ({studio}, ?, ?, ?, ?, ?, ?)",
			   kind.key(), production, BigDecimal.valueOf(target), BigDecimal.valueOf(now == null ? 0 : now), java.sql.Date.valueOf(today), java.sql.Date.valueOf(ends));
		return null;

	}

}
