package server;

import io.javalin.http.Context;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * Terms: the studio's own periods (a name and dates), set in Settings by Admins & Settings. Strikes reset each term and
 * report cards are written per term. Copying the schedule into a new season can create the matching term.
 */
final class Terms {

	private Terms () { }

	private static final String PAGE = "/settings/terms";

	record Term( long id, String name, LocalDate first, LocalDate last ) {

		String dates () { return first.format(StudentPages.DAY) + " – " + last.format(StudentPages.DAY); }

		boolean has ( LocalDate day ) { return !day.isBefore(first) && !day.isAfter(last); }

	}

	static void register ( Web.Site site ) {

		site.get(PAGE, ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = new ArrayList<>();
			for ( Term t : all(store) )
				rows.add(new View.Row(List.of(View.Cell.of(t.name()), View.Cell.of(t.dates()), View.Cell.of(t.has(Core.Utilities.Chronos.today()) ? "Now" : "")),
					   List.of(View.Action.link("Edit", PAGE + "/" + t.id()), View.Action.danger("Delete", PAGE + "/" + t.id() + "/delete", "Delete " + t.name() + "? Strikes and report cards keep their dates; they're just no longer grouped under it."))));
			Web.render(ctx, new View("Terms", "/settings")
				   .add(View.Block.table(null, new View.Table(List.of("Term", "Dates", ""), rows, "No terms yet."), List.of()))
				   .add(View.Block.form("Add a term", "Strikes reset when a new term starts, and report cards are written for each term. Dates as MM/DD/YYYY; terms can't overlap.",
					   new View.Inline(PAGE, List.of(new View.Filter("name", "Name", "", null), new View.Filter("first", "First day", "", null), new View.Filter("last", "Last day", "", null)), "Add term"))));
		});
		site.post(PAGE, ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			String problem = store == null ? "Terms need the studio's database." : add(store, form(ctx, "name"), StudentPages.date(form(ctx, "first"), null), StudentPages.date(form(ctx, "last"), null));
			if ( problem == null ) ctx.redirect(PAGE);
			else {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", PAGE).add(View.Block.note(null, problem, List.of(View.Action.link("Back", PAGE)))));
			}
		});
		site.get(PAGE + "/{t}", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			Term t = store == null ? null : byId(store, ctx.pathParam("t"));
			if ( t == null ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Edit " + t.name(), PAGE).add(View.Block.form(null, "Strikes and report cards follow the new dates.", new View.Inline(PAGE + "/" + t.id(),
				   List.of(new View.Filter("name", "Name", t.name(), null), new View.Filter("first", "First day", t.first().format(StudentPages.DAY), null),
					   new View.Filter("last", "Last day", t.last().format(StudentPages.DAY), null)), "Save"))));
		});
		site.post(PAGE + "/{t}", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			Term t = store == null ? null : byId(store, ctx.pathParam("t"));
			if ( t == null ) {
				Web.notFound(ctx);
				return;
			}
			String problem = save(store, t.id(), form(ctx, "name"), StudentPages.date(form(ctx, "first"), null), StudentPages.date(form(ctx, "last"), null));
			if ( problem == null ) ctx.redirect(PAGE);
			else {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", PAGE + "/" + t.id()).add(View.Block.note(null, problem, List.of(View.Action.link("Back", PAGE + "/" + t.id())))));
			}
		});
		site.post(PAGE + "/{t}/delete", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			String t = ctx.pathParam("t");
			if ( store == null || !t.matches("\\d{1,18}") ) {
				Web.notFound(ctx);
				return;
			}
			Sql.update(store, "delete from terms where studio_id = {studio} and id = ?", Long.parseLong(t));
			ctx.redirect(PAGE);
		});

	}

	/** Adds a term; the problem to show, or null when added. */
	static String add ( PostgresStore store, String name, LocalDate first, LocalDate last ) throws Exception { return save(store, null, name, first, last); }

	/** Adds a term (id null) or changes one; the problem to show, or null when saved. */
	private static String save ( PostgresStore store, Long id, String name, LocalDate first, LocalDate last ) throws Exception {

		if ( name.isEmpty() || name.length() > 60 || first == null || last == null || last.isBefore(first) || ChronoUnit.DAYS.between(first, last) > 400 )
			return "A term needs a name (up to 60 characters) and its first and last days (MM/DD/YYYY, at most about a year apart).";
		for ( Term t : all(store) ) {
			if ( id != null && t.id() == id ) continue;
			if ( t.name().equalsIgnoreCase(name) ) return "There's already a term called " + t.name() + ".";
			if ( !last.isBefore(t.first()) && !first.isAfter(t.last()) ) return "Those dates overlap " + t.name() + " (" + t.dates() + ").";
		}
		if ( id == null ) Sql.update(store, "insert into terms (studio_id, name, first_day, last_day) values ({studio}, ?, ?, ?)", name, java.sql.Date.valueOf(first), java.sql.Date.valueOf(last));
		else Sql.update(store, "update terms set name = ?, first_day = ?, last_day = ? where studio_id = {studio} and id = ?", name, java.sql.Date.valueOf(first), java.sql.Date.valueOf(last), id);
		return null;

	}

	static List<Term> all ( PostgresStore store ) throws Exception {

		List<Term> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, first_day, last_day from terms where studio_id = {studio} order by first_day") )
			list.add(new Term(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), ((java.sql.Date) r[3]).toLocalDate()));
		return list;

	}

	/** The term a day falls in, or null between terms (or with none set). */
	static Term at ( PostgresStore store, LocalDate day ) throws Exception {

		return all(store).stream().filter(t -> t.has(day)).findFirst().orElse(null);

	}

	static Term byId ( PostgresStore store, String id ) throws Exception {

		return id == null ? null : all(store).stream().filter(t -> String.valueOf(t.id()).equals(id)).findFirst().orElse(null);

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

}
