package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.AppWarning;
import Core.Utilities.ConflictChecker;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.ClassChangesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Substitutes: for one class on one day, staff with Schedules see the teachers who are free then and ask one. The
 * class's day is changed to the substitute (families are told, as with any change), the substitute is emailed and sees
 * it under Substitutes, and can decline with a reason: the class goes back to its usual teachers and whoever asked is
 * told, so they can pick another.
 */
final class SubstitutePages {

	private SubstitutePages () { }

	static final String BASE = "/substitutes";
	private static final String REASON = "Substitute teacher";

	/** A substitute asked for: the class, the day, who subs, the usual teachers, and where it stands. */
	record Sub( long id, String className, LocalDate day, String teacher, String usual, String status, String reason, String askedBy ) { }

	private static final String SUB = "select id, class_name, day, teacher, usual, status, reason, asked_by from substitutes where studio_id = {studio}";

	static void register ( Web.Site site ) {

		site.get("/schedules/classes/{id}/substitute", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			PostgresStore store = store(ctx);
			Rosters.SchoolClass c = schoolClass(ctx);
			if ( store == null ) return;
			if ( c == null ) {
				Web.notFound(ctx);
				return;
			}
			LocalDate day = date(ctx.queryParam("date"));
			String base = "/schedules/classes/" + c.id() + "/substitute";
			View view = new View("Substitute for " + c.name(), "/schedules/classes/" + c.id() + "/roster")
				   .add(View.Block.filtered(null, List.of(new View.Filter("date", "Day", day == null ? "" : day.toString(), null, "date")), null, List.of()));
			Map<EntityField, String> held = day == null ? null : held(c.name(), day);
			if ( day != null && (held == null || day.isBefore(Core.Utilities.Chronos.today())) )
				view.add(View.Block.note(null, c.name() + " doesn't meet on " + day.format(StudentPages.DAY) + ", or that day has passed. Pick another day.", List.of()));
			else if ( held != null ) {
				List<View.Row> rows = new ArrayList<>();
				for ( String t : free(held, usual(store, c.name(), day, held), c.name(), day) )
					rows.add(new View.Row(List.of(View.Cell.of(t)), List.of(View.Action.post("Ask to sub", base + "?date=" + day + "&teacher=" + java.net.URLEncoder.encode(t, java.nio.charset.StandardCharsets.UTF_8)))));
				view.add(View.Block.table("Free then: " + day.format(StudentPages.DAY) + ", " + SchedulesRegistry.displayTime(held.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(held.get(END_TIME)),
					   new View.Table(List.of("Teacher"), rows, "No teacher is free then."), List.of()));
				view.add(View.Block.note(null, "Talk to them first. Asking changes the class's day to them, tells the families, and emails the substitute, who can decline.", List.of()));
			}
			Web.render(ctx, view);
		});
		site.post("/schedules/classes/{id}/substitute", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			PostgresStore store = store(ctx);
			Rosters.SchoolClass c = schoolClass(ctx);
			if ( store == null ) return;
			LocalDate day = date(ctx.queryParam("date"));
			String teacher = ctx.queryParam("teacher");
			Map<EntityField, String> held = c == null || day == null ? null : held(c.name(), day);
			String usual = held == null ? null : usual(store, c.name(), day, held);
			if ( held == null || day.isBefore(Core.Utilities.Chronos.today()) || teacher == null || !free(held, usual, c.name(), day).contains(teacher) ) {
				refuse(ctx, "That teacher isn't free for that class then, or the day isn't one the class meets.", c == null ? "/schedules" : "/schedules/classes/" + c.id() + "/substitute");
				return;
			}
			ClassChangesRegistry changes = EntityMapper.get(ClassChangesRegistry.class);
			changes.change(c.name(), day, false, held.get(START_TIME), held.get(END_TIME), held.get(LOCATION), teacher, REASON, Session.adminName());
			for ( Sub earlier : subs(store, " and class_name = ? and day = ? and status = 'asked'", c.name(), java.sql.Date.valueOf(day)) ) { // asked before: no longer needed
				String was = Rosters.teacherEmail(earlier.teacher());
				if ( was != null ) Mail.queue(store, studio(), new Mail.Message(was, null, "No longer needed: " + c.name() + " on " + day.format(StudentPages.DAY), "Hello,\n\nAnother teacher is covering "
					   + c.name() + " on " + day.format(StudentPages.DAY) + ", so you're not needed for it. Thank you.\n"), "sub-replaced:" + earlier.id());
			}
			Sql.update(store, "update substitutes set status = 'replaced' where studio_id = {studio} and class_name = ? and day = ? and status in ('asked', 'declined')", c.name(), java.sql.Date.valueOf(day));
			Long id = Sql.one(store, "insert into substitutes (studio_id, class_name, day, teacher, usual, asked_by) values ({studio}, ?, ?, ?, ?, ?) returning id",
				   c.name(), java.sql.Date.valueOf(day), teacher, usual, SignedIn.adminID());
			String email = Rosters.teacherEmail(teacher);
			if ( email != null ) Mail.queue(store, studio(), new Mail.Message(email, null, "Can you substitute " + c.name() + "?", "Hello,\n\n" + Session.adminName() + " asked you to teach "
				   + c.name() + " on " + day.format(StudentPages.DAY) + ", " + SchedulesRegistry.displayTime(held.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(held.get(END_TIME))
				   + " in " + held.get(LOCATION) + ".\n\nIf you can't, decline it here with a reason: " + site.origin(ctx) + BASE + "\n"), "sub:" + id);
			ctx.redirect(BASE);
		});

		site.get(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			String me = myName();
			boolean schedules = Session.allows(PERM_SCHEDULES);
			if ( me == null && !schedules ) {
				Web.allowed(ctx, PERM_SCHEDULES);
				return;
			}
			View view = new View("Substitutes", null);
			if ( me != null ) {
				List<View.Row> rows = new ArrayList<>();
				for ( Sub s : subs(store, " and status = 'asked' and day >= ? and lower(teacher) = lower(?) order by day", java.sql.Date.valueOf(Core.Utilities.Chronos.today()), me) ) {
					Map<EntityField, String> held = held(s.className(), s.day());
					rows.add(new View.Row(List.of(View.Cell.of(s.day().format(StudentPages.DAY)), View.Cell.of(s.className()),
						   View.Cell.of(held == null ? "" : SchedulesRegistry.displayTime(held.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(held.get(END_TIME))),
						   View.Cell.of(held == null ? "" : held.get(LOCATION)), View.Cell.of(SchedulesRegistry.showTeachers(s.usual()))), List.of()));
					view.add(View.Block.form("Can't sub " + s.className() + " on " + s.day().format(StudentPages.DAY) + "?", "Decline with a reason; the class goes back to its usual teacher and the studio is told.",
						   new View.Inline(BASE + "/" + s.id() + "/decline", List.of(View.Filter.textarea("reason", "Why you can't", "")), "Decline")));
				}
				view.blocks().addFirst(View.Block.table("You're asked to sub", new View.Table(List.of("Day", "Class", "Time", "Studio", "Instead of"), rows, "Nobody has asked you to sub."), List.of()));
			}
			if ( schedules ) {
				List<View.Row> declined = new ArrayList<>(), coming = new ArrayList<>();
				for ( Sub s : subs(store, " and status in ('asked', 'declined') and day >= ? order by day", java.sql.Date.valueOf(Core.Utilities.Chronos.today())) ) {
					Rosters.SchoolClass c = Rosters.classes().get(s.className());
					String find = c == null ? null : "/schedules/classes/" + c.id() + "/substitute?date=" + s.day();
					if ( "declined".equals(s.status()) )
						declined.add(new View.Row(List.of(View.Cell.of(s.day().format(StudentPages.DAY)), View.Cell.of(s.className()), View.Cell.of(s.teacher()), View.Cell.of(s.reason())),
							   find == null ? List.of() : List.of(View.Action.link("Find another", find))));
					else coming.add(new View.Row(List.of(View.Cell.of(s.day().format(StudentPages.DAY)), View.Cell.of(s.className()), View.Cell.of(s.teacher()), View.Cell.of(SchedulesRegistry.showTeachers(s.usual()))), List.of()));
				}
				if ( !declined.isEmpty() ) view.add(View.Block.table("Declined: pick another", new View.Table(List.of("Day", "Class", "Declined by", "Why"), declined, ""), List.of()));
				view.add(View.Block.table("Coming up", new View.Table(List.of("Day", "Class", "Substitute", "Instead of"), coming, "No substitutes coming up. Ask for one from a class's page."), List.of()));
			}
			Web.render(ctx, view);
		});
		site.post(BASE + "/{id}/decline", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			String me = myName(), reason = ctx.formParam("reason") == null ? "" : ctx.formParam("reason").strip();
			Sub s = !ctx.pathParam("id").matches("\\d{1,18}") || me == null ? null
				   : subs(store, " and id = ? and status = 'asked' and day >= ? and lower(teacher) = lower(?)", Long.parseLong(ctx.pathParam("id")), java.sql.Date.valueOf(Core.Utilities.Chronos.today()), me).stream().findFirst().orElse(null);
			if ( s == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( reason.isEmpty() || reason.length() > 500 ) {
				refuse(ctx, "Write why you can't (up to 500 characters).", BASE);
				return;
			}
			Sql.update(store, "update substitutes set status = 'declined', reason = ? where studio_id = {studio} and id = ?", reason, s.id());
			back(s);
			String asker = EntityMapper.get(AdminRegistry.class).getOrderedIDs().contains(s.askedBy()) ? EntityMapper.get(AdminRegistry.class).getFieldValue(s.askedBy(), EMAIL) : null;
			if ( Mail.isAddress(asker) ) Mail.queue(store, studio(), new Mail.Message(asker, null, me + " can't sub " + s.className(), "Hello,\n\n" + me + " can't substitute " + s.className()
				   + " on " + s.day().format(StudentPages.DAY) + ": " + reason + "\n\nThe class is back to its usual teacher. Pick another substitute: " + site.origin(ctx) + BASE + "\n"), "sub-declined:" + s.id());
			ctx.redirect(BASE);
		});

	}

	/** Shown in the menu to staff with Schedules and to anyone who teaches. */
	static boolean visible () { return Session.allows(PERM_SCHEDULES) || Uploads.store() != null && myName() != null; }

	/** Substitute requests waiting on the signed-in teacher. */
	static long askedOfMe ( PostgresStore store ) throws Exception {

		String me = myName();
		Long n = me == null ? null : Sql.one(store, "select count(*) from substitutes where studio_id = {studio} and status = 'asked' and day >= ? and lower(teacher) = lower(?)", java.sql.Date.valueOf(Core.Utilities.Chronos.today()), me);
		return n == null ? 0 : n;

	}

	/** Declined substitutes still to be replaced. */
	static long declined ( PostgresStore store ) throws Exception {

		Long n = Sql.one(store, "select count(*) from substitutes where studio_id = {studio} and status = 'declined' and day >= ?", java.sql.Date.valueOf(Core.Utilities.Chronos.today()));
		return n == null ? 0 : n;

	}

	/** The class back to its usual teachers that day: the change is reset, or removed when nothing else was changed. */
	private static void back ( Sub s ) throws Exception {

		ClassChangesRegistry changes = EntityMapper.get(ClassChangesRegistry.class);
		String change = changes.changeFor(s.className(), s.day());
		if ( change == null || !s.teacher().equalsIgnoreCase(String.valueOf(changes.text(change, TEACHER))) ) return; // changed again since: leave it
		try {
			changes.change(s.className(), s.day(), false, changes.text(change, START_TIME), changes.text(change, END_TIME), changes.text(change, LOCATION), s.usual(), null, Session.adminName());
		} catch ( AppWarning nothingElseChanged ) {
			changes.remove(change);
		}

	}

	/** The signed-in admin's name as the studio's teachers list has it, or null when they aren't a teacher. */
	static String myName () {

		String admin = SignedIn.adminID();
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		String mine = admin == null ? null : teachers.linkedTo(admin);
		return mine == null ? null : teachers.getFullName(mine);

	}

	/** The class as it runs that day (with any change), or null when it doesn't meet. */
	private static Map<EntityField, String> held ( String className, LocalDate day ) throws Exception {

		return EntityMapper.get(SchedulesRegistry.class).getClassesOn(day).stream().filter(c -> className.equals(c.get(NAME))).findFirst().orElse(null);

	}

	/** The active teachers who aren't teaching this class and aren't busy then. */
	/** The class's usual teachers that day: from a substitute still being asked (the day already shows them), else as held. */
	private static String usual ( PostgresStore store, String className, LocalDate day, Map<EntityField, String> held ) throws Exception {

		List<Sub> asked = subs(store, " and class_name = ? and day = ? and status = 'asked' order by id", className, java.sql.Date.valueOf(day));
		return asked.isEmpty() ? held.get(TEACHER) : asked.getFirst().usual();

	}

	private static List<String> free ( Map<EntityField, String> held, String usualTeachers, String className, LocalDate day ) throws Exception {

		List<String> free = new ArrayList<>(), usual = new ArrayList<>(SchedulesRegistry.teachers(held.get(TEACHER)));
		usual.addAll(SchedulesRegistry.teachers(usualTeachers));
		java.time.LocalTime start = Core.Utilities.Chronos.getStandardizedTime(held.get(START_TIME)), end = Core.Utilities.Chronos.getStandardizedTime(held.get(END_TIME));
		for ( String t : EntityMapper.get(TeachersRegistry.class).getAllTeacherNames() )
			if ( usual.stream().noneMatch(t::equalsIgnoreCase) && ConflictChecker.teacherBusy(day, start, end, t, className) == null ) free.add(t);
		return free;

	}

	private static List<Sub> subs ( PostgresStore store, String where, Object... values ) throws Exception {

		List<Sub> subs = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, SUB + where, values) )
			subs.add(new Sub(((Number) r[0]).longValue(), (String) r[1], ((java.sql.Date) r[2]).toLocalDate(), (String) r[3], (String) r[4], (String) r[5], (String) r[6], (String) r[7]));
		return subs;

	}

	private static Rosters.SchoolClass schoolClass ( Context ctx ) {

		String id = ctx.pathParam("id");
		return Rosters.classes().values().stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);

	}

	private static LocalDate date ( String text ) {

		try {
			return text == null ? null : LocalDate.parse(text);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static PostgresStore store ( Context ctx ) {

		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Substitutes", "/schedules").add(View.Block.note(null, "Substitutes need the PointeHQ service.", List.of())));
		return store;

	}

	private static void refuse ( Context ctx, String why, String back ) {

		ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
		Web.render(ctx, new View("Not done", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

	private static String studio () { return EntityMapper.get(ConfigEntity.class).studioName(); }

}
