package server;

import Core.Databases.EntityMapper;
import Core.Utilities.Globals;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.FormScreens;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/** The student directory, profiles and their forms, and a student's attendance. */
final class StudentPages {

	private StudentPages () { }

	static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM/dd/yyyy");
	private static final int PAGE = 25;
	private static final List<String> STATUSES = List.of("", "ACTIVE", "INACTIVE", "MEDICAL LEAVE");

	static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	/** The student ID from the path, if it's one of this studio's students; null otherwise. */
	static String student ( Context ctx ) {

		String id = Web.id(ctx.pathParam("id"));
		return id != null && students().getOrderedIDs().contains(id) ? id : null;

	}

	/** The key the desktop's student forms take: "First Last BirthDate ID". */
	static String key ( String id ) { return students().getRow(id); }

	static String[] info ( String id ) throws Exception { return students().getStudent(id).getInfo(); }

	static String blank ( String value ) { return value == null || "-1".equals(value) ? "" : value; }

	static void register ( Web.Site site ) {

		// fixed paths before /students/{id}, or "new" would be taken for a student ID
		site.form("/students/new", PERM_STUDENTS, ctx -> FormScreens.newStudentForm(), ctx -> "/students", ctx -> "/students");
		site.get("/students", StudentPages::directory);
		site.get("/students/{id}", StudentPages::profile);
		site.get("/students/{id}/attendance", StudentPages::attendance);
		site.form("/students/{id}/profile", PERM_STUDENTS, ctx -> withStudent(ctx, FormScreens::studentProfileForm), StudentPages::back, StudentPages::back);
		site.form("/students/{id}/enrollment", PERM_STUDENTS, ctx -> withStudent(ctx, FormScreens::enrollmentDetailsForm), StudentPages::back, StudentPages::back);
		site.form("/students/{id}/medical", PERM_STUDENTS, ctx -> withStudent(ctx, FormScreens::medicalConditionsForm), StudentPages::back, StudentPages::back);
		site.form("/students/{id}/measurements", PERM_STUDENTS, ctx -> withStudent(ctx, FormScreens::costumeMeasurementsForm), StudentPages::back, StudentPages::back);

	}

	private static String back ( Context ctx ) { return "/students/" + ctx.pathParam("id"); }

	private static control.FormDialogs.Spec withStudent ( Context ctx, java.util.function.Function<String[], control.FormDialogs.Spec> form ) {

		String id = student(ctx);
		return id == null ? null : form.apply(new String[]{ key(id) });

	}

	/** Search by name, filter by level and status, a page at a time. */
	private static void directory ( Context ctx ) throws Exception {

		String q = ctx.queryParamAsClass("q", String.class).getOrDefault("").strip().toLowerCase(), level = param(ctx, "level"), status = param(ctx, "status");
		int page = Math.max(0, parse(ctx.queryParam("page")));
		List<String[]> rows = new ArrayList<>(); // id + info
		for ( String id : students().getOrderedIDs() ) {
			String[] info = info(id);
			if ( !q.isEmpty() && !(info[0] + " " + info[1]).toLowerCase().contains(q) ) continue;
			if ( !level.isEmpty() && !level.equals(info[2]) ) continue;
			if ( !status.isEmpty() && !status.equalsIgnoreCase(info[10]) ) continue;
			String[] row = new String[info.length + 1];
			row[0] = id;
			System.arraycopy(info, 0, row, 1, info.length);
			rows.add(row);
		}
		rows.sort(Comparator.comparing((String[] r) -> r[2].toLowerCase()).thenComparing(r -> r[1].toLowerCase()));

		List<View.Row> table = new ArrayList<>();
		for ( String[] r : rows.stream().skip((long) page * PAGE).limit(PAGE).toList() )
			table.add(new View.Row(List.of(View.Cell.link(r[2] + ", " + r[1], "/students/" + r[0]), View.Cell.of(blank(r[3])), View.Cell.of(blank(r[11])), View.Cell.of(age(r[7]))), List.of()));

		List<String> levels = new ArrayList<>(List.of(""));
		levels.addAll(EntityMapper.get(LevelsRegistry.class).getAllLevelNames());
		List<View.Action> actions = new ArrayList<>(List.of(View.Action.link("Add a student", "/students/new").asMain(), View.Action.link("Add a short stay", "/students/short-stay")));
		String filters = "&q=" + enc(q) + "&level=" + enc(level) + "&status=" + enc(status);
		if ( page > 0 ) actions.add(View.Action.link("← Previous", "/students?page=" + (page - 1) + filters));
		if ( (long) (page + 1) * PAGE < rows.size() ) actions.add(View.Action.link("Next →", "/students?page=" + (page + 1) + filters));
		Web.render(ctx, new View("Students", null).add(View.Block.filtered(rows.size() + (rows.size() == 1 ? " student" : " students"),
			   List.of(new View.Filter("q", "Name", q, null), new View.Filter("level", "Level", level, levels), new View.Filter("status", "Status", status, STATUSES)),
			   new View.Table(List.of("Name", "Level", "Status", "Age"), table, "No students match."), actions)));

	}

	private static void profile ( Context ctx ) throws Exception {

		String id = student(ctx);
		if ( id == null ) {
			Web.notFound(ctx);
			return;
		}
		String[] info = info(id);
		List<View.Fact> facts = new ArrayList<>(List.of(
			   new View.Fact("Level", blank(info[2])), new View.Fact("Status", blank(info[10])),
			   new View.Fact("Date of birth", day(info[6]) + (age(info[6]).isEmpty() ? "" : " (age " + age(info[6]) + ")")),
			   new View.Fact("Gender", blank(info[7])), new View.Fact("Email", blank(info[3])), new View.Fact("Phone", blank(info[4])),
			   new View.Fact("Address", blank(info[9])), new View.Fact("Joined", day(info[8]))));
		Object rank = students().getStudent(id).getFieldValue(COMPANY_RANK);
		if ( rank != null && !String.valueOf(rank).isBlank() ) facts.add(new View.Fact("Company rank", String.valueOf(rank)));
		String at = "/students/" + id;

		// a few buttons per card, each card about one thing, instead of ten buttons in a row
		View view = new View(info[0] + " " + info[1], "/students").add(View.Block.facts(null, facts, Session.allows(PERM_STUDENTS)
			   ? List.of(View.Action.link("Edit details", at + "/profile").asMain(), View.Action.link("Enrollment", at + "/enrollment"),
				   View.Action.danger("Delete…", at + "/remove", "Delete " + info[0] + " " + info[1] + "? If anything is on record about them (tuition, check-ins, parents, forms…), they're archived (marked Inactive) instead, with everything kept.")) : List.of()));
		View.Block injured = Injuries.forProfile(id); // before class, teachers look here first
		if ( injured != null ) view.add(injured);
		RosterPages.forStudent(id).forEach(view::add);
		View.Block lessons = Lessons.forStudent(id);
		if ( lessons != null ) view.add(lessons);
		if ( Session.allows(PERM_ATTENDANCE) ) view.add(StatsPages.forStudent(ctx, id));
		if ( Session.allows(PERM_FINANCES) ) {
			List<View.Action> money = new ArrayList<>(List.of(View.Action.link("Tuition", at + "/tuition")));
			if ( Uploads.store() != null ) money.add(View.Action.link("Family", "/students/families/" + Families.of(Uploads.store(), id)));
			List<View.Fact> moneyFacts = new ArrayList<>(List.of(new View.Fact("Tuition", Entities.TopLevelEntities.TuitionEntriesRegistry.balanceText(
				   EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance(id)))));
			PostgresStore store = Uploads.store();
			if ( store != null && !TuitionPricing.prices(store).isEmpty() ) { // the plan the price table bills them on
				int perWeek = TuitionPricing.perWeek(store, id);
				moneyFacts.add(new View.Fact("Plan", TuitionPricing.plan(TuitionPricing.settings(store), id) + " · " + (perWeek == 6 ? "6 or more" : perWeek) + (perWeek == 1 ? " class" : " classes") + " a week"));
			}
			view.add(View.Block.facts("Money", moneyFacts, money));
		}
		List<View.Action> visits = new ArrayList<>();
		if ( Session.allows(PERM_ATTENDANCE) ) visits.add(View.Action.link("Attendance", at + "/attendance"));
		if ( Session.allows(PERM_STUDENTS) ) visits.add(View.Action.link("Kiosk PIN", at + "/pin"));
		if ( Session.allows(PERM_STUDENTS) ) visits.add(View.Action.link("Parents", at + "/parents"));
		if ( Session.allows(PERM_MESSAGES) ) visits.add(View.Action.link("Message the family", "/messages/new?student=" + id));
		if ( !visits.isEmpty() ) view.aside(View.Block.note("Check-ins and parents", "Attendance at the kiosk, the student's kiosk PIN, the parents' accounts and messages.", visits));
		View.Block strikes = Strikes.forProfile(id);
		if ( strikes != null ) view.aside(strikes);
		if ( Session.allows(PERM_STUDENTS) ) view.aside(StudentLog.forProfile(id));
		if ( Session.allows(PERM_STUDENTS) ) { // medical notes only for roles that manage students
			view.aside(View.Block.facts("Medical conditions", List.of(new View.Fact("Conditions", blank(info[5]).isBlank() ? "None noted" : blank(info[5]))),
				   Session.allows(PERM_MEDICAL) ? List.of(View.Action.link("Edit", at + "/medical"), View.Action.link("Medical documents", at + "/medical-documents"))
					   : List.of(View.Action.link("Edit", at + "/medical"))));
			List<View.Fact> sizes = new ArrayList<>();
			for ( int i = 13; i <= 22; i++ ) if ( !blank(info[i]).isEmpty() ) sizes.add(new View.Fact(Globals.StudentInfo[i], blank(info[i])));
			view.aside(sizes.isEmpty() ? View.Block.note("Measurements", "None yet.", List.of(View.Action.link("Add measurements", at + "/measurements")))
				   : View.Block.facts("Measurements", sizes, List.of(View.Action.link("Edit", at + "/measurements"))));
		} else if ( Session.allows(PERM_MEDICAL) ) view.aside(View.Block.note("Medical documents", null, List.of(View.Action.link("Medical documents", at + "/medical-documents"))));
		Web.render(ctx, view);

	}

	/** The last 90 days (or from/to) of check-ins, with the compliance score for the period. */
	private static void attendance ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_ATTENDANCE) ) return;
		String id = student(ctx);
		if ( id == null ) {
			Web.notFound(ctx);
			return;
		}
		LocalDate to = date(ctx.queryParam("to"), Core.Utilities.Chronos.today()), from = date(ctx.queryParam("from"), to.minusDays(90));
		List<View.Row> rows = new ArrayList<>();
		List<AttendanceRegistry.Visit> visits = new ArrayList<>(AttendanceRegistry.visits(from, to, id));
		visits.sort(Comparator.comparing(AttendanceRegistry.Visit::date).reversed());
		for ( AttendanceRegistry.Visit v : visits )
			rows.add(new View.Row(List.of(View.Cell.of(v.date().format(DAY)), View.Cell.of(v.className()), View.Cell.of(time(v.in())), View.Cell.of(time(v.out())), View.Cell.of(String.join(", ", v.marks()))), List.of()));
		double compliance = AttendanceRegistry.getComplianceScoreOverRange(from, to, id);
		String[] info = info(id);
		View view = new View(info[0] + " " + info[1] + ": Attendance", "/students/" + id)
			   .add(View.Block.filtered(from.format(DAY) + " to " + to.format(DAY) + " · compliance " + Math.round(compliance) + "%",
				   List.of(new View.Filter("from", "From", from.format(DAY), null), new View.Filter("to", "To", to.format(DAY), null)),
				   new View.Table(List.of("Date", "Class", "In", "Out", "Marks"), rows, "No check-ins in these dates."), List.of()));
		Absences.forStudent(id).forEach(view::add);
		Web.render(ctx, view);

	}

	/** A saved date ("2015-03-01") as people read it (03/01/2015); anything else as it is. */
	static String day ( String saved ) {

		LocalDate d = Core.Utilities.Chronos.birthDate(blank(saved));
		return d == null ? blank(saved) : d.format(DAY);

	}

	static String time ( java.time.LocalTime t ) { return t == null ? "" : t.format(Entities.TopLevelEntities.SchedulesRegistry.DISPLAY_TIME); }

	static LocalDate date ( String text, LocalDate fallback ) {

		try {
			return text == null || text.isBlank() ? fallback : Core.Utilities.Chronos.getStandardizedDate(text);
		} catch ( Exception e ) {
			return fallback;
		}

	}

	private static String age ( String iso ) {

		try {
			return String.valueOf(Period.between(LocalDate.parse(iso), Core.Utilities.Chronos.today()).getYears());
		} catch ( Exception e ) {
			return "";
		}

	}

	private static String param ( Context ctx, String name ) { String v = ctx.queryParam(name); return v == null ? "" : v.strip(); }

	private static int parse ( String text ) {

		try {
			return text == null ? 0 : Integer.parseInt(text);
		} catch ( NumberFormatException e ) {
			return 0;
		}

	}

	static String enc ( String s ) { return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8); }

}
