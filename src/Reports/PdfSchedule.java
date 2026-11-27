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
 * column per studio, hours running down, each class a block as tall as it is long). Classes, rehearsals and approved
 * studio bookings each get their own color, explained at the bottom of the page.
 */
public final class PdfSchedule {

	private PdfSchedule () { }

	public static final String WEEK = "Week", MONTH = "Month", DAY = "Day";
	public static final String CLASSES = "Classes", REHEARSALS = "Rehearsals", BOOKINGS = "Studio bookings";
	public static final String[] KINDS = { CLASSES, REHEARSALS, BOOKINGS };

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy"), SHORT = DateTimeFormatter.ofPattern("MM/dd");
	private static final Color INK = new Color(0x1F, 0x22, 0x30), SOFT = new Color(0x6B, 0x70, 0x80), RULE = new Color(0xDD, 0xDF, 0xE4),
		   AMBER = new Color(0xB7, 0x79, 0x1F), SLATE = new Color(0x6B, 0x70, 0x80), RED = new Color(0xB4, 0x23, 0x18);

	/** One thing on the schedule; kind is CLASSES, REHEARSALS or BOOKINGS; note marks a one-time change ("sub: John Doe", "Cancelled"). */
	public record Slot( LocalDate date, LocalTime start, LocalTime end, String name, String kind, String studio, String teacher, List<String> levels, String note ) {

		boolean cancelled () { return CANCELLED.equals(note); }

	}

	private static final String CANCELLED = "Cancelled";

	// ---- what's on ----

	/** Everything in the view's dates that passes the filters, by date and start time. */
	public static List<Slot> slots ( Map<String, String> f ) {

		LocalDate[] dates = dates(f);
		List<Slot> all = new ArrayList<>();
		for ( LocalDate d = dates[0]; !d.isAfter(dates[1]); d = d.plusDays(1) ) all.addAll(on(d));
		return all.stream()
			   .filter(s -> Report.allows(f, "room", s.studio()) && Report.allows(f, "teacher", s.teacher()) && Report.allows(f, "show", s.kind()))
			   .filter(s -> Report.picked(f, "level").isEmpty() || s.levels().stream().anyMatch(l -> Report.allows(f, "level", l)))
			   .sorted(Comparator.comparing(Slot::date).thenComparing(Slot::start)).toList();

	}

	private static List<Slot> on ( LocalDate date ) {

		List<Slot> slots = new ArrayList<>();
		try {
			SchedulesRegistry classes = EntityMapper.get(SchedulesRegistry.class);
			for ( Map<Core.Utilities.EntityField, String> c : classes.getClassesOn(date) ) slots.add(classSlot(date, c, blank(c.get(CHANGE_NOTE))));
			for ( Map<Core.Utilities.EntityField, String> c : classes.getCancelledOn(date) ) slots.add(classSlot(date, c, CANCELLED));
			for ( String line : EntityMapper.get(ProductionsRegistryEntity.class).getRehearsalsOn(date.toString()) ) {
				String[] r = line.split(", "); // name, date, start, end, studio, teacher, roles
				slots.add(new Slot(date, Chronos.getStandardizedTime(r[2]), Chronos.getStandardizedTime(r[3]), r[0], REHEARSALS, blank(r[4]), r.length > 5 ? blank(r[5]) : "", List.of(), ""));
			}
			BookingsRegistry bookings = EntityMapper.get(BookingsRegistry.class);
			for ( String id : bookings.withStatus(APPROVED) )
				if ( bookings.date(id).equals(date) )
					slots.add(new Slot(date, bookings.start(id), bookings.end(id), EntityMapper.get(StudentsRegistryEntity.class).getDisplay(bookings.getFieldValue(id, STUDENT)),
						   BOOKINGS, blank(bookings.getFieldValue(id, LOCATION)), "", List.of(), ""));
		} catch ( Exception e ) {
			AppError.log(e); // a day that can't be read prints empty rather than stopping the schedule
		}
		return slots;

	}

	private static Slot classSlot ( LocalDate date, Map<Core.Utilities.EntityField, String> c, String note ) throws Core.Utilities.AppWarning {

		String levels = c.get(LEVEL) == null ? "" : c.get(LEVEL);
		return new Slot(date, Chronos.getStandardizedTime(c.get(START_TIME)), Chronos.getStandardizedTime(c.get(END_TIME)), c.get(NAME), CLASSES,
			   blank(c.get(LOCATION)), blank(c.get(TEACHER)), Arrays.stream(levels.split("\\|")).filter(l -> !l.isBlank()).toList(), note);

	}

	private static String blank ( String value ) { return value == null || "-1".equals(value) ? "" : value; }

	private static String view ( Map<String, String> f ) { return Report.picked(f, "view").isEmpty() ? WEEK : Report.picked(f, "view").getFirst(); }

	private static LocalDate picked ( Map<String, String> f ) {

		try {
			String value = f.get("date");
			return value == null || value.isBlank() ? LocalDate.now() : Chronos.getStandardizedDate(value);
		} catch ( Exception e ) {
			return LocalDate.now();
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
				line.add(new Chunk(shortTime(s.start()) + " ", canvas.font(canvas.bold, 6.5f, INK)));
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

		List<String> rooms = new ArrayList<>(Report.picked(f, "room").isEmpty() ? EntityMapper.get(StudiosRegistry.class).getAllStudioNames() : Report.picked(f, "room"));
		for ( Slot s : slots ) if ( !rooms.contains(s.studio()) ) rooms.add(s.studio()); // something booked in a studio since removed
		if ( rooms.isEmpty() ) {
			canvas.document().add(new Paragraph(canvas.spanish ? "No hay estudios todavía." : "No studios yet.", canvas.font(canvas.italic, 10, SOFT)));
			return;
		}

		int firstHour = slots.stream().mapToInt(s -> s.start().getHour()).min().orElse(15);
		int lastHour = slots.stream().mapToInt(s -> s.end().getHour() + (s.end().getMinute() > 0 ? 1 : 0)).max().orElse(21);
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
			float y1 = gridTop - minutes(s.start(), firstHour) / 60f * hour, y2 = gridTop - minutes(s.end(), firstHour) / 60f * hour;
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
			if ( !s.teacher().isBlank() ) words.add(new Chunk(s.teacher() + "\n", canvas.font(canvas.face, 7.5f, SOFT)));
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
		if ( !s.teacher().isBlank() ) details.add(s.teacher());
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
		String[] spanish = { "Clases", "Ensayos", "Reservas de estudio" };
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

	private static String span ( Slot s ) { return s.start().format(SchedulesRegistry.DISPLAY_TIME) + " – " + s.end().format(SchedulesRegistry.DISPLAY_TIME); }

	/** "5:00p" and "9:30a", short enough for a month cell. */
	private static String shortTime ( LocalTime time ) {

		return (time.getHour() % 12 == 0 ? 12 : time.getHour() % 12) + ":" + String.format("%02d", time.getMinute()) + (time.getHour() < 12 ? "a" : "p");

	}

}
