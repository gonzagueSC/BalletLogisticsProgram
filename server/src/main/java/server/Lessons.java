package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import Reports.PdfSchedule;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Private lessons. A family, or an adult student, requests one any time from the portal: up to three of its dancers
 * (siblings share it; the teacher's rate covers the whole lesson), a teacher or any teacher, a length, a time, the
 * campuses they can reach, and weekly until a date if they want a series. They're warned, not stopped, when the teacher
 * has something else then or every studio there is taken. The teacher (or, for "any teacher", the first of those with a
 * rate for that length) accepts, which needs a free studio for every lesson, or declines with a reply. Unanswered
 * requests expire after 48 hours or at the lesson's time. Each lesson is charged when accepted: to the family account,
 * or (a single lesson, when the studio chooses) captured from a card hold placed at request. Cancelling 24 hours or more
 * ahead credits it back; later, only staff cancel, and choose whether the charge stays. Staff don't book lessons.
 */
final class Lessons {

	private Lessons () { }

	static final String BASE = "/lessons", PORTAL = "/parent/lessons", ANY = "Any teacher";
	static final List<Integer> LENGTHS = List.of(30, 45, 60);
	private static final int MOST_WEEKS = 26, MOST_DANCERS = 3;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
	private static final String[] WEEKDAYS = { "Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays" };
	private static final String REQUEST = "select id, account, teacher, taken_by, minutes, day, starts, until, campuses, note, reply, status, held, payment_intent, declined from lesson_requests where studio_id = {studio}";

	record Request( long id, String account, String teacher, String takenBy, int minutes, LocalDate day, LocalTime starts, LocalDate until, List<String> campuses, String note,
	                String reply, String status, Long held, String intent, List<String> students, List<String> declined ) {

		/** Every lesson's day: weekly from the first until the last asked for. */
		List<LocalDate> days () {

			List<LocalDate> all = new ArrayList<>();
			for ( LocalDate d = day; !d.isAfter(until == null ? day : until) && all.size() < MOST_WEEKS; d = d.plusWeeks(1) ) all.add(d);
			return all;

		}

		LocalTime ends () { return starts.plusMinutes(minutes); }

		String when () { return day.format(StudentPages.DAY) + ", " + starts.format(TIME) + " (" + minutes + " min)" + (until == null ? "" : ", weekly until " + until.format(StudentPages.DAY)); }

	}

	record Lesson( long id, long request, String teacher, String room, LocalDate day, LocalTime starts, LocalTime ends, long cents, String chargedTo, String status, boolean credited ) {

		String when () { return day.format(StudentPages.DAY) + ", " + starts.format(TIME) + " – " + ends.format(TIME); }

		boolean early () { return day.atTime(starts).isAfter(Core.Utilities.Chronos.now().plusHours(24)); }

		/** The name it's checked in under at the kiosk. */
		String checkIn () { return "Private lesson " + starts.format(TIME); }

	}

	interface Work { String run ( PostgresStore store ) throws Exception; }

	private static final String ON_ACCOUNT = "Goes on the family's account", BY_CARD = "Paid by card when it's booked";

	static void register ( Web.Site site ) {

		// ---- the teacher's (and the office's) page ----
		site.get(BASE, ctx -> staff(ctx, store -> {
			staffPage(ctx, store);
			return "";
		}));
		site.post(BASE + "/rates", ctx -> staff(ctx, store -> {
			if ( !teacher() ) return refuse(ctx, BASE, "Only teachers set their own rates.");
			Map<Integer, Long> rates = new LinkedHashMap<>();
			for ( int m : LENGTHS ) {
				String text = form(ctx, "rate" + m);
				Long cents = MasterclassPages.cents(text);
				if ( cents == null || cents < 0 || cents > 100000 ) return refuse(ctx, BASE, "Rates are amounts like 45.00, up to 1,000.00; leave a length empty to not offer it.");
				rates.put(m, cents);
			}
			for ( var r : rates.entrySet() )
				if ( r.getValue() == 0 ) Sql.update(store, "delete from lesson_rates where studio_id = {studio} and teacher = ? and minutes = ?", SignedIn.adminID(), r.getKey());
				else Sql.update(store, "insert into lesson_rates (studio_id, teacher, minutes, cents) values ({studio}, ?, ?, ?) on conflict (studio_id, teacher, minutes) do update set cents = excluded.cents",
					   SignedIn.adminID(), r.getKey(), r.getValue());
			return BASE;
		}));
		site.post(BASE + "/blocks", ctx -> staff(ctx, store -> {
			if ( !teacher() ) return refuse(ctx, BASE, "Only teachers set their own times.");
			String every = form(ctx, "weekday");
			int weekday = List.of(WEEKDAYS).indexOf(every) + 1;
			LocalDate day = form(ctx, "day").isEmpty() ? null : StudentPages.date(form(ctx, "day"), null);
			LocalTime from = time(form(ctx, "from")), to = time(form(ctx, "to"));
			if ( (weekday > 0) == (day != null) || from == null || to == null || !to.isAfter(from) )
				return refuse(ctx, BASE, "Choose a weekday or a date (one of them), and times like 4:00 PM, ending after they start.");
			Sql.update(store, "insert into lesson_blocks (studio_id, teacher, weekday, day, starts, ends) values ({studio}, ?, ?, ?, ?, ?)", SignedIn.adminID(), weekday > 0 ? weekday : null, day, from, to);
			return BASE;
		}));
		site.post(BASE + "/blocks/{id}/remove", ctx -> staff(ctx, store -> {
			String id = ctx.pathParam("id");
			if ( !id.matches("\\d{1,18}") ) return null;
			Sql.update(store, "delete from lesson_blocks where studio_id = {studio} and id = ? and teacher = ?", Long.parseLong(id), SignedIn.adminID());
			return BASE;
		}));
		site.post(BASE + "/settings", ctx -> staff(ctx, store -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return "";
			boolean card = BY_CARD.equals(form(ctx, "pay"));
			Sql.update(store, "insert into lesson_settings (studio_id, by_card) values ({studio}, ?) on conflict (studio_id) do update set by_card = excluded.by_card", card);
			return BASE;
		}));
		site.get(BASE + "/requests/{id}", ctx -> staff(ctx, store -> {
			Request r = request(store, ctx.pathParam("id"));
			if ( r == null || !answers(store, r) && !Session.allows(PERM_SCHEDULES) ) return null;
			String at = BASE + "/requests/" + r.id();
			View view = new View("Lesson request", BASE).add(View.Block.facts(null, facts(store, r), List.of()));
			if ( r.status().equals("pending") && answers(store, r) ) {
				String warn = teacherBusy(store, SignedIn.adminID(), r);
				if ( warn != null ) view.add(View.Block.note("You have something else then", warn, List.of()));
				view.add(View.Block.form("Accept", "A free studio is assigned and each lesson is charged to the family.", new View.Inline(at + "/accept",
						   List.of(new View.Filter("reply", "Reply (optional)", "", null, "textarea")), "Accept")))
					   .add(View.Block.form("Decline", "Say why, or suggest another time.", new View.Inline(at + "/decline",
						   List.of(new View.Filter("reply", "Reply", "", null, "textarea")), "Decline")));
			}
			Web.render(ctx, view);
			return "";
		}));
		site.post(BASE + "/requests/{id}/accept", ctx -> staff(ctx, store -> {
			Request r = request(store, ctx.pathParam("id"));
			if ( r == null || !answers(store, r) ) return null;
			String reply = form(ctx, "reply");
			if ( reply.length() > 500 ) return refuse(ctx, BASE, "Keep the reply to 500 characters.");
			if ( !r.status().equals("pending") ) return refuse(ctx, BASE, "This request was already answered" + (r.takenBy() != null ? " by another teacher." : "."));
			Long rate = rates(store, SignedIn.adminID()).get(r.minutes());
			if ( rate == null ) return refuse(ctx, BASE, "Set your rate for " + r.minutes() + " minutes first.");
			Free free = rooms(store, r);
			List<String> rooms = free.rooms();
			if ( !free.full().isEmpty() )
				return refuse(ctx, BASE, "No studio is free" + (r.campuses().isEmpty() ? "" : " at " + String.join(", ", r.campuses())) + " on " + String.join(", ", free.full())
					   + ", so this can't be accepted. Decline it with another time in your reply.");
			if ( r.intent() != null ) {
				try {
					site.stripe().post("v1/payment_intents/" + r.intent() + "/capture", Map.of("amount_to_capture", String.valueOf(Math.min(rate, r.held()))), connected(site, ctx),
						   "lesson-capture-" + ServerMain.studioKey(ctx) + "-" + r.id());
				} catch ( Exception e ) {
					ServerMain.LOG.warning("Lesson card hold not captured: studio=" + ServerMain.studioKey(ctx) + " request=" + r.id() + " (" + e.getMessage() + ")");
					return refuse(ctx, BASE, "The family's card hold couldn't be charged, so this isn't accepted. Decline it and ask them to request again.");
				}
			}
			long cents = r.intent() != null ? Math.min(rate, r.held()) : rate;
			Sql.update(store, "update lesson_requests set status = 'accepted', taken_by = ?, reply = ? where studio_id = {studio} and id = ?", SignedIn.adminID(), reply, r.id());
			String student = r.students().getFirst(), who = label(SignedIn.adminID());
			List<LocalDate> days = r.days();
			for ( int i = 0; i < days.size(); i++ ) {
				Sql.update(store, "insert into lessons (studio_id, request_id, teacher, room, day, starts, ends, cents, charged_to) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?)",
					   r.id(), SignedIn.adminID(), rooms.get(i), days.get(i), r.starts(), r.ends(), cents, student);
				EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, amount(cents), "Private lesson " + days.get(i).format(StudentPages.DAY) + " with " + who, SignedIn.adminID());
			}
			if ( r.intent() != null ) Payments.record(store, r.intent(), Payments.CARD, true, cents, student, null); // the card paid it
			email(store, r, "Private lesson accepted", "Your private lesson request (" + r.when() + ") was accepted by " + who + ", in " + rooms.getFirst() + "."
				   + (reply.isEmpty() ? "" : "\n\nTheir reply: " + reply), "accepted");
			ServerMain.LOG.info("Lesson request accepted: studio=" + ServerMain.studioKey(ctx) + " request=" + r.id() + " lessons=" + days.size() + " admin=" + Session.adminName());
			return BASE;
		}));
		site.post(BASE + "/requests/{id}/decline", ctx -> staff(ctx, store -> {
			Request r = request(store, ctx.pathParam("id"));
			if ( r == null || !answers(store, r) ) return null;
			String reply = form(ctx, "reply");
			if ( reply.length() > 500 ) return refuse(ctx, BASE, "Keep the reply to 500 characters.");
			if ( !r.status().equals("pending") ) return refuse(ctx, BASE, "This request was already answered.");
			if ( r.teacher() == null ) { // any teacher: one declining leaves it for the others
				Sql.update(store, "update lesson_requests set declined = declined || ? where studio_id = {studio} and id = ?", SignedIn.adminID() + "\n", r.id());
				return BASE;
			}
			Sql.update(store, "update lesson_requests set status = 'declined', reply = ? where studio_id = {studio} and id = ?", reply, r.id());
			release(site.stripe(), connected(site, ctx), r);
			email(store, r, "Private lesson declined", "Your private lesson request (" + r.when() + ") was declined by " + label(SignedIn.adminID()) + "."
				   + (reply.isEmpty() ? "" : "\n\nTheir reply: " + reply), "declined");
			return BASE;
		}));
		site.post(BASE + "/{id}/cancel", ctx -> staff(ctx, store -> {
			Lesson l = lesson(store, ctx.pathParam("id"));
			if ( l == null || !l.teacher().equals(SignedIn.adminID()) && !Session.allows(PERM_SCHEDULES) ) return null;
			if ( !l.status().equals("on") ) return BASE;
			// the teacher cancelling always credits it back; the office may keep a late cancellation's charge
			boolean credit = l.teacher().equals(SignedIn.adminID()) || l.early() || !"keep".equals(ctx.queryParam("charge"));
			cancel(store, l, credit);
			Request r = request(store, String.valueOf(l.request()));
			email(store, r, "Private lesson cancelled", "The private lesson on " + l.when() + " was cancelled by the studio." + (credit ? " It's credited back to your account." : ""), "cancel:" + l.id());
			return BASE;
		}));

		// ---- the portal ----
		site.config().routes.get(PORTAL, ParentPages.parentPage(site, false, ctx -> portal(ctx, null)));
		site.config().routes.post(PORTAL, ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			List<String> own = ParentPages.children(ctx), dancers = ctx.formParams("dancers").stream().map(Reports.ReportCatalog::idOf).distinct().toList();
			Map<String, String> teachers = withRates(store);
			String teacherName = form(ctx, "teacher"), length = form(ctx, "minutes").replace(" minutes", ""), note = form(ctx, "note");
			LocalDate day = StudentPages.date(form(ctx, "day"), null), until = form(ctx, "until").isEmpty() ? null : StudentPages.date(form(ctx, "until"), null);
			LocalTime starts = time(form(ctx, "starts"));
			List<String> campuses = ctx.formParams("campuses").stream().filter(c -> campusNames(store).contains(c)).toList();
			String teacher = teachers.entrySet().stream().filter(e -> e.getValue().equals(teacherName)).map(Map.Entry::getKey).findFirst().orElse(null);
			int minutes = length.matches("30|45|60") ? Integer.parseInt(length) : 0;
			if ( dancers.isEmpty() || dancers.size() > MOST_DANCERS || !own.containsAll(dancers) || teacher == null && !ANY.equals(teacherName) || minutes == 0 || day == null || starts == null
				   || !starts.plusMinutes(minutes).isAfter(starts) // ends by midnight
				   || !day.atTime(starts).isAfter(Core.Utilities.Chronos.now()) || until != null && (until.isBefore(day) || until.isAfter(day.plusWeeks(MOST_WEEKS - 1))) || note.length() > 500 ) {
				refusePortal(ctx, "Choose one to three of your dancers, a teacher, a length, a date and time ahead (like 4:30 PM), and for a series a last date within 26 weeks.");
				return;
			}
			List<String> able = rateHolders(store, minutes);
			if ( teacher != null ? !able.contains(teacher) : able.isEmpty() ) {
				refusePortal(ctx, (teacher == null ? "No teacher" : teacherName) + " offers " + minutes + "-minute lessons.");
				return;
			}
			Request asked = new Request(0, ParentPages.signedIn(ctx), teacher, null, minutes, day, starts, until, campuses, note, "", "pending", null, null, dancers, List.of());
			List<String> warnings = warnings(store, asked);
			if ( !warnings.isEmpty() && !"1".equals(ctx.formParam("confirm")) ) {
				portal(ctx, warnings);
				return;
			}
			long most = able.stream().filter(t -> teacher == null || t.equals(teacher)).mapToLong(t -> rates(store, t).get(minutes)).max().orElse(0);
			boolean card = until == null && byCard(store) && CardPayments.available(site, ctx);
			Long id = Sql.one(store, "insert into lesson_requests (studio_id, account, teacher, minutes, day, starts, until, campuses, note, status, held) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
				   asked.account(), teacher, minutes, day, starts, until, String.join("\n", campuses), note, card ? "holding" : "pending", card ? most : null);
			for ( String s : dancers ) Sql.update(store, "insert into lesson_request_students (studio_id, request_id, student_id) values ({studio}, ?, ?)", id, s);
			ServerMain.LOG.info("Lesson requested: studio=" + ServerMain.studioKey(ctx) + " request=" + id + " card=" + card);
			if ( !card ) {
				tellTeachers(store, request(store, String.valueOf(id)));
				ctx.redirect(PORTAL);
				return;
			}
			hold(site, ctx, store, id, most, dancers.getFirst());
		}));
		site.config().routes.post(PORTAL + "/{id}/cancel", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			Request r = store == null ? null : request(store, ctx.pathParam("id"));
			if ( r == null || !r.account().equals(ParentPages.signedIn(ctx)) ) {
				Web.notFound(ctx);
				return;
			}
			if ( Sql.update(store, "update lesson_requests set status = 'cancelled' where studio_id = {studio} and id = ? and status in ('holding', 'pending')", r.id()) > 0 )
				release(site.stripe(), connected(site, ctx), r);
			ctx.redirect(PORTAL);
		}));
		site.config().routes.post(PORTAL + "/lesson/{id}/cancel", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			Lesson l = store == null ? null : lesson(store, ctx.pathParam("id"));
			Request r = l == null ? null : request(store, String.valueOf(l.request()));
			if ( r == null || !r.account().equals(ParentPages.signedIn(ctx)) ) {
				Web.notFound(ctx);
				return;
			}
			if ( !l.status().equals("on") ) {
				ctx.redirect(PORTAL);
				return;
			}
			if ( !l.early() ) {
				refusePortal(ctx, "Lessons are cancelled here up to 24 hours before. Please contact the studio.");
				return;
			}
			cancel(store, l, true);
			String teacher = EntityMapper.get(AdminRegistry.class).getFieldValue(l.teacher(), EMAIL);
			if ( Mail.isAddress(teacher) ) Mail.queue(store, studioName(), new Mail.Message(teacher, null, "Private lesson cancelled", "Hello,\n\nThe private lesson on " + l.when()
				   + " in " + l.room() + " was cancelled by the family.\n"), "lesson-cancel:" + l.id() + ":teacher");
			ctx.redirect(PORTAL);
		}));

	}

	// ---- pages ----

	private static void staffPage ( Context ctx, PostgresStore store ) throws Exception {

		String me = SignedIn.adminID();
		boolean office = Session.allows(PERM_SCHEDULES);
		View view = new View("Private lessons", "/");
		List<View.Row> waiting = new ArrayList<>();
		for ( Request r : requests(store, " and status = 'pending' order by day, starts") )
			if ( answers(store, r) || office )
				waiting.add(new View.Row(List.of(View.Cell.link(r.when(), BASE + "/requests/" + r.id()), View.Cell.of(dancers(r)), View.Cell.of(r.teacher() == null ? ANY : label(r.teacher())),
					   View.Cell.of(r.note())), List.of()));
		view.add(View.Block.table("Requests waiting", new View.Table(List.of("When", "Dancers", "Asked for", "Note"), waiting, "No requests waiting."), List.of()));
		List<View.Row> coming = new ArrayList<>();
		for ( Lesson l : lessons(store, " and status = 'on' and day >= ?" + (office ? "" : " and teacher = ?") + " order by day, starts", office ? new Object[]{ Core.Utilities.Chronos.today() }
			   : new Object[]{ Core.Utilities.Chronos.today(), me }) ) {
			List<View.Action> actions = new ArrayList<>(List.of(View.Action.danger("Cancel", BASE + "/" + l.id() + "/cancel", "Cancel this lesson? The family is emailed"
				   + (l.teacher().equals(me) || l.early() ? " and it's credited back." : " and the charge is credited back."))));
			if ( office && !l.early() && !l.teacher().equals(me) )
				actions.add(View.Action.danger("Cancel, keep the charge", BASE + "/" + l.id() + "/cancel?charge=keep", "Cancel this lesson and keep the late-cancellation charge?"));
			Request r = request(store, String.valueOf(l.request()));
			coming.add(new View.Row(List.of(View.Cell.of(l.when()), View.Cell.of(r == null ? "" : dancers(r)), View.Cell.of(label(l.teacher())), View.Cell.of(l.room())), actions));
		}
		view.add(View.Block.table("Coming lessons", new View.Table(List.of("When", "Dancers", "Teacher", "Studio"), coming, "No lessons coming."), List.of()));
		if ( teacher() ) {
			Map<Integer, Long> rates = rates(store, me);
			List<View.Filter> fields = new ArrayList<>();
			for ( int m : LENGTHS ) fields.add(new View.Filter("rate" + m, m + " minutes", rates.containsKey(m) ? amount(rates.get(m)) : "", null));
			view.add(View.Block.form("Your rates", "Your price for each lesson length; leave one empty to not offer it.", new View.Inline(BASE + "/rates", fields, "Save rates")));
			List<View.Row> blocks = new ArrayList<>();
			for ( Object[] b : Sql.rows(store, "select id, weekday, day, starts, ends from lesson_blocks where studio_id = {studio} and teacher = ? and (day is null or day >= ?) order by weekday, day, starts",
				   me, Core.Utilities.Chronos.today()) )
				blocks.add(new View.Row(List.of(View.Cell.of(b[1] != null ? WEEKDAYS[((Number) b[1]).intValue() - 1] : ((java.sql.Date) b[2]).toLocalDate().format(StudentPages.DAY)),
					   View.Cell.of(((java.sql.Time) b[3]).toLocalTime().format(TIME) + " – " + ((java.sql.Time) b[4]).toLocalTime().format(TIME))),
					   List.of(View.Action.post("Remove", BASE + "/blocks/" + b[0] + "/remove"))));
			view.add(View.Block.table("When you're not available", new View.Table(List.of("Day", "Time"), blocks, "None: families may ask for any time."), List.of()))
				   .add(View.Block.form("Add a time you're not available", "Families are warned before they ask for these times.", new View.Inline(BASE + "/blocks",
					   List.of(new View.Filter("weekday", "Every week on", "", List.of(WEEKDAYS)), new View.Filter("day", "Or on this date", "", null, "date"),
						   new View.Filter("from", "From (like 4:00 PM)", "", null), new View.Filter("to", "To", "", null)), "Add")));
		}
		if ( Session.allows(PERM_FINANCES) )
			view.add(View.Block.form("Paying for lessons", "A series always goes on the family account.", new View.Inline(BASE + "/settings",
				   List.of(new View.Filter("pay", "A single lesson", byCard(store) ? BY_CARD : ON_ACCOUNT, List.of(ON_ACCOUNT, BY_CARD))), "Save")));
		Web.render(ctx, view);

	}

	/** The portal page: requests, coming lessons and the request form; warnings (when given) ask to confirm the request. */
	private static void portal ( Context ctx, List<String> warnings ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String account = ParentPages.signedIn(ctx);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		View view = new View("Private lessons", "/parent");
		if ( warnings != null && !warnings.isEmpty() )
			view.add(View.Block.note("Before you send it", String.join(" ", warnings) + " You can still send the request; the teacher decides.", List.of()));
		List<View.Row> asked = new ArrayList<>();
		for ( Request r : requests(store, " and account = ? and status <> 'accepted' and created > now() - interval '30 days' order by created desc", account) )
			asked.add(new View.Row(List.of(View.Cell.of(r.when()), View.Cell.of(dancers(r)), View.Cell.of(r.teacher() == null ? ANY : label(r.teacher())),
				   View.Cell.of(status(r) + (r.reply().isEmpty() ? "" : ": " + r.reply()))),
				   List.of("holding", "pending").contains(r.status()) ? List.of(View.Action.post("Cancel request", PORTAL + "/" + r.id() + "/cancel")) : List.of()));
		List<View.Row> coming = new ArrayList<>();
		for ( Lesson l : lessons(store, " and status = 'on' and day >= ? and request_id in (select id from lesson_requests where studio_id = {studio} and account = ?) order by day, starts",
			   Core.Utilities.Chronos.today(), account) )
			coming.add(new View.Row(List.of(View.Cell.of(l.when()), View.Cell.of(label(l.teacher())), View.Cell.of(l.room())), l.early()
				   ? List.of(View.Action.danger("Cancel", PORTAL + "/lesson/" + l.id() + "/cancel", "Cancel this lesson? It's credited back to your account.")) : List.of()));
		view.add(View.Block.table("Coming lessons", new View.Table(List.of("When", "Teacher", "Studio"), coming, "No lessons coming."), List.of()))
			   .add(View.Block.table("Your requests", new View.Table(List.of("When", "Dancers", "Teacher", "Status"), asked, "No requests."), List.of()));
		Map<String, String> teachers = withRates(store);
		if ( teachers.isEmpty() ) {
			view.add(View.Block.note("Request a lesson", "No teacher offers private lessons yet.", List.of()));
			Web.render(ctx, view);
			return;
		}
		List<String> lengths = LENGTHS.stream().filter(m -> !rateHolders(store, m).isEmpty()).map(m -> m + " minutes").toList();
		List<String> mine = ParentPages.children(ctx).stream().map(s -> students.getDisplay(s) + " · " + s).toList(), names = new ArrayList<>(List.of(ANY));
		names.addAll(teachers.values());
		boolean again = warnings != null && !warnings.isEmpty();
		List<View.Filter> fields = new ArrayList<>(List.of(
			   new View.Filter("dancers", "Dancers (up to 3 of yours; they share the lesson)", again ? String.join("\n", ctx.formParams("dancers")) : mine.size() == 1 ? mine.getFirst() : "", mine, "checks"),
			   new View.Filter("teacher", "Teacher", again ? form(ctx, "teacher") : ANY, names),
			   new View.Filter("minutes", "Length", again ? form(ctx, "minutes") : lengths.getFirst(), lengths),
			   new View.Filter("day", "Date", again ? form(ctx, "day") : "", null, "date"),
			   new View.Filter("starts", "Time (like 4:30 PM)", again ? form(ctx, "starts") : "", null),
			   new View.Filter("until", "Every week until (optional)", again ? form(ctx, "until") : "", null, "date")));
		if ( campusNames(store).size() > 1 )
			fields.add(new View.Filter("campuses", "Campuses you can go to (none ticked: any)", again ? String.join("\n", ctx.formParams("campuses")) : "", campusNames(store), "checks"));
		fields.add(new View.Filter("note", "Note for the teacher", again ? form(ctx, "note") : "", null, "textarea"));
		if ( again ) fields.add(new View.Filter("confirm", "", "1", null, "hidden"));
		StringBuilder prices = new StringBuilder();
		for ( var t : teachers.entrySet() ) {
			List<String> each = new ArrayList<>();
			rates(store, t.getKey()).forEach(( m, c ) -> each.add(m + " min " + Ledger.money(c)));
			prices.append(t.getValue()).append(": ").append(String.join(", ", each)).append(". ");
		}
		view.add(View.Block.form("Request a lesson", prices + "The teacher accepts or declines; a request nobody answers expires after 48 hours. Each lesson is charged when it's accepted;"
			   + " cancelling 24 hours or more ahead credits it back.", new View.Inline(PORTAL, fields, again ? "Send anyway" : "Send request")));
		Web.render(ctx, view);

	}

	/** The dancer's coming lessons, for their profile (staff) and their page (portal); null when none. */
	static View.Block forStudent ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return null;
		List<View.Row> rows = new ArrayList<>();
		for ( Lesson l : of(store, student, Core.Utilities.Chronos.today(), Core.Utilities.Chronos.today().plusWeeks(MOST_WEEKS)) )
			rows.add(new View.Row(List.of(View.Cell.of(l.when()), View.Cell.of(label(l.teacher())), View.Cell.of(l.room())), List.of()));
		return rows.isEmpty() ? null : View.Block.table("Private lessons", new View.Table(List.of("When", "Teacher", "Studio"), rows, ""), List.of());

	}

	// ---- the schedule and the kiosk ----

	/** Lessons in these dates for the schedule. Run inside the studio's turn. */
	static List<PdfSchedule.Slot> slots ( LocalDate from, LocalDate to ) {

		PostgresStore store = Uploads.store();
		List<PdfSchedule.Slot> found = new ArrayList<>();
		if ( store == null ) return found;
		try {
			for ( Lesson l : lessons(store, " and status = 'on' and day between ? and ? order by day, starts", from, to) )
				found.add(new PdfSchedule.Slot(l.day(), l.starts(), l.ends(), "Private lesson: " + String.join(", ", names(students(store, l))), PdfSchedule.LESSONS, l.room(),
					   label(l.teacher()), List.of(), "", String.valueOf(l.id())));
		} catch ( Exception unreadable ) {
			ServerMain.LOG.warning("Private lessons left off the schedule: " + unreadable.getMessage());
		}
		return found;

	}

	/** The student's lessons on these days. */
	static List<Lesson> of ( PostgresStore store, String student, LocalDate from, LocalDate to ) throws Exception {

		return lessons(store, " and status = 'on' and day between ? and ? and request_id in (select request_id from lesson_request_students where studio_id = {studio} and student_id = ?) order by day, starts",
			   from, to, student);

	}

	/** True when the schedule slot is one of the student's lessons. */
	static boolean isFor ( PdfSchedule.Slot slot, String student ) {

		try {
			Lesson l = lesson(Uploads.store(), slot.ref());
			return l != null && students(Uploads.store(), l).contains(student);
		} catch ( Exception e ) {
			return false;
		}

	}

	// ---- card holds (Stripe) ----

	/** Sends the family to Stripe to hold the most this lesson can cost; the card is charged only when a teacher accepts. */
	private static void hold ( Web.Site site, Context ctx, PostgresStore store, long id, long cents, String student ) throws Exception {

		String back = site.origin(ctx) + PORTAL, connected = connected(site, ctx);
		BillingPages.redirectTo(ctx, () -> {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("mode", "payment");
			params.put("payment_method_types[0]", "card");
			params.put("payment_intent_data[capture_method]", "manual");
			params.put("line_items[0][price_data][currency]", Zones.currency());
			params.put("line_items[0][price_data][unit_amount]", String.valueOf(cents));
			params.put("line_items[0][price_data][product_data][name]", "Private lesson (held until a teacher accepts)");
			params.put("line_items[0][quantity]", "1");
			params.put("metadata[studio]", ServerMain.studioKey(ctx));
			params.put("metadata[kind]", "lesson");
			params.put("metadata[request]", String.valueOf(id));
			params.put("metadata[student]", student);
			params.put("success_url", back);
			params.put("cancel_url", back);
			var session = site.stripe().post("v1/checkout/sessions", params, connected);
			Sql.update(store, "update lesson_requests set stripe_session = ? where studio_id = {studio} and id = ?", session.path("id").asText(), id);
			return session.path("url").asText();
		});

	}

	/** Stripe: the card is held, so the request goes to the teachers. */
	static void held ( Web.Site site, String key, long id, String session, String intent ) throws Exception {

		inStudio(site, key, store -> {
			if ( Sql.update(store, "update lesson_requests set status = 'pending', payment_intent = ?, created = now() where studio_id = {studio} and id = ? and status = 'holding' and stripe_session = ?",
				   intent, id, session) > 0 ) tellTeachers(store, request(store, String.valueOf(id)));
			else if ( !intent.isEmpty() ) { // cancelled while Stripe was still holding the card: let the hold go
				Accounts.Account account = Accounts.account(site.studios().database(), key);
				release(site.stripe(), account == null ? null : account.connected(), new Request(id, "", null, null, 30, LocalDate.MIN, LocalTime.MIN, null, List.of(), "", "", "", null, intent, List.of(), List.of()));
			}
			return null;
		});

	}

	/** Stripe: the family left without holding the card. */
	static void notHeld ( Web.Site site, String key, long id, String session ) throws Exception {

		inStudio(site, key, store -> {
			Sql.update(store, "update lesson_requests set status = 'cancelled' where studio_id = {studio} and id = ? and status = 'holding' and stripe_session = ?", id, session);
			return null;
		});

	}

	/** Lets go of the card hold, if any (it would also lapse by itself within days). */
	private static void release ( Stripe stripe, String connected, Request r ) {

		if ( r.intent() == null || stripe == null || connected == null ) return;
		try {
			stripe.post("v1/payment_intents/" + r.intent() + "/cancel", Map.of(), connected, "lesson-release-" + r.id());
		} catch ( Exception e ) {
			ServerMain.LOG.warning("Lesson card hold not released: request=" + r.id() + " (" + e.getMessage() + "); it lapses by itself");
		}

	}

	// ---- the hourly run ----

	/** Expires unanswered requests (48 hours, or the lesson's time come) and emails the families. */
	static void hourly ( StudioDirectory studios, Stripe stripe ) throws Exception {

		if ( studios.database() == null ) return;
		List<String> keys = new ArrayList<>();
		try ( var c = studios.database().getConnection(); var q = c.prepareStatement("select distinct s.subdomain from studios s join lesson_requests r on r.studio_id = s.id where r.status = 'pending'");
			  var rs = q.executeQuery() ) {
			while ( rs.next() ) keys.add(rs.getString(1));
		}
		for ( String key : keys ) {
			Studio studio = studios.find(key);
			if ( studio == null ) continue;
			try {
				Accounts.Account account = Accounts.account(studios.database(), key);
				synchronized ( studio ) {
					studio.run(() -> SignedIn.run(null, () -> {
						PostgresStore store = (PostgresStore) studio.store();
						for ( Request r : requests(store, " and status = 'pending' and (created < now() - interval '48 hours' or day + starts <= ?)", Timestamp.valueOf(Core.Utilities.Chronos.now())) ) {
							Sql.update(store, "update lesson_requests set status = 'expired' where studio_id = {studio} and id = ? and status = 'pending'", r.id());
							release(stripe, account == null ? null : account.connected(), r);
							email(store, r, "Private lesson request expired", "Your private lesson request (" + r.when() + ") wasn't answered in time, so it expired."
								   + (r.intent() == null ? "" : " The hold on your card is released.") + " You're welcome to request another time.", "expired");
						}
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Expiring lesson requests failed for a studio: studio=" + key, e);
			}
		}

	}

	// ---- rules ----

	/** What the family should know before sending: the teacher is busy then, or no studio is free. */
	private static List<String> warnings ( PostgresStore store, Request r ) throws Exception {

		List<String> found = new ArrayList<>();
		if ( r.teacher() != null ) {
			String busy = teacherBusy(store, r.teacher(), r);
			if ( busy != null ) found.add(label(r.teacher()) + " has something else then: " + busy);
		}
		Free free = rooms(store, r);
		if ( !free.full().isEmpty() ) found.add("Every studio" + (r.campuses().isEmpty() ? "" : " at " + String.join(", ", r.campuses())) + " is taken on " + String.join(", ", free.full()) + ".");
		return found;

	}

	/** When the teacher has something else during these lessons (a class, rehearsal, meeting, lesson or a time they're not available), as text; null when free. */
	static String teacherBusy ( PostgresStore store, String teacher, Request r ) throws Exception {

		String name = label(teacher), linked = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class).linkedTo(teacher); // classes store an ID or a name
		List<String> clashes = new ArrayList<>();
		for ( LocalDate d : r.days() ) {
			if ( !Sql.rows(store, "select 1 from lesson_blocks where studio_id = {studio} and teacher = ? and (day = ? or weekday = ?) and starts < ? and ends > ?",
				   teacher, d, d.getDayOfWeek().getValue(), r.ends(), r.starts()).isEmpty() ) clashes.add(d.format(StudentPages.DAY) + " (not available)");
			else if ( PdfSchedule.slots(Map.of("view", PdfSchedule.DAY, "date", d.format(StudentPages.DAY))).stream().filter(s -> !s.cancelled() && !s.allDay())
				   .anyMatch(s -> Entities.TopLevelEntities.SchedulesRegistry.teachers(s.teacher()).stream().anyMatch(t -> t.equals(linked) || t.equalsIgnoreCase(name)) && overlaps(s.start(), s.drawnEnd(), r))
				   || !Sql.rows(store, "select 1 from meeting_slots where studio_id = {studio} and teacher = ? and starts < ? and starts + minutes * interval '1 minute' > ?",
				   teacher, instant(d, r.ends()), instant(d, r.starts())).isEmpty() ) clashes.add(d.format(StudentPages.DAY));
		}
		return clashes.isEmpty() ? null : String.join(", ", clashes) + ".";

	}

	/** A free studio for each lesson, in order (the same one throughout when it can be), and the days with none free (then no rooms). */
	record Free( List<String> rooms, List<String> full ) { }

	private static Free rooms ( PostgresStore store, Request r ) throws Exception {

		List<String> candidates = r.campuses().isEmpty() ? Locations.rooms() : Locations.roomsIn(store, r.campuses());
		List<List<String>> free = new ArrayList<>();
		List<String> full = new ArrayList<>();
		for ( LocalDate d : r.days() ) {
			List<PdfSchedule.Slot> day = PdfSchedule.slots(Map.of("view", PdfSchedule.DAY, "date", d.format(StudentPages.DAY)));
			List<String> open = new ArrayList<>();
			for ( String room : candidates )
				if ( day.stream().noneMatch(s -> !s.cancelled() && !s.allDay() && s.studio().equalsIgnoreCase(room) && overlaps(s.start(), s.drawnEnd(), r))
					   && Sql.rows(store, "select 1 from meeting_slots where studio_id = {studio} and lower(room) = lower(?) and starts < ? and starts + minutes * interval '1 minute' > ?",
					   room, instant(d, r.ends()), instant(d, r.starts())).isEmpty() ) open.add(room);
			free.add(open);
			if ( open.isEmpty() ) full.add(d.format(StudentPages.DAY));
		}
		if ( !full.isEmpty() ) return new Free(List.of(), full);
		for ( String room : candidates ) if ( free.stream().allMatch(f -> f.contains(room)) ) return new Free(free.stream().map(f -> room).toList(), full);
		return new Free(free.stream().map(List::getFirst).toList(), full);

	}

	private static boolean overlaps ( LocalTime start, LocalTime end, Request r ) { return start.isBefore(r.ends()) && end.isAfter(r.starts()); }

	/** The signed-in teacher may answer this request: it's for them, or for any teacher and they have a rate for its length (and haven't declined it). */
	private static boolean answers ( PostgresStore store, Request r ) {

		String me = SignedIn.adminID();
		return teacher() && (me.equals(r.teacher()) || r.teacher() == null && rates(store, me).containsKey(r.minutes()) && !r.declined().contains(me));

	}

	private static void cancel ( PostgresStore store, Lesson l, boolean credit ) throws Exception {

		Sql.update(store, "update lessons set status = 'cancelled', credited = ? where studio_id = {studio} and id = ?", credit, l.id());
		if ( credit ) EntityMapper.get(TuitionEntriesRegistry.class).adjust(l.chargedTo(), true, amount(l.cents()), "Private lesson " + l.day().format(StudentPages.DAY) + " cancelled",
			   SignedIn.adminID() == null ? "" : SignedIn.adminID());
		ServerMain.LOG.info("Lesson cancelled: lesson=" + l.id() + " credited=" + credit);

	}

	// ---- reading ----

	private static List<Request> requests ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Request> all = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, REQUEST + where, values) ) {
			long id = ((Number) r[0]).longValue();
			List<String> students = Sql.rows(store, "select student_id from lesson_request_students where studio_id = {studio} and request_id = ? order by student_id", id).stream()
				   .map(s -> (String) s[0]).toList();
			String campuses = (String) r[8];
			all.add(new Request(id, (String) r[1], (String) r[2], (String) r[3], ((Number) r[4]).intValue(), ((java.sql.Date) r[5]).toLocalDate(), ((java.sql.Time) r[6]).toLocalTime(),
				   r[7] == null ? null : ((java.sql.Date) r[7]).toLocalDate(), campuses.isEmpty() ? List.of() : List.of(campuses.split("\n")), (String) r[9], (String) r[10], (String) r[11],
				   r[12] == null ? null : ((Number) r[12]).longValue(), (String) r[13], students, List.of(((String) r[14]).split("\n"))));
		}
		return all;

	}

	private static Request request ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Request> found = requests(store, " and id = ?", Long.parseLong(id));
		return found.isEmpty() ? null : found.getFirst();

	}

	private static List<Lesson> lessons ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Lesson> all = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, request_id, teacher, room, day, starts, ends, cents, charged_to, status, credited from lessons where studio_id = {studio}" + where, values) )
			all.add(new Lesson(((Number) r[0]).longValue(), ((Number) r[1]).longValue(), (String) r[2], (String) r[3], ((java.sql.Date) r[4]).toLocalDate(), ((java.sql.Time) r[5]).toLocalTime(),
				   ((java.sql.Time) r[6]).toLocalTime(), ((Number) r[7]).longValue(), (String) r[8], (String) r[9], (Boolean) r[10]));
		return all;

	}

	private static Lesson lesson ( PostgresStore store, String id ) throws Exception {

		if ( store == null || id == null || !id.matches("\\d{1,18}") ) return null;
		List<Lesson> found = lessons(store, " and id = ?", Long.parseLong(id));
		return found.isEmpty() ? null : found.getFirst();

	}

	private static List<String> students ( PostgresStore store, Lesson l ) throws Exception {

		return Sql.rows(store, "select student_id from lesson_request_students where studio_id = {studio} and request_id = ?", l.request()).stream()
			   .map(s -> (String) s[0]).toList();

	}

	/** The teacher's price per length, in cents. */
	static Map<Integer, Long> rates ( PostgresStore store, String teacher ) {

		Map<Integer, Long> rates = new LinkedHashMap<>();
		try {
			for ( Object[] r : Sql.rows(store, "select minutes, cents from lesson_rates where studio_id = {studio} and teacher = ? order by minutes", teacher) )
				rates.put(((Number) r[0]).intValue(), ((Number) r[1]).longValue());
		} catch ( java.sql.SQLException e ) {
			throw new IllegalStateException(e);
		}
		return rates;

	}

	/** Active teachers with a rate for this length. */
	private static List<String> rateHolders ( PostgresStore store, int minutes ) { return Meetings.teachers().keySet().stream().filter(t -> rates(store, t).containsKey(minutes)).toList(); }

	/** Active teachers with any rate: admin ID → name. */
	private static Map<String, String> withRates ( PostgresStore store ) {

		Map<String, String> found = new LinkedHashMap<>();
		Meetings.teachers().forEach(( id, name ) -> { if ( !rates(store, id).isEmpty() ) found.put(id, name); });
		return found;

	}

	private static boolean byCard ( PostgresStore store ) throws Exception {

		List<Object[]> r = Sql.rows(store, "select by_card from lesson_settings where studio_id = {studio}");
		return !r.isEmpty() && (Boolean) r.getFirst()[0];

	}

	private static List<String> campusNames ( PostgresStore store ) {

		try {
			return Locations.campuses(store).stream().map(Locations.Campus::name).toList();
		} catch ( Exception e ) {
			return List.of();
		}

	}

	private static List<View.Fact> facts ( PostgresStore store, Request r ) {

		return List.of(new View.Fact("When", r.when()), new View.Fact("Dancers", dancers(r)), new View.Fact("Family", ParentPages.parents().name(r.account())),
			   new View.Fact("Asked for", r.teacher() == null ? ANY : label(r.teacher())), new View.Fact("Campuses", r.campuses().isEmpty() ? "Any" : String.join(", ", r.campuses())),
			   new View.Fact("Paid by", r.intent() != null ? "Card (held)" : "Family account"), new View.Fact("Note", r.note()), new View.Fact("Status", status(r)));

	}

	private static String status ( Request r ) {

		return switch ( r.status() ) {
			case "holding" -> "Waiting for the card";
			case "pending" -> "Waiting for the teacher";
			case "accepted" -> "Accepted";
			case "declined" -> "Declined";
			case "expired" -> "Expired";
			default -> "Cancelled";
		};

	}

	private static String dancers ( Request r ) { return String.join(", ", names(r.students())); }

	private static List<String> names ( List<String> students ) { return students.stream().map(EntityMapper.get(StudentsRegistryEntity.class)::getDisplay).toList(); }

	// ---- email ----

	private static void tellTeachers ( PostgresStore store, Request r ) throws Exception {

		List<String> to = r.teacher() != null ? List.of(r.teacher()) : rateHolders(store, r.minutes());
		for ( String t : to ) {
			String email = EntityMapper.get(AdminRegistry.class).getFieldValue(t, EMAIL);
			if ( Mail.isAddress(email) ) Mail.queue(store, studioName(), new Mail.Message(email, null, "Private lesson request: " + r.when(), "Hello,\n\n" + ParentPages.parents().name(r.account())
				   + " asks for a private lesson for " + dancers(r) + ", " + r.when() + (r.teacher() == null ? ", with any teacher" : "") + "."
				   + (r.note().isEmpty() ? "" : "\n\nTheir note: " + r.note()) + "\n\nAccept or decline it under Private lessons.\n"), "lesson-request:" + r.id() + ":" + t);
		}

	}

	private static void email ( PostgresStore store, Request r, String subject, String body, String what ) throws Exception {

		String email = ParentPages.parents().getOrderedIDs().contains(r.account()) ? ParentPages.parents().getFieldValue(r.account(), EMAIL) : null;
		if ( Mail.isAddress(email) ) Mail.queue(store, studioName(), new Mail.Message(email, null, subject, "Hello,\n\n" + body + "\n"), "lesson:" + r.id() + ":" + what);

	}

	// ---- small helpers ----

	private static void staff ( Context ctx, Work work ) throws Exception {

		if ( !teacher() && !Session.allows(PERM_SCHEDULES) && !Web.allowed(ctx, PERM_SCHEDULES) ) return;
		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static boolean teacher () { return Meetings.teachers().containsKey(SignedIn.adminID()); }

	/** The teacher's name as the schedule has it: their linked teacher entry's, else their own. */
	private static String label ( String admin ) {

		Entities.TopLevelEntities.TeachersRegistry teachers = EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class);
		String linked = admin == null ? null : teachers.linkedTo(admin);
		return linked == null ? Meetings.teacherName(admin) : teachers.getFieldValue(linked, FIRST_NAME) + " " + teachers.getFieldValue(linked, LAST_NAME);

	}

	private static String refuse ( Context ctx, String back, String message ) {

		ctx.status(HttpStatus.BAD_REQUEST);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, message, List.of(View.Action.link("Back", back)))));
		return "";

	}

	private static void refusePortal ( Context ctx, String message ) { refuse(ctx, PORTAL, message); }

	private static void inStudio ( Web.Site site, String key, Work work ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A lesson payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> work.run((PostgresStore) studio.store())));
		}

	}

	private static String connected ( Web.Site site, Context ctx ) throws Exception {

		Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
		return account == null ? null : account.connected();

	}

	private static Timestamp instant ( LocalDate day, LocalTime time ) { return Timestamp.from(day.atTime(time).atZone(Core.Utilities.Chronos.zone()).toInstant()); }

	private static String amount ( long cents ) { return BigDecimal.valueOf(cents, 2).toPlainString(); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

	private static String form ( Context ctx, String name ) {

		String value = ctx.formParam(name);
		return value == null ? "" : value.strip();

	}

	static LocalTime time ( String text ) {

		try {
			return text == null || text.isBlank() ? null : Core.Utilities.Chronos.getStandardizedTime(text.strip());
		} catch ( Exception e ) {
			return null;
		}

	}

}
