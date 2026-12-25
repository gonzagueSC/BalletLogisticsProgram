package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Punch cards, for short stays and visitors: card types (classes, price, days valid) set by Finances; a card sold on the
 * student's tuition page is charged to the family, or the family buys one in the portal (charged, then paid at Stripe
 * like any balance). A student on the "Punch card" plan uses one punch per check-in (TuitionPricing.checkInPrice); with
 * no usable card the check-in costs the drop-in price and Today says the card is used up. Also the short-stay form: a
 * dancer added with just a name, birth date, emergency contact and level, on the punch-card plan.
 */
final class PunchCards {

	private PunchCards () { }

	static final String PLAN = "Punch card";
	private static final String TYPES = "/tuition/punch-cards";

	record Type( long id, String name, int classes, long price, int daysValid, boolean active ) {

		String label () { return name + " · " + classes + (classes == 1 ? " class, " : " classes, ") + Ledger.money(price) + ", " + daysValid + " days"; }

	}

	record Card( long id, String student, String name, int classes, int used, LocalDate starts, LocalDate expires ) {

		boolean usable ( LocalDate day ) { return used < classes && !day.isBefore(starts) && !day.isAfter(expires); }

		String state () { return Core.Utilities.Chronos.today().isAfter(expires) ? "Expired " + expires.format(StudentPages.DAY) : used >= classes ? "Used up" : (classes - used) + " left, until " + expires.format(StudentPages.DAY); }

	}

	static void register ( Web.Site site ) {

		site.get(TYPES, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = new ArrayList<>();
			for ( Type t : types(store, false) )
				rows.add(new View.Row(List.of(View.Cell.of(t.name()), View.Cell.of(String.valueOf(t.classes())), View.Cell.of(Ledger.money(t.price())), View.Cell.of(t.daysValid() + " days"),
					   View.Cell.of(t.active() ? "On sale" : "Not sold")), t.active() ? List.of(View.Action.link("Edit", TYPES + "/" + t.id()), View.Action.post("Stop selling", TYPES + "/" + t.id() + "/stop"))
					   : List.of(View.Action.link("Edit", TYPES + "/" + t.id()), View.Action.post("Sell again", TYPES + "/" + t.id() + "/start"))));
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> ranOut = new ArrayList<>();
			for ( Object[] r : Sql.rows(store, "select student, day from punch_alerts where studio_id = {studio} and day >= current_date - 7 order by day desc") )
				if ( students.getOrderedIDs().contains((String) r[0]) )
					ranOut.add(new View.Row(List.of(View.Cell.link(students.getDisplay((String) r[0]), "/students/" + r[0] + "/tuition"), View.Cell.of(((java.sql.Date) r[1]).toLocalDate().format(StudentPages.DAY))), List.of()));
			View view = new View("Punch cards", "/tuition/pricing");
			if ( !ranOut.isEmpty() ) view.add(View.Block.table("Cards used up this week", new View.Table(List.of("Student", "Checked in without a card"), ranOut, ""), List.of()));
			Web.render(ctx, view
				   .add(View.Block.table(null, new View.Table(List.of("Card", "Classes", "Price", "Valid for", ""), rows, "No punch cards yet."), List.of()))
				   .add(View.Block.form("New punch card", "Students on the Punch card plan use one punch per check-in. With no card left, a check-in costs the drop-in price. Unused punches "
					   + "are lost when the card expires (staff can extend a card).", new View.Inline(TYPES, List.of(new View.Filter("name", "Name", "", null), new View.Filter("classes", "Classes", "10", null),
					   new View.Filter("price", "Price (" + Zones.symbol() + ")", "", null), new View.Filter("days", "Valid for (days)", "60", null)), "Add card"))));
		});
		site.post(TYPES, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String name = form(ctx, "name"), classes = form(ctx, "classes"), days = form(ctx, "days");
			Long price = cents(form(ctx, "price"));
			if ( store == null || name.isEmpty() || name.length() > 60 || !classes.matches("\\d{1,3}") || Integer.parseInt(classes) < 1 || Integer.parseInt(classes) > 200
				   || price == null || !days.matches("\\d{1,3}") || Integer.parseInt(days) < 1 || Integer.parseInt(days) > 730 ) {
				refuse(ctx, TYPES, "A punch card needs a name, 1 to 200 classes, a price in dollars and how many days it's valid (1 to 730).");
				return;
			}
			Sql.update(store, "insert into punch_card_types (studio_id, name, classes, price, days_valid) values ({studio}, ?, ?, ?, ?)", name, Integer.parseInt(classes), price, Integer.parseInt(days));
			ctx.redirect(TYPES);
		});
		site.get(TYPES + "/{t}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Type t = store == null ? null : type(store, ctx.pathParam("t"), false);
			if ( t == null ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Edit " + t.name(), TYPES).add(View.Block.form(null, "Cards already sold keep what they were sold with.", new View.Inline(TYPES + "/" + t.id(),
				   List.of(new View.Filter("name", "Name", t.name(), null), new View.Filter("classes", "Classes", String.valueOf(t.classes()), null),
					   new View.Filter("price", "Price (" + Zones.symbol() + ")", Payments.dollars(t.price()), null), new View.Filter("days", "Valid for (days)", String.valueOf(t.daysValid()), null)), "Save"))));
		});
		site.post(TYPES + "/{t}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Type t = store == null ? null : type(store, ctx.pathParam("t"), false);
			String name = form(ctx, "name"), classes = form(ctx, "classes"), days = form(ctx, "days");
			Long price = cents(form(ctx, "price"));
			if ( t == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( name.isEmpty() || name.length() > 60 || !classes.matches("\\d{1,3}") || Integer.parseInt(classes) < 1 || Integer.parseInt(classes) > 200
				   || price == null || !days.matches("\\d{1,3}") || Integer.parseInt(days) < 1 || Integer.parseInt(days) > 730 ) {
				refuse(ctx, TYPES + "/" + t.id(), "A punch card needs a name, 1 to 200 classes, a price in dollars and how many days it's valid (1 to 730).");
				return;
			}
			Sql.update(store, "update punch_card_types set name = ?, classes = ?, price = ?, days_valid = ? where studio_id = {studio} and id = ?", name, Integer.parseInt(classes), price, Integer.parseInt(days), t.id());
			ctx.redirect(TYPES);
		});
		site.post(TYPES + "/{t}/start", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Type t = store == null ? null : type(store, ctx.pathParam("t"), false);
			if ( t == null ) {
				Web.notFound(ctx);
				return;
			}
			Sql.update(store, "update punch_card_types set active = true where studio_id = {studio} and id = ?", t.id());
			ctx.redirect(TYPES);
		});
		site.post(TYPES + "/{t}/stop", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Type t = store == null ? null : type(store, ctx.pathParam("t"), false);
			if ( t == null ) {
				Web.notFound(ctx);
				return;
			}
			Sql.update(store, "update punch_card_types set active = false where studio_id = {studio} and id = ?", t.id());
			ctx.redirect(TYPES);
		});

		site.post("/students/{id}/punch-cards", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			String id = StudentPages.student(ctx);
			PostgresStore store = Uploads.store();
			Type t = id == null || store == null ? null : types(store, true).stream().filter(x -> x.label().equals(form(ctx, "card"))).findFirst().orElse(null);
			if ( id == null || store == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( t == null ) {
				refuse(ctx, "/students/" + id + "/tuition", "Choose one of the punch cards on sale.");
				return;
			}
			sell(store, id, t, Session.adminName());
			ctx.redirect("/students/" + id + "/tuition");
		});
		site.post("/students/{id}/punch-cards/{c}/undo", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			String id = StudentPages.student(ctx), c = ctx.pathParam("c");
			PostgresStore store = Uploads.store();
			List<Object[]> rows = id == null || store == null || !c.matches("\\d{1,18}") ? List.of()
				   : Sql.rows(store, "select used, price, name from punch_cards where studio_id = {studio} and id = ? and student = ?", Long.parseLong(c), id);
			if ( rows.isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			if ( ((Number) rows.getFirst()[0]).intValue() > 0 ) {
				refuse(ctx, "/students/" + id + "/tuition", "This card has been used, so the sale can't be undone. Adjust the balance instead if it should be partly refunded.");
				return;
			}
			long price = ((Number) rows.getFirst()[1]).longValue();
			Sql.update(store, "delete from punch_cards where studio_id = {studio} and id = ? and used = 0", Long.parseLong(c));
			if ( price > 0 ) EntityMapper.get(TuitionEntriesRegistry.class).adjust(id, true, Payments.dollars(price), "Punch card sale undone: " + rows.getFirst()[2], Session.adminName());
			ctx.redirect("/students/" + id + "/tuition");
		});
		site.post("/students/{id}/punch-cards/{c}/extend", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			String id = StudentPages.student(ctx), c = ctx.pathParam("c"), days = form(ctx, "days");
			PostgresStore store = Uploads.store();
			if ( id == null || store == null || !c.matches("\\d{1,18}") ) {
				Web.notFound(ctx);
				return;
			}
			if ( !days.matches("\\d{1,3}") || Integer.parseInt(days) < 1 ) {
				refuse(ctx, "/students/" + id + "/tuition", "Extend a card by 1 to 999 days.");
				return;
			}
			Sql.update(store, "update punch_cards set expires = greatest(expires, current_date) + ? where studio_id = {studio} and id = ? and student = ?", Integer.parseInt(days), Long.parseLong(c), id);
			ctx.redirect("/students/" + id + "/tuition");
		});

		site.get("/students/short-stay", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			List<String> levels = new ArrayList<>(List.of("No level"));
			levels.addAll(Rosters.levelOrder());
			Web.render(ctx, new View("Add a short-stay dancer", "/students").add(View.Block.form(null, "For a visitor or a short stay: just the essentials. They're put on the Punch card plan; "
				   + "sell them a card on their tuition page next. Ask them to sign the waiver (Students > Forms). Date of birth as MM/DD/YYYY.", new View.Inline("/students/short-stay",
				   List.of(new View.Filter("first", "First name", "", null), new View.Filter("last", "Last name", "", null), new View.Filter("born", "Date of birth", "", null),
					   new View.Filter("level", "Level", "No level", levels), new View.Filter("contact", "Emergency contact name", "", null), new View.Filter("phone", "Emergency phone", "", null)), "Add dancer"))));
		});
		site.post("/students/short-stay", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			String first = form(ctx, "first"), last = form(ctx, "last"), level = form(ctx, "level"), contact = form(ctx, "contact"), phone = form(ctx, "phone");
			LocalDate born = StudentPages.date(form(ctx, "born"), null);
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			if ( first.isEmpty() || last.isEmpty() || first.length() > 60 || last.length() > 60 || born == null || born.isAfter(Core.Utilities.Chronos.today()) || contact.isEmpty() || contact.length() > 100
				   || !phone.matches("[0-9+()\\-. ]{7,25}") || !level.equals("No level") && !Rosters.levelOrder().contains(level) ) {
				refuse(ctx, "/students/short-stay", "A short-stay dancer needs a first and last name, a date of birth (MM/DD/YYYY), an emergency contact and their phone number.");
				return;
			}
			if ( students.studentAlreadyExists(first, last, born.toString()) ) {
				refuse(ctx, "/students/short-stay", first + " " + last + " is already a student; find them under Students.");
				return;
			}
			Map<Core.Utilities.EntityField, String> values = new HashMap<>(Map.of(FIRST_NAME, first, LAST_NAME, last, DATE_OF_BIRTH, born.toString(), PHONE_NUMBER, phone, TUITION_PLAN, PLAN));
			if ( !level.equals("No level") ) values.put(LEVEL, level);
			String id = students.addStudent(values);
			students.getStudent(id).addTeachersNote(Session.adminName(), "Short stay. Emergency contact: " + contact + ", " + phone);
			ctx.redirect("/students/" + id + "/tuition");
		});

		site.config().routes.post("/parent/children/{id}/punch-cards", ParentPages.parentPage(site, true, ctx -> {
			if ( !ParentPages.ownChild(ctx) ) return;
			PostgresStore store = Uploads.store();
			String id = ctx.pathParam("id");
			Type t = store == null ? null : types(store, true).stream().filter(x -> x.label().equals(form(ctx, "card"))).findFirst().orElse(null);
			if ( t == null || !CardPayments.available(site, ctx) ) {
				Web.notFound(ctx);
				return;
			}
			sell(store, id, t, ParentPages.signedIn(ctx)); // on the balance first, then paid at Stripe like any balance
			CardPayments.pay(site, ctx, id, t.price() / 100.0, ParentPages.back(ctx), Payments.CARD);
		}));

	}

	/**
	 * Uses one punch from the student's card for a check-in on day: the card that expires first. False when there's none
	 * usable, which also puts the student on Today's list; selling a card takes them off.
	 */
	static boolean use ( PostgresStore store, String student, LocalDate day, String className ) throws Exception {

		Long used = Sql.one(store, "update punch_cards set used = used + 1, uses = array_append(uses, ?::text) where id = (select id from punch_cards where studio_id = {studio} and student = ? and starts <= ? and expires >= ? "
			   + "and used < classes order by expires, id limit 1) and used < classes returning id", day + " " + className, student, java.sql.Date.valueOf(day), java.sql.Date.valueOf(day));
		if ( used == null ) Sql.update(store, "insert into punch_alerts (studio_id, student, day) values ({studio}, ?, ?) on conflict (studio_id, student) do update set day = excluded.day",
			   student, java.sql.Date.valueOf(day));
		return used != null;

	}

	/** Puts back the punches a check-in used, on the card they came from, when the check-in is taken back. */
	static void giveBack ( PostgresStore store, String student, LocalDate day, String className ) throws Exception {

		String use = day + " " + className;
		Sql.update(store, "update punch_cards set used = used - cardinality(array_positions(uses, ?::text)), uses = array_remove(uses, ?::text) where studio_id = {studio} and student = ? and ?::text = any(uses)",
			   use, use, student, use);

	}

	/** Students whose card ran out at a check-in this past week, for Today. */
	static long usedUp ( PostgresStore store ) throws Exception {

		Long n = Sql.one(store, "select count(*) from punch_alerts where studio_id = {studio} and day >= current_date - 7");
		return n == null ? 0 : n;

	}

	/** The student's cards on their tuition page, with selling and extending (Finances). */
	static List<View.Block> forTuition ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return List.of();
		List<View.Row> rows = new ArrayList<>();
		for ( Card c : cards(store, student) )
			rows.add(new View.Row(List.of(View.Cell.of(c.name()), View.Cell.of(c.used() + " of " + c.classes() + " used"), View.Cell.of(c.state())),
				   c.used() == 0 ? List.of(View.Action.post("Extend 30 days", "/students/" + student + "/punch-cards/" + c.id() + "/extend?days=30"),
					   View.Action.danger("Undo sale", "/students/" + student + "/punch-cards/" + c.id() + "/undo", "Undo this sale? The card goes away and its price is credited back to the family."))
					   : List.of(View.Action.post("Extend 30 days", "/students/" + student + "/punch-cards/" + c.id() + "/extend?days=30"))));
		List<View.Block> blocks = new ArrayList<>();
		List<Type> onSale = types(store, true);
		boolean onPlan = TuitionPricing.plan(TuitionPricing.settings(store), student).equals(PLAN);
		if ( rows.isEmpty() && onSale.isEmpty() && !onPlan ) return blocks;
		blocks.add(View.Block.table("Punch cards", new View.Table(List.of("Card", "Used", "Status"), rows, onPlan ? "No cards yet: every check-in costs the drop-in price until one is sold."
			   : "None. Cards are used when the student's plan is Punch card (Plan and discount)."), List.of()));
		if ( !onSale.isEmpty() ) blocks.add(View.Block.form("Sell a punch card", "Its price is charged to the family's balance.",
			   new View.Inline("/students/" + student + "/punch-cards", List.of(new View.Filter("card", "Card", onSale.getFirst().label(), onSale.stream().map(Type::label).toList())), "Sell")));
		return blocks;

	}

	/** The family's view: their child's cards, and buying one by card when the studio takes card payments. */
	static View.Block forPortal ( Web.Site site, Context ctx, String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null || !TuitionPricing.plan(TuitionPricing.settings(store), student).equals(PLAN) ) return null;
		List<View.Row> rows = cards(store, student).stream().map(c -> new View.Row(List.of(View.Cell.of(c.name()), View.Cell.of(c.state())), List.of())).toList();
		List<Type> onSale = types(store, true);
		if ( onSale.isEmpty() || !CardPayments.available(site, ctx) ) return View.Block.table("Punch cards", new View.Table(List.of("Card", "Status"), rows, "No cards yet. Ask the studio for one."), List.of());
		return new View.Block("Punch cards", "Buy a card: it's added to your balance and you pay it at Stripe straight away.", List.of(), List.of(), List.of(),
			   new View.Table(List.of("Card", "Status"), rows, "No cards yet."), new View.Inline(ParentPages.back(ctx) + "/punch-cards",
			   List.of(new View.Filter("card", "Card", onSale.getFirst().label(), onSale.stream().map(Type::label).toList())), "Buy and pay"));

	}

	/** Every card, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("student,card,classes,used,starts,expires,price\n");
		for ( Object[] r : Sql.rows(store, "select student, name, classes, used, starts, expires, price from punch_cards where studio_id = {studio} order by student, starts") )
			csv.append(String.join(",", java.util.stream.Stream.of((String) r[0], (String) r[1], String.valueOf(r[2]), String.valueOf(r[3]), String.valueOf(r[4]), String.valueOf(r[5]),
				   Payments.dollars(((Number) r[6]).longValue())).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	/** A card for the student from today, its price charged to the family's balance. */
	private static void sell ( PostgresStore store, String student, Type t, String by ) throws Exception {

		Sql.update(store, "insert into punch_cards (studio_id, student, name, classes, starts, expires, price, sold_by) values ({studio}, ?, ?, ?, current_date, current_date + ?, ?, ?)",
			   student, t.name(), t.classes(), t.daysValid() - 1, t.price(), by);
		Sql.update(store, "delete from punch_alerts where studio_id = {studio} and student = ?", student);
		if ( t.price() > 0 ) EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, Payments.dollars(t.price()), "Punch card: " + t.name(), by);

	}

	static List<Card> cards ( PostgresStore store, String student ) throws Exception {

		List<Card> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, student, name, classes, used, starts, expires from punch_cards where studio_id = {studio} and student = ? order by expires desc", student) )
			list.add(new Card(((Number) r[0]).longValue(), (String) r[1], (String) r[2], ((Number) r[3]).intValue(), ((Number) r[4]).intValue(), ((java.sql.Date) r[5]).toLocalDate(), ((java.sql.Date) r[6]).toLocalDate()));
		return list;

	}

	private static List<Type> types ( PostgresStore store, boolean onSale ) throws Exception {

		List<Type> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, classes, price, days_valid, active from punch_card_types where studio_id = {studio}" + (onSale ? " and active" : "") + " order by price") )
			list.add(new Type(((Number) r[0]).longValue(), (String) r[1], ((Number) r[2]).intValue(), ((Number) r[3]).longValue(), ((Number) r[4]).intValue(), (Boolean) r[5]));
		return list;

	}

	private static Type type ( PostgresStore store, String id, boolean onSale ) throws Exception {

		return id == null ? null : types(store, onSale).stream().filter(t -> String.valueOf(t.id()).equals(id)).findFirst().orElse(null);

	}

	private static Long cents ( String text ) {

		if ( !text.matches("\\d{1,6}(\\.\\d{1,2})?") ) return null;
		return Math.round(Double.parseDouble(text) * 100);

	}

	private static String form ( Context ctx, String name ) {

		String v = ctx.formParam(name) == null ? ctx.queryParam(name) : ctx.formParam(name);
		return v == null ? "" : v.strip();

	}

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

}
