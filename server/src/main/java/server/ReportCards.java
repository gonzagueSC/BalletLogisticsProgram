package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import control.Session;
import io.javalin.http.Context;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Report cards, one per student per term: a 1-5 grade for each skill listed for the student's level, a teacher's comment
 * and an optional level recommendation, with the term's attendance filled in. Teacher roles (and Students) write them,
 * several teachers on the same card before it's out; staff with Students list the skills and publish a level, which
 * shows the cards in the portal, emails each family once, and puts recommended students on the promotion review list.
 * Each card prints as a PDF, one page per student, and a whole level prints at once.
 */
final class ReportCards {

	private ReportCards () { }

	private static final String BASE = "/report-cards", NONE = "None", BLANK = "—";
	private static final List<String> GRADES = List.of(BLANK, "1", "2", "3", "4", "5");

	record Card( long id, String student, long term, String comment, String recommendation, String updatedBy, boolean published, Map<String, Integer> grades ) { }

	interface Work { String run ( PostgresStore store ) throws Exception; }

	static void register ( Web.Site site ) {

		site.get(BASE, ReportCards::levelPage);
		site.get(BASE + "/skills", ctx -> manager(ctx, store -> {
			String level = level(ctx);
			if ( level == null ) return null;
			List<View.Row> rows = new ArrayList<>();
			for ( String skill : skills(store, level) )
				rows.add(new View.Row(List.of(View.Cell.of(skill)), List.of(View.Action.post("Up", BASE + "/skills/up?level=" + enc(level) + "&skill=" + enc(skill)),
					   View.Action.link("Rename", BASE + "/skills/rename?level=" + enc(level) + "&skill=" + enc(skill)), View.Action.danger("Remove", BASE + "/skills/remove?level=" + enc(level) + "&skill=" + enc(skill),
					   "Remove " + skill + "? Grades already given for it stay on report cards written before."))));
			Web.render(ctx, new View("Skills for " + level, BASE + "?level=" + enc(level))
				   .add(View.Block.table(null, new View.Table(List.of("Skill"), rows, "No skills yet. Add what teachers grade for this level, like Turnout or Musicality."), List.of()))
				   .add(View.Block.form("Add a skill", "Graded 1 to 5 on every report card in " + level + ".", new View.Inline(BASE + "/skills?level=" + enc(level),
					   List.of(new View.Filter("skill", "Skill", "", null)), "Add"))));
			return "";
		}));
		site.post(BASE + "/skills", ctx -> manager(ctx, store -> {
			String level = level(ctx), skill = form(ctx, "skill");
			if ( level == null ) return null;
			if ( skill.isEmpty() || skill.length() > 60 ) return refuse(ctx, BASE + "/skills?level=" + enc(level), "A skill's name is up to 60 characters.");
			Sql.update(store, "insert into report_skills (studio_id, level, skill, position) values ({studio}, ?, ?, (select coalesce(max(position), 0) + 1 from report_skills where studio_id = {studio} and level = ?)) "
				   + "on conflict do nothing", level, skill, level);
			return BASE + "/skills?level=" + enc(level);
		}));
		site.post(BASE + "/skills/up", ctx -> manager(ctx, store -> {
			String level = level(ctx), skill = form(ctx, "skill");
			if ( level == null ) return null;
			List<String> skills = new ArrayList<>(skills(store, level));
			int i = skills.indexOf(skill);
			if ( i > 0 ) {
				java.util.Collections.swap(skills, i, i - 1);
				for ( int p = 0; p < skills.size(); p++ ) Sql.update(store, "update report_skills set position = ? where studio_id = {studio} and level = ? and skill = ?", p, level, skills.get(p));
			}
			return BASE + "/skills?level=" + enc(level);
		}));
		site.get(BASE + "/skills/rename", ctx -> manager(ctx, store -> {
			String level = level(ctx), skill = form(ctx, "skill");
			if ( level == null || !skills(store, level).contains(skill) ) return null;
			Web.render(ctx, new View("Rename " + skill, BASE + "/skills?level=" + enc(level)).add(View.Block.form(null, "Grades already given keep their skill's new name.",
				   new View.Inline(BASE + "/skills/rename?level=" + enc(level) + "&skill=" + enc(skill), List.of(new View.Filter("name", "New name", skill, null)), "Rename"))));
			return "";
		}));
		site.post(BASE + "/skills/rename", ctx -> manager(ctx, store -> {
			String level = level(ctx), skill = ctx.queryParam("skill") == null ? "" : ctx.queryParam("skill"), name = form(ctx, "name");
			if ( level == null || !skills(store, level).contains(skill) ) return null;
			if ( name.isEmpty() || name.length() > 60 || skills(store, level).contains(name) ) return refuse(ctx, BASE + "/skills?level=" + enc(level), "Choose a new name of up to 60 characters that this level doesn't already have.");
			Sql.update(store, "update report_skills set skill = ? where studio_id = {studio} and level = ? and skill = ?", name, level, skill);
			for ( var e : Rosters.activeLevels().entrySet() ) // only this level's students: another level may grade a skill of the same name
				if ( e.getValue().equals(level) ) Sql.update(store, "update report_grades set skill = ? where skill = ? and card_id in (select id from report_cards where studio_id = {studio} and student = ?)", name, skill, e.getKey());
			return BASE + "/skills?level=" + enc(level);
		}));
		site.post(BASE + "/skills/remove", ctx -> manager(ctx, store -> {
			String level = level(ctx);
			if ( level == null ) return null;
			Sql.update(store, "delete from report_skills where studio_id = {studio} and level = ? and skill = ?", level, form(ctx, "skill"));
			return BASE + "/skills?level=" + enc(level);
		}));
		site.post(BASE + "/{term}/publish", ctx -> manager(ctx, store -> {
			Terms.Term term = Terms.byId(store, ctx.pathParam("term"));
			String level = level(ctx);
			if ( term == null || level == null ) return null;
			String studio = EntityMapper.get(ConfigEntity.class).studioName();
			int n = 0;
			for ( Card c : cards(store, term) ) {
				if ( c.published() || !level.equals(Rosters.activeLevels().get(c.student())) ) continue;
				Sql.update(store, "update report_cards set published_at = now() where studio_id = {studio} and id = ?", c.id());
				if ( c.recommendation() != null ) Rosters.review(store, c.student(), true);
				for ( String account : MessagePages.accountsFor(List.of(c.student())) ) {
					String email = ParentPages.parents().getFieldValue(account, EMAIL);
					if ( Mail.isAddress(email) ) Mail.queue(store, studio, new Mail.Message(email, null, "Report card: " + term.name(), "Hello,\n\n"
						   + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(c.student()) + "'s report card for " + term.name() + " is ready. Read it in your account:\n"
						   + site.origin(ctx) + "/parent/children/" + c.student() + "/report-cards/" + term.id() + "\n"), "report:" + c.id() + ":" + account);
				}
				n++;
			}
			ServerMain.LOG.info("Report cards published: studio=" + ServerMain.studioKey(ctx) + " term=" + term.id() + " cards=" + n + " admin=" + SignedIn.adminID());
			return BASE + "?term=" + term.id() + "&level=" + enc(level);
		}));
		site.post(BASE + "/{term}/{student}/unpublish", ctx -> manager(ctx, store -> {
			Terms.Term term = Terms.byId(store, ctx.pathParam("term"));
			String student = student(ctx.pathParam("student"));
			if ( term == null || student == null ) return null;
			Sql.update(store, "update report_cards set published_at = null where studio_id = {studio} and term_id = ? and student = ?", term.id(), student);
			return card(term, student);
		}));
		site.get(BASE + "/{term}/print", ctx -> writer(ctx, store -> {
			Terms.Term term = Terms.byId(store, ctx.pathParam("term"));
			String level = level(ctx);
			if ( term == null || level == null ) return null;
			List<String> students = Rosters.activeLevels().entrySet().stream().filter(e -> e.getValue().equals(level)).map(Map.Entry::getKey).sorted().toList();
			pdf(ctx, "report-cards-" + level.replaceAll("[^A-Za-z0-9]+", "-") + ".pdf", store, term, students);
			return "";
		}));

		// after publish and print, or "publish" would be taken for a student
		site.get(BASE + "/{term}/{student}", ReportCards::editPage);
		site.post(BASE + "/{term}/{student}", ctx -> writer(ctx, store -> {
			Terms.Term term = Terms.byId(store, ctx.pathParam("term"));
			String student = student(ctx.pathParam("student"));
			if ( term == null || student == null ) return null;
			String level = Rosters.activeLevels().get(student), comment = form(ctx, "comment"), recommendation = form(ctx, "recommendation");
			if ( comment.length() > 3000 || !recommendation.isEmpty() && !recommendation.equals(NONE) && !Rosters.levelOrder().contains(recommendation) )
				return refuse(ctx, card(term, student), "The comment is up to 3,000 characters, and a recommendation is one of the studio's levels.");
			Long id = Sql.one(store, "insert into report_cards (studio_id, student, term_id, comment, recommendation, updated_by) values ({studio}, ?, ?, ?, ?, ?) "
				   + "on conflict (studio_id, student, term_id) do update set comment = excluded.comment, recommendation = excluded.recommendation, updated_by = excluded.updated_by, updated_at = now() returning id",
				   student, term.id(), comment.isEmpty() ? null : store.seal(comment.getBytes(StandardCharsets.UTF_8), "report"),
				   recommendation.isEmpty() || recommendation.equals(NONE) ? null : recommendation, Session.adminName());
			List<String> skills = level == null ? List.of() : skills(store, level);
			for ( int i = 0; i < skills.size(); i++ ) {
				String g = form(ctx, "g" + i);
				if ( g.matches("[1-5]") ) Sql.update(store, "insert into report_grades (card_id, skill, grade) values (?, ?, ?) on conflict (card_id, skill) do update set grade = excluded.grade", id, skills.get(i), Integer.parseInt(g));
				else Sql.update(store, "delete from report_grades where card_id = ? and skill = ?", id, skills.get(i));
			}
			return BASE + "?term=" + term.id() + "&level=" + enc(level == null ? "" : level);
		}));

		site.config().routes.get("/parent/children/{id}/report-cards/{term}", ParentPages.parentPage(site, false, ctx -> {
			if ( !ParentPages.ownChild(ctx) ) return;
			PostgresStore store = Uploads.store();
			Terms.Term term = store == null ? null : Terms.byId(store, ctx.pathParam("term"));
			Card c = term == null ? null : card(store, term, ctx.pathParam("id"));
			if ( c == null || !c.published() ) {
				Web.notFound(ctx);
				return;
			}
			if ( "pdf".equals(ctx.queryParam("as")) ) {
				pdf(ctx, "report-card.pdf", store, term, List.of(c.student()));
				return;
			}
			View view = new View("Report card: " + term.name(), ParentPages.back(ctx));
			sections(store, term, c.student(), c).forEach(view::add);
			view.add(View.Block.note(null, null, List.of(View.Action.link("Download as PDF", ParentPages.back(ctx) + "/report-cards/" + term.id() + "?as=pdf"))));
			Web.render(ctx, view);
		}));

	}

	/** Every report card, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("student,term,grades,comment,recommendation,published\n");
		for ( Terms.Term t : Terms.all(store) )
			for ( Card c : cards(store, t) )
				csv.append(String.join(",", java.util.stream.Stream.of(c.student(), t.name(), String.join("; ", c.grades().entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList()),
					   c.comment(), c.recommendation() == null ? "" : c.recommendation(), c.published() ? "yes" : "no").map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	/** Published report cards on the family's child page. */
	static View.Block forPortal ( String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return null;
		List<View.Action> links = new ArrayList<>();
		for ( Terms.Term t : Terms.all(store) ) {
			Card c = card(store, t, student);
			if ( c != null && c.published() ) links.add(View.Action.link(t.name(), "/parent/children/" + student + "/report-cards/" + t.id()));
		}
		return links.isEmpty() ? null : View.Block.note("Report cards", null, links);

	}

	/**
	 * The family's charts for one dancer: classes taken each month (the last six), and their published report cards'
	 * average grade per term, as a share of the top grade.
	 */
	static List<View.Block> charts ( String student ) throws Exception {

		List<View.Block> blocks = new ArrayList<>();
		LocalDate today = Core.Utilities.Chronos.today(), first = today.withDayOfMonth(1).minusMonths(5);
		List<String> months = new ArrayList<>();
		List<Double> taken = Charts.zeros(6);
		for ( int i = 0; i < 6; i++ ) months.add(first.plusMonths(i).format(java.time.format.DateTimeFormatter.ofPattern("MMM", java.util.Locale.US)));
		for ( AttendanceRegistry.Visit v : AttendanceRegistry.visits(first, today, student) ) {
			int i = (int) java.time.temporal.ChronoUnit.MONTHS.between(first, v.date().withDayOfMonth(1));
			if ( i >= 0 && i < 6 && !AttendanceRegistry.OPEN_PRACTICE.equals(v.className()) ) taken.set(i, taken.get(i) + 1);
		}
		blocks.add(View.Block.chart("Classes taken", "Check-ins each month, the last six months.", List.of(), new View.Chart("bars", months, List.of(new View.Chart.Series("Classes", taken)), "count"), List.of()));
		PostgresStore store = Uploads.store();
		if ( store == null ) return blocks;
		List<String> terms = new ArrayList<>();
		List<Double> average = new ArrayList<>();
		for ( Terms.Term t : Terms.all(store) ) {
			Card c = card(store, t, student);
			if ( c == null || !c.published() || c.grades().isEmpty() ) continue;
			terms.add(t.name());
			average.add(c.grades().values().stream().mapToInt(Integer::intValue).average().orElse(0) * 20); // 5 is 100%
		}
		if ( !terms.isEmpty() )
			blocks.add(View.Block.chart("Report card progress", "The average of the skill grades on each published report card (5 out of 5 is 100%).", List.of(),
				   new View.Chart(terms.size() > 1 ? "line" : "bars", terms, List.of(new View.Chart.Series("Average grade", average)), "percent"), List.of()));
		return blocks;

	}

	/** How the level is doing on each skill this term: the average grade as a share of the top grade, weakest first; null with no grades yet. */
	private static View.Block skillChart ( PostgresStore store, Terms.Term term, String level ) throws Exception {

		java.util.Set<String> inLevel = new java.util.HashSet<>();
		Rosters.activeLevels().forEach(( s, l ) -> { if ( l.equals(level) ) inLevel.add(s); });
		Map<String, double[]> sums = new LinkedHashMap<>(); // skill -> total, count
		for ( String skill : skills(store, level) ) sums.put(skill, new double[2]);
		for ( Card c : cards(store, term) )
			if ( inLevel.contains(c.student()) )
				c.grades().forEach(( skill, grade ) -> {
					double[] sum = sums.get(skill);
					if ( sum != null ) {
						sum[0] += grade;
						sum[1]++;
					}
				});
		List<Map.Entry<String, Double>> averages = sums.entrySet().stream().filter(e -> e.getValue()[1] > 0)
			   .map(e -> Map.entry(e.getKey(), e.getValue()[0] / e.getValue()[1] * 20)).sorted(Map.Entry.comparingByValue()).toList();
		if ( averages.isEmpty() ) return null;
		return View.Block.chart("Skills in " + level + ", " + term.name(), "The average grade on each skill across this term's cards (5 out of 5 is 100%), weakest first: where to push.",
			   List.of(), new View.Chart("bars", averages.stream().map(Map.Entry::getKey).toList(), List.of(new View.Chart.Series("Average grade", averages.stream().map(Map.Entry::getValue).toList())), "percent"),
			   List.of());

	}

	/** True for a role that counts as teacher (they write report cards even without Students). */
	static boolean teacher () {

		String role = SignedIn.adminID() == null ? null : EntityMapper.get(AdminRegistry.class).roleOf(SignedIn.adminID());
		return EntityMapper.get(AdminRolesRegistry.class).countsAsTeacher(role);

	}

	private static void levelPage ( Context ctx ) throws Exception {

		writer(ctx, store -> {
			List<Terms.Term> terms = Terms.all(store);
			if ( terms.isEmpty() ) {
				Web.render(ctx, new View("Report cards", null).add(View.Block.note(null, "Report cards are written per term. Ask an admin to add the studio's terms in Settings > Terms and strikes.", List.of())));
				return "";
			}
			String asked = ctx.queryParam("term");
			Terms.Term now = Terms.at(store, Core.Utilities.Chronos.today()), term = terms.stream().filter(t -> t.name().equals(asked) || String.valueOf(t.id()).equals(asked)).findFirst().orElse(null);
			if ( term == null ) term = now != null ? now : terms.getLast();
			List<String> levels = Rosters.levelOrder();
			String level = ctx.queryParam("level") != null && levels.contains(ctx.queryParam("level")) ? ctx.queryParam("level") : levels.isEmpty() ? "" : levels.getFirst();
			Map<String, Card> written = new LinkedHashMap<>();
			for ( Card c : cards(store, term) ) written.put(c.student(), c);
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> rows = new ArrayList<>();
			final Terms.Term shown = term;
			Rosters.activeLevels().entrySet().stream().filter(e -> e.getValue().equals(level)).map(Map.Entry::getKey).sorted(java.util.Comparator.comparing(students::getDisplay)).forEach(s -> {
				Card c = written.get(s);
				rows.add(new View.Row(List.of(View.Cell.link(students.getDisplay(s), card(shown, s)), View.Cell.of(c == null ? "Not started" : c.published() ? "Published" : "Draft"),
					   View.Cell.of(c == null ? "" : c.updatedBy())), List.of()));
			});
			List<String> termNames = terms.stream().map(Terms.Term::name).toList();
			List<View.Action> actions = new ArrayList<>();
			if ( Session.allows(PERM_STUDENTS) ) {
				actions.add(View.Action.post("Publish " + level, BASE + "/" + term.id() + "/publish?level=" + enc(level)).asMain());
				actions.add(View.Action.link("Skills for " + level, BASE + "/skills?level=" + enc(level)));
			}
			actions.add(View.Action.link("Print " + level + " (PDF)", BASE + "/" + term.id() + "/print?level=" + enc(level)));
			View view = new View("Report cards", null);
			view.add(new View.Block(term.name() + " · " + level, "Teachers write a card for each student; publishing a level shows its written cards to the families and emails them once.",
				   List.of(), actions, List.of(new View.Filter("term", "Term", term.name(), termNames, null),
				   new View.Filter("level", "Level", level, levels)), new View.Table(List.of("Student", "Status", "Last written by"), rows, "No students in " + level + "."), null));
			View.Block skills = skillChart(store, term, level);
			if ( skills != null ) view.add(skills);
			Web.render(ctx, view);
			return "";
		});

	}

	private static void editPage ( Context ctx ) throws Exception {

		writer(ctx, store -> {
			Terms.Term term = Terms.byId(store, ctx.pathParam("term"));
			String student = student(ctx.pathParam("student"));
			if ( term == null || student == null ) return null;
			Card c = card(store, term, student);
			String level = Rosters.activeLevels().get(student);
			List<String> skills = level == null ? List.of() : skills(store, level);
			List<View.Filter> fields = new ArrayList<>();
			for ( int i = 0; i < skills.size(); i++ ) {
				Integer g = c == null ? null : c.grades().get(skills.get(i));
				fields.add(new View.Filter("g" + i, skills.get(i) + " (1-5)", g == null ? BLANK : String.valueOf(g), GRADES));
			}
			List<String> recommend = new ArrayList<>(List.of(NONE));
			recommend.addAll(Rosters.levelOrder());
			fields.add(new View.Filter("recommendation", "Recommend for level", c == null || c.recommendation() == null ? NONE : c.recommendation(), recommend));
			fields.add(View.Filter.textarea("comment", "Teacher's comment", c == null ? "" : c.comment()));
			View view = new View(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student) + ": " + term.name(), BASE + "?term=" + term.id() + "&level=" + enc(level == null ? "" : level));
			view.add(View.Block.facts("Attendance this term", attendance(term, student), List.of()));
			view.add(View.Block.form(c != null && c.published() ? "Published: families see changes at once" : "Write the report card",
				   skills.isEmpty() ? "No skills listed for " + (level == null ? "this student's level" : level) + " yet; staff with Students add them under Skills." : "Grades are 1 (beginning) to 5 (excellent); leave — for a skill not graded this term.",
				   new View.Inline(card(term, student), fields, "Save")));
			List<View.Action> more = new ArrayList<>(List.of(View.Action.link("Print (PDF)", BASE + "/" + term.id() + "/print?level=" + enc(level == null ? "" : level))));
			if ( c != null && c.published() && Session.allows(PERM_STUDENTS) )
				more.add(View.Action.danger("Unpublish", card(term, student) + "/unpublish", "Take this report card back from the family? They stop seeing it until it's published again."));
			view.add(View.Block.note(null, null, more));
			Web.render(ctx, view);
			return "";
		});

	}

	/** The card as families read it: grades, attendance, comment and recommendation. */
	private static List<View.Block> sections ( PostgresStore store, Terms.Term term, String student, Card c ) throws Exception {

		String level = Rosters.activeLevels().get(student);
		List<View.Fact> grades = new ArrayList<>();
		for ( String skill : level == null ? List.<String>of() : skills(store, level) ) {
			Integer g = c.grades().get(skill);
			if ( g != null ) grades.add(new View.Fact(skill, g + " of 5"));
		}
		List<View.Block> blocks = new ArrayList<>();
		if ( !grades.isEmpty() ) blocks.add(View.Block.facts("Skills", grades, List.of()));
		blocks.add(View.Block.facts("Attendance", attendance(term, student), List.of()));
		if ( !c.comment().isEmpty() ) blocks.add(View.Block.note("From the teacher", c.comment(), List.of()));
		if ( c.recommendation() != null ) blocks.add(View.Block.note("Recommendation", "Ready for " + c.recommendation() + ".", List.of()));
		return blocks;

	}

	/** The term's attendance so far: compliance, classes taken and missed. */
	private static List<View.Fact> attendance ( Terms.Term term, String student ) throws Exception {

		LocalDate until = term.last().isAfter(Core.Utilities.Chronos.today()) ? Core.Utilities.Chronos.today() : term.last();
		if ( until.isBefore(term.first()) ) return List.of(new View.Fact("Attendance", "The term hasn't started"));
		List<AttendanceRegistry.Visit> visits = AttendanceRegistry.visits(term.first(), until, student);
		return List.of(new View.Fact("Compliance", Math.round(AttendanceRegistry.getComplianceScoreOverRange(term.first(), until, student, visits)) + "%"),
			   new View.Fact("Classes taken", String.valueOf(visits.stream().filter(v -> !AttendanceRegistry.OPEN_PRACTICE.equals(v.className())).count())),
			   new View.Fact("Classes missed", String.valueOf(Math.round(AttendanceRegistry.missedOverRange(term.first(), until, student, visits)))));

	}

	/** One page per student, in a PDF named name. */
	private static void pdf ( Context ctx, String name, PostgresStore store, Terms.Term term, List<String> students ) throws Exception {

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document document = new Document(PageSize.LETTER, 60, 60, 60, 60);
		PdfWriter.getInstance(document, out);
		document.open();
		Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16), head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12), text = FontFactory.getFont(FontFactory.HELVETICA, 11);
		String studio = EntityMapper.get(ConfigEntity.class).studioName();
		StudentsRegistryEntity registry = EntityMapper.get(StudentsRegistryEntity.class);
		boolean first = true;
		for ( String student : students ) {
			Card c = card(store, term, student);
			if ( c == null ) continue;
			if ( !first ) document.newPage();
			first = false;
			document.add(new Paragraph(studio, text));
			document.add(new Paragraph("Report card: " + registry.getDisplay(student), title));
			document.add(new Paragraph(term.name() + " (" + term.dates() + ")" + (Rosters.activeLevels().get(student) == null ? "" : " · " + Rosters.activeLevels().get(student)), text));
			document.add(new Paragraph(" ", text));
			for ( View.Block b : sections(store, term, student, c) ) {
				document.add(new Paragraph(b.heading(), head));
				if ( !b.facts().isEmpty() ) {
					PdfPTable table = new PdfPTable(2);
					table.setWidthPercentage(100);
					for ( View.Fact f : b.facts() ) {
						table.addCell(new com.lowagie.text.Phrase(f.label(), text));
						table.addCell(new com.lowagie.text.Phrase(f.value(), text));
					}
					document.add(table);
				}
				if ( b.note() != null ) document.add(new Paragraph(b.note(), text));
				document.add(new Paragraph(" ", text));
			}
			document.add(new Paragraph("Written by " + c.updatedBy(), text));
		}
		if ( first ) document.add(new Paragraph("No report cards written yet.", text));
		document.close();
		ctx.contentType("application/pdf").header("Content-Disposition", "attachment; filename=\"" + name + "\"").result(out.toByteArray());

	}

	private static List<String> skills ( PostgresStore store, String level ) throws Exception {

		List<String> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select skill from report_skills where studio_id = {studio} and level = ? order by position, skill", level) ) list.add((String) r[0]);
		return list;

	}

	private static List<Card> cards ( PostgresStore store, Terms.Term term ) throws Exception {

		List<Card> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id from report_cards where studio_id = {studio} and term_id = ?", term.id()) ) {
			Card c = byId(store, ((Number) r[0]).longValue());
			if ( c != null ) list.add(c);
		}
		return list;

	}

	private static Card card ( PostgresStore store, Terms.Term term, String student ) throws Exception {

		Long id = Sql.one(store, "select id from report_cards where studio_id = {studio} and term_id = ? and student = ?", term.id(), student);
		return id == null ? null : byId(store, id);

	}

	private static Card byId ( PostgresStore store, long id ) throws Exception {

		List<Object[]> rows = Sql.rows(store, "select student, term_id, comment, recommendation, updated_by, published_at from report_cards where studio_id = {studio} and id = ?", id);
		if ( rows.isEmpty() ) return null;
		Object[] r = rows.getFirst();
		Map<String, Integer> grades = new LinkedHashMap<>();
		for ( Object[] g : Sql.rows(store, "select skill, grade from report_grades where card_id = ?", id) ) grades.put((String) g[0], ((Number) g[1]).intValue());
		return new Card(id, (String) r[0], ((Number) r[1]).longValue(), r[2] == null ? "" : new String(store.open((byte[]) r[2], "report"), StandardCharsets.UTF_8), (String) r[3], (String) r[4], r[5] != null, grades);

	}

	/** Writing: Students or a teacher role. */
	private static void writer ( Context ctx, Work work ) throws Exception {

		if ( !Session.allows(PERM_STUDENTS) && !teacher() && !Web.allowed(ctx, PERM_STUDENTS) ) return;
		run(ctx, work);

	}

	/** Skills and publishing: Students. */
	private static void manager ( Context ctx, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
		run(ctx, work);

	}

	private static void run ( Context ctx, Work work ) throws Exception {

		PostgresStore store = Uploads.store();
		String next = store == null ? null : work.run(store);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String level ( Context ctx ) {

		String level = ctx.queryParam("level");
		return level != null && Rosters.levelOrder().contains(level) ? level : null;

	}

	private static String student ( String id ) {

		String clean = Web.id(id);
		return clean != null && EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().contains(clean) ? clean : null;

	}

	private static String card ( Terms.Term term, String student ) { return BASE + "/" + term.id() + "/" + student; }

	private static String enc ( String s ) { return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8); }

	private static String form ( Context ctx, String name ) {

		String v = ctx.formParam(name) == null ? ctx.queryParam(name) : ctx.formParam(name);
		return v == null ? "" : v.strip();

	}

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

}
