package server;

import io.javalin.http.Context;

import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * Deleting or archiving the database-backed events: a ticketed show (Productions), a summer intensive and a show
 * audition (Auditions & Company). With nothing hanging off it (no orders, applications or sign-ups) it's deleted; once
 * money or people are attached it's archived instead: closed and off its list, kept under Archived with everything.
 * Also editing a ticket type's name and price.
 */
final class Archives {

	private Archives () { }

	/** One kind: where it lives, its permission, how to count what hangs off it, and how to delete it. */
	record Kind( String base, Core.Utilities.EntityField permission, String table, String usedSql, String deleteSql, String closeColumn ) { }

	static final Kind TICKETS = new Kind("/tickets", PERM_PRODUCTIONS, "ticket_events",
		   "select count(*) from ticket_orders where studio_id = {studio} and event_id = ?", "delete from ticket_events where studio_id = {studio} and id = ?", "open");
	static final Kind INTENSIVES = new Kind("/intensives", PERM_AUDITIONS, "intensives", // its audition holds the applicants; deleting that deletes the intensive with it
		   "select count(*) from auditioners where studio_id = {studio} and audition_id = (select audition_id from intensives where studio_id = {studio} and id = ?)",
		   "delete from show_auditions where studio_id = {studio} and id = (select audition_id from intensives where studio_id = {studio} and id = ?)", "open");
	static final Kind AUDITIONS = new Kind("/auditions/shows", PERM_AUDITIONS, "show_auditions",
		   "select count(*) from auditioners where studio_id = {studio} and audition_id = ?", "delete from show_auditions where studio_id = {studio} and id = ?", "open");

	static void register ( Web.Site site ) {

		for ( Kind k : List.of(TICKETS, INTENSIVES, AUDITIONS) ) {
			site.post(k.base() + "/{x}/delete", ctx -> act(ctx, k, false));
			site.post(k.base() + "/{x}/archive", ctx -> act(ctx, k, true));
			site.post(k.base() + "/{x}/unarchive", ctx -> {
				if ( !Web.allowed(ctx, k.permission()) ) return;
				PostgresStore store = Uploads.store();
				Long id = id(ctx, store, k);
				if ( id == null ) return;
				Sql.update(store, "update " + k.table() + " set archived = false where studio_id = {studio} and id = ?", id);
				ctx.redirect(k.base() + "/" + id);
			});
		}

		site.get("/tickets/{e}/types/{t}", ctx -> {
			if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
			PostgresStore store = Uploads.store();
			List<Object[]> t = type(ctx, store);
			if ( t == null ) return;
			Web.render(ctx, new View("Edit ticket type", "/tickets/" + ctx.pathParam("e")).add(View.Block.form(null, "Tickets already sold keep what they were sold as.",
				   new View.Inline("/tickets/" + ctx.pathParam("e") + "/types/" + ctx.pathParam("t"), List.of(new View.Filter("name", "Name", (String) t.getFirst()[0], null),
					   new View.Filter("price", "Price (" + Zones.symbol() + ")", Payments.dollars(((Number) t.getFirst()[1]).longValue()), null)), "Save"))));
		});
		site.post("/tickets/{e}/types/{t}", ctx -> {
			if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
			PostgresStore store = Uploads.store();
			List<Object[]> t = type(ctx, store);
			if ( t == null ) return;
			String name = ctx.formParam("name") == null ? "" : ctx.formParam("name").strip(), price = ctx.formParam("price") == null ? "" : ctx.formParam("price").strip();
			if ( name.isEmpty() || name.length() > 40 || !price.matches("\\d{1,6}(\\.\\d{1,2})?") ) {
				refuse(ctx, "/tickets/" + ctx.pathParam("e"), "A ticket type needs a name (up to 40 characters) and a price in dollars ($0 for free).");
				return;
			}
			Sql.update(store, "update ticket_types set name = ?, price = ? where studio_id = {studio} and id = ?", name, Math.round(Double.parseDouble(price) * 100), Long.parseLong(ctx.pathParam("t")));
			ctx.redirect("/tickets/" + ctx.pathParam("e"));
		});

	}

	/** The card for the bottom of an event's page: Delete while nothing hangs off it, Archive after; Restore once archived. */
	static View.Block card ( PostgresStore store, Kind k, long id, String what ) throws Exception {

		Long used = Sql.one(store, k.usedSql(), id);
		Long archived = Sql.one(store, "select count(*) from " + k.table() + " where studio_id = {studio} and id = ? and archived", id);
		if ( archived != null && archived > 0 ) return View.Block.note("Archived", "This " + what + " is archived: closed and off the list, with everything kept.",
			   List.of(View.Action.post("Restore to the list", k.base() + "/" + id + "/unarchive")));
		return View.Block.note("Delete or archive", null, used == null || used == 0
			   ? List.of(View.Action.danger("Delete", k.base() + "/" + id + "/delete", "Delete this " + what + "? Nothing has been sold or applied for, so nothing else changes."))
			   : List.of(View.Action.danger("Archive", k.base() + "/" + id + "/archive", "Archive this " + what + "? It closes and leaves the list; its orders, payments and people are kept.")));

	}

	/** The list's toggle: "Archived" or back to the current ones. */
	static View.Action toggle ( Context ctx, String base ) { return archived(ctx) ? View.Action.link("Current", base) : View.Action.link("Archived", base + "?archived=1"); }

	static boolean archived ( Context ctx ) { return "1".equals(ctx.queryParam("archived")); }

	private static void act ( Context ctx, Kind k, boolean archive ) throws Exception {

		if ( !Web.allowed(ctx, k.permission()) ) return;
		PostgresStore store = Uploads.store();
		Long id = id(ctx, store, k);
		if ( id == null ) return;
		if ( archive ) Sql.update(store, "update " + k.table() + " set archived = true, " + k.closeColumn() + " = false where studio_id = {studio} and id = ?", id);
		else {
			Long used = Sql.one(store, k.usedSql(), id);
			if ( used != null && used > 0 ) {
				refuse(ctx, k.base() + "/" + id, "People have bought or applied, so it can't be deleted. Archive it instead: everything is kept.");
				return;
			}
			Sql.update(store, k.deleteSql(), id);
		}
		ServerMain.LOG.info((archive ? "Archived: " : "Deleted: ") + k.table() + " " + id + " studio=" + ServerMain.studioKey(ctx));
		ctx.redirect(k.base());

	}

	private static Long id ( Context ctx, PostgresStore store, Kind k ) throws Exception {

		String x = ctx.pathParam("x");
		Long found = store == null || !x.matches("\\d{1,18}") ? null : Sql.one(store, "select id from " + k.table() + " where studio_id = {studio} and id = ?", Long.parseLong(x));
		if ( found == null ) Web.notFound(ctx);
		return found;

	}

	private static List<Object[]> type ( Context ctx, PostgresStore store ) throws Exception {

		String e = ctx.pathParam("e"), t = ctx.pathParam("t");
		List<Object[]> rows = store == null || !e.matches("\\d{1,18}") || !t.matches("\\d{1,18}") ? List.of()
			   : Sql.rows(store, "select name, price from ticket_types where studio_id = {studio} and event_id = ? and id = ?", Long.parseLong(e), Long.parseLong(t));
		if ( rows.isEmpty() ) {
			Web.notFound(ctx);
			return null;
		}
		return rows;

	}

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not changed", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

}
