package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static Core.Utilities.DataConstants.*;

/**
 * Summer intensives. The studio sets up the program (dates, levels with prices and places, sessions, the application
 * fee, the price and deposit). Dancers apply on a public link, by video link or for the in-person audition, and pay the
 * application fee by card; applications are the intensive's audition's dancers, so in-person applicants get numbers and
 * every applicant is judged on the audition pages. The studio accepts (placing them in a level, the scores suggesting
 * one), waitlists or declines, and each applicant gets an email with a PDF letter. An accepted dancer becomes a student
 * here (status "Intensive"), the price goes on their balance, and the email carries the link to their portal account,
 * where the intensive and its sessions show. Running it needs Auditions.
 */
final class IntensivePages {

	private IntensivePages () { }

	private static final String BASE = "/intensives";
	static final String STATUS = "Intensive";

	record Intensive( long id, String name, LocalDate starts, LocalDate ends, String applyBy, long fee, long price, long deposit, String details, boolean open, long audition ) {

		String dates () { return starts == null ? "Dates to come" : starts.format(StudentPages.DAY) + (ends == null ? "" : " to " + ends.format(StudentPages.DAY)); }

	}

	record Level( String name, Long price, Integer capacity ) { }

	record Application( ShowAuditions.Auditioner dancer, String first, String last, LocalDate birth, String parent, String experience, String how, String decision, String level, String student, boolean charged ) {

		String name () { return first + " " + last; }

		boolean minor () { return birth != null && Period.between(birth, Core.Utilities.Chronos.today()).getYears() < 18; }

	}

	static void register ( Web.Site site ) {

		LoginLimiter applications = new LoginLimiter();
		site.get(BASE, IntensivePages::list);
		site.post(BASE, ctx -> run(ctx, null, ( store, i ) -> {
			String name = form(ctx, "name"), applyBy = Map.of("Video or in person", "either", "Video only", "video", "In person only", "in_person").get(form(ctx, "by"));
			LocalDate starts = date(form(ctx, "starts")), ends = date(form(ctx, "ends"));
			Long fee = cents(form(ctx, "fee")), price = cents(form(ctx, "price")), deposit = cents(form(ctx, "deposit"));
			if ( name.isEmpty() || name.length() > 100 || applyBy == null || starts == null || ends == null || ends.isBefore(starts) || fee == null || price == null || deposit == null )
				return refuse(ctx, BASE, "An intensive needs a name, how dancers apply, start and end dates (MM/DD/YYYY, the end on or after the start), and amounts in dollars.");
			long audition = ShowAuditions.create(store, name + " auditions", null, starts, form(ctx, "details"));
			Sql.update(store, "update show_auditions set outside = true, fee = ? where studio_id = {studio} and id = ?", fee, audition);
			Long id = Sql.one(store, "insert into intensives (studio_id, name, starts, ends, apply_by, application_fee, price, deposit, details, audition_id) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
				   name, java.sql.Date.valueOf(starts), java.sql.Date.valueOf(ends), applyBy, fee, price, deposit, form(ctx, "details"), audition);
			return BASE + "/" + id;
		}));
		site.get(BASE + "/{i}", IntensivePages::overview);
		site.post(BASE + "/{i}/settings", ctx -> run(ctx, ctx.pathParam("i"), ( store, i ) -> {
			Sql.update(store, "update intensives set open = ?, details = ? where studio_id = {studio} and id = ?", !"Closed".equals(ctx.formParam("open")), form(ctx, "details"), i.id());
			return page(i);
		}));
		site.post(BASE + "/{i}/levels", ctx -> run(ctx, ctx.pathParam("i"), ( store, i ) -> {
			if ( ctx.queryParam("remove") != null ) {
				Sql.update(store, "delete from intensive_levels where studio_id = {studio} and intensive_id = ? and name = ?", i.id(), ctx.queryParam("remove"));
				return page(i);
			}
			String name = form(ctx, "level"), capacity = form(ctx, "capacity");
			Long price = form(ctx, "price").isEmpty() ? null : cents(form(ctx, "price"));
			if ( name.isEmpty() || name.length() > 60 || !form(ctx, "price").isEmpty() && price == null || !capacity.matches("|[1-9]\\d{0,3}") )
				return refuse(ctx, page(i), "A level needs a name; its price (or empty for the intensive's) and its places (or empty) are optional.");
			Sql.update(store, "insert into intensive_levels (studio_id, intensive_id, name, price, capacity) values ({studio}, ?, ?, ?, ?) "
				   + "on conflict (intensive_id, name) do update set price = excluded.price, capacity = excluded.capacity", i.id(), name, price, capacity.isEmpty() ? null : Integer.parseInt(capacity));
			return page(i);
		}));
		site.post(BASE + "/{i}/sessions", ctx -> run(ctx, ctx.pathParam("i"), ( store, i ) -> {
			if ( ctx.queryParam("remove") != null ) {
				Sql.update(store, "delete from intensive_sessions where studio_id = {studio} and intensive_id = ? and id = ?", i.id(), number(ctx.queryParam("remove")));
				return page(i);
			}
			LocalDate day = date(form(ctx, "day"));
			String level = form(ctx, "level");
			if ( day == null || form(ctx, "title").isEmpty() || form(ctx, "title").length() > 100 || form(ctx, "time").length() > 40 || !level.equals("Every level") && levels(store, i).stream().noneMatch(l -> l.name().equals(level)) )
				return refuse(ctx, page(i), "A session needs a day (MM/DD/YYYY), what it is, and its level (or every level).");
			Sql.update(store, "insert into intensive_sessions (studio_id, intensive_id, level, day, time, title) values ({studio}, ?, ?, ?, ?, ?)", i.id(), level.equals("Every level") ? null : level,
				   java.sql.Date.valueOf(day), form(ctx, "time"), form(ctx, "title"));
			return page(i);
		}));
		site.post(BASE + "/{i}/decide", ctx -> run(ctx, ctx.pathParam("i"), ( store, i ) -> {
			Application app = applications(store, i).stream().filter(a -> label(a).equals(form(ctx, "who"))).findFirst().orElse(null);
			String decision = Map.of("Accept", "accepted", "Waitlist", "waitlisted", "Decline", "declined").get(form(ctx, "decision")), level = form(ctx, "level");
			if ( app == null || !app.dancer().paid() ) return refuse(ctx, page(i), "Choose an applicant who has paid the application fee.");
			if ( decision == null || decision.equals("accepted") && levels(store, i).stream().noneMatch(l -> l.name().equals(level)) )
				return refuse(ctx, page(i), "Choose the decision, and the level for an accepted dancer (add levels first).");
			decide(site, ctx, store, i, app, decision, decision.equals("accepted") ? level : null);
			return page(i);
		}));
		site.get(BASE + "/{i}/applications/{d}/letter", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			PostgresStore store = Uploads.store();
			Intensive i = store == null ? null : intensive(store, ctx.pathParam("i"));
			Application app = i == null ? null : application(store, i, ctx.pathParam("d"));
			if ( app == null || app.decision() == null ) {
				Web.notFound(ctx);
				return;
			}
			ctx.contentType("application/pdf").header("Content-Disposition", "attachment; filename=\"letter.pdf\"").result(letter(store, i, app));
		});

		// ---- the public application ----
		site.config().routes.get(BASE + "/{i}/apply", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> applyPage(ctx, null)));
		site.config().routes.post(BASE + "/{i}/apply", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			PostgresStore store = Uploads.store();
			Intensive i = store == null ? null : intensive(store, ctx.pathParam("i"));
			if ( i == null || !i.open() ) {
				Web.notFound(ctx);
				return;
			}
			String first = form(ctx, "first"), last = form(ctx, "last"), email = form(ctx, "email"), phone = form(ctx, "phone"), video = form(ctx, "video"), parent = form(ctx, "parent");
			String how = i.applyBy().equals("either") ? ("In person".equals(form(ctx, "how")) ? "in_person" : "video") : i.applyBy();
			LocalDate birth = date(form(ctx, "birth"));
			boolean pay = i.fee() > 0;
			String address = "intensive@" + ServerMain.studioKey(ctx) + "@" + ServerMain.clientIp(ctx);
			String problem = applications.waitSeconds(address) > 0 ? "Too many applications from this address. Try again later."
				   : first.isEmpty() || last.isEmpty() || first.length() > 60 || last.length() > 60 ? "Enter the dancer's first and last name."
				   : birth == null || birth.isAfter(Core.Utilities.Chronos.today()) ? "Enter the dancer's date of birth as MM/DD/YYYY." : !Mail.isAddress(email) ? "Enter an email address."
				   : phone.length() > 40 || parent.length() > 80 || form(ctx, "experience").length() > 1000 ? "Keep the phone, parent's name and experience shorter."
				   : how.equals("video") && !video.matches("https://\\S{4,500}") ? "Paste a link to the video (YouTube, Vimeo or Google Drive), starting with https://."
				   : pay && !CardPayments.available(site, ctx) ? "Online payment isn't set up for applications yet; ask the studio." : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				applyPage(ctx, problem);
				return;
			}
			applications.failed(address);
			long dancer = ShowAuditions.signUp(store, i.audition(), null, null, first + " " + last, email, phone, how.equals("video") ? video : null, List.of(), !pay);
			Sql.update(store, "insert into intensive_applications (auditioner_id, studio_id, intensive_id, first_name, last_name, birth, parent_name, experience, how) values (?, {studio}, ?, ?, ?, ?, ?, ?, ?)",
				   dancer, i.id(), ShowAuditions.sealed(store, first, "applicant"), ShowAuditions.sealed(store, last, "applicant"), ShowAuditions.sealed(store, birth.toString(), "applicant"),
				   ShowAuditions.sealed(store, parent, "applicant"), ShowAuditions.sealed(store, form(ctx, "experience"), "applicant"), how);
			if ( !pay ) {
				received(store, i, dancer);
				Web.render(ctx, ParentPages.outside(ctx, new View("Application received", null).add(View.Block.note(null, "Thank you! We've emailed " + email + " the details.", List.of()))));
				return;
			}
			String account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx)).connected(), back = site.origin(ctx) + BASE + "/" + i.id() + "/apply";
			BillingPages.redirectTo(ctx, () -> {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("mode", "payment");
				params.put("payment_method_types[0]", "card");
				params.put("line_items[0][price_data][currency]", Zones.currency());
				params.put("line_items[0][price_data][unit_amount]", String.valueOf(i.fee()));
				params.put("line_items[0][price_data][product_data][name]", "Application fee: " + i.name());
				params.put("line_items[0][quantity]", "1");
				params.put("metadata[studio]", ServerMain.studioKey(ctx));
				params.put("metadata[kind]", "intensive");
				params.put("metadata[intensive]", String.valueOf(i.id()));
				params.put("metadata[dancer]", String.valueOf(dancer));
				params.put("success_url", back + "?paid=1");
				params.put("cancel_url", back);
				return site.stripe().post("v1/checkout/sessions", params, account).path("url").asText();
			});
		}));

		// ---- the parent portal ----
		site.config().routes.get("/parent/intensives", ParentPages.parentPage(site, false, IntensivePages::portal));

	}

	/** A paid application fee (a signed event from the studio's own Stripe account): numbered and acknowledged, once. */
	static void paid ( Web.Site site, String key, long intensive, long dancer ) throws Exception {

		Core.Databases.Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("An application fee arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				Intensive i = intensive(store, String.valueOf(intensive));
				Application app = i == null ? null : application(store, i, String.valueOf(dancer));
				if ( app == null || app.dancer().number() != null ) return null;
				received(store, i, dancer);
				return null;
			}));
		}

	}

	/** Numbers the application and emails the applicant (once). */
	private static void received ( PostgresStore store, Intensive i, long dancer ) throws Exception {

		int number = ShowAuditions.number(store, i.audition(), dancer);
		Application app = application(store, i, String.valueOf(dancer));
		if ( app == null || !Mail.isAddress(app.dancer().email()) ) return;
		Mail.queue(store, EntityMapper.get(ConfigEntity.class).studioName(), new Mail.Message(app.dancer().email(), null, "Application received: " + i.name(),
			   "Hello,\n\nWe've received " + app.name() + "'s application for " + i.name() + " (" + i.dates() + ")." + (app.how().equals("in_person") ? " Their audition number is " + number + "."
			   + (i.details().isEmpty() ? "" : " " + i.details()) : " We'll watch their video and let you know.") + "\n\nWe'll email you once we've decided."), "intensive-received:" + i.id() + ":" + dancer);

	}

	/**
	 * Records the decision and emails the letter. Accepting makes the dancer a student here (status Intensive, or finds
	 * the one already there), puts the level's price on their balance once, and invites the email to the portal.
	 */
	private static void decide ( Web.Site site, Context ctx, PostgresStore store, Intensive i, Application app, String decision, String level ) throws Exception {

		String student = app.student(), invite = null;
		if ( decision.equals("accepted") ) {
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			if ( student == null ) student = students.findID(app.name(), app.birth().toString());
			if ( student == null ) {
				Map<EntityField, String> fields = new HashMap<>();
				fields.put(FIRST_NAME, app.first());
				fields.put(LAST_NAME, app.last());
				fields.put(DATE_OF_BIRTH, app.birth().toString());
				fields.put(ACTIVITY_STATUS, STATUS);
				student = students.addStudent(fields);
			}
			if ( !app.charged() ) {
				Long levelPrice = levels(store, i).stream().filter(l -> l.name().equals(level)).map(Level::price).findFirst().orElse(null);
				long price = levelPrice != null ? levelPrice : i.price();
				if ( price > 0 ) EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, Payments.dollars(price), "Summer intensive: " + i.name() + " (" + level + ")", SignedIn.adminID());
			}
			if ( Mail.isAddress(app.dancer().email()) ) invite = EntityMapper.get(ParentsRegistry.class).invite(app.dancer().email(), student);
		}
		Sql.update(store, "update intensive_applications set decision = ?, level = ?, decided_by = ?, decided = now(), student_id = ?, charged = charged or ? where studio_id = {studio} and auditioner_id = ?",
			   decision, level, SignedIn.adminID(), student, decision.equals("accepted"), app.dancer().id());
		Application now = application(store, i, String.valueOf(app.dancer().id()));
		if ( Mail.isAddress(app.dancer().email()) ) {
			String studioName = EntityMapper.get(ConfigEntity.class).studioName();
			String text = "Hello,\n\nPlease find " + app.name() + "'s letter for " + i.name() + " attached." + (invite == null ? ""
				   : "\n\nTo see the schedule, the balance and the studio's forms, set up your account here (the link works for " + ParentsRegistry.INVITE_DAYS + " days):\n" + site.origin(ctx) + "/parent/invite/" + invite);
			Mail.queue(store, studioName, new Mail.Message(app.dancer().email(), Payments.studioEmail(store, ServerMain.studioKey(ctx)), i.name() + ": " + (decision.equals("accepted") ? "you're in!"
				   : decision.equals("waitlisted") ? "the waitlist" : "our decision"), text, "letter.pdf", Base64.getEncoder().encodeToString(letter(store, i, now))), null);
		}
		ServerMain.LOG.info("Intensive decision: studio=" + ServerMain.studioKey(ctx) + " intensive=" + i.id() + " " + decision + " admin=" + SignedIn.adminID());

	}

	/** The decision letter as a PDF, from the studio. */
	static byte[] letter ( PostgresStore store, Intensive i, Application app ) throws Exception {

		String studioName = EntityMapper.get(ConfigEntity.class).studioName();
		Long levelPrice = app.level() == null ? null : levels(store, i).stream().filter(l -> l.name().equals(app.level())).map(Level::price).findFirst().orElse(null);
		long price = levelPrice != null ? levelPrice : i.price();
		String salutation = "Dear " + (app.minor() && !app.parent().isEmpty() ? app.parent() + " and " + app.first() : app.name()) + ",";
		List<String> body = switch ( app.decision() ) {
			case "accepted" -> List.of("We're delighted to offer " + app.name() + " a place in " + i.name() + ", " + i.dates() + ", in " + app.level() + ".",
				   price > 0 ? "The tuition is " + Ledger.money(price) + (i.deposit() > 0 ? ", and a deposit of " + Ledger.money(i.deposit()) + " holds the place" : "") + "; you'll see it on your account, where you can pay."
					   : "You'll find the schedule on your account.", "We can't wait to dance with you this summer.");
			case "waitlisted" -> List.of("Thank you for applying to " + i.name() + ". The program is full for now, and we've placed " + app.name() + " on our waitlist.",
				   "We'll write as soon as a place opens.");
			default -> List.of("Thank you for applying to " + i.name() + ". We're sorry we can't offer " + app.name() + " a place this year.", "We hope to see you at a future program.");
		};
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document document = new Document(PageSize.LETTER, 72, 72, 72, 72);
		PdfWriter.getInstance(document, out);
		document.open();
		Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16), text = FontFactory.getFont(FontFactory.HELVETICA, 11);
		document.add(new Paragraph(studioName, title));
		document.add(new Paragraph(Core.Utilities.Chronos.today().format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", java.util.Locale.ENGLISH)), text));
		document.add(new Paragraph(" ", text));
		document.add(new Paragraph(salutation, text));
		for ( String line : body ) {
			Paragraph p = new Paragraph(line, text);
			p.setSpacingBefore(10);
			document.add(p);
		}
		Paragraph sign = new Paragraph("Warmly,\n" + studioName, text);
		sign.setSpacingBefore(24);
		document.add(sign);
		document.close();
		return out.toByteArray();

	}

	// ---- reading ----

	private static final String INTENSIVE = "select id, name, starts, ends, apply_by, application_fee, price, deposit, details, open, audition_id from intensives where studio_id = {studio}";

	private static Intensive intensive ( Object[] r ) {

		return new Intensive(((Number) r[0]).longValue(), (String) r[1], r[2] == null ? null : ((java.sql.Date) r[2]).toLocalDate(), r[3] == null ? null : ((java.sql.Date) r[3]).toLocalDate(),
			   (String) r[4], ((Number) r[5]).longValue(), ((Number) r[6]).longValue(), ((Number) r[7]).longValue(), (String) r[8], (Boolean) r[9], ((Number) r[10]).longValue());

	}

	static Intensive intensive ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Object[]> rows = Sql.rows(store, INTENSIVE + " and id = ?", Long.parseLong(id));
		return rows.isEmpty() ? null : intensive(rows.getFirst());

	}

	static List<Level> levels ( PostgresStore store, Intensive i ) throws Exception {

		List<Level> levels = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select name, price, capacity from intensive_levels where studio_id = {studio} and intensive_id = ? order by seq", i.id()) )
			levels.add(new Level((String) r[0], r[1] == null ? null : ((Number) r[1]).longValue(), r[2] == null ? null : ((Number) r[2]).intValue()));
		return levels;

	}

	private static String opened ( PostgresStore store, Object sealed ) { return sealed == null ? "" : new String(store.open((byte[]) sealed, "applicant"), StandardCharsets.UTF_8); }

	static List<Application> applications ( PostgresStore store, Intensive i ) throws Exception {

		Map<Long, ShowAuditions.Auditioner> dancers = new HashMap<>();
		for ( ShowAuditions.Auditioner d : ShowAuditions.auditioners(store, i.audition()) ) dancers.put(d.id(), d);
		List<Application> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select auditioner_id, first_name, last_name, birth, parent_name, experience, how, decision, level, student_id, charged from intensive_applications "
			   + "where studio_id = {studio} and intensive_id = ?", i.id()) ) {
			ShowAuditions.Auditioner d = dancers.get(((Number) r[0]).longValue());
			if ( d == null ) continue;
			String birth = opened(store, r[3]);
			list.add(new Application(d, opened(store, r[1]), opened(store, r[2]), birth.isEmpty() ? null : LocalDate.parse(birth), opened(store, r[4]), opened(store, r[5]), (String) r[6],
				   (String) r[7], (String) r[8], (String) r[9], (Boolean) r[10]));
		}
		list.sort(java.util.Comparator.comparing((Application a) -> a.dancer().number() == null ? Integer.MAX_VALUE : a.dancer().number()));
		return list;

	}

	private static Application application ( PostgresStore store, Intensive i, String dancer ) throws Exception {

		return dancer == null || !dancer.matches("\\d{1,18}") ? null : applications(store, i).stream().filter(a -> a.dancer().id() == Long.parseLong(dancer)).findFirst().orElse(null);

	}

	/** Each applicant's score: the judges' average over the rubric (round 1), or null. */
	private static Map<Long, Double> scores ( PostgresStore store, Intensive i ) throws Exception {

		Map<Long, Double> scores = new HashMap<>();
		for ( var m : ShowAuditions.marks(store, i.audition()).entrySet() ) {
			Double s = ShowAuditions.score(m.getValue().get(1), Map.of());
			if ( s != null ) scores.put(m.getKey(), s);
		}
		return scores;

	}

	/** A level for each applicant still to place: the best scores fill the levels in order, each up to its places. */
	private static Map<Long, String> suggested ( List<Application> apps, List<Level> levels, Map<Long, Double> scores ) {

		Map<Long, String> suggestion = new HashMap<>();
		Map<String, Integer> taken = new HashMap<>();
		for ( Application a : apps ) if ( "accepted".equals(a.decision()) && a.level() != null ) taken.merge(a.level(), 1, Integer::sum);
		List<Application> waiting = apps.stream().filter(a -> a.decision() == null && scores.containsKey(a.dancer().id())).sorted(java.util.Comparator.comparingDouble(a -> -scores.get(a.dancer().id()))).toList();
		for ( Application a : waiting )
			for ( Level l : levels ) // most advanced first, as added
				if ( l.capacity() == null || taken.getOrDefault(l.name(), 0) < l.capacity() ) {
					suggestion.put(a.dancer().id(), l.name());
					taken.merge(l.name(), 1, Integer::sum);
					break;
				}
		return suggestion;

	}

	/** The studio's data download: every application, opened. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("intensive,number,first_name,last_name,birth,parent,email,phone,how,video,paid,decision,level,student\n");
		for ( Object[] r : Sql.rows(store, INTENSIVE + " order by id") ) {
			Intensive i = intensive(r);
			for ( Application a : applications(store, i) ) {
				List<String> cells = List.of(i.name(), a.dancer().number() == null ? "" : String.valueOf(a.dancer().number()), a.first(), a.last(), a.birth() == null ? "" : a.birth().toString(),
					   a.parent(), a.dancer().email(), a.dancer().phone(), a.how(), a.dancer().video() == null ? "" : a.dancer().video(), String.valueOf(a.dancer().paid()),
					   a.decision() == null ? "" : a.decision(), a.level() == null ? "" : a.level(), a.student() == null ? "" : a.student());
				csv.append(String.join(",", cells.stream().map(v -> Rosters.cell(v == null ? "" : v)).toList())).append('\n');
			}
		}
		return csv.toString();

	}

	// ---- helpers ----

	interface Work { String run ( PostgresStore store, Intensive intensive ) throws Exception; }

	private static void run ( Context ctx, String id, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		PostgresStore store = Uploads.store();
		Intensive i = store == null || id == null ? null : intensive(store, id);
		if ( store == null || id != null && i == null ) {
			Web.notFound(ctx);
			return;
		}
		String next = work.run(store, i);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static LocalDate date ( String text ) {

		try {
			return text == null || text.isBlank() ? null : LocalDate.parse(text.strip(), StudentPages.DAY);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	/** Dollars typed ("15", "$15.00", "" for 0) as cents, or null when it isn't an amount from $0 to $100,000. */
	private static Long cents ( String text ) {

		if ( text.isEmpty() ) return 0L;
		try {
			long c = Ledger.cents(text.replace("$", "").replace(",", ""));
			return c < 0 || c > 10_000_000 ? null : c;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static Long number ( String text ) { return text != null && text.matches("\\d{1,18}") ? Long.parseLong(text) : -1L; }

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

	private static String page ( Intensive i ) { return BASE + "/" + i.id(); }

	/** How the decide form names an applicant: their number (every paid application has one) and name. */
	private static String label ( Application a ) { return (a.dancer().number() == null ? "" : "#" + a.dancer().number() + " ") + a.name(); }

	// ---- pages ----

	private static void list ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.render(ctx, new View("Summer intensives", "/auditions").add(View.Block.note(null, "Intensives need the PointeHQ service.", List.of())));
			return;
		}
		List<View.Row> rows = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, INTENSIVE + (Archives.archived(ctx) ? " and archived" : " and not archived") + " order by starts desc nulls last") ) {
			Intensive i = intensive(r);
			rows.add(new View.Row(List.of(View.Cell.link(i.name(), page(i)), View.Cell.of(i.dates()), View.Cell.of(i.open() ? "Taking applications" : "Closed")), List.of()));
		}
		Web.render(ctx, new View("Summer intensives", "/auditions").add(View.Block.table(Archives.archived(ctx) ? "Archived" : null, new View.Table(List.of("Intensive", "Dates", ""), rows, "None here."), List.of(Archives.toggle(ctx, BASE))))
			   .add(View.Block.form("New intensive", "Its own program: dates, levels, sessions and price. Dancers apply by video link, in person, or either.", new View.Inline(BASE, List.of(
				   new View.Filter("name", "Name", "", null), new View.Filter("starts", "Starts (MM/DD/YYYY)", "", null), new View.Filter("ends", "Ends (MM/DD/YYYY)", "", null),
				   new View.Filter("by", "Apply by", "Video or in person", List.of("Video or in person", "Video only", "In person only")), new View.Filter("fee", "Application fee (" + Zones.symbol() + ")", "0", null),
				   new View.Filter("price", "Price (" + Zones.symbol() + ")", "0", null), new View.Filter("deposit", "Deposit to hold a place (" + Zones.symbol() + ")", "0", null), new View.Filter("details", "Audition: when and where", "", null)), "Create"))));

	}

	private static void overview ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		PostgresStore store = Uploads.store();
		Intensive i = store == null ? null : intensive(store, ctx.pathParam("i"));
		if ( i == null ) {
			Web.notFound(ctx);
			return;
		}
		List<Level> levels = levels(store, i);
		List<Application> apps = applications(store, i);
		Map<Long, Double> scores = scores(store, i);
		Map<Long, String> suggested = suggested(apps, levels, scores);
		String audition = "/auditions/shows/" + i.audition();
		View view = new View(i.name(), BASE).add(View.Block.facts(null, List.of(new View.Fact("Dates", i.dates()),
			   new View.Fact("Apply by", i.applyBy().equals("either") ? "Video or in person" : i.applyBy().equals("video") ? "Video" : "In person"),
			   new View.Fact("Application fee", Ledger.money(i.fee())), new View.Fact("Price", Ledger.money(i.price()) + (i.deposit() > 0 ? ", deposit " + Ledger.money(i.deposit()) : "")),
			   new View.Fact("Applications", i.open() ? "Open: share the application page's link" : "Closed")),
			   Stream.concat(i.open() ? Stream.of(View.Action.link("Application page", page(i) + "/apply")) : Stream.empty(), Stream.of(View.Action.link("Judge applicants", audition + "/judge"),
				   View.Action.link("Rubric and judges", audition), View.Action.link("Numbers for the in-person audition", audition + "/numbers"))).toList()));
		List<View.Row> rows = new ArrayList<>();
		List<String> levelNames = levels.stream().map(Level::name).toList();
		for ( Application a : apps ) {
			Double s = scores.get(a.dancer().id());
			String status = a.decision() == null ? (a.dancer().paid() ? "To decide" : "Fee not paid") : a.decision().equals("accepted") ? "Accepted: " + a.level() : a.decision().equals("waitlisted") ? "Waitlisted" : "Declined";
			List<View.Action> actions = new ArrayList<>();
			if ( a.decision() != null ) actions.add(View.Action.link("Letter", page(i) + "/applications/" + a.dancer().id() + "/letter"));
			rows.add(new View.Row(List.of(View.Cell.of(a.dancer().number() == null ? "" : "#" + a.dancer().number()), View.Cell.of(a.name()),
				   View.Cell.of(a.birth() == null ? "" : String.valueOf(Period.between(a.birth(), Core.Utilities.Chronos.today()).getYears())), View.Cell.of(a.how().equals("video") ? "Video" : "In person"),
				   a.dancer().video() == null ? View.Cell.of("") : View.Cell.link("Watch", a.dancer().video()), View.Cell.of(s == null ? "" : String.format(java.util.Locale.US, "%.1f", s)),
				   View.Cell.of(suggested.getOrDefault(a.dancer().id(), "")), new View.Cell(status, null, a.decision() == null && a.dancer().paid())), actions));
		}
		view.add(View.Block.table("Applications", new View.Table(List.of("Number", "Dancer", "Age", "How", "Video", "Score", "Suggested level", "Status"), rows, "No applications yet."), List.of()));
		List<String> decidable = apps.stream().filter(a -> a.dancer().paid()).map(IntensivePages::label).toList();
		if ( !decidable.isEmpty() ) {
			List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("who", "Applicant", decidable.getFirst(), decidable),
				   new View.Filter("decision", "Decision", "Accept", List.of("Accept", "Waitlist", "Decline"))));
			if ( !levelNames.isEmpty() ) fields.add(new View.Filter("level", "Level (when accepting)", levelNames.getFirst(), levelNames));
			view.add(View.Block.form("Decide", "The applicant gets an email with the PDF letter. Accepting makes them a student here (status Intensive), puts the level's price on their balance and "
				   + "invites them to the portal." + (levelNames.isEmpty() ? " Add levels below before accepting anyone." : ""), new View.Inline(page(i) + "/decide", fields, "Decide")));
		}
		List<View.Row> levelRows = new ArrayList<>();
		for ( Level l : levels ) {
			long placed = apps.stream().filter(a -> "accepted".equals(a.decision()) && l.name().equals(a.level())).count();
			levelRows.add(new View.Row(List.of(View.Cell.of(l.name()), View.Cell.of(l.price() == null ? "Intensive's price" : Ledger.money(l.price())),
				   View.Cell.of(placed + (l.capacity() == null ? "" : " of " + l.capacity()))), List.of(View.Action.danger("Remove", page(i) + "/levels?remove=" + StudentPages.enc(l.name()), "Remove " + l.name() + "?"))));
		}
		view.add(View.Block.table("Levels", new View.Table(List.of("Level", "Price", "Placed"), levelRows, "No levels yet."), List.of()));
		view.add(View.Block.form("Add a level", "Add them from the most advanced down: the suggestions fill the first level with the best scores.", new View.Inline(page(i) + "/levels", List.of(new View.Filter("level", "Level", "", null), new View.Filter("price", "Price ($, optional)", "", null),
			   new View.Filter("capacity", "Places (optional)", "", null)), "Save")));
		List<View.Row> sessions = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, day, time, coalesce(level, 'Every level'), title from intensive_sessions where studio_id = {studio} and intensive_id = ? order by day, time", i.id()) )
			sessions.add(new View.Row(List.of(View.Cell.of(((java.sql.Date) r[1]).toLocalDate().format(StudentPages.DAY)), View.Cell.of((String) r[2]), View.Cell.of((String) r[3]), View.Cell.of((String) r[4])),
				   List.of(View.Action.danger("Remove", page(i) + "/sessions?remove=" + r[0], "Remove this session?"))));
		view.add(View.Block.table("Sessions", new View.Table(List.of("Day", "Time", "Level", "What"), sessions, "No sessions yet."), List.of()));
		List<String> forLevels = new ArrayList<>(List.of("Every level"));
		forLevels.addAll(levelNames);
		view.add(View.Block.form("Add a session", null, new View.Inline(page(i) + "/sessions", List.of(new View.Filter("day", "Day (MM/DD/YYYY)", "", null), new View.Filter("time", "Time", "", null),
			   new View.Filter("level", "Level", "Every level", forLevels), new View.Filter("title", "What", "", null)), "Add")));
		view.add(View.Block.form("Settings", null, new View.Inline(page(i) + "/settings", List.of(new View.Filter("open", "Applications", i.open() ? "Open" : "Closed", List.of("Open", "Closed")),
			   new View.Filter("details", "Audition: when and where", i.details(), null)), "Save")));
		view.add(Archives.card(store, Archives.INTENSIVES, i.id(), "intensive"));
		Web.render(ctx, view);

	}

	private static void applyPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		Intensive i = store == null ? null : intensive(store, ctx.pathParam("i"));
		if ( i == null || !i.open() ) {
			Web.notFound(ctx);
			return;
		}
		View view = new View("Apply: " + i.name(), null);
		if ( "1".equals(ctx.queryParam("paid")) ) view.add(View.Block.note(null, "Thank you! Your application is in; we've emailed you the details.", List.of()));
		String where = i.details().isEmpty() ? "." : " (" + i.details() + ").";
		String how = i.applyBy().equals("video") ? "Apply with a link to a video." : i.applyBy().equals("in_person") ? "Apply for the in-person audition" + where
			   : "Apply with a video link, or for the in-person audition" + where;
		view.add(View.Block.note(null, i.dates() + ". " + how + (i.fee() > 0 ? " The application fee is " + Ledger.money(i.fee()) + ", paid by card on the next page." : ""), List.of()));
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("first", "Dancer's first name", "", null), new View.Filter("last", "Dancer's last name", "", null),
			   new View.Filter("birth", "Date of birth (MM/DD/YYYY)", "", null), new View.Filter("parent", "Parent or guardian (for dancers under 18)", "", null),
			   new View.Filter("email", "Email", "", null), new View.Filter("phone", "Phone", "", null), new View.Filter("experience", "Dance experience", "", null)));
		if ( i.applyBy().equals("either") ) fields.add(new View.Filter("how", "How", "Video", List.of("Video", "In person")));
		if ( !i.applyBy().equals("in_person") ) fields.add(new View.Filter("video", "Video link (YouTube, Vimeo or Google Drive)", "", null));
		view.add(View.Block.form("Application", null, new View.Inline(BASE + "/" + i.id() + "/apply", fields, i.fee() > 0 ? "Continue to payment" : "Apply")));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	/** The parent's accepted dancers: their intensive, level and sessions. */
	private static void portal ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		List<String> kids = ParentPages.parents().children(ParentPages.signedIn(ctx));
		View view = new View("Summer intensives", null);
		boolean any = false;
		for ( Object[] r : Sql.rows(store, INTENSIVE + " order by starts") ) {
			Intensive i = intensive(r);
			for ( Application a : applications(store, i) ) {
				if ( !"accepted".equals(a.decision()) || !kids.contains(a.student()) ) continue;
				any = true;
				List<View.Row> rows = new ArrayList<>();
				for ( Object[] s : Sql.rows(store, "select day, time, title from intensive_sessions where studio_id = {studio} and intensive_id = ? and (level is null or level = ?) order by day, time", i.id(), a.level()) )
					rows.add(new View.Row(List.of(View.Cell.of(((java.sql.Date) s[0]).toLocalDate().format(StudentPages.DAY)), View.Cell.of((String) s[1]), View.Cell.of((String) s[2])), List.of()));
				view.add(View.Block.table(a.name() + ": " + i.name() + ", " + a.level() + " (" + i.dates() + ")", new View.Table(List.of("Day", "Time", "What"), rows, "The schedule is coming soon."),
					   List.of(View.Action.link("Balance and forms", "/parent/children/" + a.student()))));
			}
		}
		if ( !any ) view.add(View.Block.note(null, "No intensives for your dancers yet.", List.of()));
		Web.render(ctx, view);

	}

}
