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
 * number is invented, and the week shown is the current one.
 */
public final class Showcase {

	private Showcase () { }

	public static final String STUDIO = "Riverside Ballet";

	/** One screen of the tour; view is null for the kiosk, which kiosk.js draws in its demo mode. */
	public record Scene( String key, Web.Frame frame, View view ) { }

	/** Studios' words about PointeHQ, {quote, who}; the section shows once there's one. */
	public static final List<String[]> QUOTES = List.of();

	private static final String[][] PARENT = { { "My children", "/parent" } };

	static List<Scene> scenes ( LocalDate today ) {

		return List.of(new Scene("kiosk", null, null),
			   new Scene("schedules", admin("/schedules"), schedules(today)),
			   new Scene("books", admin("/books"), books(today)),
			   new Scene("parents", new Web.Frame(STUDIO, "Laura Castillo", "", "/parent", PARENT, "/parent/logout", null), parents(today)),
			   new Scene("shows", admin("/productions"), shows()),
			   new Scene("printing", admin("/print"), printing(today)));

	}

	private static Web.Frame admin ( String section ) { return new Web.Frame(STUDIO, "director", "", section, Web.Frame.SECTIONS, "/logout", null); }

	private static View schedules ( LocalDate today ) {

		LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1);
		List<Slot> slots = new ArrayList<>();
		slot(slots, monday, 0, "16:30", "17:30", "Ballet 1", CLASSES, "Studio A", "Elena Ruiz", "Level 1", "");
		slot(slots, monday, 0, "17:30", "19:00", "Contemporary", CLASSES, "Studio B", "Sam Okafor", "Level 3", "");
		slot(slots, monday, 0, "19:00", "20:30", "Party Scene", REHEARSALS, "Studio A", "Elena Ruiz", "", "");
		slot(slots, monday, 1, "16:30", "17:30", "Jazz", CLASSES, "Studio B", "Priya Shah", "Level 2", "");
		slot(slots, monday, 1, "18:00", "19:30", "Pointe", CLASSES, "Studio A", "Elena Ruiz", "Level 4", "Cancelled");
		slot(slots, monday, 2, "16:00", "17:00", "Private lesson", BOOKINGS, "Studio B", "", "", "");
		slot(slots, monday, 2, "17:00", "18:30", "Ballet 3", CLASSES, "Studio A", "Elena Ruiz", "Level 3", "");
		slot(slots, monday, 3, "16:30", "17:30", "Ballet 1", CLASSES, "Studio A", "Elena Ruiz", "Level 1", "");
		slot(slots, monday, 3, "18:00", "20:00", "Spring show auditions", AUDITIONS, "Studio A", "", "", "");
		slot(slots, monday, 4, "17:00", "19:00", "Snow Scene", REHEARSALS, "Studio A", "Sam Okafor", "", "");
		slot(slots, monday, 5, "10:00", "11:00", "Creative Movement", CLASSES, "Studio B", "Priya Shah", "Ages 4–6", "");
		slot(slots, monday, 5, "14:00", "15:30", "Stretch Workshop", ONE_OFF, "Studio A", "Guest teacher", "", "");
		slot(slots, monday, 6, "14:00", "16:30", "The Nutcracker", PERFORMANCES, "Capitol Theatre", "", "", "");
		Map<String, String> f = new LinkedHashMap<>(Map.of("view", WEEK, "date", monday.format(StudentPages.DAY)));
		return new View("Schedules", null).add(View.Block.calendar(List.of(), ScheduleCalendar.build("/schedules", f, slots, s -> "/schedules"), List.of()));

	}

	private static void slot ( List<Slot> slots, LocalDate monday, int day, String from, String to, String name, String kind, String studio, String teacher, String level, String note ) {

		slots.add(new Slot(monday.plusDays(day), LocalTime.parse(from), LocalTime.parse(to), name, kind, studio, teacher, level.isEmpty() ? List.of() : List.of(level), note, null));

	}

	private static View books ( LocalDate today ) {

		return new View("Books", null)
			   .add(View.Block.table("What the studio has", new View.Table(List.of("Account", "Balance"), rows(
				   new String[]{ "Checking", "$18,420.00" }, new String[]{ "Stripe balance", "$2,315.50" }, new String[]{ "Petty cash", "$150.00" }), ""), List.of()))
			   .add(View.Block.table("Money in", new View.Table(List.of("Account", "Balance"), rows(
				   new String[]{ "Tuition", "$9,860.00" }, new String[]{ "Costume fees", "$1,240.00" }, new String[]{ "Recital tickets", "$3,480.00" }), ""), List.of()))
			   .add(View.Block.table("Latest entries", new View.Table(List.of("Date", "What", "Amount"), rows(
				   new String[]{ day(today, 0), "Castillo family · December tuition", "$190.00" },
				   new String[]{ day(today, 0), "Card fees", "$5.81" },
				   new String[]{ day(today, -1), "Bennett family · Costume fee", "$65.00" },
				   new String[]{ day(today, -2), "Rent, December", "$4,200.00" },
				   new String[]{ day(today, -3), "Ito family · December tuition", "$285.00" }), ""), List.of()));

	}

	private static View parents ( LocalDate today ) {

		return new View("Maya Castillo", "/parent")
			   .add(View.Block.facts(null, List.of(new View.Fact("Level", "Level 3"), new View.Fact("Email", "laura.castillo@example.com"), new View.Fact("Phone", "(801) 555-0142"),
				   new View.Fact("Medical notes", "None noted")), List.of(View.Action.link("Edit contact details", "/parent"), View.Action.link("Edit medical notes", "/parent"))))
			   .add(View.Block.table("Forms", new View.Table(List.of("Form", "Status"), List.of(
				   new View.Row(List.of(View.Cell.of("Nutcracker participation"), new View.Cell("To sign", null, true)), List.of(View.Action.link("Read and sign", "/parent"))),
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

	private static View printing ( LocalDate today ) {

		LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1);
		String subtitle = "All studios · Week of " + monday.format(StudentPages.DAY);
		return new View("Weekly Schedule", "/print")
			   .add(View.Block.note(null, subtitle, List.of(View.Action.link("Download PDF", "/print"))))
			   .add(new View.Block("Choose what to print", null, List.of(), List.of(View.Action.post("Save as my preset", "/print")), List.of(
				   new View.Filter("show", "Show", String.join("\n", CLASSES, REHEARSALS, PERFORMANCES), List.of(KINDS), "checks"),
				   new View.Filter("room", "Studio", "", List.of("", "Studio A", "Studio B")), new View.Filter("teacher", "Teacher", "", List.of("", "Elena Ruiz", "Priya Shah", "Sam Okafor"))), null, null))
			   .add(View.Block.table(subtitle, new View.Table(List.of("Day", "Time", "Class", "Studio", "Teacher"), rows(
				   new String[]{ "Monday", "4:30 – 5:30 PM", "Ballet 1", "Studio A", "Elena Ruiz" }, new String[]{ "Monday", "5:30 – 7:00 PM", "Contemporary", "Studio B", "Sam Okafor" },
				   new String[]{ "Tuesday", "4:30 – 5:30 PM", "Jazz", "Studio B", "Priya Shah" }, new String[]{ "Wednesday", "5:00 – 6:30 PM", "Ballet 3", "Studio A", "Elena Ruiz" },
				   new String[]{ "Saturday", "10:00 – 11:00 AM", "Creative Movement", "Studio B", "Priya Shah" }), ""), List.of()));

	}

	private static List<View.Row> rows ( String[]... rows ) {

		List<View.Row> out = new ArrayList<>();
		for ( String[] r : rows ) out.add(new View.Row(java.util.Arrays.stream(r).map(View.Cell::of).toList(), List.of()));
		return out;

	}

	private static String day ( LocalDate today, int offset ) { return today.plusDays(offset).format(StudentPages.DAY); }

}
