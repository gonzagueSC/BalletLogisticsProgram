package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Masterclasses: a class on one day with its own price and sign-ups, usually with a guest teacher (name, bio, photo and
 * fee). Staff with Schedules set it up and open it. Students sign up in the portal (or staff add them) and the price
 * goes on the family's balance; outside dancers sign up on the public link and pay by card, their place held while they
 * pay. It holds as many as its own cap, or its room's limit; when full, an optional waitlist takes names, and staff move
 * people in when a place opens (a student is charged, an outside dancer is emailed a link to pay). Paying the guest is
 * booked as "Guest teacher fees" (Finances). Open masterclasses show on the website's schedule embed.
 */
final class MasterclassPages {

	private MasterclassPages () { }

	private static final String BASE = "/masterclasses";
	private static final String NO_STUDIO_TEACHER = "None";
	private static final int HOLD_MINUTES = 40;
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US);

	record Guest( long id, String name, String email, String bio, Long photo ) { }

	record Masterclass( long id, String title, LocalDate day, String starts, String ends, String room, List<String> levels, boolean outside, long price, Integer capacity,
	                    boolean waitlist, boolean open, String details, Long guest, long guestFee, Instant feePaid ) {

		String when () { return day.format(DAY) + ", " + starts + " – " + ends; }

		boolean forLevel ( String level ) { return levels.isEmpty() || levels.contains(level); }

	}

	record Signup( long id, String student, String name, String email, String phone, String status, long charged, long paid, String intent ) {

		boolean outsider () { return student == null; }

	}

	static void register ( Web.Site site ) {

		LoginLimiter joins = new LoginLimiter();

		// ---- guest teachers (before /masterclasses/{m}: "guests" isn't a masterclass) ----
		site.get(BASE + "/guests", MasterclassPages::guestsPage);
		site.post(BASE + "/guests", ctx -> staff(ctx, store -> {
			String name = form(ctx, "name"), email = form(ctx, "email"), bio = form(ctx, "bio");
			if ( name.isEmpty() || name.length() > 100 || !email.isEmpty() && !Mail.isAddress(email) || bio.length() > 2000 )
				return refuse(ctx, BASE + "/guests", "A guest teacher needs a name; the email is optional, and the bio is up to 2,000 characters.");
			if ( ctx.queryParam("id") != null ) {
				Guest g = guest(store, ctx.queryParam("id"));
				if ( g == null ) return null;
				Sql.update(store, "update guest_teachers set name = ?, email = ?, bio = ? where studio_id = {studio} and id = ?", name, email, bio, g.id());
			} else Sql.update(store, "insert into guest_teachers (studio_id, name, email, bio) values ({studio}, ?, ?, ?)", name, email, bio);
			return BASE + "/guests";
		}));
		site.post(BASE + "/guests/{g}/remove", ctx -> staff(ctx, store -> {
			Guest g = guest(store, ctx.pathParam("g"));
			if ( g == null ) return null;
			Long teaching = Sql.one(store, "select count(*) from masterclasses where studio_id = {studio} and guest_id = ?", g.id());
			if ( teaching != null && teaching > 0 ) return refuse(ctx, BASE + "/guests", g.name() + " is the guest of " + teaching + (teaching == 1 ? " masterclass" : " masterclasses") + ", so they stay. Change the guest on those first.");
			Sql.update(store, "delete from guest_teachers where studio_id = {studio} and id = ?", g.id());
			return BASE + "/guests";
		}));
		site.post(BASE + "/guests/{g}/photo", ctx -> staff(ctx, store -> {
			Guest g = guest(store, ctx.pathParam("g"));
			if ( g == null ) return null;
			byte[] photo = Uploads.bytes(ctx.uploadedFile("photo"));
			String type = photo == null ? null : Uploads.type(photo, true);
			if ( type == null || type.equals("application/pdf") || type.equals("image/heic") ) return refuse(ctx, BASE + "/guests", "Choose a JPG or PNG photo of up to 10 MB.");
			long file = Uploads.save(store, "photo", null, ctx.uploadedFile("photo").filename(), photo, type, SignedIn.adminID());
			Sql.update(store, "update guest_teachers set photo_file = ? where studio_id = {studio} and id = ?", file, g.id());
			return BASE + "/guests";
		}));
		// a guest's photo is public once they teach an open masterclass (it's on its sign-up page)
		site.config().routes.get(BASE + "/guests/{g}/photo", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			PostgresStore store = Uploads.store();
			Guest g = store == null ? null : guest(store, ctx.pathParam("g"));
			Long open = g == null || g.photo() == null ? null : Sql.one(store, "select count(*) from masterclasses where studio_id = {studio} and guest_id = ? and open", g.id());
			if ( open == null || open == 0 ) {
				Web.notFound(ctx);
				return;
			}
			Uploads.send(ctx, store, Uploads.find(store, g.photo()));
		}));

		site.get(BASE, MasterclassPages::list);
		site.post(BASE, ctx -> staff(ctx, store -> {
			String title = form(ctx, "title"), starts = form(ctx, "starts"), ends = form(ctx, "ends"), room = form(ctx, "room"), capacity = form(ctx, "capacity"), guestName = form(ctx, "guest");
			LocalDate day = date(form(ctx, "day"));
			Long price = cents(form(ctx, "price")), fee = cents(form(ctx, "fee"));
			Guest guest = guests(store).stream().filter(g -> g.name().equals(guestName)).findFirst().orElse(null);
			if ( title.isEmpty() || title.length() > 100 || day == null || starts.isEmpty() || ends.isEmpty() || starts.length() > 20 || ends.length() > 20 || Core.Utilities.FieldRules.timeRange(starts + " - " + ends) == null || price == null || fee == null
				   || !capacity.matches("|[1-9]\\d{0,3}") || !room.equals(NO_ROOM) && !rooms().contains(room) || !guestName.equals(NO_GUEST) && guest == null )
				return refuse(ctx, BASE, "A masterclass needs a title, a day (MM/DD/YYYY), start and end times (ending after it starts), prices in dollars, and its places as a whole number (or empty for the room's limit).");
			String taken = roomTaken(store, day, starts, ends, room, -1);
			if ( taken != null ) return refuse(ctx, BASE, room + " is already taken then by " + taken + ". Pick another room or time.");
			Long id = Sql.one(store, "insert into masterclasses (studio_id, title, day, starts, ends, room, price, capacity, guest_id, guest_fee) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
				   title, java.sql.Date.valueOf(day), starts, ends, room.equals(NO_ROOM) ? "" : room, price, capacity.isEmpty() ? null : Integer.parseInt(capacity), guest == null ? null : guest.id(), fee);
			return BASE + "/" + id;
		}));
		site.get(BASE + "/{m}", MasterclassPages::overview);
		site.post(BASE + "/{m}/delete", ctx -> onClass(ctx, ( store, m ) -> {
			if ( signupCount(store, m) > 0 ) return refuse(ctx, page(m), "Someone has signed up, so it can't be deleted. Archive it instead: its sign-ups and payments are kept.");
			Sql.update(store, "delete from masterclasses where studio_id = {studio} and id = ?", m.id());
			return BASE;
		}));
		site.post(BASE + "/{m}/archive", ctx -> onClass(ctx, ( store, m ) -> {
			Sql.update(store, "update masterclasses set archived = true, open = false where studio_id = {studio} and id = ?", m.id());
			return BASE;
		}));
		site.post(BASE + "/{m}/details", ctx -> onClass(ctx, ( store, m ) -> {
			String title = form(ctx, "title"), starts = form(ctx, "starts"), ends = form(ctx, "ends"), room = form(ctx, "room"), capacity = form(ctx, "capacity"), guestName = form(ctx, "guest");
			LocalDate day = date(form(ctx, "day"));
			Long price = cents(form(ctx, "price")), fee = cents(form(ctx, "fee"));
			Guest guest = guests(store).stream().filter(g -> g.name().equals(guestName)).findFirst().orElse(null);
			if ( title.isEmpty() || title.length() > 100 || day == null || starts.isEmpty() || ends.isEmpty() || starts.length() > 20 || ends.length() > 20 || Core.Utilities.FieldRules.timeRange(starts + " - " + ends) == null || price == null || fee == null
				   || !capacity.matches("|[1-9]\\d{0,3}") || !room.equals(NO_ROOM) && !rooms().contains(room) || !guestName.equals(NO_GUEST) && guest == null )
				return refuse(ctx, page(m), "A masterclass needs a title, a day (MM/DD/YYYY), start and end times (ending after it starts), prices in dollars, and its places as a whole number (or empty for the room's limit).");
			String taken = roomTaken(store, day, starts, ends, room, m.id());
			if ( taken != null ) return refuse(ctx, page(m), room + " is already taken then by " + taken + ". Pick another room or time.");
			if ( m.feePaid() != null && (fee != m.guestFee() || guest == null || guest.id() != m.guest()) ) return refuse(ctx, page(m), "The guest's fee is already paid, so the guest and fee stay as they are.");
			Sql.update(store, "update masterclasses set title = ?, day = ?, starts = ?, ends = ?, room = ?, price = ?, capacity = ?, guest_id = ?, guest_fee = ? where studio_id = {studio} and id = ?",
				   title, java.sql.Date.valueOf(day), starts, ends, room.equals(NO_ROOM) ? "" : room, price, capacity.isEmpty() ? null : Integer.parseInt(capacity), guest == null ? null : guest.id(), fee, m.id());
			return page(m);
		}));
		site.post(BASE + "/{m}/studio-teacher", ctx -> onClass(ctx, ( store, m ) -> { // paid on top through Payroll
			String chosen = form(ctx, "teacher");
			String admin = Payroll.teaching().entrySet().stream().filter(e -> e.getValue().equals(chosen)).map(Map.Entry::getKey).findFirst().orElse(null);
			Long fee = cents(form(ctx, "fee"));
			if ( fee == null || admin == null && !chosen.equals(NO_STUDIO_TEACHER) ) return refuse(ctx, page(m), "Pick one of the studio's teachers (or none) and their fee in dollars.");
			Sql.update(store, "update masterclasses set studio_teacher = ?, studio_fee = ? where studio_id = {studio} and id = ?", admin, admin == null ? 0 : fee, m.id());
			return page(m);
		}));
		site.post(BASE + "/{m}/settings", ctx -> onClass(ctx, ( store, m ) -> {
			List<String> levels = ctx.formParams("levels").stream().filter(Rosters.levelOrder()::contains).distinct().toList();
			if ( form(ctx, "details").length() > 2000 ) return refuse(ctx, page(m), "Keep the details under 2,000 characters.");
			Sql.update(store, "update masterclasses set open = ?, outside = ?, waitlist = ?, levels = ?, details = ? where studio_id = {studio} and id = ?", "Open for sign-ups".equals(form(ctx, "open")),
				   "Yes".equals(form(ctx, "outside")), "Yes".equals(form(ctx, "waitlist")), String.join("|", levels), form(ctx, "details"), m.id());
			return page(m);
		}));
		site.post(BASE + "/{m}/students", ctx -> onClass(ctx, ( store, m ) -> {
			String picked = form(ctx, "student"), student = picked.contains(" · ") ? picked.substring(picked.lastIndexOf(" · ") + 3) : "";
			if ( !Rosters.activeLevels().containsKey(student) ) return refuse(ctx, page(m), "Choose one of the studio's active students.");
			String problem = signStudentUp(store, ServerMain.studioKey(ctx), m, student, SignedIn.adminID());
			return problem == null ? page(m) : refuse(ctx, page(m), problem);
		}));
		site.post(BASE + "/{m}/signups/{s}/admit", ctx -> onSignup(ctx, ( store, m, s ) -> {
			if ( !s.status().equals("waitlist") ) return refuse(ctx, page(m), "Only someone on the waitlist can be moved in.");
			if ( left(store, m) <= 0 && ctx.queryParam("anyway") == null ) return refuse(ctx, page(m), "The masterclass is full. Cancel someone first, or raise its places.");
			admit(site, ctx, store, m, s);
			return page(m);
		}));
		site.post(BASE + "/{m}/signups/{s}/cancel", ctx -> onSignup(ctx, ( store, m, s ) -> {
			if ( s.status().equals("cancelled") ) return page(m);
			if ( s.paid() > 0 && !Session.allows(PERM_FINANCES) ) return refuse(ctx, page(m), "This dancer paid by card: cancelling refunds them, which needs Finances.");
			cancel(site, ctx, store, m, s);
			return page(m);
		}));
		site.post(BASE + "/{m}/guest-paid", ctx -> onClass(ctx, ( store, m ) -> {
			if ( !Session.allows(PERM_FINANCES) ) return refuse(ctx, page(m), "Recording the guest's fee needs Finances.");
			String from = Map.of("Bank", "bank", "Cash drawer", "cash", "Card payments (at Stripe)", Payments.CARD).get(form(ctx, "from"));
			if ( m.guest() == null || m.guestFee() == 0 || m.feePaid() != null || from == null ) return refuse(ctx, page(m), "Record a guest's fee once, from the bank, the cash drawer or Stripe.");
			Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":guest-fee:" + m.id()), Core.Utilities.Chronos.today(), "Guest teacher fee: " + guestName(store, m) + ", " + m.title(),
				   SignedIn.adminID(), null, List.of(new Ledger.Line(Ledger.account(store, "guest_teachers"), m.guestFee(), null), new Ledger.Line(Ledger.account(store, from), -m.guestFee(), null))));
			Sql.update(store, "update masterclasses set fee_paid = now(), fee_paid_by = ? where studio_id = {studio} and id = ?", SignedIn.adminID(), m.id());
			return page(m);
		}));

		// ---- outside dancers ----
		site.config().routes.get(BASE + "/{m}/join", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> joinPage(ctx, null)));
		site.config().routes.post(BASE + "/{m}/join", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			PostgresStore store = Uploads.store();
			Masterclass m = store == null ? null : masterclass(store, ctx.pathParam("m"));
			if ( m == null || !m.open() || !m.outside() || m.day().isBefore(Core.Utilities.Chronos.today()) ) {
				Web.notFound(ctx);
				return;
			}
			String name = form(ctx, "name"), email = form(ctx, "email"), phone = form(ctx, "phone");
			boolean full = left(store, m) <= 0, pay = !full && m.price() > 0;
			String address = "masterclass@" + ServerMain.studioKey(ctx) + "@" + ServerMain.clientIp(ctx);
			String problem = joins.waitSeconds(address) > 0 ? "Too many sign-ups from this address. Try again later."
				   : name.isEmpty() || name.length() > 80 ? "Enter the dancer's name." : !Mail.isAddress(email) ? "Enter an email address." : phone.length() > 40 ? "That phone number is too long."
				   : full && !m.waitlist() ? "Sorry, this masterclass is full."
				   : pay && !CardPayments.available(site, ctx) ? "Online payment isn't set up yet; please contact the studio." : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				joinPage(ctx, problem);
				return;
			}
			joins.failed(address);
			Long id = Sql.one(store, "insert into masterclass_signups (studio_id, masterclass_id, name, email, phone, status) values ({studio}, ?, ?, ?, ?, ?) returning id", m.id(),
				   sealed(store, name), sealed(store, email), sealed(store, phone), full ? "waitlist" : pay ? "pending" : "in");
			if ( !pay ) {
				Mail.queue(store, studioName(), new Mail.Message(email, Payments.studioEmail(store, ServerMain.studioKey(ctx)), (full ? "Waitlist: " : "You're in: ") + m.title(), "Hello " + name + ",\n\n"
					   + (full ? "You're on the waitlist for " + m.title() + " (" + m.when() + "). We'll email you if a place opens." : "You're signed up for " + m.title() + ", " + m.when() + "."
					   + (m.details().isEmpty() ? "" : "\n\n" + m.details()))), "masterclass-" + (full ? "waitlist" : "in") + ":" + id);
				Web.render(ctx, ParentPages.outside(ctx, new View(full ? "On the waitlist" : "Signed up", null).add(View.Block.note(null, full ? "Thank you! You're on the waitlist; we'll email "
					   + email + " if a place opens." : "Thank you! We've emailed the details to " + email + ".", List.of()))));
				return;
			}
			checkout(site, ctx, store, m, id, email, site.origin(ctx) + BASE + "/" + m.id() + "/join");
		}));
		// an outside dancer offered a place from the waitlist pays here
		site.config().routes.get(BASE + "/pay/{token}", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			PostgresStore store = Uploads.store();
			String token = ctx.pathParam("token");
			List<Object[]> rows = store == null || !token.matches("[A-Za-z0-9_-]{24}") ? List.of() : Sql.rows(store,
				   "select id, masterclass_id from masterclass_signups where studio_id = {studio} and pay_token = ? and status = 'pending'", token);
			Masterclass m = rows.isEmpty() ? null : masterclass(store, String.valueOf(rows.getFirst()[1]));
			if ( m == null || m.day().isBefore(Core.Utilities.Chronos.today()) || !CardPayments.available(site, ctx) ) {
				Web.notFound(ctx);
				return;
			}
			long id = ((Number) rows.getFirst()[0]).longValue();
			checkout(site, ctx, store, m, id, signup(store, id).email(), site.origin(ctx) + BASE + "/" + m.id() + "/join");
		}));

		// ---- the parent portal ----
		site.config().routes.get("/parent/masterclasses", ParentPages.parentPage(site, false, MasterclassPages::portal));
		site.config().routes.post("/parent/masterclasses/{m}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			Masterclass m = store == null ? null : masterclass(store, ctx.pathParam("m"));
			String parent = ParentPages.signedIn(ctx), child = form(ctx, "child");
			String student = ParentPages.parents().children(parent).stream().filter(s -> students().getDisplay(s).equals(child)).findFirst().orElse(null);
			if ( m == null || !m.open() || m.day().isBefore(Core.Utilities.Chronos.today()) || student == null || !m.forLevel(Rosters.activeLevels().getOrDefault(student, "")) ) {
				Web.notFound(ctx);
				return;
			}
			String problem = signStudentUp(store, ServerMain.studioKey(ctx), m, student, "parent:" + parent);
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				Web.render(ctx, new View("Not signed up", "/parent/masterclasses").add(View.Block.note(null, problem, List.of(View.Action.link("Back", "/parent/masterclasses")))));
				return;
			}
			ctx.redirect("/parent/masterclasses");
		}));

	}

	// ---- signing up and money ----

	/** Signs a student up (or onto the waitlist), charging their balance; the reason it can't, or null. */
	private static String signStudentUp ( PostgresStore store, String key, Masterclass m, String student, String by ) throws Exception {

		Long already = Sql.one(store, "select count(*) from masterclass_signups where studio_id = {studio} and masterclass_id = ? and student_id = ? and status <> 'cancelled'", m.id(), student);
		if ( already != null && already > 0 ) return students().getDisplay(student) + " is already signed up.";
		boolean full = left(store, m) <= 0;
		if ( full && !m.waitlist() ) return m.title() + " is full.";
		Long id = Sql.one(store, "insert into masterclass_signups (studio_id, masterclass_id, student_id, status, added_by) values ({studio}, ?, ?, ?, ?) returning id", m.id(), student, full ? "waitlist" : "in", by);
		if ( !full ) charge(store, m, id, student);
		ServerMain.LOG.info("Masterclass sign-up: studio=" + key + " masterclass=" + m.id() + (full ? " waitlist" : "") + " by=" + by);
		return null;

	}

	/** Puts the price on the student's balance (once per sign-up). */
	private static void charge ( PostgresStore store, Masterclass m, long signup, String student ) throws Exception {

		if ( m.price() == 0 ) return;
		EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, Payments.dollars(m.price()), "Masterclass: " + m.title() + " (" + m.day().format(StudentPages.DAY) + ")",
			   SignedIn.adminID() == null ? "parent" : SignedIn.adminID());
		Sql.update(store, "update masterclass_signups set charged = ? where studio_id = {studio} and id = ?", m.price(), signup);

	}

	/** Moves someone in from the waitlist: a student is charged; an outside dancer is emailed a link to pay (or is in, when it's free). */
	private static void admit ( Web.Site site, Context ctx, PostgresStore store, Masterclass m, Signup s ) throws Exception {

		String key = ServerMain.studioKey(ctx);
		if ( !s.outsider() ) {
			Sql.update(store, "update masterclass_signups set status = 'in' where studio_id = {studio} and id = ?", s.id());
			charge(store, m, s.id(), s.student());
			return;
		}
		if ( m.price() == 0 ) {
			Sql.update(store, "update masterclass_signups set status = 'in' where studio_id = {studio} and id = ?", s.id());
			Mail.queue(store, studioName(), new Mail.Message(s.email(), Payments.studioEmail(store, key), "You're in: " + m.title(), "Hello " + s.name() + ",\n\nA place opened: you're signed up for "
				   + m.title() + ", " + m.when() + "."), "masterclass-in:" + s.id());
			return;
		}
		byte[] bytes = new byte[18];
		RANDOM.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		Sql.update(store, "update masterclass_signups set status = 'pending', pay_token = ? where studio_id = {studio} and id = ?", token, s.id());
		Mail.queue(store, studioName(), new Mail.Message(s.email(), Payments.studioEmail(store, key), "A place opened: " + m.title(), "Hello " + s.name() + ",\n\nA place opened in " + m.title() + " ("
			   + m.when() + "). It's yours once you pay " + Ledger.money(m.price()) + " here:\n" + site.origin(ctx) + BASE + "/pay/" + token), "masterclass-offer:" + s.id());

	}

	/** Cancels a sign-up: a student's charge is credited back, an outside dancer's card payment refunded. */
	private static void cancel ( Web.Site site, Context ctx, PostgresStore store, Masterclass m, Signup s ) throws Exception {

		String key = ServerMain.studioKey(ctx);
		if ( s.charged() > 0 )
			EntityMapper.get(TuitionEntriesRegistry.class).adjust(s.student(), true, Payments.dollars(s.charged()), "Masterclass cancelled: " + m.title(), SignedIn.adminID());
		if ( s.paid() > 0 && s.intent() != null ) {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("payment_intent", s.intent());
			params.put("amount", String.valueOf(s.paid()));
			site.stripe().post("v1/refunds", params, Accounts.account(site.studios().database(), key).connected(), "masterclass-refund-" + key + "-" + s.id());
			Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":masterclass-refund:" + s.id()), Core.Utilities.Chronos.today(), "Masterclass refund: " + m.title(), SignedIn.adminID(), null,
				   List.of(new Ledger.Line(Ledger.account(store, "tuition"), s.paid(), null), new Ledger.Line(Ledger.account(store, Payments.CARD), -s.paid(), null))));
		}
		Sql.update(store, "update masterclass_signups set status = 'cancelled' where studio_id = {studio} and id = ?", s.id());
		if ( s.outsider() )
			Mail.queue(store, studioName(), new Mail.Message(s.email(), Payments.studioEmail(store, key), "Cancelled: " + m.title(), "Hello " + s.name() + ",\n\nYour place in " + m.title() + " ("
				   + m.when() + ") is cancelled" + (s.paid() > 0 ? ", and " + Ledger.money(s.paid()) + " is on its way back to your card." : ".")), "masterclass-cancelled:" + s.id());
		ServerMain.LOG.info("Masterclass sign-up cancelled: studio=" + key + " signup=" + s.id() + " admin=" + SignedIn.adminID());

	}

	private static void checkout ( Web.Site site, Context ctx, PostgresStore store, Masterclass m, long signup, String email, String back ) {

		String account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx)).connected();
		BillingPages.redirectTo(ctx, () -> {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("mode", "payment");
			params.put("payment_method_types[0]", "card");
			params.put("line_items[0][price_data][currency]", Zones.currency());
			params.put("line_items[0][price_data][unit_amount]", String.valueOf(m.price()));
			params.put("line_items[0][price_data][product_data][name]", "Masterclass: " + m.title() + ", " + m.when());
			params.put("line_items[0][quantity]", "1");
			params.put("expires_at", String.valueOf(Instant.now().getEpochSecond() + 31 * 60));
			params.put("customer_email", email);
			params.put("metadata[studio]", ServerMain.studioKey(ctx));
			params.put("metadata[kind]", "masterclass");
			params.put("metadata[signup]", String.valueOf(signup));
			params.put("success_url", back + "?paid=1");
			params.put("cancel_url", back);
			var session = site.stripe().post("v1/checkout/sessions", params, account);
			Sql.update(store, "update masterclass_signups set stripe_session = ?, created = now() where studio_id = {studio} and id = ?", session.path("id").asText(), signup);
			return session.path("url").asText();
		});

	}

	/** An outside dancer paid (a signed event from the studio's own Stripe account): in, booked and emailed, once. */
	static void paid ( Web.Site site, String key, long signup, String session, String intent ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A masterclass payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				List<Object[]> rows = Sql.rows(store, "select status, stripe_session, masterclass_id from masterclass_signups where studio_id = {studio} and id = ?", signup);
				if ( rows.isEmpty() || !session.equals(rows.getFirst()[1]) || "in".equals(rows.getFirst()[0]) ) return null;
				Masterclass m = masterclass(store, String.valueOf(rows.getFirst()[2]));
				Sql.update(store, "update masterclass_signups set status = 'in', paid = ?, payment_intent = ?, pay_token = null where studio_id = {studio} and id = ?", m.price(), intent, signup);
				Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":masterclass:" + signup), Core.Utilities.Chronos.today(), "Masterclass: " + m.title() + " (sign-up " + signup + ")", "Stripe", null,
					   List.of(new Ledger.Line(Ledger.account(store, Payments.CARD), m.price(), null), new Ledger.Line(Ledger.account(store, "tuition"), -m.price(), null))));
				Signup s = signup(store, signup);
				Mail.queue(store, studioName(), new Mail.Message(s.email(), Payments.studioEmail(store, key), "You're in: " + m.title(), "Hello " + s.name() + ",\n\nThank you! You're signed up for "
					   + m.title() + ", " + m.when() + ". Paid: " + Ledger.money(m.price()) + "." + (m.details().isEmpty() ? "" : "\n\n" + m.details())), "masterclass-in:" + signup);
				return null;
			}));
		}

	}

	/** Checkout closed unpaid: the held place goes back (an offered place goes back to the waitlist). */
	static void expired ( Web.Site site, String key, long signup, String session ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) return;
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> Sql.update((PostgresStore) studio.store(), "update masterclass_signups set status = case when pay_token is null then 'cancelled' else 'pending' end "
				   + "where studio_id = {studio} and id = ? and status = 'pending' and stripe_session = ?", signup, session)));
		}

	}

	// ---- reading ----

	private static final String CLASS = "select id, title, day, starts, ends, room, levels, outside, price, capacity, waitlist, open, details, guest_id, guest_fee, fee_paid from masterclasses where studio_id = {studio}";

	private static Masterclass masterclass ( Object[] r ) {

		String levels = (String) r[6];
		return new Masterclass(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), (String) r[3], (String) r[4], (String) r[5],
			   levels.isEmpty() ? List.of() : Arrays.asList(levels.split("\\|")), (Boolean) r[7], ((Number) r[8]).longValue(), r[9] == null ? null : ((Number) r[9]).intValue(), (Boolean) r[10],
			   (Boolean) r[11], (String) r[12], r[13] == null ? null : ((Number) r[13]).longValue(), ((Number) r[14]).longValue(), r[15] == null ? null : ((java.sql.Timestamp) r[15]).toInstant());

	}

	static Masterclass masterclass ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Object[]> rows = Sql.rows(store, CLASS + " and id = ?", Long.parseLong(id));
		return rows.isEmpty() ? null : masterclass(rows.getFirst());

	}

	static List<Masterclass> masterclasses ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Masterclass> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, CLASS + where, values) ) list.add(masterclass(r));
		return list;

	}

	private static final String SIGNUP = "select id, student_id, name, email, phone, status, charged, paid, payment_intent from masterclass_signups where studio_id = {studio}";

	private static Signup signup ( PostgresStore store, Object[] r ) {

		return new Signup(((Number) r[0]).longValue(), (String) r[1], r[2] == null ? null : opened(store, r[2]), r[3] == null ? null : opened(store, r[3]), r[4] == null ? null : opened(store, r[4]),
			   (String) r[5], ((Number) r[6]).longValue(), ((Number) r[7]).longValue(), (String) r[8]);

	}

	private static Signup signup ( PostgresStore store, long id ) throws Exception {

		List<Object[]> rows = Sql.rows(store, SIGNUP + " and id = ?", id);
		return rows.isEmpty() ? null : signup(store, rows.getFirst());

	}

	private static List<Signup> signups ( PostgresStore store, Masterclass m ) throws Exception {

		List<Signup> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, SIGNUP + " and masterclass_id = ? and status <> 'cancelled' order by (status = 'waitlist'), id", m.id()) ) list.add(signup(store, r));
		return list;

	}

	/** How many it holds: its own places, or its room's limit; null for no limit. */
	static Integer capacity ( PostgresStore store, Masterclass m ) throws Exception {

		return m.capacity() != null ? m.capacity() : m.room().isEmpty() ? null : Rosters.limits(store).of(Rosters.ROOM, m.room());

	}

	/** Places taken: those in, and those still in Checkout. */
	static int taken ( PostgresStore store, Masterclass m ) throws Exception {

		Long n = Sql.one(store, "select count(*) from masterclass_signups where studio_id = {studio} and masterclass_id = ? and (status = 'in' or status = 'pending' and (pay_token is not null or created > now() - make_interval(mins => ?)))",
			   m.id(), HOLD_MINUTES);
		return n == null ? 0 : n.intValue();

	}

	private static int left ( PostgresStore store, Masterclass m ) throws Exception {

		Integer most = capacity(store, m);
		return most == null ? Integer.MAX_VALUE : most - taken(store, m);

	}

	static List<Guest> guests ( PostgresStore store ) throws Exception {

		List<Guest> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, email, bio, photo_file from guest_teachers where studio_id = {studio} order by name") )
			list.add(new Guest(((Number) r[0]).longValue(), (String) r[1], (String) r[2], (String) r[3], r[4] == null ? null : ((Number) r[4]).longValue()));
		return list;

	}

	private static Guest guest ( PostgresStore store, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : guests(store).stream().filter(g -> g.id() == Long.parseLong(id)).findFirst().orElse(null);

	}

	private static String guestName ( PostgresStore store, Masterclass m ) throws Exception {

		return m.guest() == null ? "" : guests(store).stream().filter(g -> g.id() == m.guest()).map(Guest::name).findFirst().orElse("");

	}

	/** The open masterclasses on day, for the website's schedule: time, title, levels, and "Full" when it is. */
	static List<String[]> forEmbed ( PostgresStore store, LocalDate day ) throws Exception {

		List<String[]> rows = new ArrayList<>();
		if ( store == null ) return rows;
		for ( Masterclass m : masterclasses(store, " and open and day = ? order by starts", java.sql.Date.valueOf(day)) ) {
			String guest = guestName(store, m);
			rows.add(new String[]{ m.starts() + " – " + m.ends(), m.title(), m.levels().isEmpty() ? "All levels" : String.join(", ", m.levels()),
				   "Masterclass" + (guest.isEmpty() ? "" : " with " + guest) + (left(store, m) <= 0 ? " · Full" : "") });
		}
		return rows;

	}

	/** The studio's data download: every sign-up. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("masterclass,day,student,name,email,phone,status,charged,paid\n");
		for ( Masterclass m : masterclasses(store, " order by day, id") )
			for ( Object[] r : Sql.rows(store, SIGNUP + " and masterclass_id = ? order by id", m.id()) ) {
				Signup s = signup(store, r);
				csv.append(String.join(",", java.util.stream.Stream.of(m.title(), m.day().toString(), s.student() == null ? "outside" : s.student(), s.name() == null ? "" : s.name(),
					   s.email() == null ? "" : s.email(), s.phone() == null ? "" : s.phone(), s.status(), Payments.dollars(s.charged()), Payments.dollars(s.paid())).map(Rosters::cell).toList())).append('\n');
			}
		return csv.toString();

	}

	// ---- helpers ----

	private static final String NO_ROOM = "No room", NO_GUEST = "No guest teacher";

	interface Work { String run ( PostgresStore store ) throws Exception; }

	interface ClassWork { String run ( PostgresStore store, Masterclass m ) throws Exception; }

	interface SignupWork { String run ( PostgresStore store, Masterclass m, Signup s ) throws Exception; }

	private static void staff ( Context ctx, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static void onClass ( Context ctx, ClassWork work ) throws Exception {

		staff(ctx, store -> {
			Masterclass m = masterclass(store, ctx.pathParam("m"));
			return m == null ? null : work.run(store, m);
		});

	}

	private static void onSignup ( Context ctx, SignupWork work ) throws Exception {

		onClass(ctx, ( store, m ) -> {
			Signup s = ctx.pathParam("s").matches("\\d{1,18}") ? signup(store, Long.parseLong(ctx.pathParam("s"))) : null;
			Long ours = s == null ? null : Sql.one(store, "select count(*) from masterclass_signups where studio_id = {studio} and id = ? and masterclass_id = ?", s.id(), m.id());
			return ours == null || ours == 0 ? null : work.run(store, m, s);
		});

	}

	private static List<String> rooms () { return EntityMapper.get(StudiosRegistry.class).getAllStudioNames().stream().distinct().toList(); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

	private static byte[] sealed ( PostgresStore store, String text ) { return store.seal(text.getBytes(StandardCharsets.UTF_8), "masterclass"); }

	private static String opened ( PostgresStore store, Object sealed ) { return new String(store.open((byte[]) sealed, "masterclass"), StandardCharsets.UTF_8); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static LocalDate date ( String text ) {

		try {
			return text == null || text.isBlank() ? null : LocalDate.parse(text.strip(), StudentPages.DAY);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	static Long cents ( String text ) {

		if ( text.isEmpty() ) return 0L;
		try {
			long c = Ledger.cents(text.replace("$", "").replace(",", ""));
			return c < 0 || c > 1_000_000 ? null : c;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

	/** What already holds the room then (a class, a rehearsal, an approved booking or another masterclass), or null when it's free. */
	private static String roomTaken ( PostgresStore store, LocalDate day, String starts, String ends, String room, long self ) throws Exception {

		if ( room.equals(NO_ROOM) ) return null;
		String[] t = Core.Utilities.FieldRules.timeRange(starts + " - " + ends);
		java.time.LocalTime start = Core.Utilities.Chronos.getStandardizedTime(t[0]), end = Core.Utilities.Chronos.getStandardizedTime(t[1]);
		String held = Core.Utilities.ConflictChecker.studioClash(day, start, end, room, null);
		if ( held != null ) return held;
		for ( Object[] r : Sql.rows(store, "select title, starts, ends from masterclasses where studio_id = {studio} and day = ? and room = ? and id <> ? and not archived", java.sql.Date.valueOf(day), room, self) ) {
			String[] o = Core.Utilities.FieldRules.timeRange(r[1] + " - " + r[2]);
			if ( o != null && start.isBefore(Core.Utilities.Chronos.getStandardizedTime(o[1])) && Core.Utilities.Chronos.getStandardizedTime(o[0]).isBefore(end) )
				return "the masterclass " + r[0] + " (" + r[1] + " - " + r[2] + ")";
		}
		return null;

	}

	private static String page ( Masterclass m ) { return BASE + "/" + m.id(); }

	private static long signupCount ( PostgresStore store, Masterclass m ) throws Exception {

		Long n = Sql.one(store, "select count(*) from masterclass_signups where studio_id = {studio} and masterclass_id = ?", m.id());
		return n == null ? 0 : n;

	}

	private static String places ( PostgresStore store, Masterclass m ) throws Exception {

		Integer most = capacity(store, m);
		int taken = taken(store, m);
		return most == null ? taken + " signed up" : taken + " of " + most + (taken >= most ? " (full)" : "");

	}

	// ---- pages ----

	private static void list ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			View view = new View("Masterclasses", null);
			List<View.Row> rows = new ArrayList<>();
			boolean archived = "1".equals(ctx.queryParam("archived"));
			for ( Masterclass m : masterclasses(store, (archived ? " and archived" : " and not archived") + " order by day desc, id desc") )
				rows.add(new View.Row(List.of(View.Cell.link(m.title(), page(m)), View.Cell.of(m.day().format(StudentPages.DAY)), View.Cell.of(guestName(store, m)), View.Cell.of(places(store, m)),
					   View.Cell.of(m.open() ? "Open" : "Not open")), List.of()));
			view.add(View.Block.table(archived ? "Archived" : null, new View.Table(List.of("Masterclass", "Day", "Guest teacher", "Places", ""), rows, archived ? "None archived." : "No masterclasses yet."),
				   List.of(View.Action.link("Guest teachers", BASE + "/guests"), archived ? View.Action.link("Current masterclasses", BASE) : View.Action.link("Archived", BASE + "?archived=1"))));
			if ( archived ) {
				Web.render(ctx, view);
				return "";
			}
			List<String> roomChoices = new ArrayList<>(List.of(NO_ROOM)), guestChoices = new ArrayList<>(List.of(NO_GUEST));
			roomChoices.addAll(rooms());
			guests(store).forEach(g -> guestChoices.add(g.name()));
			view.add(View.Block.form("New masterclass", "Its own price and sign-ups. Students' sign-ups go on the family balance; outside dancers pay by card on the public link.", new View.Inline(BASE,
				   List.of(new View.Filter("title", "Title", "", null), new View.Filter("day", "Day (MM/DD/YYYY)", "", null), new View.Filter("starts", "Starts", "10:00 AM", null),
					   new View.Filter("ends", "Ends", "12:00 PM", null), new View.Filter("room", "Room", NO_ROOM, roomChoices), new View.Filter("price", "Price (" + Zones.symbol() + ")", "", null),
					   new View.Filter("capacity", "Places (empty: the room's limit)", "", null), new View.Filter("guest", "Guest teacher", NO_GUEST, guestChoices),
					   new View.Filter("fee", "Guest's fee (" + Zones.symbol() + ")", "", null)), "Create")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void guestsPage ( Context ctx ) throws Exception {

		staff(ctx, store -> {
			View view = new View("Guest teachers", BASE);
			for ( Guest g : guests(store) ) {
				view.add(View.Block.form(g.name(), g.photo() == null ? "No photo yet." : "Has a photo, shown on the sign-up page of their open masterclasses.", new View.Inline(BASE + "/guests?id=" + g.id(),
					   List.of(new View.Filter("name", "Name", g.name(), null), new View.Filter("email", "Email", g.email(), null), new View.Filter("bio", "Bio", g.bio(), null)), "Save")));
				view.add(new View.Block(null, null, List.of(), List.of(View.Action.danger("Remove " + g.name(), BASE + "/guests/" + g.id() + "/remove", "Remove " + g.name() + "? Refused while they're the guest of a masterclass.")),
					   List.of(), null, new View.Inline(BASE + "/guests/" + g.id() + "/photo", List.of(View.Filter.file("photo", "Photo (JPG or PNG)", ".jpg,.jpeg,.png,image/jpeg,image/png")), "Upload")));
			}
			view.add(View.Block.form("Add a guest teacher", null, new View.Inline(BASE + "/guests", List.of(new View.Filter("name", "Name", "", null), new View.Filter("email", "Email (optional)", "", null),
				   new View.Filter("bio", "Bio", "", null)), "Add")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void overview ( Context ctx ) throws Exception {

		onClass(ctx, ( store, m ) -> {
			String guest = guestName(store, m);
			List<View.Fact> facts = new ArrayList<>(List.of(new View.Fact("When", m.when()), new View.Fact("Room", m.room().isEmpty() ? "None" : m.room()), new View.Fact("Price", Ledger.money(m.price())),
				   new View.Fact("Places", places(store, m)), new View.Fact("Open to", (m.levels().isEmpty() ? "Every level" : String.join(", ", m.levels())) + (m.outside() ? ", and outside dancers" : "")),
				   new View.Fact("Sign-ups", m.open() ? "Open" + (m.waitlist() ? ", with a waitlist when full" : "") : "Not open")));
			if ( !guest.isEmpty() ) facts.add(new View.Fact("Guest teacher", guest + (m.guestFee() == 0 ? "" : ", fee " + Ledger.money(m.guestFee()) + (m.feePaid() == null ? " (not paid yet)" : " (paid)"))));
			for ( Object[] own : Sql.rows(store, "select studio_teacher, studio_fee from masterclasses where studio_id = {studio} and id = ? and studio_teacher is not null", m.id()) )
				facts.add(new View.Fact("Studio teacher", Payroll.name((String) own[0]) + (((Number) own[1]).longValue() == 0 ? "" : ", fee " + Ledger.money(((Number) own[1]).longValue()) + " (through Payroll)")));
			List<View.Action> actions = new ArrayList<>();
			if ( m.open() && m.outside() ) actions.add(View.Action.link("Public sign-up page", page(m) + "/join"));
			long signups = signupCount(store, m);
			actions.add(signups == 0 ? View.Action.danger("Delete", page(m) + "/delete", "Delete " + m.title() + "? Nobody has signed up, so nothing else changes.")
				   : View.Action.danger("Archive", page(m) + "/archive", "Archive " + m.title() + "? It closes and leaves the list; its sign-ups and payments are kept. (It has sign-ups, so it can't be deleted.)"));
			View view = new View(m.title(), BASE).add(View.Block.facts(null, facts, actions));
			List<View.Row> rows = new ArrayList<>();
			for ( Signup s : signups(store, m) ) {
				List<View.Action> acts = new ArrayList<>();
				if ( s.status().equals("waitlist") ) acts.add(View.Action.post("Move in", page(m) + "/signups/" + s.id() + "/admit"));
				acts.add(View.Action.danger("Cancel", page(m) + "/signups/" + s.id() + "/cancel", "Cancel this sign-up?" + (s.charged() > 0 ? " The charge is credited back." : s.paid() > 0 ? " The card payment is refunded." : "")));
				String status = switch ( s.status() ) {
					case "in" -> s.charged() > 0 ? "In, " + Ledger.money(s.charged()) + " on the balance" : s.paid() > 0 ? "In, paid " + Ledger.money(s.paid()) : "In";
					case "waitlist" -> "Waitlist";
					default -> "Offered a place, not paid yet";
				};
				rows.add(new View.Row(List.of(s.outsider() ? View.Cell.of(s.name()) : View.Cell.link(students().getDisplay(s.student()), "/students/" + s.student()),
					   View.Cell.of(s.outsider() ? "Outside: " + s.email() + (s.phone().isEmpty() ? "" : ", " + s.phone()) : "Student"), new View.Cell(status, null, s.status().equals("waitlist"))), acts));
			}
			view.add(View.Block.table("Sign-ups", new View.Table(List.of("Dancer", "", "Status"), rows, "No sign-ups yet."), List.of()));
			List<String> roomChoices = new ArrayList<>(List.of(NO_ROOM)), guestChoices = new ArrayList<>(List.of(NO_GUEST));
			roomChoices.addAll(rooms());
			guests(store).forEach(g -> guestChoices.add(g.name()));
			Masterclass c = m;
			view.add(View.Block.form("Details", "The title, day, times, room, price, places and guest.", new View.Inline(page(m) + "/details",
				   List.of(new View.Filter("title", "Title", c.title(), null), new View.Filter("day", "Day (MM/DD/YYYY)", c.day().format(StudentPages.DAY), null), new View.Filter("starts", "Starts", c.starts(), null),
					   new View.Filter("ends", "Ends", c.ends(), null), new View.Filter("room", "Room", c.room().isEmpty() ? NO_ROOM : c.room(), roomChoices), new View.Filter("price", "Price (" + Zones.symbol() + ")", Payments.dollars(c.price()), null),
					   new View.Filter("capacity", "Places (empty: the room's limit)", c.capacity() == null ? "" : String.valueOf(c.capacity()), null),
					   new View.Filter("guest", "Guest teacher", c.guest() == null ? NO_GUEST : guestName(store, c), guestChoices), new View.Filter("fee", "Guest's fee (" + Zones.symbol() + ")", Payments.dollars(c.guestFee()), null)), "Save details")));
			List<Object[]> own = Sql.rows(store, "select studio_teacher, studio_fee from masterclasses where studio_id = {studio} and id = ?", m.id());
			List<String> teacherChoices = new ArrayList<>(List.of(NO_STUDIO_TEACHER));
			teacherChoices.addAll(Payroll.teaching().values());
			String ownTeacher = own.getFirst()[0] == null ? NO_STUDIO_TEACHER : Payroll.teaching().getOrDefault((String) own.getFirst()[0], Payroll.name((String) own.getFirst()[0]));
			view.add(View.Block.form("Studio teacher", "One of the studio's own teachers teaching it, paid a flat fee on top of their pay (Payroll).", new View.Inline(page(m) + "/studio-teacher",
				   List.of(new View.Filter("teacher", "Teacher", ownTeacher, teacherChoices), new View.Filter("fee", "Their fee (" + Zones.symbol() + ")", Payments.dollars(((Number) own.getFirst()[1]).longValue()), null)), "Save")));
			List<String> choices = new ArrayList<>();
			for ( String s : Rosters.activeLevels().keySet() ) choices.add(students().getDisplay(s) + " · " + s);
			choices.sort(String.CASE_INSENSITIVE_ORDER);
			if ( !choices.isEmpty() ) view.add(View.Block.form("Sign a student up", "The price goes on their family's balance.", new View.Inline(page(m) + "/students",
				   List.of(new View.Filter("student", "Student", choices.getFirst(), choices)), "Sign up")));
			if ( m.guest() != null && m.guestFee() > 0 && m.feePaid() == null && Session.allows(PERM_FINANCES) )
				view.add(View.Block.form("Pay the guest teacher", "Books " + Ledger.money(m.guestFee()) + " to Guest teacher fees.", new View.Inline(page(m) + "/guest-paid",
					   List.of(new View.Filter("from", "Paid from", "Bank", List.of("Bank", "Cash drawer", "Card payments (at Stripe)"))), "Record the payment")));
			view.add(View.Block.form("Settings", null, new View.Inline(page(m) + "/settings", List.of(new View.Filter("open", "Sign-ups", m.open() ? "Open for sign-ups" : "Not open", List.of("Not open", "Open for sign-ups")),
				   new View.Filter("outside", "Outside dancers", m.outside() ? "Yes" : "No", List.of("Yes", "No")), new View.Filter("waitlist", "Waitlist when full", m.waitlist() ? "Yes" : "No", List.of("No", "Yes")),
				   new View.Filter("levels", "Students of these levels (none ticked: every level)", String.join("\n", m.levels()), Rosters.levelOrder(), "checks"),
				   new View.Filter("details", "Details for dancers", m.details(), null)), "Save")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void joinPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		Masterclass m = store == null ? null : masterclass(store, ctx.pathParam("m"));
		if ( m == null || !m.open() || !m.outside() || m.day().isBefore(Core.Utilities.Chronos.today()) ) {
			Web.notFound(ctx);
			return;
		}
		View view = new View(m.title(), null);
		if ( "1".equals(ctx.queryParam("paid")) ) view.add(View.Block.note(null, "Thank you! You're signed up; we've emailed you the details.", List.of()));
		Guest guest = m.guest() == null ? null : guest(store, String.valueOf(m.guest()));
		boolean full = left(store, m) <= 0;
		view.add(View.Block.note(null, m.when() + ". " + (m.price() > 0 ? Ledger.money(m.price()) + ", paid by card." : "Free.") + (m.details().isEmpty() ? "" : " " + m.details())
			   + (full ? (m.waitlist() ? " It's full: sign up for the waitlist." : " It's full.") : ""), List.of()));
		if ( guest != null ) view.add(View.Block.note("With " + guest.name(), guest.bio().isEmpty() ? null : guest.bio(),
			   guest.photo() == null ? List.of() : List.of(View.Action.link("Photo of " + guest.name(), BASE + "/guests/" + guest.id() + "/photo"))));
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		if ( !full || m.waitlist() )
			view.add(View.Block.form(full ? "Join the waitlist" : "Sign up", null, new View.Inline(page(m) + "/join", List.of(new View.Filter("name", "Dancer's name", "", null),
				   new View.Filter("email", "Email", "", null), new View.Filter("phone", "Phone (optional)", "", null)), full ? "Join the waitlist" : m.price() > 0 ? "Continue to payment" : "Sign up")));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	private static void portal ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		List<String> kids = ParentPages.parents().children(ParentPages.signedIn(ctx));
		Map<String, String> levels = Rosters.activeLevels();
		View view = new View("Masterclasses", null);
		boolean any = false;
		for ( Masterclass m : masterclasses(store, " and open and day >= current_date order by day, starts") ) {
			List<String> fit = kids.stream().filter(k -> levels.containsKey(k) && m.forLevel(levels.get(k))).toList();
			if ( fit.isEmpty() ) continue;
			any = true;
			String guest = guestName(store, m);
			List<String> status = new ArrayList<>(), open = new ArrayList<>();
			for ( String k : fit ) {
				List<Object[]> mine = Sql.rows(store, "select status from masterclass_signups where studio_id = {studio} and masterclass_id = ? and student_id = ? and status <> 'cancelled'", m.id(), k);
				if ( mine.isEmpty() ) open.add(students().getDisplay(k));
				else status.add(students().getDisplay(k) + ": " + ("waitlist".equals(mine.getFirst()[0]) ? "on the waitlist" : "signed up"));
			}
			boolean full = left(store, m) <= 0;
			view.add(View.Block.note(m.title() + (guest.isEmpty() ? "" : " with " + guest), m.when() + ". " + Ledger.money(m.price()) + " on your balance." + (m.details().isEmpty() ? "" : " " + m.details())
				   + (status.isEmpty() ? "" : " " + String.join("; ", status) + "."), List.of()));
			if ( !open.isEmpty() && (!full || m.waitlist()) )
				view.add(View.Block.form(null, full ? "It's full: you can join the waitlist." : null, new View.Inline("/parent/masterclasses/" + m.id(),
					   List.of(new View.Filter("child", "Dancer", open.getFirst(), open)), full ? "Join the waitlist" : "Sign up")));
		}
		if ( !any ) view.add(View.Block.note(null, "No masterclasses for your dancers right now.", List.of()));
		Web.render(ctx, view);

	}

}
