package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Messages between the studio and families, like texting: one conversation per portal account (a parent, or an adult
 * student's own account). Staff with Messages write to whole levels or to one student's family; each account gets its
 * own copy, and its replies stay between it and the studio. A parent is emailed when a message arrives while they have
 * nothing else unread (the email says only that there's a message), and reads and answers in the portal.
 */
final class MessagePages {

	private MessagePages () { }

	private static final String BASE = "/messages", PORTAL = "/parent/messages";
	private static final int MOST = 4000;
	private static final String PAUSED = "Messaging with the studio is paused. Please call the studio.";
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US);

	/** One message as stored, its body opened. */
	record Message( long id, String account, boolean fromStaff, String author, String body, Timestamp sent ) { }

	private static final String MESSAGE = "select id, account, from_staff, author, body, sent from messages where studio_id = {studio}";

	interface Work { String run ( PostgresStore store ) throws Exception; }

	static void register ( Web.Site site ) {

		MessageReports.register(site); // first: /messages/reports isn't an account
		site.get(BASE, MessagePages::inbox);
		site.get(BASE + "/new", MessagePages::compose);
		site.post(BASE + "/levels", ctx -> staff(ctx, store -> {
			List<String> levels = ctx.formParams("levels").stream().filter(Rosters.levelOrder()::contains).distinct().toList();
			String body = body(ctx);
			if ( levels.isEmpty() || body == null ) return refuse(ctx, "Choose at least one level and write a message (up to 4,000 characters).");
			List<String> students = Rosters.activeLevels().entrySet().stream().filter(e -> levels.contains(e.getValue())).map(java.util.Map.Entry::getKey).toList();
			Set<String> to = accountsFor(students);
			long missing = students.stream().filter(s -> accountsFor(List.of(s)).isEmpty()).count();
			send(site, ctx, store, to, body);
			return BASE + "?sent=" + to.size() + "&missing=" + missing;
		}));
		site.post(BASE + "/student", ctx -> staff(ctx, store -> {
			String picked = form(ctx, "student"), student = picked.contains(" · ") ? picked.substring(picked.lastIndexOf(" · ") + 3) : "";
			String body = body(ctx);
			if ( !Rosters.activeLevels().containsKey(student) || body == null ) return refuse(ctx, "Choose one of the studio's active students and write a message (up to 4,000 characters).");
			Set<String> to = accountsFor(List.of(student));
			send(site, ctx, store, to, body);
			return BASE + "?sent=" + to.size() + "&missing=" + (to.isEmpty() ? 1 : 0);
		}));
		site.get(BASE + "/{account}", MessagePages::conversation);
		site.post(BASE + "/{account}", ctx -> staff(ctx, store -> {
			String account = account(ctx);
			if ( account == null ) return null;
			String body = body(ctx);
			if ( body == null ) return refuse(ctx, "Write a reply of up to 4,000 characters.");
			send(site, ctx, store, List.of(account), body);
			return BASE + "/" + account;
		}));

		site.config().routes.get(PORTAL, ParentPages.parentPage(site, false, MessagePages::portal));
		site.config().routes.post(PORTAL, ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			String body = body(ctx);
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( body == null ) {
				ctx.status(400);
				Web.render(ctx, new View("Not sent", PORTAL).add(View.Block.note(null, "Write a message of up to 4,000 characters.", List.of(View.Action.link("Back", PORTAL)))));
				return;
			}
			// shortcut: no rate limit on a signed-in family's own messages; add one if a portal account is ever misused
			String account = ParentPages.signedIn(ctx);
			if ( MessageReports.paused(store, account) != null ) {
				ctx.status(403);
				Web.render(ctx, new View("Not sent", PORTAL).add(View.Block.note(null, PAUSED, List.of(View.Action.link("Back", PORTAL)))));
				return;
			}
			Sql.update(store, "insert into messages (studio_id, account, from_staff, author, body) values ({studio}, ?, false, ?, ?)", account, account, seal(store, body));
			ctx.redirect(PORTAL);
		}));

	}

	// ---- staff ----

	private static void inbox ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			View view = new View("Messages", null);
			String sent = ctx.queryParam("sent"), missing = ctx.queryParam("missing");
			if ( sent != null && sent.matches("\\d{1,6}") && missing != null && missing.matches("\\d{1,6}") ) {
				long n = Long.parseLong(sent), m = Long.parseLong(missing);
				view.add(View.Block.note(null, (n == 1 ? "Sent to 1 family account." : "Sent to " + n + " family accounts.")
					   + (m == 0 ? "" : m == 1 ? " 1 student has no parent account yet, so nobody got it for them." : " " + m + " students have no parent account yet, so nobody got it for them."), List.of()));
			}
			ParentsRegistry parents = ParentPages.parents();
			List<Object[]> rows = new ArrayList<>(Sql.rows(store, """
				   select distinct on (m.account) m.id, m.account, m.from_staff, m.author, m.body, m.sent,
				          exists (select 1 from messages u where u.studio_id = m.studio_id and u.account = m.account and not u.from_staff and u.id > coalesce(r.staff_read, 0))
				   from messages m left join message_reads r on r.studio_id = m.studio_id and r.account = m.account
				   where m.studio_id = {studio} order by m.account, m.id desc"""));
			rows.sort(Comparator.comparing(( Object[] r ) -> !(Boolean) r[6]).thenComparing(r -> -((Number) r[0]).longValue())); // unread first, then newest
			List<View.Row> table = new ArrayList<>();
			for ( Object[] r : rows ) {
				Message last = message(store, r);
				boolean unread = (Boolean) r[6];
				table.add(new View.Row(List.of(new View.Cell(name(parents, last.account()), BASE + "/" + last.account(), unread), View.Cell.of(familyOf(parents, last.account())),
					   View.Cell.of((last.fromStaff() ? "You: " : "") + snippet(last.body())), View.Cell.of(when(last.sent())), View.Cell.of(unread ? "New reply" : "")), List.of()));
			}
			List<View.Action> actions = new ArrayList<>(List.of(View.Action.link("New message", BASE + "/new").asMain()));
			if ( MessageReports.isDirector() ) actions.add(View.Action.link("Reported messages", "/messages/reports"));
			view.add(View.Block.table(null, new View.Table(List.of("Who", "Family of", "Last message", "When", ""), table, "No messages yet. Write to a level or to one family."), actions));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void compose ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<String> choices = new ArrayList<>();
			String chosen = "";
			for ( String s : Rosters.activeLevels().keySet() ) {
				choices.add(students.getDisplay(s) + " · " + s);
				if ( s.equals(ctx.queryParam("student")) ) chosen = choices.getLast();
			}
			choices.sort(String.CASE_INSENSITIVE_ORDER);
			View view = new View("New message", BASE);
			view.add(View.Block.form("To one student's family", "Every parent account linked to the student gets it (or the student's own account, for an adult).",
				   new View.Inline(BASE + "/student", List.of(new View.Filter("student", "Student", chosen, choices), View.Filter.textarea("body", "Message", "")), "Send")));
			view.add(View.Block.form("To whole levels", "Each family gets its own copy, and their replies come back to you one by one, never to the other families.",
				   new View.Inline(BASE + "/levels", List.of(new View.Filter("levels", "Levels", "", Rosters.levelOrder(), "checks"), View.Filter.textarea("body", "Message", "")), "Send to these levels")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void conversation ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			String account = account(ctx);
			if ( account == null ) return null;
			ParentsRegistry parents = ParentPages.parents();
			List<Message> thread = thread(store, account);
			if ( !thread.isEmpty() ) Sql.update(store, "insert into message_reads (studio_id, account, staff_read) values ({studio}, ?, ?) on conflict (studio_id, account) "
				   + "do update set staff_read = greatest(message_reads.staff_read, excluded.staff_read)", account, thread.getLast().id());
			String who = name(parents, account);
			View view = new View(who, BASE);
			String family = familyOf(parents, account);
			view.add(View.Block.facts(null, List.of(new View.Fact(parents.selfOf(account).isEmpty() ? "Family of" : "Student", family.isEmpty() ? "No students linked" : family),
				   new View.Fact("Email", String.valueOf((Object) parents.getFieldValue(account, EMAIL)))), List.of()));
			java.util.Set<Long> reported = MessageReports.reported(store, account);
			view.add(View.Block.thread(thread.stream().map(m -> new View.Bubble(m.fromStaff() ? m.author() : who, when(m.sent()), m.body(), m.fromStaff(),
				   m.fromStaff() ? null : BASE + "/" + account + "/report/" + m.id(), reported.contains(m.id()))).toList(), "No messages yet.",
				   new View.Inline(BASE + "/" + account, List.of(View.Filter.textarea("body", "Reply", "")), "Send")));
			if ( MessageReports.isDirector() ) view.add(MessageReports.pauseCard(store, account));
			Web.render(ctx, view);
			return "";
		});

	}

	/** Each account gets its own copy; one that had read everything is emailed that there's something new. */
	private static void send ( Web.Site site, Context ctx, PostgresStore store, Collection<String> accounts, String body ) throws Exception {

		ParentsRegistry parents = ParentPages.parents();
		String studio = EntityMapper.get(ConfigEntity.class).studioName(), author = Session.adminName();
		for ( String account : accounts ) {
			Long unread = Sql.one(store, "select count(*) from messages where studio_id = {studio} and account = ? and from_staff and id > coalesce((select account_read from message_reads "
				   + "where studio_id = {studio} and account = ?), 0)", account, account);
			Long id = Sql.one(store, "insert into messages (studio_id, account, from_staff, author, body) values ({studio}, ?, true, ?, ?) returning id", account, author, seal(store, body));
			String email = parents.getFieldValue(account, EMAIL);
			if ( unread != null && unread == 0 && Mail.isAddress(email) )
				Mail.queue(store, studio, new Mail.Message(email, null, "New message from " + studio, "Hello,\n\nYou have a new message from " + studio + ". Read it and reply in your account:\n"
					   + site.origin(ctx) + PORTAL + "\n\nPlease reply there rather than to this email.\n"), "message:" + id);
		}
		ServerMain.LOG.info("Messages sent: studio=" + ServerMain.studioKey(ctx) + " accounts=" + accounts.size() + " admin=" + SignedIn.adminID());

	}

	/** Today's count of conversations with a reply nobody on staff has read. */
	static long unreadConversations ( PostgresStore store ) throws Exception {

		Long n = Sql.one(store, "select count(distinct m.account) from messages m left join message_reads r on r.studio_id = m.studio_id and r.account = m.account "
			   + "where m.studio_id = {studio} and not m.from_staff and m.id > coalesce(r.staff_read, 0)");
		return n == null ? 0 : n;

	}

	// ---- the portal ----

	private static void portal ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String account = ParentPages.signedIn(ctx), studio = EntityMapper.get(ConfigEntity.class).studioName();
		List<Message> thread = thread(store, account);
		if ( !thread.isEmpty() ) Sql.update(store, "insert into message_reads (studio_id, account, account_read) values ({studio}, ?, ?) on conflict (studio_id, account) "
			   + "do update set account_read = greatest(message_reads.account_read, excluded.account_read)", account, thread.getLast().id());
		View view = new View("Messages", null);
		java.util.Set<Long> reported = MessageReports.reported(store, account);
		boolean paused = MessageReports.paused(store, account) != null;
		List<View.Bubble> bubbles = thread.stream().map(m -> new View.Bubble(m.fromStaff() ? studio : "You", when(m.sent()), m.body(), !m.fromStaff(),
			   m.fromStaff() ? PORTAL + "/report/" + m.id() : null, reported.contains(m.id()))).toList();
		view.add(View.Block.thread(bubbles, paused ? PAUSED : "No messages yet. Write to " + studio + " below; the staff will answer here.",
			   paused ? null : new View.Inline(PORTAL, List.of(View.Filter.textarea("body", thread.isEmpty() ? "Message" : "Reply", "")), "Send")));
		if ( paused && !thread.isEmpty() ) view.add(View.Block.note(null, PAUSED, List.of()));
		Web.render(ctx, view);

	}

	/** Messages from the studio this account hasn't seen yet. */
	static long unreadFor ( PostgresStore store, String account ) throws Exception {

		Long n = Sql.one(store, "select count(*) from messages where studio_id = {studio} and account = ? and from_staff and id > coalesce((select account_read from message_reads "
			   + "where studio_id = {studio} and account = ?), 0)", account, account);
		return n == null ? 0 : n;

	}

	// ---- shared ----

	/** Every conversation, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("account,from,author,sent,message\n");
		for ( Object[] r : Sql.rows(store, MESSAGE + " order by account, id") ) {
			Message m = message(store, r);
			csv.append(String.join(",", java.util.stream.Stream.of(m.account(), m.fromStaff() ? "studio" : "account", m.author(), m.sent().toInstant().toString(), m.body()).map(Rosters::cell).toList())).append('\n');
		}
		return csv.toString();

	}

	/** The active portal accounts linked to any of these students (parents, or an adult's own account). */
	static Set<String> accountsFor ( Collection<String> students ) {

		ParentsRegistry parents = ParentPages.parents();
		Set<String> to = new LinkedHashSet<>();
		for ( String id : parents.getOrderedIDs() )
			if ( parents.isActive(id) && parents.children(id).stream().anyMatch(students::contains) ) to.add(id);
		return to;

	}

	private static List<Message> thread ( PostgresStore store, String account ) throws Exception {

		List<Message> thread = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, MESSAGE + " and account = ? order by id", account) ) thread.add(message(store, r));
		return thread;

	}

	private static Message message ( PostgresStore store, Object[] r ) {

		return new Message(((Number) r[0]).longValue(), (String) r[1], (Boolean) r[2], (String) r[3], new String(store.open((byte[]) r[4], "message"), StandardCharsets.UTF_8), (Timestamp) r[5]);

	}

	private static byte[] seal ( PostgresStore store, String body ) { return store.seal(body.getBytes(StandardCharsets.UTF_8), "message"); }

	private static void staff ( Context ctx, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_MESSAGES) ) return;
		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	/** The conversation's account from the path: one of the studio's portal accounts, or null (404). */
	private static String account ( Context ctx ) {

		String id = ctx.pathParam("account");
		return id.matches("PARENT-\\d{1,9}") && ParentPages.parents().getOrderedIDs().contains(id) ? id : null;

	}

	/** The message typed, line endings made plain; null when empty or too long. */
	private static String body ( Context ctx ) {

		String body = form(ctx, "body").replace("\r\n", "\n");
		return body.isEmpty() || body.length() > MOST ? null : body;

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static String refuse ( Context ctx, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not sent", BASE + "/new").add(View.Block.note(null, why, List.of(View.Action.link("Back", BASE + "/new")))));
		return "";

	}

	private static String name ( ParentsRegistry parents, String account ) { return parents.getOrderedIDs().contains(account) ? parents.name(account) : "A removed account"; }

	/** The students an account is linked to, by name. */
	private static String familyOf ( ParentsRegistry parents, String account ) {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		return String.join(", ", parents.children(account).stream().filter(students.getOrderedIDs()::contains).map(students::getDisplay).toList());

	}

	private static String snippet ( String body ) {

		String line = body.replaceAll("\\s+", " ").strip();
		return line.length() > 80 ? line.substring(0, 79) + "…" : line;

	}

	private static String when ( Timestamp sent ) { return sent.toInstant().atZone(Core.Utilities.Chronos.zone()).format(WHEN); }

}
