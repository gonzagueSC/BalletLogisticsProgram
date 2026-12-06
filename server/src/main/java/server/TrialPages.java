package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.FormsRegistry;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TeachersRegistry;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Trial classes. Staff (Students) choose the levels that take trial students, each with an optional age range, and the
 * trial price, the most trials per newcomer, how far ahead families can book and an optional waiver form. Families book
 * on the public trial page (the website embed opens it): the child's birthday shows the coming classes of the levels that
 * fit, without full ones; the booking is made at once (after paying by card when trials cost money), the parent and the
 * teacher are emailed, and the family gets a follow-up the next day. Trials show on the class roster with the parent's
 * phone. There's no kiosk check-in: afterwards staff record that the child became a student (filled in from the trial),
 * may have no more trials, or didn't come.
 */
final class TrialPages {

	private TrialPages () { }

	private static final String BASE = "/trials";
	private static final int HOLD_MINUTES = 40;
	private static final DateTimeFormatter OPTION = DateTimeFormatter.ofPattern("EEEE MM/dd", Locale.US);

	record Settings( long price, int maxTrials, int daysAhead, String waiverForm ) {

		static final Settings DEFAULT = new Settings(0, 1, 21, null);

	}

	record Level( String level, Integer minAge, Integer maxAge ) {

		boolean fits ( int age ) { return (minAge == null || age >= minAge) && (maxAge == null || age <= maxAge); }

		String ages () { return minAge == null && maxAge == null ? "Any age" : minAge == null ? "Up to " + maxAge : maxAge == null ? minAge + " and up" : minAge + " to " + maxAge; }

	}

	/** One class on one day that a trial can be booked in. */
	record Slot( LocalDate date, String className, String time, String level ) {

		String label () { return date.format(OPTION) + ", " + time + ": " + className; }

	}

	record Trial( long id, String className, LocalDate date, String time, String level, String first, String last, LocalDate birth, String experience, String parent, String email,
	              String phone, String heard, String waiverName, Instant waiverSigned, String status, String outcome, long price, String intent, String student ) {

		String child () { return first + " " + last; }

	}

	static void register ( Web.Site site ) {

		LoginLimiter bookings = new LoginLimiter();
		site.get(BASE, TrialPages::list);
		site.post(BASE + "/settings", ctx -> staff(ctx, store -> {
			String price = form(ctx, "price"), most = form(ctx, "max"), ahead = form(ctx, "ahead"), waiver = form(ctx, "waiver");
			Long cents = cents(price);
			String form = waiver.equals("None") ? null : forms().active().stream().filter(f -> forms().title(f).equals(waiver)).findFirst().orElse("");
			if ( cents == null || !most.matches("[1-9]|10") || !ahead.matches("[1-9]\\d?") || Integer.parseInt(ahead) > 90 || "".equals(form) )
				return refuse(ctx, BASE, "Enter the price in dollars, 1 to 10 trials per newcomer, 1 to 90 days ahead, and one of the studio's forms (or none).");
			Sql.update(store, "insert into trial_settings (studio_id, price, max_trials, days_ahead, waiver_form) values ({studio}, ?, ?, ?, ?) on conflict (studio_id) do update set "
				   + "price = excluded.price, max_trials = excluded.max_trials, days_ahead = excluded.days_ahead, waiver_form = excluded.waiver_form", cents, Integer.parseInt(most), Integer.parseInt(ahead), form);
			return BASE;
		}));
		site.post(BASE + "/levels", ctx -> staff(ctx, store -> {
			if ( ctx.queryParam("remove") != null ) {
				Sql.update(store, "delete from trial_levels where studio_id = {studio} and level = ?", ctx.queryParam("remove"));
				return BASE;
			}
			String level = form(ctx, "level"), min = form(ctx, "min"), max = form(ctx, "max");
			if ( !Rosters.levelOrder().contains(level) || !min.matches("|\\d{1,2}") || !max.matches("|\\d{1,2}") || !min.isEmpty() && !max.isEmpty() && Integer.parseInt(min) > Integer.parseInt(max) )
				return refuse(ctx, BASE, "Choose a level, and its ages as whole numbers (either may be empty), the youngest no older than the oldest.");
			Sql.update(store, "insert into trial_levels (studio_id, level, min_age, max_age) values ({studio}, ?, ?, ?) on conflict (studio_id, level) do update set min_age = excluded.min_age, max_age = excluded.max_age",
				   level, min.isEmpty() ? null : Integer.parseInt(min), max.isEmpty() ? null : Integer.parseInt(max));
			return BASE;
		}));
		site.get(BASE + "/{t}", TrialPages::trialPage);
		site.post(BASE + "/{t}/outcome", ctx -> onTrial(ctx, ( store, t ) -> {
			String outcome = Map.of("Make them a student", "student", "No more trials", "no_more", "Didn't come", "no_show").get(form(ctx, "outcome"));
			if ( outcome == null || !t.status().equals("booked") || t.outcome() != null || t.date().isAfter(LocalDate.now()) )
				return refuse(ctx, page(t), "Record what happened once, on or after the trial's day.");
			String student = null, invite = null;
			if ( outcome.equals("student") ) {
				StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
				student = students.findID(t.child(), t.birth().toString());
				if ( student == null ) {
					Map<EntityField, String> fields = new HashMap<>();
					fields.put(FIRST_NAME, t.first());
					fields.put(LAST_NAME, t.last());
					fields.put(DATE_OF_BIRTH, t.birth().toString());
					fields.put(LEVEL, t.level());
					student = students.addStudent(fields);
				}
				invite = EntityMapper.get(ParentsRegistry.class).invite(t.email(), student);
				if ( invite != null )
					Mail.queue(store, studioName(), new Mail.Message(t.email(), Payments.studioEmail(store, ServerMain.studioKey(ctx)), "Welcome to " + studioName(),
						   "Hello " + t.parent() + ",\n\nWelcome! " + t.first() + " is now a student. Set up your account to see the schedule, the balance and the studio's forms "
						   + "(the link works for " + ParentsRegistry.INVITE_DAYS + " days):\n" + site.origin(ctx) + "/parent/invite/" + invite), "trial-welcome:" + t.id());
			}
			Sql.update(store, "update trials set outcome = ?, student_id = ?, decided_by = ? where studio_id = {studio} and id = ?", outcome, student, SignedIn.adminID(), t.id());
			ServerMain.LOG.info("Trial outcome: studio=" + ServerMain.studioKey(ctx) + " trial=" + t.id() + " " + outcome + " admin=" + SignedIn.adminID());
			return student != null ? "/students/" + student : page(t);
		}));
		site.post(BASE + "/{t}/cancel", ctx -> onTrial(ctx, ( store, t ) -> {
			if ( !t.status().equals("booked") || t.outcome() != null ) return refuse(ctx, page(t), "Only a booked trial that hasn't happened can be cancelled.");
			boolean refund = t.price() > 0 && t.intent() != null;
			if ( refund && !Session.allows(PERM_FINANCES) ) return refuse(ctx, page(t), "This trial was paid for: cancelling refunds it, which needs Finances.");
			String key = ServerMain.studioKey(ctx);
			if ( refund ) {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("payment_intent", t.intent());
				params.put("amount", String.valueOf(t.price()));
				site.stripe().post("v1/refunds", params, Accounts.account(site.studios().database(), key).connected(), "trial-refund-" + key + "-" + t.id());
				Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":trial-refund:" + t.id()), LocalDate.now(), "Trial class refund (trial " + t.id() + ")", SignedIn.adminID(), null,
					   List.of(new Ledger.Line(Ledger.account(store, "tuition"), t.price(), null), new Ledger.Line(Ledger.account(store, Payments.CARD), -t.price(), null))));
			}
			Sql.update(store, "update trials set status = 'cancelled', decided_by = ? where studio_id = {studio} and id = ?", SignedIn.adminID(), t.id());
			Mail.queue(store, studioName(), new Mail.Message(t.email(), Payments.studioEmail(store, key), "Trial class cancelled", "Hello " + t.parent() + ",\n\n" + t.first()
				   + "'s trial class (" + t.className() + ", " + t.date().format(StudentPages.DAY) + ") is cancelled" + (refund ? ", and " + Ledger.money(t.price()) + " is on its way back to your card" : "")
				   + ". Please get in touch to find another time."), "trial-cancelled:" + t.id());
			ServerMain.LOG.info("Trial cancelled: studio=" + key + " trial=" + t.id() + " admin=" + SignedIn.adminID());
			return page(t);
		}));
		site.config().routes.get("/trial/waiver", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			PostgresStore store = Uploads.store();
			String form = store == null ? null : settings(store).waiverForm();
			if ( form == null || !forms().isActive(form) ) {
				Web.notFound(ctx);
				return;
			}
			Uploads.send(ctx, store, Uploads.find(store, Long.parseLong(forms().file(form))));
		}));

		// ---- the public booking ----
		site.config().routes.get("/trial", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> bookPage(ctx, null)));
		site.config().routes.post("/trial", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( ctx.formParam("slot") == null ) { // the first step: the birthday, to show the classes that fit
				bookPage(ctx, null);
				return;
			}
			Settings s = settings(store);
			LocalDate birth = date(form(ctx, "birth"));
			Slot slot = birth == null ? null : slots(store, birth, s).stream().filter(x -> x.label().equals(form(ctx, "slot"))).findFirst().orElse(null);
			String first = form(ctx, "first"), last = form(ctx, "last"), parent = form(ctx, "parent"), email = form(ctx, "email").toLowerCase(Locale.US), phone = form(ctx, "phone"), signed = form(ctx, "signature");
			String emailKey = store.fingerprint("email:" + email + "|" + first.toLowerCase(Locale.US)), digits = phone.replaceAll("\\D", ""),
				   phoneKey = digits.length() >= 7 ? store.fingerprint("phone:" + digits + "|" + first.toLowerCase(Locale.US)) : null;
			String address = "trial@" + ServerMain.studioKey(ctx) + "@" + ctx.ip();
			String problem = bookings.waitSeconds(address) > 0 ? "Too many bookings from this address. Please try again later."
				   : slot == null ? "Choose a class from the list (it may have just filled up)."
				   : first.isEmpty() || last.isEmpty() || first.length() > 60 || last.length() > 60 ? "Enter the dancer's first and last name."
				   : parent.isEmpty() || parent.length() > 80 ? "Enter your name." : !Mail.isAddress(email) ? "Enter your email address." : phone.length() > 40 ? "That phone number is too long."
				   : form(ctx, "experience").length() > 1000 || form(ctx, "heard").length() > 200 ? "Keep the experience and how you heard about us shorter."
				   : s.waiverForm() != null && (signed.length() < 2 || signed.length() > 100 || !"on".equals(ctx.formParam("agree"))) ? "Type your full name and tick the box to sign the waiver."
				   : null;
			if ( problem == null ) problem = newcomerProblem(store, emailKey, phoneKey, s);
			if ( problem == null && s.price() > 0 && !CardPayments.available(site, ctx) ) problem = "Online payment isn't set up yet; please contact the studio.";
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				bookPage(ctx, problem);
				return;
			}
			bookings.failed(address);
			String waiver = s.waiverForm();
			Long id = Sql.one(store, "insert into trials (studio_id, class_name, class_date, class_time, level, first_name, last_name, birth, experience, parent_name, email, phone, heard, email_key, phone_key, "
				   + "waiver_form, waiver_version, waiver_name, waiver_signed, price) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
				   slot.className(), java.sql.Date.valueOf(slot.date()), slot.time(), slot.level(), sealed(store, first), sealed(store, last), sealed(store, birth.toString()),
				   sealed(store, form(ctx, "experience")), sealed(store, parent), sealed(store, email), sealed(store, phone), sealed(store, form(ctx, "heard")), emailKey, phoneKey,
				   waiver, waiver == null ? null : forms().version(waiver), waiver == null ? null : sealed(store, signed), waiver == null ? null : java.sql.Timestamp.from(Instant.now()), s.price());
			if ( s.price() == 0 ) {
				booked(store, ServerMain.studioKey(ctx), id);
				Web.render(ctx, ParentPages.outside(ctx, new View("Trial booked", null).add(View.Block.note(null, "Thank you! " + first + " is booked for " + slot.label() + ". We've emailed the details to " + email + ".", List.of()))));
				return;
			}
			String account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx)).connected(), back = site.origin(ctx) + "/trial";
			BillingPages.redirectTo(ctx, () -> {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("mode", "payment");
				params.put("payment_method_types[0]", "card");
				params.put("line_items[0][price_data][currency]", "usd");
				params.put("line_items[0][price_data][unit_amount]", String.valueOf(s.price()));
				params.put("line_items[0][price_data][product_data][name]", "Trial class: " + slot.label());
				params.put("line_items[0][quantity]", "1");
				params.put("expires_at", String.valueOf(Instant.now().getEpochSecond() + 31 * 60));
				params.put("customer_email", email);
				params.put("metadata[studio]", ServerMain.studioKey(ctx));
				params.put("metadata[kind]", "trial");
				params.put("metadata[trial]", String.valueOf(id));
				params.put("success_url", back + "?paid=1");
				params.put("cancel_url", back);
				var session = site.stripe().post("v1/checkout/sessions", params, account);
				Sql.update(store, "update trials set stripe_session = ? where studio_id = {studio} and id = ?", session.path("id").asText(), id);
				return session.path("url").asText();
			});
		}));

	}

	// ---- money and email ----

	/** A paid trial (a signed event from the studio's own Stripe account): booked once. */
	static void paid ( Web.Site site, String key, long trial, String session, String intent ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A trial payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				List<Object[]> rows = Sql.rows(store, "select status, stripe_session from trials where studio_id = {studio} and id = ?", trial);
				if ( rows.isEmpty() || !session.equals(rows.getFirst()[1]) || "booked".equals(rows.getFirst()[0]) ) return null;
				Sql.update(store, "update trials set payment_intent = ? where studio_id = {studio} and id = ?", intent, trial);
				Trial t = trial(store, trial);
				Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":trial:" + trial), LocalDate.now(), "Trial class: " + t.className() + ", " + t.date().format(StudentPages.DAY)
					   + " (trial " + trial + ")", "Stripe", null, List.of(new Ledger.Line(Ledger.account(store, Payments.CARD), t.price(), null), new Ledger.Line(Ledger.account(store, "tuition"), -t.price(), null))));
				booked(store, key, trial); // a late payment after the hold ran out still books: the family paid
				return null;
			}));
		}

	}

	/** Checkout closed unpaid: the held place goes back. */
	static void expired ( Web.Site site, String key, long trial, String session ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) return;
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> Sql.update((PostgresStore) studio.store(),
				   "update trials set status = 'cancelled' where studio_id = {studio} and id = ? and status = 'pending' and stripe_session = ?", trial, session)));
		}

	}

	/** Books the trial and emails the parent and the class's teacher. */
	private static void booked ( PostgresStore store, String key, long id ) throws Exception {

		Sql.update(store, "update trials set status = 'booked' where studio_id = {studio} and id = ?", id);
		Trial t = trial(store, id);
		String when = t.className() + " on " + t.date().format(OPTION) + " (" + t.date().format(StudentPages.DAY) + "), " + t.time();
		Mail.queue(store, studioName(), new Mail.Message(t.email(), Payments.studioEmail(store, key), "Trial class booked: " + t.first(),
			   "Hello " + t.parent() + ",\n\n" + t.first() + " is booked for a trial class: " + when + "." + (t.price() > 0 ? " Paid: " + Ledger.money(t.price()) + "." : "")
			   + "\n\nPlease arrive a few minutes early. Reply to this email if anything changes."), "trial-booked:" + id);
		Rosters.SchoolClass c = Rosters.classes().get(t.className());
		String teacher = c == null ? null : teacherEmail(c.teacher());
		if ( teacher != null )
			Mail.queue(store, studioName(), new Mail.Message(teacher, null, "Trial student: " + t.className() + ", " + t.date().format(StudentPages.DAY),
				   t.child() + " (age " + Period.between(t.birth(), t.date()).getYears() + ") is coming for a trial class: " + when + "."
				   + (t.experience().isEmpty() ? "" : "\nExperience: " + t.experience()) + "\nParent: " + t.parent() + (t.phone().isEmpty() ? "" : ", " + t.phone())), "trial-teacher:" + id);
		ServerMain.LOG.info("Trial booked: studio=" + key + " trial=" + id);

	}

	/** The day after each trial, a follow-up to the family (once). Run hourly. */
	static void followUp ( StudioDirectory studios, LocalDate today ) throws Exception {

		if ( studios.database() == null ) return;
		List<String> keys = new ArrayList<>();
		try ( Connection c = studios.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select distinct s.subdomain from studios s join trials t on t.studio_id = s.id where t.status = 'booked' and t.class_date = ?") ) {
			q.setDate(1, java.sql.Date.valueOf(today.minusDays(1)));
			try ( ResultSet r = q.executeQuery() ) { while ( r.next() ) keys.add(r.getString(1)); }
		}
		for ( String key : keys ) {
			Studio studio = studios.find(key);
			if ( studio == null ) continue;
			try {
				synchronized ( studio ) {
					studio.run(() -> SignedIn.run(null, () -> {
						PostgresStore store = (PostgresStore) studio.store();
						for ( Object[] r : Sql.rows(store, "select id from trials where studio_id = {studio} and status = 'booked' and class_date = ?", java.sql.Date.valueOf(today.minusDays(1))) ) {
							Trial t = trial(store, ((Number) r[0]).longValue());
							Mail.queue(store, studioName(), new Mail.Message(t.email(), Payments.studioEmail(store, key), "How was " + t.first() + "'s trial class?",
								   "Hello " + t.parent() + ",\n\nThank you for bringing " + t.first() + " to " + t.className() + " yesterday. We hope they loved it!"
								   + "\n\nIf you'd like to join, just reply to this email and we'll find the right class."), "trial-followup:" + t.id());
						}
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Trial follow-ups failed for a studio: studio=" + key, e);
			}
		}

	}

	// ---- reading ----

	static Settings settings ( PostgresStore store ) throws Exception {

		List<Object[]> rows = Sql.rows(store, "select price, max_trials, days_ahead, waiver_form from trial_settings where studio_id = {studio}");
		if ( rows.isEmpty() ) return Settings.DEFAULT;
		Object[] r = rows.getFirst();
		String waiver = (String) r[3];
		return new Settings(((Number) r[0]).longValue(), ((Number) r[1]).intValue(), ((Number) r[2]).intValue(), waiver != null && forms().isActive(waiver) ? waiver : null);

	}

	static List<Level> levels ( PostgresStore store ) throws Exception {

		Map<String, Level> set = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select level, min_age, max_age from trial_levels where studio_id = {studio}") )
			set.put((String) r[0], new Level((String) r[0], r[1] == null ? null : ((Number) r[1]).intValue(), r[2] == null ? null : ((Number) r[2]).intValue()));
		List<Level> ordered = new ArrayList<>();
		for ( String l : Rosters.levelOrder() ) if ( set.containsKey(l) ) ordered.add(set.get(l));
		return ordered;

	}

	/** The coming classes (from tomorrow, within the days ahead) a child born on birth can try: their age fits the level, and the class isn't full that day. */
	static List<Slot> slots ( PostgresStore store, LocalDate birth, Settings s ) throws Exception {

		List<Level> levels = levels(store);
		Map<String, Rosters.SchoolClass> classes = Rosters.classes();
		Map<String, String> active = Rosters.activeLevels();
		var changes = Rosters.changes(store);
		Rosters.Limits limits = Rosters.limits(store);
		List<Slot> slots = new ArrayList<>();
		for ( int d = 1; d <= s.daysAhead(); d++ ) {
			LocalDate day = LocalDate.now().plusDays(d);
			int age = Period.between(birth, day).getYears();
			List<Map<EntityField, String>> held = new ArrayList<>(EntityMapper.get(SchedulesRegistry.class).getClassesOn(day));
			held.sort(java.util.Comparator.comparing(c -> String.valueOf(c.get(START_TIME))));
			for ( var c : held ) {
				Rosters.SchoolClass sc = classes.get(c.get(NAME));
				if ( sc == null ) continue;
				Level fit = levels.stream().filter(l -> sc.levels().contains(l.level()) && l.fits(age)).findFirst().orElse(null);
				if ( fit == null ) continue;
				int coming = Rosters.roster(sc, active, changes).size() + trialsOn(store, sc.name(), day);
				if ( Rosters.count(sc, coming, limits).full() ) continue;
				slots.add(new Slot(day, sc.name(), SchedulesRegistry.displayTime(c.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(c.get(END_TIME)), fit.level()));
			}
		}
		return slots;

	}

	/** Trials booked (or being paid for) in this class that day. */
	private static int trialsOn ( PostgresStore store, String className, LocalDate day ) throws Exception {

		Long n = Sql.one(store, "select count(*) from trials where studio_id = {studio} and class_name = ? and class_date = ? and (status = 'booked' or status = 'pending' and created > now() - make_interval(mins => ?))",
			   className, java.sql.Date.valueOf(day), HOLD_MINUTES);
		return n == null ? 0 : n.intValue();

	}

	/** Why this newcomer (the same email or phone, with the same child's first name) can't book another trial, or null. */
	private static String newcomerProblem ( PostgresStore store, String emailKey, String phoneKey, Settings s ) throws Exception {

		String same = "studio_id = {studio} and (email_key = ? or phone_key = ?)";
		Long blocked = Sql.one(store, "select count(*) from trials where " + same + " and outcome in ('student', 'no_more')", emailKey, phoneKey == null ? "" : phoneKey);
		if ( blocked != null && blocked > 0 ) return "We already know this dancer. Please contact the studio to book a class.";
		Long had = Sql.one(store, "select count(*) from trials where " + same + " and (status = 'booked' or status = 'pending' and created > now() - make_interval(mins => ?))",
			   emailKey, phoneKey == null ? "" : phoneKey, HOLD_MINUTES);
		return had != null && had >= s.maxTrials() ? "This dancer has already booked " + (s.maxTrials() == 1 ? "a trial class" : s.maxTrials() + " trial classes") + ". Please contact the studio to join." : null;

	}

	private static final String TRIAL = "select id, class_name, class_date, class_time, level, first_name, last_name, birth, experience, parent_name, email, phone, heard, waiver_name, waiver_signed, "
		   + "status, outcome, price, payment_intent, student_id from trials where studio_id = {studio}";

	private static Trial trial ( PostgresStore store, Object[] r ) {

		return new Trial(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), (String) r[3], (String) r[4], opened(store, r[5]), opened(store, r[6]),
			   LocalDate.parse(opened(store, r[7])), opened(store, r[8]), opened(store, r[9]), opened(store, r[10]), opened(store, r[11]), opened(store, r[12]),
			   r[13] == null ? null : opened(store, r[13]), r[14] == null ? null : ((java.sql.Timestamp) r[14]).toInstant(), (String) r[15], (String) r[16], ((Number) r[17]).longValue(),
			   (String) r[18], (String) r[19]);

	}

	private static Trial trial ( PostgresStore store, long id ) throws Exception {

		List<Object[]> rows = Sql.rows(store, TRIAL + " and id = ?", id);
		return rows.isEmpty() ? null : trial(store, rows.getFirst());

	}

	/** The class's trials from today on, for its roster: a Trial tag and the parent's phone. */
	static View.Block forRoster ( PostgresStore store, String className ) throws Exception {

		List<View.Row> rows = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, TRIAL + " and class_name = ? and status = 'booked' and class_date >= current_date order by class_date, id", className) ) {
			Trial t = trial(store, r);
			rows.add(new View.Row(List.of(View.Cell.of(t.date().format(StudentPages.DAY)), View.Cell.of(t.child()), new View.Cell("Trial", null, true),
				   View.Cell.of(String.valueOf(Period.between(t.birth(), t.date()).getYears())), View.Cell.of(t.parent() + (t.phone().isEmpty() ? "" : ", " + t.phone()))), List.of()));
		}
		return View.Block.table("Trial students", new View.Table(List.of("Day", "Dancer", "", "Age", "Parent"), rows, "No trials booked."), List.of());

	}

	/** The studio's data download: every trial. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("trial,class,date,level,first_name,last_name,birth,parent,email,phone,experience,heard,waiver_signed_by,status,outcome,price,student\n");
		for ( Object[] r : Sql.rows(store, TRIAL + " order by id") ) {
			Trial t = trial(store, r);
			csv.append(String.join(",", java.util.stream.Stream.of(String.valueOf(t.id()), t.className(), t.date().toString(), t.level(), t.first(), t.last(), t.birth().toString(), t.parent(), t.email(),
				   t.phone(), t.experience(), t.heard(), t.waiverName() == null ? "" : t.waiverName(), t.status(), t.outcome() == null ? "" : t.outcome(), Payments.dollars(t.price()),
				   t.student() == null ? "" : t.student()).map(Rosters::cell).toList())).append('\n');
		}
		return csv.toString();

	}

	/** The teacher's email, from the class's teacher (an ID or a full name), or null. */
	private static String teacherEmail ( String teacher ) {

		if ( teacher == null || teacher.isBlank() ) return null;
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		for ( String id : teachers.getOrderedIDs() ) {
			String name = teachers.getFieldValue(id, FIRST_NAME) + " " + teachers.getFieldValue(id, LAST_NAME), email = teachers.getFieldValue(id, EMAIL);
			if ( (id.equals(teacher) || name.equalsIgnoreCase(teacher.strip())) && Mail.isAddress(email) ) return email;
		}
		return null;

	}

	// ---- helpers ----

	interface StaffWork { String run ( PostgresStore store ) throws Exception; }

	interface TrialWork { String run ( PostgresStore store, Trial trial ) throws Exception; }

	private static void staff ( Context ctx, StaffWork work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String next = work.run(store);
		if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static void onTrial ( Context ctx, TrialWork work ) throws Exception {

		staff(ctx, store -> {
			Trial t = ctx.pathParam("t").matches("\\d{1,18}") ? trial(store, Long.parseLong(ctx.pathParam("t"))) : null;
			if ( t == null || t.status().equals("pending") ) {
				Web.notFound(ctx);
				return "";
			}
			return work.run(store, t);
		});

	}

	private static FormsRegistry forms () { return EntityMapper.get(FormsRegistry.class); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

	private static byte[] sealed ( PostgresStore store, String text ) { return store.seal(text.getBytes(StandardCharsets.UTF_8), "trial"); }

	private static String opened ( PostgresStore store, Object sealed ) { return sealed == null ? "" : new String(store.open((byte[]) sealed, "trial"), StandardCharsets.UTF_8); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static LocalDate date ( String text ) {

		try {
			LocalDate d = text == null || text.isBlank() ? null : LocalDate.parse(text.strip(), StudentPages.DAY);
			return d == null || d.isAfter(LocalDate.now()) || d.isBefore(LocalDate.now().minusYears(100)) ? null : d;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static Long cents ( String text ) {

		if ( text.isEmpty() ) return 0L;
		try {
			long c = Ledger.cents(text.replace("$", "").replace(",", ""));
			return c < 0 || c > 100_000 ? null : c;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

	private static String page ( Trial t ) { return BASE + "/" + t.id(); }

	private static String state ( Trial t ) {

		if ( t.status().equals("cancelled") ) return "Cancelled";
		if ( t.outcome() != null ) return switch ( t.outcome() ) {
			case "student" -> "Became a student";
			case "no_more" -> "Came; no more trials";
			default -> "Didn't come";
		};
		return t.date().isAfter(LocalDate.now()) ? "Booked" : "To record";

	}

	// ---- pages ----

	private static void list ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			Settings s = settings(store);
			List<Level> levels = levels(store);
			View view = new View("Trial classes", "/students");
			List<View.Row> rows = new ArrayList<>();
			for ( Object[] r : Sql.rows(store, TRIAL + " and status <> 'pending' order by (outcome is null and status = 'booked') desc, class_date desc, id desc limit 200") ) {
				Trial t = trial(store, r);
				String st = state(t);
				rows.add(new View.Row(List.of(View.Cell.link(t.child(), page(t)), View.Cell.of(t.date().format(StudentPages.DAY)), View.Cell.of(t.className()), View.Cell.of(t.parent()),
					   new View.Cell(st, null, st.equals("To record"))), List.of()));
			}
			view.add(View.Block.table("Bookings", new View.Table(List.of("Dancer", "Day", "Class", "Parent", "Status"), rows, "No trials booked yet."),
				   List.of(View.Action.link("Public trial page", "/trial"), View.Action.link("Earlier trial requests", "/students/trials"))));
			if ( levels.isEmpty() ) view.add(View.Block.note(null, "Families can't book yet: add the levels that take trial students below.", List.of()));
			List<View.Row> levelRows = new ArrayList<>();
			for ( Level l : levels )
				levelRows.add(new View.Row(List.of(View.Cell.of(l.level()), View.Cell.of(l.ages())), List.of(View.Action.danger("Remove", BASE + "/levels?remove=" + StudentPages.enc(l.level()), "Stop trials in " + l.level() + "?"))));
			view.add(View.Block.table("Levels that take trial students", new View.Table(List.of("Level", "Ages"), levelRows, "None yet."), List.of()));
			List<String> all = Rosters.levelOrder();
			if ( !all.isEmpty() )
				view.add(View.Block.form("Take trial students in a level", "Families see this level's classes when the child's age fits. Leave an age empty for no limit.",
					   new View.Inline(BASE + "/levels", List.of(new View.Filter("level", "Level", all.getFirst(), all), new View.Filter("min", "Youngest age", "", null), new View.Filter("max", "Oldest age", "", null)), "Save")));
			List<String> waivers = new ArrayList<>(List.of("None"));
			forms().active().forEach(f -> waivers.add(forms().title(f)));
			view.add(View.Block.form("Trial settings", null, new View.Inline(BASE + "/settings", List.of(new View.Filter("price", "Price per trial ($, 0: free)", Payments.dollars(s.price()), null),
				   new View.Filter("max", "Trials per newcomer", String.valueOf(s.maxTrials()), null), new View.Filter("ahead", "Book up to (days ahead)", String.valueOf(s.daysAhead()), null),
				   new View.Filter("waiver", "Waiver to sign", s.waiverForm() == null ? "None" : forms().title(s.waiverForm()), waivers)), "Save")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void trialPage ( Context ctx ) throws Exception {

		onTrial(ctx, ( store, t ) -> {
			List<View.Fact> facts = new ArrayList<>(List.of(new View.Fact("Class", t.className() + ", " + t.date().format(OPTION) + " " + t.date().format(StudentPages.DAY) + ", " + t.time()),
				   new View.Fact("Level", t.level()), new View.Fact("Dancer", t.child() + ", born " + t.birth().format(StudentPages.DAY) + " (age " + Period.between(t.birth(), t.date()).getYears() + ")"),
				   new View.Fact("Parent", t.parent()), new View.Fact("Email", t.email()), new View.Fact("Status", state(t))));
			if ( !t.phone().isEmpty() ) facts.add(new View.Fact("Phone", t.phone()));
			if ( !t.experience().isEmpty() ) facts.add(new View.Fact("Experience", t.experience()));
			if ( !t.heard().isEmpty() ) facts.add(new View.Fact("Heard about us", t.heard()));
			if ( t.waiverName() != null ) facts.add(new View.Fact("Waiver", "Signed by " + t.waiverName() + " on " + t.waiverSigned().atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(StudentPages.DAY)));
			if ( t.price() > 0 ) facts.add(new View.Fact("Paid", Ledger.money(t.price())));
			List<View.Action> actions = new ArrayList<>();
			if ( t.student() != null ) actions.add(View.Action.link("Student page", "/students/" + t.student()));
			if ( t.status().equals("booked") && t.outcome() == null )
				actions.add(View.Action.danger("Cancel the trial", page(t) + "/cancel", "Cancel " + t.first() + "'s trial" + (t.price() > 0 ? " and refund " + Ledger.money(t.price()) : "") + "? The family is emailed."));
			View view = new View("Trial: " + t.child(), BASE).add(View.Block.facts(null, facts, actions));
			if ( t.status().equals("booked") && t.outcome() == null && !t.date().isAfter(LocalDate.now()) )
				view.add(View.Block.form("What happened?", "A new student is filled in from the trial (at its level) and the parent is invited to the portal. \"No more trials\" stops this dancer booking again.",
					   new View.Inline(page(t) + "/outcome", List.of(new View.Filter("outcome", "Outcome", "Make them a student", List.of("Make them a student", "No more trials", "Didn't come"))), "Save")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void bookPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		Settings s = settings(store);
		View view = new View("Book a trial class", null);
		if ( "1".equals(ctx.queryParam("paid")) ) {
			view.add(View.Block.note(null, "Thank you! Your trial class is booked; we've emailed you the details.", List.of()));
			Web.render(ctx, ParentPages.outside(ctx, view));
			return;
		}
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		String typed = ctx.formParam("birth") != null ? ctx.formParam("birth") : ctx.queryParam("birth");
		LocalDate birth = date(typed);
		if ( birth == null ) {
			view.add(View.Block.form("When was the dancer born?", "We'll show the classes that fit their age." + (typed == null || typed.isBlank() ? "" : " Enter the date as MM/DD/YYYY."),
				   new View.Inline("/trial", List.of(new View.Filter("birth", "Date of birth (MM/DD/YYYY)", "", null)), "Show classes")));
			Web.render(ctx, ParentPages.outside(ctx, view));
			return;
		}
		List<Slot> slots = slots(store, birth, s);
		if ( slots.isEmpty() ) {
			view.add(View.Block.note(null, "There are no open trial classes for this age in the next " + s.daysAhead() + " days. Please contact the studio and we'll find a time.", List.of(View.Action.link("Change the date of birth", "/trial"))));
			Web.render(ctx, ParentPages.outside(ctx, view));
			return;
		}
		List<String> options = slots.stream().map(Slot::label).toList();
		List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("slot", "Class", options.getFirst(), options), new View.Filter("birth", "Date of birth", birth.format(StudentPages.DAY), null),
			   new View.Filter("first", "Dancer's first name", "", null), new View.Filter("last", "Dancer's last name", "", null), new View.Filter("experience", "Dance experience (optional)", "", null),
			   new View.Filter("parent", "Your name", "", null), new View.Filter("email", "Email", "", null), new View.Filter("phone", "Phone", "", null),
			   new View.Filter("heard", "How did you hear about us? (optional)", "", null)));
		String note = s.price() > 0 ? "A trial class is " + Ledger.money(s.price()) + ", paid by card on the next page." : "Trial classes are free.";
		if ( s.waiverForm() != null ) {
			fields.add(new View.Filter("signature", "Sign the waiver: type your full name", "", null));
			fields.add(View.Filter.checkbox("agree", "I've read the waiver and agree to it"));
		}
		view.add(View.Block.form("Book a trial class", note, new View.Inline("/trial", fields, s.price() > 0 ? "Continue to payment" : "Book")));
		if ( s.waiverForm() != null ) view.add(View.Block.note("Waiver", forms().title(s.waiverForm()), List.of(View.Action.link("Read the waiver (PDF)", "/trial/waiver"))));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

}
