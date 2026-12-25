package server;

import Core.Databases.EntityMapper;
import Entities.ObjectEntities.StudentEntity;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static Core.Utilities.DataConstants.*;

/**
 * A student's log, as the desktop's Teacher Panel showed it: every saved record (profile changes, level, money and
 * bookings, casting and auditions, check-ins) newest first, with filters and search, and teacher notes saved with who
 * wrote them and when. Students permission; money lines also need Finances and check-ins Attendance. A note stays, but
 * its author can delete it for 24 hours (a typo); after that it's part of the record.
 */
final class StudentLog {

	private StudentLog () { }

	private static final int MOST = 4000;
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MM/dd/yyyy h:mm a", Locale.US);
	private static final Map<String, String> KINDS = Map.of(StudentEntity.ADMINNOTE, "Note", StudentEntity.PROFILEDATA, "Profile", StudentEntity.LEVELCHANGE, "Level",
		   StudentEntity.FINANCIAL, "Money", StudentEntity.BOOKING, "Booking", StudentEntity.CASTING, "Casting", StudentEntity.AUDITION, "Audition", StudentEntity.ATTENDANCE, "Check-in");
	/** The filters, as on the desktop (plus notes on their own), and the kinds each shows; All shows everything. */
	private static final Map<String, List<String>> SHOW = Map.of("Notes", List.of(StudentEntity.ADMINNOTE), "Profile", List.of(StudentEntity.PROFILEDATA, StudentEntity.ADMINNOTE),
		   "Admin", List.of(StudentEntity.LEVELCHANGE, StudentEntity.FINANCIAL, StudentEntity.BOOKING), "Productions", List.of(StudentEntity.CASTING, StudentEntity.AUDITION));
	private static final List<String> CHOICES = List.of("All", "Notes", "Profile", "Admin", "Productions");

	/** One log line taken apart: "KIND when: text"; for a note, text is "the note - author". */
	record Entry( String line, String kind, String when, String text ) {

		static Entry of ( String line ) {

			String[] head = line.split(" ", 2);
			String rest = head.length > 1 ? head[1] : "";
			int colon = rest.indexOf(": ");
			return colon < 0 ? new Entry(line, head[0], "", rest) : new Entry(line, head[0], rest.substring(0, colon), rest.substring(colon + 2));

		}

		boolean note () { return kind.equals(StudentEntity.ADMINNOTE); }

		String body () { return note() && text.contains(" - ") ? text.substring(0, text.lastIndexOf(" - ")) : text; }

		String author () { return note() && text.contains(" - ") ? text.substring(text.lastIndexOf(" - ") + 3) : ""; }

		/** When it was written, for notes saved with their minute; null for older, date-only records. */
		LocalDateTime written () {

			try {
				return LocalDateTime.parse(when);
			} catch ( RuntimeException dateOnly ) {
				return null;
			}

		}

		String shownWhen () { return written() != null ? written().format(WHEN) : StudentPages.day(when); }

		/** The signed-in admin wrote it within the last 24 hours. */
		boolean deletable () { return note() && written() != null && written().isAfter(Core.Utilities.Chronos.now().minusHours(24)) && author().equals(Session.adminName()); }

		/** A short fingerprint, so a delete link names the note without putting its words in the address. */
		String id () {

			try {
				return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(line.getBytes(StandardCharsets.UTF_8)), 0, 8);
			} catch ( java.security.NoSuchAlgorithmException e ) {
				throw new IllegalStateException(e);
			}

		}

	}

	static void register ( Web.Site site ) {

		site.get("/students/{id}/log", StudentLog::page);
		site.post("/students/{id}/notes", ctx -> {
			String id = allowed(ctx);
			if ( id == null ) return;
			String note = ctx.formParam("note") == null ? "" : ctx.formParam("note").strip();
			if ( note.isEmpty() || note.length() > MOST ) {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", "/students/" + id + "/log").add(View.Block.note(null, "Write a note of up to 4,000 characters.", List.of(View.Action.link("Back", "/students/" + id + "/log")))));
				return;
			}
			student(id).addTeachersNote(Session.adminName(), note);
			ctx.redirect("/students/" + id + "/log");
		});
		site.post("/students/{id}/notes/{note}/delete", ctx -> {
			String id = allowed(ctx);
			if ( id == null ) return;
			Entry entry = Arrays.stream(student(id).getAllRecords()).map(Entry::of).filter(e -> e.note() && e.id().equals(ctx.pathParam("note"))).findFirst().orElse(null);
			if ( entry == null || !entry.deletable() ) {
				ctx.status(403);
				Web.render(ctx, new View("Not deleted", "/students/" + id + "/log").add(View.Block.note(null, "Only the person who wrote a note can delete it, and only for 24 hours.",
					   List.of(View.Action.link("Back", "/students/" + id + "/log")))));
				return;
			}
			student(id).removeRecord(entry.line());
			ctx.redirect("/students/" + id + "/log");
		});

	}

	/** The profile's Teacher notes card: the latest three, and the way to the log. */
	static View.Block forProfile ( String id ) throws Exception {

		List<Entry> notes = new ArrayList<>(Arrays.stream(student(id).getAllRecords()).map(Entry::of).filter(Entry::note).toList());
		java.util.Collections.reverse(notes);
		List<View.Row> rows = notes.stream().limit(3).map(e -> new View.Row(List.of(View.Cell.of(e.shownWhen()), View.Cell.of(e.body() + " — " + e.author())), List.of())).toList();
		return View.Block.table("Teacher notes", new View.Table(List.of("When", "Note"), rows, "No notes yet."),
			   List.of(View.Action.link(notes.isEmpty() ? "Add a note" : "Add a note or see the full log", "/students/" + id + "/log")));

	}

	private static void page ( Context ctx ) throws Exception {

		String id = allowed(ctx);
		if ( id == null ) return;
		String show = ctx.queryParam("show") != null && CHOICES.contains(ctx.queryParam("show")) ? ctx.queryParam("show") : "All", query = ctx.queryParam("q") == null ? "" : ctx.queryParam("q").strip();
		Stream<Entry> lines = Arrays.stream(student(id).getAllRecords()).map(Entry::of);
		if ( show.equals("All") && Session.allows(PERM_ATTENDANCE) ) // check-ins read as on the attendance page
			lines = Stream.concat(lines, AttendanceRegistry.visits(LocalDate.MIN, LocalDate.MAX, id).stream().map(v -> new Entry("", StudentEntity.ATTENDANCE, v.date().toString(),
				   v.className() + ", in " + StudentPages.time(v.in()) + (v.out() == null ? "" : ", out " + StudentPages.time(v.out())) + (v.marks().isEmpty() ? "" : " (" + String.join(", ", v.marks()) + ")"))));
		List<Entry> entries = new ArrayList<>(lines
			   .filter(e -> show.equals("All") || SHOW.get(show).contains(e.kind()))
			   .filter(e -> !e.kind().equals(StudentEntity.FINANCIAL) || Session.allows(PERM_FINANCES))
			   .filter(e -> query.isEmpty() || (e.line() + " " + e.text()).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))).toList());
		entries.sort(Comparator.comparing(Entry::when).reversed()); // ISO dates sort as text; a note's minute sorts within its day
		List<View.Row> rows = new ArrayList<>();
		for ( Entry e : entries )
			rows.add(new View.Row(List.of(View.Cell.of(e.shownWhen()), View.Cell.of(KINDS.getOrDefault(e.kind(), e.kind())), View.Cell.of(e.note() ? e.body() + " (" + e.author() + ")" : e.text())),
				   e.deletable() ? List.of(View.Action.danger("Delete", "/students/" + id + "/notes/" + e.id() + "/delete", "Delete this note? You can delete your own note for 24 hours after writing it."))
					   : List.of()));
		String[] info = StudentPages.info(id);
		View view = new View(info[0] + " " + info[1] + ": Notes and log", "/students/" + id);
		view.add(View.Block.form("Add a teacher note", "Saved with your name and the time. You can delete your own note for 24 hours; after that it stays on the record. Parents never see notes.",
			   new View.Inline("/students/" + id + "/notes", List.of(View.Filter.textarea("note", "Note", "")), "Add note")));
		view.add(View.Block.filtered("Log", List.of(new View.Filter("show", "Show", show, CHOICES), new View.Filter("q", "Search", query, null)),
			   new View.Table(List.of("When", "Kind", "What"), rows, query.isEmpty() ? "Nothing in the log yet." : "Nothing matches."), List.of()));
		Web.render(ctx, view);

	}

	/** The student from the path when the signed-in admin may see their log; otherwise answers (403 or 404) and gives null. */
	private static String allowed ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return null;
		String id = StudentPages.student(ctx);
		if ( id == null ) Web.notFound(ctx);
		return id;

	}

	private static StudentEntity student ( String id ) throws Exception { return EntityMapper.get(StudentsRegistryEntity.class).getStudent(id); }

}
