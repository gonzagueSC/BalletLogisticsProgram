package Reports;

import Core.Databases.EntityMapper;
import Core.Utilities.AppError;
import Core.Utilities.Chronos;
import Entities.TopLevelEntities.BookingsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.StudiosRegistry;
import com.lowagie.text.Chunk;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;

import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * The printed schedule: everything held in a week (a column per day), a month (the weeks stacked) or a day (a
 * column per studio, hours running down, each class a block as tall as it is long). Classes, one-off classes,
 * rehearsals, approved studio bookings, performances and auditions each get their own color, explained at the bottom
 * of the page. The web's calendars read the same slots. Auditions have no time (all day) and performances no end time.
 */
public final class PdfSchedule {

	private PdfSchedule () { }

	public static final String WEEK = "Week", MONTH = "Month", DAY = "Day";
	public static final String CLASSES = "Classes", ONE_OFF = "One-off classes", REHEARSALS = "Rehearsals", BOOKINGS = "Studio bookings",
		   PERFORMANCES = "Performances", AUDITIONS = "Auditions", FITTINGS = "Costume fittings", LESSONS = "Private lessons";
	public static final String[] KINDS = { CLASSES, ONE_OFF, REHEARSALS, BOOKINGS, PERFORMANCES, AUDITIONS, FITTINGS, LESSONS };
	private static final String[] KINDS_ES = { "Clases", "Clases únicas", "Ensayos", "Reservas de estudio", "Funciones", "Audiciones", "Pruebas de vestuario", "Clases privadas" };
	/** The studio column fittings are drawn in on a day's printout (they happen wherever the seamstress is). */
	public static final String FITTING_COLUMN = "Fittings";

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy"), SHORT = DateTimeFormatter.ofPattern("MM/dd");
	private static final Color INK = new Color(0x1F, 0x22, 0x30), SOFT = new Color(0x6B, 0x70, 0x80), RULE = new Color(0xDD, 0xDF, 0xE4),
		   AMBER = new Color(0xB7, 0x79, 0x1F), SLATE = new Color(0x6B, 0x70, 0x80), RED = new Color(0xB4, 0x23, 0x18), TEAL = new Color(0x1F, 0x7A, 0x70),
		   PLUM = new Color(0x7A, 0x2E, 0x6B), GREEN = new Color(0x3B, 0x7A, 0x2E), ROSE = new Color(0xA8, 0x3A, 0x4B), BLUE = new Color(0x2E, 0x5A, 0x8C);

	/**
	 * One thing on the schedule; kind is one of KINDS; note marks a one-time change ("sub: John Doe", "Cancelled");
	 * start is null all day (auditions), end null when it isn't known (performances); ref names what it belongs to (the
	 * class or production name, the booking or audition ID) so a calendar can open it.
	 */
	public record Slot( LocalDate date, LocalTime start, LocalTime end, String name, String kind, String studio, String teacher, List<String> levels, String note,
	                    String ref ) {

		public boolean cancelled () { return CANCELLED.equals(note); }

		public boolean allDay () { return start == null; }

		/** Where a block ends when drawn: its end, or an hour after it starts when the end isn't known. */
		public LocalTime drawnEnd () { return end != null && end.isAfter(start) ? end : start.plusMinutes(60); }

	}

	private static final String CANCELLED = "Cancelled";

	// ---- what's on ----

	/** Everything in the view's dates that passes the filters, by date and start time. */
	/** The rooms in the picked campuses, or null for all (the server sets this; the desktop has no campuses). */
	public static java.util.function.Function<List<String>, List<String>> campusRooms = picked -> null;
	/** The studio's campuses, for the filter (none on the desktop). */
	public static java.util.function.Supplier<List<String>> campusNames = List::of;
	/** More slots from the server for these dates and filters (costume fittings, private lessons); none on the desktop. */
	public static java.util.function.BiFunction<LocalDate[], Map<String, String>, List<Slot>> extra = ( dates, f ) -> List.of();

	private static List<String> inCampus ( Map<String, String> f ) { return Report.picked(f, "campus").isEmpty() ? null : campusRooms.apply(Report.picked(f, "campus")); }

	/** The studios shown as columns: those picked, else every one, kept to the picked campuses. */
	public static List<String> rooms ( Map<String, String> f ) {

		List<String> in = inCampus(f);
		return new ArrayList<>((Report.picked(f, "room").isEmpty() ? EntityMapper.get(StudiosRegistry.class).getAllStudioNames() : Report.picked(f, "room")).stream()
			   .filter(r -> in == null || in.stream().anyMatch(r::equalsIgnoreCase)).distinct().toList()); // two studios with one name share a column

	}

	public static List<Slot> slots ( Map<String, String> f ) {

		LocalDate[] dates = dates(f);
		List<Slot> shows = productionSlots(); // each production read once, not once per day
		List<Slot> all = new ArrayList<>();
		for ( LocalDate d = dates[0]; !d.isAfter(dates[1]); d = d.plusDays(1) ) {
			LocalDate day = d;
			all.addAll(on(d));
			shows.stream().filter(s -> s.date().equals(day)).forEach(all::add);
		}
		all.addAll(extra.apply(dates, f));
		List<String> in = inCampus(f); // a slot with no studio (a performance) shows whatever the campus
		return all.stream()
			   .filter(s -> in == null || s.studio().isBlank() || FITTINGS.equals(s.kind()) || in.stream().anyMatch(s.studio()::equalsIgnoreCase))
			   .filter(s -> Report.allows(f, "room", s.studio()) && (Report.picked(f, "teacher").isEmpty() || Entities.TopLevelEntities.SchedulesRegistry.teachers(s.teacher()).stream().anyMatch(t -> Report.allows(f, "teacher", t))) && shows(f, s.kind()))
			   .filter(s -> Report.picked(f, "level").isEmpty() || s.levels().stream().anyMatch(l -> Report.allows(f, "level", l)))
			   .sorted(Comparator.comparing(Slot::date).thenComparing(Slot::start, Comparator.nullsFirst(Comparator.naturalOrder()))).toList();

	}

	/** Picking Classes includes one-off classes too (as before they had a kind of their own), so saved presets read the same. */
	private static boolean shows ( Map<String, String> f, String kind ) {

		return Report.allows(f, "show", kind) || ONE_OFF.equals(kind) && !Report.picked(f, "show").isEmpty() && Report.allows(f, "show", CLASSES);

	}

	private static List<Slot> on ( LocalDate date ) {

		List<Slot> slots = new ArrayList<>();
		try {
			SchedulesRegistry classes = EntityMapper.get(SchedulesRegistry.class);
			for ( Map<Core.Utilities.EntityField, String> c : classes.getClassesOn(date) ) slots.add(classSlot(date, c, blank(c.get(CHANGE_NOTE))));
			for ( Map<Core.Utilities.EntityField, String> c : classes.getCancelledOn(date) ) slots.add(classSlot(date, c, CANCELLED));
			BookingsRegistry bookings = EntityMapper.get(BookingsRegistry.class);
			for ( String id : bookings.withStatus(APPROVED) )
				if ( bookings.date(id).equals(date) )
					slots.add(new Slot(date, bookings.start(id), bookings.end(id), EntityMapper.get(StudentsRegistryEntity.class).getDisplay(bookings.getFieldValue(id, STUDENT)),
						   BOOKINGS, blank(bookings.getFieldValue(id, LOCATION)), "", List.of(), "", id));
			Entities.TopLevelEntities.AuditionsRegistry auditions = EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class);
			for ( String id : auditions.getOrderedIDs() )
				if ( auditions.date(id).equals(date) ) slots.add(new Slot(date, null, null, auditions.name(id), AUDITIONS, "", "", List.of(), "", id));
		} catch ( Exception e ) {
			AppError.log(e); // a day that can't be read prints empty rather than stopping the schedule
		}
		return slots;

	}

	/** Every production's rehearsals and performances, past ones too (so earlier months show them). */
	private static List<Slot> productionSlots () {

		List<Slot> slots = new ArrayList<>();
		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		for ( String production : productions.getAllProductions() )
			productions.read(production, p -> {
				for ( String line : p.getRehearsalLines() ) {
					String[] r = line.split(", "); // name, date, start, end, studio, teacher, roles
					slots.add(new Slot(LocalDate.parse(r[1]), Chronos.getStandardizedTime(r[2]), Chronos.getStandardizedTime(r[3]), r[0], REHEARSALS, blank(r[4]),
						   r.length > 5 ? blank(r[5]) : "", List.of(), "", production));
				}
				for ( Map<String, String> show : p.getPerformancesRegistry().getDataMap().values() ) {
					String day = show.get(Core.Utilities.DataConstants.DATE.getName());
					if ( day != null ) slots.add(new Slot(LocalDate.parse(day), Chronos.getStandardizedTimeOrNull(show.get(START_TIME.getName())), null,
						   production + ": " + show.get(Core.Databases.ListRegistry.ENTRY_NAME.getName()), PERFORMANCES, "", "", List.of(), "", production));
				}
				return null;
			}, null);
		return slots;

	}

	private static Slot classSlot ( LocalDate date, Map<Core.Utilities.EntityField, String> c, String note ) throws Core.Utilities.AppWarning {

		String levels = c.get(LEVEL) == null ? "" : c.get(LEVEL);
		boolean once = "one-off".equals(note);
		return new Slot(date, Chronos.getStandardizedTime(c.get(START_TIME)), Chronos.getStandardizedTime(c.get(END_TIME)), c.get(NAME), once ? ONE_OFF : CLASSES,
			   blank(c.get(LOCATION)), blank(c.get(TEACHER)), Arrays.stream(levels.split("\\|")).filter(l -> !l.isBlank()).toList(), once ? "" : note, c.get(NAME));

	}

	private static String blank ( String value ) { return value == null || "-1".equals(value) ? "" : value; }

	private static String view ( Map<String, String> f ) { return Report.picked(f, "view").isEmpty() ? WEEK : Report.picked(f, "view").getFirst(); }

	private static LocalDate picked ( Map<String, String> f ) {

		try {
			String value = f.get("date");
			return value == null || value.isBlank() ? Core.Utilities.Chronos.today() : Chronos.getStandardizedDate(value);
		} catch ( Exception e ) {
			return Core.Utilities.Chronos.today();
		}

	}

	private static LocalDate monday ( LocalDate date ) { return date.minusDays(date.getDayOfWeek().getValue() - 1); }

	/** First and last day the view covers. */
	private static LocalDate[] dates ( Map<String, String> f ) {

		LocalDate date = picked(f);
		return switch ( view(f) ) {
			case MONTH -> new LocalDate[]{ date.withDayOfMonth(1), date.withDayOfMonth(date.lengthOfMonth()) };
			case DAY -> new LocalDate[]{ date, date };
			default -> new LocalDate[]{ monday(date), monday(date).plusDays(6) };
		};

	}

	/** "Week of 11/23/2026", "November 2026" or "Friday, 11/27/2026", under the title. */
	public static String span ( Map<String, String> f, boolean es ) {

		LocalDate date = picked(f);
		Locale locale = es ? Locale.forLanguageTag("es") : Locale.ENGLISH;
		return switch ( view(f) ) {
			case MONTH -> capital(date.getMonth().getDisplayName(TextStyle.FULL, locale)) + " " + date.getYear();
			case DAY -> capital(date.getDayOfWeek().getDisplayName(TextStyle.FULL, locale)) + ", " + date.format(DATE);
			default -> (es ? "Semana del " : "Week of ") + monday(date).format(DATE);
		};

	}

	private static String capital ( String word ) { return word.substring(0, 1).toUpperCase() + word.substring(1); }

	// ---- drawing ----

	public static void draw ( PdfReport.Canvas canvas, List<Slot> slots, Map<String, String> f ) throws DocumentException {

		switch ( view(f) ) {
			case MONTH -> month(canvas, slots, picked(f));
			case DAY -> day(canvas, slots, f);
			default -> week(canvas, slots, monday(picked(f)));
		}
		legend(canvas, slots, DAY.equals(view(f)) ? 40 : 0);

	}

	/** Seven columns, a day each, every slot as a small colored card in time order. */
	private static void week ( PdfReport.Canvas canvas, List<Slot> slots, LocalDate monday ) throws DocumentException {

		PdfPTable grid = days(canvas);
		grid.setSplitLate(false); // a very busy day runs onto the next page instead of being cut off
		float height = canvas.y() - canvas.document().bottom() - 52;
		for ( int i = 0; i < 7; i++ ) {
			LocalDate day = monday.plusDays(i);
			grid.addCell(dayHeading(canvas, dayName(day, canvas.spanish) + " " + day.format(SHORT), true));
		}
		for ( int i = 0; i < 7; i++ ) {
			LocalDate day = monday.plusDays(i);
			PdfPCell cell = frame(new PdfPCell());
			cell.setMinimumHeight(height);
			List<Slot> today = slots.stream().filter(s -> s.date().equals(day)).toList();
			if ( today.isEmpty() ) cell.addElement(new Paragraph("—", canvas.font(canvas.face, 8, RULE)));
			for ( Slot s : today ) cell.addElement(card(canvas, s));
			grid.addCell(cell);
		}
		canvas.document().add(grid);

	}

	/** The month's weeks stacked, each day listing its slots as "• 5:00p Ballet II"; a full day ends in "+3 more". */
	private static void month ( PdfReport.Canvas canvas, List<Slot> slots, LocalDate date ) throws DocumentException {

		LocalDate first = monday(date.withDayOfMonth(1)), last = monday(date.withDayOfMonth(date.lengthOfMonth())).plusDays(6);
		int weeks = (int) (java.time.temporal.ChronoUnit.DAYS.between(first, last) + 1) / 7;
		PdfPTable grid = days(canvas);
		for ( int i = 0; i < 7; i++ ) grid.addCell(dayHeading(canvas, dayName(first.plusDays(i), canvas.spanish), false));
		float height = (canvas.y() - canvas.document().bottom() - 52) / weeks;
		int fits = Math.max(1, (int) ((height - 16) / 8.5f));
		for ( LocalDate day = first; !day.isAfter(last); day = day.plusDays(1) ) {
			LocalDate d = day;
			boolean inMonth = day.getMonth() == date.getMonth();
			PdfPCell cell = frame(new PdfPCell());
			cell.setFixedHeight(height);
			Paragraph number = new Paragraph(String.valueOf(day.getDayOfMonth()), canvas.font(canvas.bold, 8, inMonth ? INK : RULE));
			number.setAlignment(Element.ALIGN_RIGHT);
			cell.addElement(number);
			List<Slot> today = inMonth ? slots.stream().filter(s -> s.date().equals(d)).toList() : List.of();
			int shown = today.size() > fits ? fits - 1 : today.size();
			for ( Slot s : today.subList(0, shown) ) {
				Paragraph line = new Paragraph();
				line.setLeading(8.5f);
				line.add(new Chunk("• ", canvas.font(canvas.bold, 9, color(canvas, s))));
				line.add(new Chunk(shortTime(s.start(), canvas.spanish) + " ", canvas.font(canvas.bold, 6.5f, INK)));
				line.add(new Chunk(s.name(), canvas.font(canvas.face, 6.5f, s.cancelled() ? SOFT : INK)));
				if ( !s.note().isBlank() ) line.add(new Chunk(" (" + note(s, canvas.spanish) + ")", canvas.font(canvas.italic, 6.5f, SOFT)));
				cell.addElement(line);
			}
			if ( shown < today.size() )
				cell.addElement(new Paragraph("+" + (today.size() - shown) + (canvas.spanish ? " más" : " more"), canvas.font(canvas.italic, 6.5f, SOFT)));
			grid.addCell(cell);
		}
		canvas.document().add(grid);

	}

	/** A column per studio and the hours down the side; each slot is a block from its start to its end. */
	private static void day ( PdfReport.Canvas canvas, List<Slot> slots, Map<String, String> f ) throws DocumentException {

		List<Slot> elsewhere = slots.stream().filter(s -> s.allDay() || s.studio().isBlank()).toList(); // auditions, performances: not in a studio's column
		slots = slots.stream().filter(s -> !elsewhere.contains(s)).toList();
		if ( !elsewhere.isEmpty() ) {
			Paragraph also = new Paragraph();
			for ( Slot s : elsewhere ) {
				also.add(new Chunk("• ", canvas.font(canvas.bold, 10, color(canvas, s))));
				also.add(new Chunk((s.allDay() ? (canvas.spanish ? "Todo el día" : "All day") : span(s)) + "  ", canvas.font(canvas.bold, 9, INK)));
				also.add(new Chunk(s.name() + "    ", canvas.font(canvas.face, 9, INK)));
			}
			canvas.document().add(also);
		}
		List<String> rooms = rooms(f);
		for ( Slot s : slots ) if ( !rooms.contains(s.studio()) ) rooms.add(s.studio()); // something booked in a studio since removed
		if ( rooms.isEmpty() ) {
			canvas.document().add(new Paragraph(canvas.spanish ? "No hay estudios todavía." : "No studios yet.", canvas.font(canvas.italic, 10, SOFT)));
			return;
		}

		int firstHour = slots.stream().mapToInt(s -> s.start().getHour()).min().orElse(15);
		int lastHour = slots.stream().mapToInt(s -> s.drawnEnd().getHour() + (s.drawnEnd().getMinute() > 0 ? 1 : 0)).max().orElse(21);
		if ( lastHour - firstHour < 4 ) lastHour = Math.min(24, firstHour + 4);

		PdfContentByte cb = canvas.content();
		float left = canvas.document().left(), right = canvas.document().right(), axis = 40, headingHeight = 22;
		float top = canvas.y() - 12, bottom = canvas.document().bottom() + 22, gridTop = top - headingHeight;
		float column = (right - left - axis) / rooms.size(), hour = (gridTop - bottom) / (lastHour - firstHour);

		for ( int i = 0; i < rooms.size(); i++ )
			ColumnText.showTextAligned(cb, Element.ALIGN_CENTER, new Phrase(rooms.get(i), canvas.font(canvas.bold, 10, INK)), left + axis + column * (i + 0.5f), top - 15, 0);
		for ( int h = firstHour; h <= lastHour; h++ ) {
			float y = gridTop - (h - firstHour) * hour;
			line(cb, left + axis, y, right, y, RULE, 0.5f);
			if ( h < lastHour ) {
				String label = (h % 12 == 0 ? 12 : h % 12) + (h < 12 ? " AM" : " PM");
				ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT, new Phrase(label, canvas.font(canvas.face, 7.5f, SOFT)), left + axis - 5, y - 9, 0);
			}
		}
		for ( int i = 0; i <= rooms.size(); i++ ) line(cb, left + axis + column * i, gridTop, left + axis + column * i, bottom, RULE, 0.5f);
		line(cb, left + axis, gridTop, right, gridTop, canvas.accent(), 1.2f);

		// shortcut: two slots in one studio at the same time would draw on top of each other; the conflict checker refuses those when they're made
		for ( Slot s : slots ) {
			if ( s.cancelled() ) continue; // its replacement may be in that very spot
			float x = left + axis + column * rooms.indexOf(s.studio()) + 2, width = column - 4;
			float y1 = gridTop - minutes(s.start(), firstHour) / 60f * hour, y2 = gridTop - minutes(s.drawnEnd(), firstHour) / 60f * hour;
			Color color = color(canvas, s);
			cb.setColorFill(PdfReport.blend(color, Color.WHITE, 0.86));
			cb.rectangle(x, y2 + 1, width, y1 - y2 - 2);
			cb.fill();
			cb.setColorFill(color);
			cb.rectangle(x, y2 + 1, 3, y1 - y2 - 2);
			cb.fill();
			ColumnText text = new ColumnText(cb);
			text.setSimpleColumn(x + 7, y2 + 2, x + width - 3, y1 - 3);
			text.setLeading(9.5f);
			Phrase words = new Phrase();
			words.add(new Chunk(s.name() + "\n", canvas.font(canvas.bold, 8.5f, INK)));
			words.add(new Chunk(span(s) + "\n", canvas.font(canvas.face, 7.5f, INK)));
			if ( !s.levels().isEmpty() ) words.add(new Chunk(String.join(", ", s.levels()) + "\n", canvas.font(canvas.face, 7.5f, SOFT)));
			if ( !s.teacher().isBlank() ) words.add(new Chunk(Entities.TopLevelEntities.SchedulesRegistry.showTeachers(s.teacher()) + "\n", canvas.font(canvas.face, 7.5f, SOFT)));
			if ( !s.note().isBlank() ) words.add(new Chunk(note(s, canvas.spanish), canvas.font(canvas.italic, 7.5f, INK)));
			text.addText(words);
			text.go(); // whatever doesn't fit a short block is left off rather than spilling over the next one
		}

	}

	private static float minutes ( LocalTime time, int firstHour ) { return (time.getHour() - firstHour) * 60 + time.getMinute(); }

	// ---- shared pieces ----

	private static PdfPTable days ( PdfReport.Canvas canvas ) {

		PdfPTable grid = new PdfPTable(7);
		grid.setWidthPercentage(100);
		grid.setSpacingBefore(12);
		grid.setHeaderRows(1);
		return grid;

	}

	private static PdfPCell dayHeading ( PdfReport.Canvas canvas, String text, boolean left ) {

		PdfPCell cell = new PdfPCell(new Phrase(text, canvas.font(canvas.bold, 9, INK)));
		cell.setHorizontalAlignment(left ? Element.ALIGN_LEFT : Element.ALIGN_CENTER);
		cell.setPadding(6);
		cell.setBorder(Rectangle.BOTTOM);
		cell.setBorderColorBottom(PdfReport.BAND.equals(canvas.style) ? PdfReport.blend(canvas.accent(), Color.WHITE, 0.85) : INK);
		cell.setBorderWidthBottom(1f);
		if ( PdfReport.BAND.equals(canvas.style) ) cell.setBackgroundColor(PdfReport.blend(canvas.accent(), Color.WHITE, 0.85));
		return cell;

	}

	private static PdfPCell frame ( PdfPCell cell ) {

		cell.setBorder(Rectangle.LEFT | Rectangle.RIGHT | Rectangle.BOTTOM);
		cell.setBorderColor(RULE);
		cell.setBorderWidth(0.5f);
		cell.setPadding(3);
		return cell;

	}

	/** A slot in the week view: a tinted card with a colored edge, its time, name, then studio, teacher and levels. */
	private static PdfPTable card ( PdfReport.Canvas canvas, Slot s ) {

		Phrase words = new Phrase();
		words.add(new Chunk(span(s) + "\n", canvas.font(canvas.bold, 7, SOFT)));
		words.add(new Chunk(s.name() + "\n", canvas.font(canvas.bold, 8, INK)));
		List<String> details = new ArrayList<>(List.of(s.studio()));
		if ( !s.teacher().isBlank() ) details.add(Entities.TopLevelEntities.SchedulesRegistry.showTeachers(s.teacher()));
		if ( !s.levels().isEmpty() ) details.add(String.join(", ", s.levels()));
		words.add(new Chunk(String.join(" · ", details.stream().filter(d -> !d.isBlank()).toList()), canvas.font(canvas.face, 6.5f, SOFT)));
		if ( !s.note().isBlank() ) words.add(new Chunk("\n" + note(s, canvas.spanish), canvas.font(canvas.italic, 7, s.cancelled() ? RED : INK)));
		PdfPCell cell = new PdfPCell(words);
		cell.setLeading(0, 1.15f);
		cell.setBorder(Rectangle.LEFT);
		cell.setBorderColorLeft(color(canvas, s));
		cell.setBorderWidthLeft(2.5f);
		cell.setBackgroundColor(PdfReport.blend(color(canvas, s), Color.WHITE, 0.88));
		cell.setPadding(3);
		cell.setPaddingLeft(5);
		PdfPTable card = new PdfPTable(1);
		card.setWidthPercentage(100);
		card.setSpacingAfter(3);
		card.addCell(cell);
		return card;

	}

	/** Small swatches at the foot of the page for the kinds that appear. */
	private static void legend ( PdfReport.Canvas canvas, List<Slot> slots, float indent ) {

		PdfContentByte cb = canvas.content();
		float x = canvas.document().left() + indent, y = canvas.document().bottom() + 4;
		String[] spanish = KINDS_ES;
		for ( int i = 0; i < KINDS.length; i++ ) {
			String kind = KINDS[i];
			if ( slots.stream().noneMatch(s -> s.kind().equals(kind)) ) continue;
			cb.setColorFill(color(canvas, kind));
			cb.rectangle(x, y, 8, 8);
			cb.fill();
			String label = canvas.spanish ? spanish[i] : kind;
			ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new Phrase(label, canvas.font(canvas.face, 8, SOFT)), x + 12, y + 1, 0);
			x += 24 + canvas.font(canvas.face, 8, SOFT).getBaseFont().getWidthPoint(label, 8);
		}

	}

	private static Color color ( PdfReport.Canvas canvas, Slot slot ) { return color(canvas, slot.kind()); }

	private static Color color ( PdfReport.Canvas canvas, String kind ) {

		return switch ( kind ) {
			case REHEARSALS -> AMBER;
			case BOOKINGS -> SLATE;
			case ONE_OFF -> TEAL;
			case PERFORMANCES -> PLUM;
			case AUDITIONS -> GREEN;
			case FITTINGS -> ROSE;
			case LESSONS -> BLUE;
			default -> canvas.accent();
		};

	}

	private static void line ( PdfContentByte cb, float x1, float y1, float x2, float y2, Color color, float width ) {

		cb.setColorStroke(color);
		cb.setLineWidth(width);
		cb.moveTo(x1, y1);
		cb.lineTo(x2, y2);
		cb.stroke();

	}

	private static String dayName ( LocalDate day, boolean es ) {

		return capital(day.getDayOfWeek().getDisplayName(TextStyle.SHORT, es ? Locale.forLanguageTag("es") : Locale.ENGLISH).replace(".", ""));

	}

	/** The change marker in the preset's language. */
	private static String note ( Slot s, boolean es ) {

		if ( !es ) return s.note();
		return s.cancelled() ? "Cancelada" : s.note().replace("moved from", "antes a las").replace("sub:", "suplente:").replace("one-off", "clase única").replaceAll("(^|, )in ", "$1en ");

	}

	/** "5:00 PM – 6:30 PM", "7:00 PM" (no end known) or "All day". */
	public static String span ( Slot s ) {

		if ( s.allDay() ) return "All day";
		return s.start().format(SchedulesRegistry.DISPLAY_TIME) + (s.end() == null ? "" : " – " + s.end().format(SchedulesRegistry.DISPLAY_TIME));

	}

	/** "5:00p" and "9:30a", short enough for a month cell; blank all day. */
	public static String shortTime ( LocalTime time, boolean es ) {

		if ( time == null ) return es ? "Todo el día" : "All day";
		return (time.getHour() % 12 == 0 ? 12 : time.getHour() % 12) + ":" + String.format("%02d", time.getMinute()) + (time.getHour() < 12 ? "a" : "p");

	}

	/** The kind's color for the web's calendars, as #rrggbb (classes use the studio's report color). */
	public static String webColor ( String kind ) {

		Color c = switch ( kind ) {
			case REHEARSALS -> AMBER;
			case BOOKINGS -> SLATE;
			case ONE_OFF -> TEAL;
			case PERFORMANCES -> PLUM;
			case AUDITIONS -> GREEN;
			case FITTINGS -> ROSE;
			case LESSONS -> BLUE;
			default -> null;
		};
		return c == null ? null : String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());

	}

}
