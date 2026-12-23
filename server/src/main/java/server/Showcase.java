package server;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Reports.PdfSchedule.*;

/**
 * The landing page's tour: the app's own templates (top.jte, blocks.jte, calendar.jte) and the real kiosk script, filled
 * with made-up sample data, so the page always looks like the app does today. Nothing here reads a studio: every name and
 * number is invented, and the dates are the current month and week. showcase.js plays each screen as the visitor scrolls:
 * a screen's views are the pages it moves between (the parent portal goes to the signing page and back).
 */
public final class Showcase {

	private Showcase () { }

	public static final String STUDIO = "Riverside Ballet";

	/** One screen of the tour; views is empty for the kiosk, which kiosk.js draws in its demo mode. */
	public record Scene( String key, Web.Frame frame, List<View> views ) { }

	/** Studios' words about PointeHQ, {quote, who}; the section shows once there's one. */
	public static final List<String[]> QUOTES = List.of();


	static List<Scene> scenes ( LocalDate today ) {

		return List.of(new Scene("kiosk", null, List.of()),
			   new Scene("schedules", admin("/schedules"), schedules(today)),
			   new Scene("books", admin("/books"), List.of(books(today))),
			   new Scene("parents", new Web.Frame(STUDIO, "Laura Castillo", "", "/parent", ParentPages.NAV, "/parent/logout", null), parents(today)),
			   new Scene("shows", admin("/productions"), List.of(shows())),
			   new Scene("printing", admin("/print"), List.of(printing(today))),
			   new Scene("register", admin("/sales"), List.of()), // drawn in public.jte from TILES and CART: the register has its own page
			   new Scene("payroll", admin("/payroll"), List.of(payroll(today))));

	}

	private static Web.Frame admin ( String section ) { return new Web.Frame(STUDIO, "director", "", section, Web.Frame.STAFF, "/logout", null); }

	private static LocalDate monday ( LocalDate day ) { return day.minusDays(day.getDayOfWeek().getValue() - 1); }

	/** Month, week and day, as the zoom buttons move between them; the day is this week's Monday, the busiest. */
	private static List<View> schedules ( LocalDate today ) {

		List<Slot> slots = slots(today);
		String week = monday(today).format(StudentPages.DAY);
		Map<String, String> month = new LinkedHashMap<>(Map.of("view", MONTH, "date", today.format(StudentPages.DAY)));
		Map<String, String> days = new LinkedHashMap<>(Map.of("view", WEEK, "date", week));
		Map<String, String> day = new LinkedHashMap<>(Map.of("view", DAY, "date", week, "room", "Studio A\nStudio B")); // rooms given, so no studio is read
		List<View> views = new ArrayList<>();
		for ( Map<String, String> f : List.of(month, days, day) )
			views.add(new View("Schedules", null).add(View.Block.calendar(List.of(), ScheduleCalendar.build("/schedules", f, slots, s -> "/schedules"), List.of())));
		return views;

	}

	/** The weekly classes across this month and week, and this week's one-offs: a rehearsal, a cancellation, auditions, a show. */
	private static List<Slot> slots ( LocalDate today ) {

		List<Slot> slots = new ArrayList<>();
		LocalDate first = monday(today.withDayOfMonth(1)), last = monday(today.withDayOfMonth(today.lengthOfMonth())).plusDays(6), week = monday(today);
		if ( week.isBefore(first) ) first = week;
		for ( LocalDate d = first; !d.isAfter(last); d = d.plusDays(1) ) {
			boolean thisWeek = !d.isBefore(week) && d.isBefore(week.plusDays(7));
			switch ( d.getDayOfWeek() ) {
				case MONDAY -> {
					slot(slots, d, "16:30", "17:30", "Ballet 1", CLASSES, "Studio A", "Elena Ruiz", "Level 1", "");
					slot(slots, d, "17:30", "19:00", "Contemporary", CLASSES, "Studio B", "Sam Okafor", "Level 3", "");
					if ( thisWeek ) slot(slots, d, "19:00", "20:30", "Party Scene", REHEARSALS, "Studio A", "Elena Ruiz", "", "");
				}
				case TUESDAY -> {
					slot(slots, d, "16:30", "17:30", "Jazz", CLASSES, "Studio B", "Priya Shah", "Level 2", "");
					slot(slots, d, "18:00", "19:30", "Pointe", CLASSES, "Studio A", "Elena Ruiz", "Level 4", thisWeek ? "Cancelled" : "");
				}
				case WEDNESDAY -> {
					if ( thisWeek ) slot(slots, d, "16:00", "17:00", "Private lesson", BOOKINGS, "Studio B", "", "", "");
					slot(slots, d, "17:00", "18:30", "Ballet 3", CLASSES, "Studio A", "Elena Ruiz", "Level 3", "");
				}
				case THURSDAY -> {
					slot(slots, d, "16:30", "17:30", "Ballet 1", CLASSES, "Studio A", "Elena Ruiz", "Level 1", "");
					if ( thisWeek ) slot(slots, d, "18:00", "20:00", "Spring show auditions", AUDITIONS, "Studio A", "", "", "");
				}
				case FRIDAY -> {
					slot(slots, d, "16:30", "17:30", "Ballet 2", CLASSES, "Studio A", "Elena Ruiz", "Level 2", "");
					if ( thisWeek ) slot(slots, d, "17:30", "19:30", "Snow Scene", REHEARSALS, "Studio A", "Sam Okafor", "", "");
				}
				case SATURDAY -> {
					slot(slots, d, "10:00", "11:00", "Creative Movement", CLASSES, "Studio B", "Priya Shah", "Ages 4–6", "");
					if ( thisWeek ) slot(slots, d, "14:00", "15:30", "Stretch Workshop", ONE_OFF, "Studio A", "Guest teacher", "", "");
				}
				case SUNDAY -> { if ( thisWeek ) slot(slots, d, "14:00", "16:30", "The Nutcracker", PERFORMANCES, "Capitol Theatre", "", "", ""); }
			}
		}
		return slots;

	}

	private static void slot ( List<Slot> slots, LocalDate day, String from, String to, String name, String kind, String studio, String teacher, String level, String note ) {

		slots.add(new Slot(day, LocalTime.parse(from), LocalTime.parse(to), name, kind, studio, teacher, level.isEmpty() ? List.of() : List.of(level), note, null));

	}

	/** The Books page as it is once the ticket sales are recorded (the tour types them in, then shows this row). */
	private static View books ( LocalDate today ) {

		return new View("Books", null)
			   .add(View.Block.table("What the studio has", new View.Table(List.of("Account", "Balance"), rows(
				   new String[]{ "Checking", "$18,420.00" }, new String[]{ "Stripe balance", "$2,315.50" }, new String[]{ "Petty cash", "$150.00" }), ""), List.of()))
			   .add(View.Block.form("Record money in", "Income that isn't a family's tuition, or the owner putting money in.", new View.Inline("/books/in", List.of(
				   new View.Filter("date", "Date", today.format(StudentPages.DAY), null), new View.Filter("amount", "Amount", "", null),
				   new View.Filter("to", "Into", "Checking", List.of("Checking", "Stripe balance", "Petty cash")),
				   new View.Filter("from", "From", "", List.of("", "Recital tickets", "Costume fees", "Owner")), new View.Filter("note", "Note", "", null)), "Record")))
			   .add(View.Block.table("Latest entries", new View.Table(List.of("Date", "What", "Amount"), rows(
				   new String[]{ day(today, 0), "Nutcracker ticket sales, Saturday", "$1,240.00" },
				   new String[]{ day(today, 0), "Castillo family · December tuition", "$190.00" },
				   new String[]{ day(today, -1), "Bennett family · Costume fee", "$65.00" },
				   new String[]{ day(today, -2), "Rent, December", "$4,200.00" },
				   new String[]{ day(today, -3), "Ito family · December tuition", "$285.00" }), ""), List.of()));

	}

	/** The child's page with a form to sign, the signing page, and the child's page once it's signed. */
	private static List<View> parents ( LocalDate today ) {

		View sign = new View("Nutcracker participation", "/parent")
			   .add(View.Block.facts(null, List.of(new View.Fact("For", "Maya Castillo"), new View.Fact("Version", "1"),
				   new View.Fact("PDF fingerprint", "3f9a1c07d24be8516e0f2b93ac47d6e1958f0c3ab27e64d1c80b5f9e2a6d7c41")), List.of(View.Action.link("Download the form (PDF)", "/parent"))))
			   .add(View.Block.form("Sign", "Read the PDF first. Typing your full name and ticking the box is your signature.", new View.Inline("/parent", List.of(
				   new View.Filter("name", "Your full name", "", null), View.Filter.checkbox("agree", "I have read this form and agree to it, signing as this student's parent or guardian")), "Sign")));
		return List.of(child(today, false), sign, child(today, true));

	}

	private static View child ( LocalDate today, boolean signed ) {

		View.Row form = signed ? new View.Row(List.of(View.Cell.of("Nutcracker participation"), View.Cell.of("Signed " + day(today, 0))), List.of(View.Action.link("Receipt", "/parent")))
			   : new View.Row(List.of(View.Cell.of("Nutcracker participation"), new View.Cell("To sign", null, true)), List.of(View.Action.link("Read and sign", "/parent")));
		return new View("Maya Castillo", "/parent")
			   .add(View.Block.facts(null, List.of(new View.Fact("Level", "Level 3"), new View.Fact("Email", "laura.castillo@example.com"), new View.Fact("Phone", "(801) 555-0142"),
				   new View.Fact("Medical notes", "None noted")), List.of(View.Action.link("Edit contact details", "/parent"), View.Action.link("Edit medical notes", "/parent"))))
			   .add(View.Block.table("Forms", new View.Table(List.of("Form", "Status"), List.of(form,
				   new View.Row(List.of(View.Cell.of("Photo release"), View.Cell.of("Signed " + day(today, -12))), List.of(View.Action.link("Receipt", "/parent")))), ""), List.of()))
			   .add(View.Block.table("Tuition: owes $190.00", new View.Table(List.of("Date", "Item", "Amount"), rows(
				   new String[]{ day(today, -3), "December tuition", "−$190.00" }, new String[]{ day(today, -33), "Payment", "+$190.00" },
				   new String[]{ day(today, -34), "November tuition", "−$190.00" }), ""), List.of(View.Action.post("Pay $190.00 by card", "/parent"))));

	}

	private static View shows () {

		return new View("The Nutcracker", "/productions")
			   .add(View.Block.table("Roles and casting", new View.Table(List.of("Role", "Dancers"), rows(
				   new String[]{ "Clara", "Maya Castillo, Ruby Bennett" }, new String[]{ "Sugar Plum Fairy", "Hana Ito" }, new String[]{ "Drosselmeyer", "Sam Okafor" },
				   new String[]{ "Snowflakes", "Mia Chen, Lucía Torres, Grace Kim, Ella Novak, Zoe Park, Ivy Moss" }, new String[]{ "Mice", "Leo Brooks, Max Hale, Nora Quinn, Owen Reyes" }), ""),
				   List.of(View.Action.link("Add a role", "/productions"))))
			   .add(View.Block.facts("Casts", List.of(new View.Fact("Casts", "Saturday, Sunday")), List.of()))
			   .add(View.Block.table("Performances", new View.Table(List.of("Performance"), rows(
				   new String[]{ "Saturday · 7:00 PM · Capitol Theatre" }, new String[]{ "Sunday · 2:00 PM · Capitol Theatre" }), ""), List.of()));

	}

	/** Nothing ticked yet: the tour ticks the kinds, picks Studio A and the Studio B rows drop out. */
	private static View printing ( LocalDate today ) {

		String subtitle = "All studios · Week of " + monday(today).format(StudentPages.DAY);
		return new View("Weekly Schedule", "/print")
			   .add(View.Block.note(null, subtitle, List.of(View.Action.link("Download PDF", "/print"))))
			   .add(new View.Block("Choose what to print", null, List.of(), List.of(View.Action.post("Save as my preset", "/print")), List.of(
				   new View.Filter("show", "Show", "", List.of(KINDS), "checks"),
				   new View.Filter("room", "Studio", "", List.of("", "Studio A", "Studio B")), new View.Filter("teacher", "Teacher", "", List.of("", "Elena Ruiz", "Priya Shah", "Sam Okafor"))), null, null))
			   .add(View.Block.table(subtitle, new View.Table(List.of("Day", "Time", "Class", "Studio", "Teacher"), rows(
				   new String[]{ "Monday", "4:30 – 5:30 PM", "Ballet 1", "Studio A", "Elena Ruiz" }, new String[]{ "Monday", "5:30 – 7:00 PM", "Contemporary", "Studio B", "Sam Okafor" },
				   new String[]{ "Tuesday", "4:30 – 5:30 PM", "Jazz", "Studio B", "Priya Shah" }, new String[]{ "Tuesday", "6:00 – 7:30 PM", "Pointe", "Studio A", "Elena Ruiz" },
				   new String[]{ "Wednesday", "5:00 – 6:30 PM", "Ballet 3", "Studio A", "Elena Ruiz" }, new String[]{ "Friday", "4:30 – 5:30 PM", "Ballet 2", "Studio A", "Elena Ruiz" },
				   new String[]{ "Saturday", "10:00 – 11:00 AM", "Creative Movement", "Studio B", "Priya Shah" }), ""), List.of()));

	}

	/** The register's quick-add tiles {name, price} and the cart the tour rings up {item, qty, total}; then the sums. */
	public static final List<String[]> TILES = List.of(new String[]{ "Leotard, black", "$32.00" }, new String[]{ "Pink tights", "$14.00" },
		   new String[]{ "Ballet slippers", "$28.00" }, new String[]{ "Hair kit", "$9.00" }, new String[]{ "Water bottle", "$12.00" }, new String[]{ "Recital DVD", "$25.00" });
	public static final List<String[]> CART = List.of(new String[]{ "Leotard, black", "1", "$32.00" }, new String[]{ "Pink tights", "2", "$28.00" },
		   new String[]{ "Hair kit", "1", "$9.00" });
	public static final String[] SUMS = { "$69.00", "$4.83", "$73.83" };

	/** A half-month pay period worked out from the schedule, before the director approves it. */
	private static View payroll ( LocalDate today ) {

		LocalDate first = today.withDayOfMonth(1);
		return new View("Pay period " + first.format(StudentPages.DAY) + " – " + first.plusDays(14).format(StudentPages.DAY), "/payroll")
			   .add(View.Block.facts(null, List.of(new View.Fact("Status", "Open"), new View.Fact("Total", "$6,742.50")),
				   List.of(View.Action.post("Approve", "/payroll"))))
			   .add(View.Block.table("Who's paid", new View.Table(List.of("Person", "Classes", "Rehearsals", "Other", "Total"), rows(
				   new String[]{ "Elena Ruiz", "24 · $1,560.00", "3 · $195.00", "", "$1,755.00" },
				   new String[]{ "Sam Okafor", "10 · $750.00", "2 · $150.00", "Substitute · $65.00", "$965.00" },
				   new String[]{ "Priya Shah", "12 · $780.00", "", "Masterclass · $250.00", "$1,030.00" },
				   new String[]{ "Front desk", "", "", "Salary · $1,875.00", "$1,875.00" },
				   new String[]{ "Ana Torres", "", "", "Office hours · $1,117.50", "$1,117.50" }), ""), List.of()));

	}

	private static List<View.Row> rows ( String[]... rows ) {

		List<View.Row> out = new ArrayList<>();
		for ( String[] r : rows ) out.add(new View.Row(java.util.Arrays.stream(r).map(View.Cell::of).toList(), List.of()));
		return out;

	}

	private static String day ( LocalDate today, int offset ) { return today.plusDays(offset).format(StudentPages.DAY); }

}
