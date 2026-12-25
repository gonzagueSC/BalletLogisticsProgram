package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.Chronos;
import Core.Utilities.FieldRules;
import Entities.TopLevelEntities.ClassChangesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import Reports.PdfSchedule;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Classes, the week's schedule (with one-day changes marked), upcoming changes and rehearsals. The forms are built
 * here because the desktop uses calendar dialogs for these, but they save through the same registry rules.
 */
final class SchedulePages {

	private SchedulePages () { }

	private static final List<String> WEEKDAYS = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");
	private static final String HELD = "Held as shown", CANCEL = "Cancelled this day";

	private static SchedulesRegistry classes () { return EntityMapper.get(SchedulesRegistry.class); }

	private static ClassChangesRegistry changes () { return EntityMapper.get(ClassChangesRegistry.class); }

	static void register ( Web.Site site ) {

		site.get("/schedules", SchedulePages::schedules);
		site.form("/schedules/new-class", PERM_SCHEDULES, ctx -> newClass("New Class"), ctx -> "/schedules", ctx -> "/schedules");
		site.form("/schedules/classes/{id}/pause", PERM_SCHEDULES, ctx -> {
			String id = schoolClass(ctx);
			return id == null ? null : FormDialogs.capture(() -> FormDialogs.pauseClass(id, () -> { }));
		}, ctx -> "/schedules", ctx -> "/schedules");
		site.form("/schedules/classes/{id}/change", PERM_SCHEDULES, ctx -> {
			String id = schoolClass(ctx);
			if ( id == null ) return null;
			FormDialogs.Spec spec = changeDay(classes().getMapForID(id).get(NAME));
			String date = ctx.queryParam("date"); // opened from a day on the calendar
			return date != null && date.matches("\\d{2}/\\d{2}/\\d{4}") ? spec.value("Date", date) : spec;
		}, ctx -> "/schedules", ctx -> "/schedules");
		site.form("/schedules/one-off", PERM_SCHEDULES, ctx -> oneOff(), ctx -> "/schedules", ctx -> "/schedules");
		site.form("/schedules/classes/{id}/edit", PERM_SCHEDULES, ctx -> {
			String id = schoolClass(ctx);
			return id == null ? null : editClass(id);
		}, ctx -> "/schedules", ctx -> "/schedules");
		site.form("/schedules/changes/{id}/edit", PERM_SCHEDULES, ctx -> {
			String id = Web.id(ctx.pathParam("id"));
			return id == null || !changes().getOrderedIDs().contains(id) || !ClassChangesRegistry.ONE_OFF.equals(changes().kind(id)) ? null : editOneOff(id);
		}, ctx -> "/schedules", ctx -> "/schedules");
		site.get("/schedules/rehearsals/calls", ctx -> { // who's called: the roles' dancers, then their covers
			String row = rehearsal(ctx);
			if ( row == null ) {
				Web.notFound(ctx);
				return;
			}
			String[] r = row.split(", ");
			Web.render(ctx, new View(r[1] + ", " + StudentPages.day(r[2]), "/schedules").add(View.Block.facts(null, List.of(new View.Fact("Production", r[0]),
				   new View.Fact("Time", r[3] + " – " + r[4]), new View.Fact("Studio", r[5])), List.of())).add(Covers.callList(row)));
		});
		site.post("/schedules/rehearsals/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			String row = rehearsal(ctx);
			if ( row == null ) {
				Web.notFound(ctx);
				return;
			}
			EntityMapper.get(ProductionsRegistryEntity.class).removeRehearsal(row);
			ctx.redirect("/schedules");
		});
		site.form("/schedules/rehearsals/edit", PERM_SCHEDULES, ctx -> {
			String row = rehearsal(ctx);
			return row == null ? null : editRehearsal(row);
		}, ctx -> "/schedules", ctx -> "/schedules");
		site.form("/schedules/new-rehearsal", PERM_SCHEDULES, ctx -> newRehearsal(), ctx -> "/schedules", ctx -> "/schedules");
		site.post("/schedules/classes/{id}/end", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			String id = schoolClass(ctx);
			if ( id == null ) {
				Web.notFound(ctx);
				return;
			}
			classes().endClass(id, Core.Utilities.Chronos.today());
			ctx.redirect("/schedules");
		});
		site.post("/schedules/changes/{id}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			String id = Web.id(ctx.pathParam("id"));
			if ( id == null || !changes().getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			changes().remove(id);
			ctx.redirect("/schedules");
		});

	}

	private static String schoolClass ( Context ctx ) {

		String id = Web.id(ctx.pathParam("id"));
		return id != null && classes().getActiveClassIDs().contains(id) ? id : null;

	}

	private static void schedules ( Context ctx ) throws Exception {

		boolean edit = Session.allows(PERM_SCHEDULES);
		View view = new View("Schedule", null);

		List<View.Row> classRows = new ArrayList<>();
		Map<String, Rosters.SchoolClass> named = Rosters.classes();
		Map<String, String> levels = Rosters.activeLevels();
		Map<String, Map<String, Boolean>> changed = Rosters.changes(Uploads.store());
		Rosters.Limits limits = Rosters.limits(Uploads.store());
		for ( String id : classes().getActiveClassIDs() ) {
			Map<Core.Utilities.EntityField, String> c = classes().getMapForID(id);
			Rosters.SchoolClass sc = named.get(c.get(NAME));
			Rosters.Count count = Rosters.count(sc, Rosters.roster(sc, levels, changed).size(), limits);
			long coming = changes().upcomingFor(c.get(NAME));
			// one link per class: its page has the roster and the changes (one day, pause, end)
			classRows.add(new View.Row(List.of(View.Cell.link(c.get(NAME) + (coming == 0 ? "" : " · " + coming + (coming == 1 ? " change coming" : " changes coming")), "/schedules/classes/" + sc.id() + "/roster"),
				   View.Cell.of(c.get(DAYS_OF_THE_WEEK)), View.Cell.of(SchedulesRegistry.displayTime(c.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(c.get(END_TIME))),
				   View.Cell.of(c.get(LOCATION)), View.Cell.of(SchedulesRegistry.showTeachers(c.get(TEACHER))), View.Cell.of(c.get(LEVEL) == null ? "" : c.get(LEVEL).replace("|", ", ")), new View.Cell(count.text(), null, count.over())), List.of()));
		}
		view.add(View.Block.table("Classes", new View.Table(List.of("Class", "Days", "Time", "Studio", "Teacher", "Levels", "Students"), classRows, "No classes yet."),
			   edit ? List.of(View.Action.link("Add a class", "/schedules/new-class").asMain(), View.Action.link("Add a one-off class", "/schedules/one-off"), View.Action.link("Copy into a new season", "/schedules/new-season")) : List.of()));

		view.blocks().addFirst(calendar(ctx)); // the calendar first, the lists to change things below

		List<View.Row> changeRows = new ArrayList<>();
		for ( String id : changes().upcoming() )
			changeRows.add(new View.Row(List.of(View.Cell.of(changes().describe(id))),
				   !edit ? List.of() : ClassChangesRegistry.ONE_OFF.equals(changes().kind(id)) ? List.of(View.Action.link("Edit", "/schedules/changes/" + id + "/edit"),
					   View.Action.danger("Remove", "/schedules/changes/" + id + "/remove", "Remove this one-off class? Students in its levels will be told."))
					   : List.of(View.Action.danger("Remove", "/schedules/changes/" + id + "/remove", "Undo this change? Students in the class's levels will be told."))));
		view.add(View.Block.table("Upcoming one-day changes", new View.Table(List.of("Change"), changeRows, "No one-day changes coming."), List.of()));

		List<View.Row> rehearsals = new ArrayList<>();
		for ( String line : EntityMapper.get(ProductionsRegistryEntity.class).getAllUpcomingRehearsals() ) {
			String[] r = line.split(", "); // production, name, date, start, end, studio, teacher, roles
			String q = "?row=" + java.net.URLEncoder.encode(line, java.nio.charset.StandardCharsets.UTF_8);
			rehearsals.add(new View.Row(List.of(View.Cell.of(r[0]), View.Cell.of(r[1]), View.Cell.of(StudentPages.day(r[2])), View.Cell.of(r[3] + " – " + r[4]), View.Cell.of(r[5]), View.Cell.of(r.length > 6 ? r[6] : "")),
				   edit ? List.of(View.Action.link("Call list", "/schedules/rehearsals/calls" + q), View.Action.link("Edit", "/schedules/rehearsals/edit" + q), View.Action.danger("Remove", "/schedules/rehearsals/remove" + q, "Remove the rehearsal " + r[1] + " on " + StudentPages.day(r[2]) + "?")) : List.of(View.Action.link("Call list", "/schedules/rehearsals/calls" + q))));
		}
		view.add(View.Block.table("Upcoming rehearsals", new View.Table(List.of("Production", "Rehearsal", "Date", "Time", "Studio", "Teacher"), rehearsals, "No rehearsals coming."),
			   edit ? List.of(View.Action.link("Add a rehearsal", "/schedules/new-rehearsal")) : List.of()));
		Web.render(ctx, view);

	}

	/** The calendar block: filters, the month/week/day calendar, and printing the same view. */
	private static View.Block calendar ( Context ctx ) {

		Map<String, String> f = ScheduleCalendar.choices(ctx);
		if ( ctx.queryParam("week") != null && ctx.queryParam("date") == null ) f.put("date", StudentPages.date(ctx.queryParam("week"), Core.Utilities.Chronos.today()).format(StudentPages.DAY)); // older links
		List<String> rooms = new ArrayList<>(List.of("")), levels = new ArrayList<>(List.of("")), staff = new ArrayList<>(List.of(""));
		rooms.addAll(EntityMapper.get(StudiosRegistry.class).getAllStudioNames());
		levels.addAll(EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class).getAllLevelNames());
		staff.addAll(EntityMapper.get(TeachersRegistry.class).getAllTeacherNames());
		List<String> campuses = new ArrayList<>(List.of(""));
		campuses.addAll(PdfSchedule.campusNames.get());
		List<View.Filter> filters = new ArrayList<>(List.of(new View.Filter("view", "View", f.get("view"), List.of(PdfSchedule.MONTH, PdfSchedule.WEEK, PdfSchedule.DAY)),
			   new View.Filter("date", "Date", f.get("date"), null), new View.Filter("room", "Studio", f.getOrDefault("room", ""), rooms),
			   new View.Filter("level", "Level", f.getOrDefault("level", ""), levels), new View.Filter("teacher", "Teacher", f.getOrDefault("teacher", ""), staff),
			   new View.Filter("show", "Show", f.getOrDefault("show", String.join("\n", PdfSchedule.KINDS)), List.of(PdfSchedule.KINDS), "checks")));
		if ( campuses.size() > 2 ) filters.add(2, new View.Filter("campus", "Campus", f.getOrDefault("campus", ""), campuses)); // only with two campuses or more
		List<String> shows = Arrays.stream(EntityMapper.get(ProductionsRegistryEntity.class).getProductionList(true, false)).map(row -> row.substring(0, row.length() - 11)).toList();
		if ( !shows.isEmpty() ) filters.add(new View.Filter("fittings", "Fittings of (none ticked: every production)", f.getOrDefault("fittings", ""), shows, "checks"));
		View.Calendar calendar = ScheduleCalendar.build("/schedules", f, PdfSchedule.slots(f), SchedulePages::opens);
		return View.Block.calendar(filters, calendar, Session.allows(PERM_SCHEDULES)
			   ? List.of(View.Action.link("Print this view", ScheduleCalendar.link("/print/schedule", f, "chosen", "1"))) : List.of());

	}

	/** What clicking a calendar item opens, when this admin may change it there; null: details only. */
	private static String opens ( PdfSchedule.Slot s ) {

		String day = s.date().format(StudentPages.DAY);
		return switch ( s.kind() ) {
			case PdfSchedule.CLASSES -> {
				if ( !Session.allows(PERM_SCHEDULES) ) yield null;
				String id = classes().getActiveClassIDs().stream().filter(c -> s.ref().equals(classes().getMapForID(c).get(NAME))).findFirst().orElse(null);
				yield id == null ? null : "/schedules/classes/" + id + "/change?date=" + java.net.URLEncoder.encode(day, java.nio.charset.StandardCharsets.UTF_8);
			}
			case PdfSchedule.REHEARSALS, PdfSchedule.PERFORMANCES -> Session.allows(PERM_PRODUCTIONS) ? "/productions/" + java.net.URLEncoder.encode(s.ref(), java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20") : null;
			case PdfSchedule.BOOKINGS -> Session.allows(PERM_BOOKINGS) ? "/bookings" : null;
			case PdfSchedule.AUDITIONS -> Session.allows(PERM_AUDITIONS) ? "/auditions/" + s.ref() : null;
			default -> null; // a one-off class is removed from the list of one-day changes below
		};

	}

	// ---- forms ----

	private static String[] studios () { return EntityMapper.get(StudiosRegistry.class).getAllStudioNames().toArray(String[]::new); }

	private static String[] teachers () { return EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().toArray(String[]::new); }

	private static String[] times ( String typed ) throws Core.Utilities.FieldWarning {

		String[] times = FieldRules.timeRange(typed);
		if ( times == null ) throw new Core.Utilities.FieldWarning("Times", "Enter the times like 4:30 - 6 PM or 16:30 - 18:00, ending after they start.");
		return times;

	}

	/** Warns after saving when a teacher can't get to another campus in time that day. */
	private static void travel ( LocalDate date, String[] t, Map<String, String> v, String name ) throws Exception {

		Web.warnAfterSave(Locations.travel(Uploads.store(), date, Chronos.getStandardizedTime(t[0]), Chronos.getStandardizedTime(t[1]), v.get("Studio"), teachersOf(v), name));

	}

	private static final String ALSO = "Other teachers, e.g. Jane Doe, John Smith";

	private static String first ( String stored ) { return SchedulesRegistry.teachers(stored).stream().findFirst().orElse(null); }

	private static String others ( String stored ) {

		List<String> all = SchedulesRegistry.teachers(stored);
		return all.size() < 2 ? null : String.join(", ", all.subList(1, all.size()));

	}

	/** The Teacher picked, then the others typed under "Also teaching" (each one of the studio's teachers), joined the way classes store them. */
	static String teachersOf ( Map<String, String> v ) throws Core.Utilities.FieldWarning {

		List<String> known = List.of(teachers()), picked = new ArrayList<>(List.of(v.get("Teacher")));
		for ( String typed : (v.get("Also teaching") == null ? "" : v.get("Also teaching")).split(",") ) {
			String t = typed.strip();
			if ( t.isEmpty() ) continue;
			String match = known.stream().filter(k -> k.equalsIgnoreCase(t)).findFirst().orElse(null);
			if ( match == null ) throw new Core.Utilities.FieldWarning("Also teaching", "\"" + t + "\" isn't one of the studio's teachers: " + String.join(", ", known) + ".");
			if ( picked.stream().noneMatch(match::equalsIgnoreCase) ) picked.add(match);
		}
		return String.join("|", picked);

	}

	/** "Level 1, Level 2" checked against the studio's levels and joined the way classes store them. */
	private static String levels ( String typed ) throws Core.Utilities.FieldWarning {

		List<String> known = EntityMapper.get(LevelsRegistry.class).getAllLevelNames(), picked = new ArrayList<>();
		for ( String level : typed.split(",") ) {
			String l = level.strip();
			if ( l.isEmpty() ) continue;
			if ( !known.contains(l) ) throw new Core.Utilities.FieldWarning("Levels", "\"" + l + "\" isn't one of the studio's levels: " + String.join(", ", known) + ".");
			picked.add(l);
		}
		if ( picked.isEmpty() ) throw new Core.Utilities.FieldWarning("Levels", "Enter at least one level.");
		return String.join("|", picked);

	}

	private static LocalDate day ( String typed ) throws Core.Utilities.FieldWarning {

		try {
			return Chronos.getStandardizedDate(typed);
		} catch ( Exception e ) {
			throw new Core.Utilities.FieldWarning("Date", "Enter the date as MM/DD/YYYY.");
		}

	}

	static FormDialogs.Spec newClass ( String title ) {

		return FormDialogs.form(title)
			   .field("Class Name").field("Days", "e.g. Mon Wed").field("Times", "e.g. 4:30 - 6 PM")
			   .choice("Studio", studios()).choice("Teacher", teachers()).optional("Also teaching", ALSO).field("Levels", "e.g. Level 1, Level 2")
			   .save(v -> {
				   String[] days = v.get("Days").strip().split("[ ,]+");
				   for ( String d : days ) if ( !WEEKDAYS.contains(d) ) throw new Core.Utilities.FieldWarning("Days", "Use Mon, Tue, Wed, Thu, Fri, Sat, Sun.");
				   String[] t = times(v.get("Times"));
				   classes().addClass(v.get("Class Name").strip(), days, v.get("Studio"), teachersOf(v), levels(v.get("Levels")), t[0], t[1], Core.Utilities.Chronos.today());
				   Web.warnAfterSave(Locations.travelWeekly(Uploads.store(), days, Chronos.getStandardizedTime(t[0]), Chronos.getStandardizedTime(t[1]), v.get("Studio"), teachersOf(v), v.get("Class Name").strip()));
			   });

	}

	/** Edits a class from today on (the desktop's rule: today the old version ends and the edited one starts), refusing clashes. */
	private static FormDialogs.Spec editClass ( String id ) {

		Map<Core.Utilities.EntityField, String> c = classes().getMapForID(id);
		return FormDialogs.form("Edit " + c.get(NAME))
			   .field("Days", "e.g. Mon Wed").value("Days", c.get(DAYS_OF_THE_WEEK))
			   .field("Times", "e.g. 4:30 - 6 PM").value("Times", SchedulesRegistry.displayTime(c.get(START_TIME)) + " - " + SchedulesRegistry.displayTime(c.get(END_TIME)))
			   .choice("Studio", studios()).value("Studio", c.get(LOCATION))
			   .choice("Teacher", teachers()).value("Teacher", first(c.get(TEACHER))).optional("Also teaching", ALSO).value("Also teaching", others(c.get(TEACHER)))
			   .field("Levels", "e.g. Level 1, Level 2").value("Levels", c.get(LEVEL) == null ? "" : String.join(", ", c.get(LEVEL).split("\\|")))
			   .save(v -> {
				   String[] days = v.get("Days").strip().split("[ ,]+");
				   for ( String d : days ) if ( !WEEKDAYS.contains(d) ) throw new Core.Utilities.FieldWarning("Days", "Use Mon, Tue, Wed, Thu, Fri, Sat, Sun.");
				   String[] t = times(v.get("Times"));
				   classes().editClass(id, days, v.get("Studio"), teachersOf(v), levels(v.get("Levels")), t[0], t[1]);
				   Web.warnAfterSave(Locations.travelWeekly(Uploads.store(), days, Chronos.getStandardizedTime(t[0]), Chronos.getStandardizedTime(t[1]), v.get("Studio"), teachersOf(v), c.get(NAME)));
			   });

	}

	private static FormDialogs.Spec editOneOff ( String id ) {

		ClassChangesRegistry c = changes();
		return FormDialogs.form("Edit one-off class")
			   .field("Class Name").value("Class Name", c.text(id, NAME))
			   .field("Date", "MM/DD/YYYY").value("Date", c.date(id).format(StudentPages.DAY))
			   .field("Times", "e.g. 4:30 - 6 PM").value("Times", SchedulesRegistry.displayTime(c.text(id, START_TIME)) + " - " + SchedulesRegistry.displayTime(c.text(id, END_TIME)))
			   .choice("Studio", studios()).value("Studio", c.text(id, LOCATION))
			   .choice("Teacher", teachers()).value("Teacher", first(c.text(id, TEACHER))).optional("Also teaching", ALSO).value("Also teaching", others(c.text(id, TEACHER)))
			   .field("Levels", "e.g. Level 1, Level 2").value("Levels", c.text(id, LEVEL) == null ? "" : String.join(", ", c.text(id, LEVEL).split("\\|")))
			   .optional("Reason", "Sent to students with the notice").value("Reason", c.text(id, REASON))
			   .save(v -> {
				   String[] t = times(v.get("Times"));
				   c.oneOff(v.get("Class Name"), day(v.get("Date")), t[0], t[1], v.get("Studio"), teachersOf(v), levels(v.get("Levels")), v.get("Reason"), Session.adminName(), id);
				   travel(day(v.get("Date")), t, v, v.get("Class Name").strip());
			   });

	}

	/** Edits a rehearsal: the old one is taken off and the new one added; a clash puts the old one back. */
	private static FormDialogs.Spec editRehearsal ( String row ) {

		String[] r = row.split(", "); // production, name, date, start, end, studio, teacher, roles
		return FormDialogs.form("Edit rehearsal: " + r[1])
			   .field("Rehearsal Name").value("Rehearsal Name", r[1])
			   .field("Date", "MM/DD/YYYY").value("Date", StudentPages.day(r[2]))
			   .field("Times", "e.g. 4:30 - 6 PM").value("Times", r[3] + " - " + r[4])
			   .choice("Studio", studios()).value("Studio", r.length > 5 ? r[5] : null)
			   .choice("Teacher", teachers()).value("Teacher", first(r.length > 6 ? r[6] : null)).optional("Also teaching", ALSO).value("Also teaching", others(r.length > 6 ? r[6] : null))
			   .field("Roles", "e.g. Clara, Snow Queen").value("Roles", r.length > 7 ? String.join(", ", java.util.Arrays.copyOfRange(r, 7, r.length)).replace("|", ", ") : "")
			   .save(v -> {
				   String[] t = times(v.get("Times"));
				   ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
				   String[] roles = java.util.Arrays.stream(v.get("Roles").split(",")).map(String::strip).filter(x -> !x.isEmpty()).toArray(String[]::new);
				   String[] oldRoles = r.length > 7 ? java.util.Arrays.stream(String.join(", ", java.util.Arrays.copyOfRange(r, 7, r.length)).split("[,|]")).map(String::strip).filter(x -> !x.isEmpty()).toArray(String[]::new) : new String[0];
				   productions.removeRehearsal(row);
				   try {
					   productions.addRehearsal(r[0], v.get("Rehearsal Name").strip(), day(v.get("Date")).toString(), v.get("Studio"), teachersOf(v), roles, t[0], t[1]);
					   travel(day(v.get("Date")), t, v, v.get("Rehearsal Name").strip());
				   } catch ( Exception clash ) { // put it back as it was, then say why
					   productions.addRehearsal(r[0], r[1], r[2], r.length > 5 ? r[5] : "", r.length > 6 ? r[6] : "", oldRoles, r[3], r[4]);
					   throw clash;
				   }
			   });

	}

	/** The upcoming rehearsal named by the "row" in the address (as the schedule lists it), or null. */
	private static String rehearsal ( Context ctx ) {

		String row = ctx.queryParam("row");
		try {
			return row != null && java.util.Arrays.asList(EntityMapper.get(ProductionsRegistryEntity.class).getAllUpcomingRehearsals()).contains(row) ? row : null;
		} catch ( Exception unreadable ) {
			return null;
		}

	}

	private static FormDialogs.Spec changeDay ( String className ) {

		Map<Core.Utilities.EntityField, String> usual = classes().getActiveClassIDs().stream().map(classes()::getMapForID).filter(c -> className.equals(c.get(NAME))).findFirst().orElse(Map.of());
		return FormDialogs.form(className + ": One Day")
			   .field("Date", "MM/DD/YYYY, a day it meets")
			   .choice("This Day", HELD, CANCEL)
			   .optional("Times", "e.g. 4:30 - 6 PM").value("Times", usual.isEmpty() ? null : SchedulesRegistry.displayTime(usual.get(START_TIME)) + " - " + SchedulesRegistry.displayTime(usual.get(END_TIME)))
			   .choice("Studio", studios()).value("Studio", usual.get(LOCATION))
			   .choice("Teacher", teachers()).value("Teacher", first(usual.get(TEACHER))).optional("Also teaching", ALSO).value("Also teaching", others(usual.get(TEACHER)))
			   .optional("Reason", "Sent to students with the change")
			   .save(v -> {
				   boolean cancel = CANCEL.equals(v.get("This Day"));
				   String[] t = cancel ? new String[2] : times(v.get("Times"));
				   changes().change(className, day(v.get("Date")), cancel, t[0], t[1], v.get("Studio"), teachersOf(v), v.get("Reason"), Session.adminName());
				   if ( !cancel ) travel(day(v.get("Date")), t, v, className);
			   });

	}

	private static FormDialogs.Spec oneOff () {

		return FormDialogs.form("New One-Off Class")
			   .field("Class Name").field("Date", "MM/DD/YYYY").field("Times", "e.g. 4:30 - 6 PM")
			   .choice("Studio", studios()).choice("Teacher", teachers()).optional("Also teaching", ALSO).field("Levels", "e.g. Level 1, Level 2")
			   .optional("Reason", "Sent to students with the notice")
			   .save(v -> {
				   String[] t = times(v.get("Times"));
				   changes().oneOff(v.get("Class Name"), day(v.get("Date")), t[0], t[1], v.get("Studio"), teachersOf(v), levels(v.get("Levels")), v.get("Reason"), Session.adminName(), null);
				   travel(day(v.get("Date")), t, v, v.get("Class Name").strip());
			   });

	}

	private static FormDialogs.Spec newRehearsal () {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		String[] names = Arrays.stream(productions.getProductionList(true, false)).map(row -> row.substring(0, row.length() - 11)).toArray(String[]::new);
		return FormDialogs.form("New Rehearsal")
			   .choice("Production", names).field("Rehearsal Name").field("Date", "MM/DD/YYYY").field("Times", "e.g. 4:30 - 6 PM")
			   .choice("Studio", studios()).choice("Teacher", teachers()).optional("Also teaching", ALSO).field("Roles", "e.g. Clara, Snow Queen")
			   .save(v -> {
				   String[] t = times(v.get("Times"));
				   String[] roles = Arrays.stream(v.get("Roles").split(",")).map(String::strip).filter(r -> !r.isEmpty()).toArray(String[]::new);
				   var production = productions.getProduction(v.get("Production"));
				   for ( String role : roles ) if ( !production.roleExists(role) ) throw new Core.Utilities.FieldWarning("Roles", "\"" + role + "\" isn't a role in " + v.get("Production") + ".");
				   if ( roles.length == 0 ) throw new Core.Utilities.FieldWarning("Roles", "Enter at least one role.");
				   productions.addRehearsal(v.get("Production"), v.get("Rehearsal Name").strip(), day(v.get("Date")).toString(), v.get("Studio"), teachersOf(v), roles, t[0], t[1]);
				   travel(day(v.get("Date")), t, v, v.get("Rehearsal Name").strip());
			   });

	}

}
