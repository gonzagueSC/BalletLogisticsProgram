package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Reporting messages: a family reports a staff message in their conversation, and staff with Messages report a family's
 * message. Reports go to the director (the top role), never to whoever wrote the message; the message stays visible,
 * marked reported, and the director marks each report reviewed with a note. The director can pause one account's
 * messaging (with a reason): the family then sees that messaging is paused and can't send until it's resumed.
 */
final class MessageReports {

	private MessageReports () { }

	private static final String REPORTS = "/messages/reports";
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US);

	static void register ( Web.Site site ) {

		site.get(REPORTS, ctx -> director(ctx, store -> {
			List<View.Row> open = new ArrayList<>(), done = new ArrayList<>();
			for ( Object[] r : Sql.rows(store, "select r.id, m.account, m.from_staff, m.author, m.body, r.reported_by, r.by_staff, r.reason, r.created, r.reviewed_by, r.review_note from message_reports r "
				   + "join messages m on m.id = r.message_id where r.studio_id = {studio} and (r.reviewed_at is null or r.reviewed_at > now() - interval '30 days') order by r.created desc") ) {
				String account = (String) r[1], text = new String(store.open((byte[]) r[4], "message"), StandardCharsets.UTF_8), reason = new String(store.open((byte[]) r[7], "message-report"), StandardCharsets.UTF_8);
				String wrote = (Boolean) r[2] ? (String) r[3] : name(account), by = (Boolean) r[6] ? EntityMapper.get(AdminRegistry.class).getFieldValue((String) r[5], USERNAME) : name((String) r[5]);
				List<View.Cell> cells = List.of(View.Cell.of(when((Timestamp) r[8])), View.Cell.link(name(account), "/messages/" + account), View.Cell.of(wrote + ": " + text), View.Cell.of(reason), View.Cell.of(String.valueOf(by)));
				if ( r[9] == null ) open.add(new View.Row(cells, List.of(View.Action.link("Review", REPORTS + "/" + r[0]))));
				else done.add(new View.Row(List.of(cells.get(0), cells.get(1), cells.get(2), View.Cell.of(r[9] + ": " + r[10])), List.of()));
			}
			Web.render(ctx, new View("Reported messages", "/messages")
				   .add(View.Block.table("Waiting for review", new View.Table(List.of("Reported", "Conversation", "Message", "Reason", "Reported by"), open, "No reports waiting."), List.of()))
				   .add(View.Block.table("Reviewed in the last 30 days", new View.Table(List.of("Reported", "Conversation", "Message", "Review"), done, "None."), List.of())));
			return "";
		}));
		site.get(REPORTS + "/{r}", ctx -> director(ctx, store -> {
			if ( !ctx.pathParam("r").matches("\\d{1,18}") || Sql.one(store, "select count(*) from message_reports where studio_id = {studio} and id = ? and reviewed_at is null", Long.parseLong(ctx.pathParam("r"))) == 0 ) return null;
			Web.render(ctx, new View("Review a report", REPORTS).add(View.Block.form(null, "What you did or decided, for the record (the message stays in the conversation).",
				   new View.Inline(REPORTS + "/" + ctx.pathParam("r"), List.of(new View.Filter("note", "Review note", "", null)), "Mark reviewed"))));
			return "";
		}));
		site.post(REPORTS + "/{r}", ctx -> director(ctx, store -> {
			String note = form(ctx, "note");
			if ( !ctx.pathParam("r").matches("\\d{1,18}") ) return null;
			if ( note.isEmpty() || note.length() > 300 ) return refuse(ctx, REPORTS + "/" + ctx.pathParam("r"), "Write a review note of up to 300 characters.");
			Sql.update(store, "update message_reports set reviewed_at = now(), reviewed_by = ?, review_note = ? where studio_id = {studio} and id = ? and reviewed_at is null", Session.adminName(), note, Long.parseLong(ctx.pathParam("r")));
			return REPORTS;
		}));
		site.get("/messages/{account}/report/{m}", ctx -> staffReport(ctx, null));
		site.post("/messages/{account}/report/{m}", ctx -> staffReport(ctx, form(ctx, "reason")));
		site.post("/messages/{account}/pause", ctx -> director(ctx, store -> {
			String account = account(ctx), reason = form(ctx, "reason");
			if ( account == null ) return null;
			if ( reason.isEmpty() || reason.length() > 300 ) return refuse(ctx, "/messages/" + account, "Say why messaging is paused (up to 300 characters); the family doesn't see the reason.");
			Sql.update(store, "insert into message_pauses (studio_id, account, reason, paused_by) values ({studio}, ?, ?, ?) on conflict (studio_id, account) do update set reason = excluded.reason, paused_by = excluded.paused_by, paused_at = now()",
				   account, reason, Session.adminName());
			return "/messages/" + account;
		}));
		site.post("/messages/{account}/resume", ctx -> director(ctx, store -> {
			String account = account(ctx);
			if ( account == null ) return null;
			Sql.update(store, "delete from message_pauses where studio_id = {studio} and account = ?", account);
			return "/messages/" + account;
		}));

		site.config().routes.get("/parent/messages/report/{m}", ParentPages.parentPage(site, false, ctx -> familyReport(ctx, null)));
		site.config().routes.post("/parent/messages/report/{m}", ParentPages.parentPage(site, true, ctx -> familyReport(ctx, form(ctx, "reason"))));

	}

	/** The top role: reads reports and pauses messaging. */
	static boolean isDirector () {

		String role = SignedIn.adminID() == null ? null : EntityMapper.get(AdminRegistry.class).roleOf(SignedIn.adminID());
		return role != null && EntityMapper.get(AdminRolesRegistry.class).isTopRole(role);

	}

	/** Messages in the account's conversation that someone reported. */
	static Set<Long> reported ( PostgresStore store, String account ) throws Exception {

		Set<Long> ids = new HashSet<>();
		for ( Object[] r : Sql.rows(store, "select r.message_id from message_reports r join messages m on m.id = r.message_id where r.studio_id = {studio} and m.account = ?", account) )
			ids.add(((Number) r[0]).longValue());
		return ids;

	}

	/** Why the account's messaging is paused, or null when it isn't. */
	static String paused ( PostgresStore store, String account ) throws Exception {

		List<Object[]> rows = Sql.rows(store, "select reason from message_pauses where studio_id = {studio} and account = ?", account);
		return rows.isEmpty() ? null : (String) rows.getFirst()[0];

	}

	/** Reports waiting for the director, for Today. */
	static long waiting ( PostgresStore store ) throws Exception {

		Long n = Sql.one(store, "select count(*) from message_reports where studio_id = {studio} and reviewed_at is null");
		return n == null ? 0 : n;

	}

	/** The director's card on a conversation: pause or resume this account's messaging. */
	static View.Block pauseCard ( PostgresStore store, String account ) throws Exception {

		String reason = paused(store, account);
		return reason != null ? View.Block.note("Messaging paused", "The family can read but not send. Reason (staff only): " + reason, List.of(View.Action.post("Resume messaging", "/messages/" + account + "/resume")))
			   : View.Block.form("Pause messaging", "For abuse or harassment: the family can still read messages but can't send any until you resume. They see only that it's paused.",
			   new View.Inline("/messages/" + account + "/pause", List.of(new View.Filter("reason", "Reason (staff only)", "", null)), "Pause"));

	}

	/** Staff report a family's message (in the account's conversation, not one from staff). */
	private static void staffReport ( Context ctx, String reason ) throws Exception {

		if ( !Web.allowed(ctx, PERM_MESSAGES) ) return;
		PostgresStore store = Uploads.store();
		String account = account(ctx);
		Long message = store == null || account == null ? null : message(store, ctx.pathParam("m"), account, false);
		if ( message == null ) {
			Web.notFound(ctx);
			return;
		}
		report(ctx, store, message, reason, SignedIn.adminID(), true, "/messages/" + account, "/messages/" + account + "/report/" + message);

	}

	/** A family reports a staff message in its own conversation. */
	private static void familyReport ( Context ctx, String reason ) throws Exception {

		PostgresStore store = Uploads.store();
		String account = ParentPages.signedIn(ctx);
		Long message = store == null ? null : message(store, ctx.pathParam("m"), account, true);
		if ( message == null ) {
			Web.notFound(ctx);
			return;
		}
		report(ctx, store, message, reason, account, false, "/parent/messages", "/parent/messages/report/" + message);

	}

	/** Shows the form (reason null) or saves the report, then back to the conversation. */
	private static void report ( Context ctx, PostgresStore store, long message, String reason, String by, boolean staff, String back, String self ) throws Exception {

		if ( reason == null ) {
			Web.render(ctx, new View("Report a message", back).add(View.Block.form(null, "Your report goes to the studio's director, not to whoever wrote it. The message stays in the conversation, marked reported.",
				   new View.Inline(self, List.of(View.Filter.textarea("reason", "What's wrong with it", "")), "Report"))));
			return;
		}
		if ( reason.isEmpty() || reason.length() > 1000 ) {
			ctx.status(400);
			Web.render(ctx, new View("Not reported", self).add(View.Block.note(null, "Say what's wrong with the message (up to 1,000 characters).", List.of(View.Action.link("Back", self)))));
			return;
		}
		if ( Sql.one(store, "select count(*) from message_reports where studio_id = {studio} and message_id = ? and reported_by = ?", message, by) == 0 )
			Sql.update(store, "insert into message_reports (studio_id, message_id, reported_by, by_staff, reason) values ({studio}, ?, ?, ?, ?)", message, by, staff, store.seal(reason.getBytes(StandardCharsets.UTF_8), "message-report"));
		ServerMain.LOG.info("Message reported: studio=" + ServerMain.studioKey(ctx) + " message=" + message + " by_staff=" + staff);
		ctx.redirect(back);

	}

	/** The message's ID when it's in the account's conversation and written by staff (fromStaff) or by the family; else null. */
	private static Long message ( PostgresStore store, String id, String account, boolean fromStaff ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		return Sql.one(store, "select id from messages where studio_id = {studio} and id = ? and account = ? and from_staff = ?", Long.parseLong(id), account, fromStaff);

	}

	interface Work { String run ( PostgresStore store ) throws Exception; }

	private static void director ( Context ctx, Work work ) throws Exception {

		if ( !isDirector() ) {
			Web.allowed(ctx, TOP_ROLE);
			return;
		}
		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String account ( Context ctx ) {

		String id = ctx.pathParam("account");
		return id.matches("PARENT-\\d{1,9}") && ParentPages.parents().getOrderedIDs().contains(id) ? id : null;

	}

	private static String name ( String account ) { return ParentPages.parents().getOrderedIDs().contains(account) ? ParentPages.parents().name(account) : account; }

	private static String when ( Timestamp t ) { return t.toInstant().atZone(Core.Utilities.Chronos.zone()).format(WHEN); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

}
