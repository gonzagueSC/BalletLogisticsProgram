package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.StudiosRegistry;
import Reports.PdfSchedule;
import Reports.Report;
import io.javalin.http.Context;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * The on-screen schedule calendars, laid out like the printed schedule (PdfSchedule): a month of weeks, a week of days,
 * or a day of studios with the hours down the side. Each view links in (month → week → day) and out (day → week →
 * month), keeping the filters; the same choices print the same calendar (/print/schedule).
 */
public final class ScheduleCalendar {

	private ScheduleCalendar () { }

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM/dd/yyyy"), SHORT = DateTimeFormatter.ofPattern("MM/dd");
	static final List<String> FILTERS = List.of("view", "date", "campus", "room", "level", "teacher", "show", "fittings");

	/** The calendar's choices from the address: view, date, studio (room), level, teacher, and the kinds shown (show, any number). */
	static Map<String, String> choices ( Context ctx ) {

		Map<String, String> f = new LinkedHashMap<>();
		String view = ctx.queryParam("view");
		f.put("view", PdfSchedule.MONTH.equals(view) || PdfSchedule.DAY.equals(view) ? view : PdfSchedule.WEEK);
		f.put("date", StudentPages.date(ctx.queryParam("date"), Core.Utilities.Chronos.today()).format(DAY));
		for ( String key : List.of("campus", "room", "level", "teacher") ) {
			String value = ctx.queryParam(key);
			if ( value != null && !value.isBlank() && value.length() <= 100 ) f.put(key, value.strip());
		}
		List<String> kinds = ctx.queryParams("show").stream().filter(List.of(PdfSchedule.KINDS)::contains).toList();
		if ( !kinds.isEmpty() ) f.put("show", String.join("\n", kinds));
		List<String> fittings = ctx.queryParams("fittings").stream().filter(p -> p.length() <= 200).limit(50).toList();
		if ( !fittings.isEmpty() ) f.put("fittings", String.join("\n", fittings));
		return f;

	}

	/** The address of base with these choices, some replaced. */
	static String link ( String base, Map<String, String> f, String... replace ) {

		Map<String, String> q = new LinkedHashMap<>(f);
		for ( int i = 0; i + 1 < replace.length; i += 2 ) q.put(replace[i], replace[i + 1]);
		StringBuilder url = new StringBuilder(base);
		char join = base.contains("?") ? '&' : '?';
		for ( var e : q.entrySet() )
			for ( String value : List.of("show", "fittings").contains(e.getKey()) ? Report.picked(q, e.getKey()) : List.of(e.getValue()) ) {
				url.append(join).append(e.getKey()).append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8));
				join = '&';
			}
		return url.toString();

	}

	/** The CSS name of a kind: classes, one-off, rehearsals, bookings, performances, auditions. */
	public static String css ( String kind ) {

		return switch ( kind ) {
			case PdfSchedule.ONE_OFF -> "one-off";
			case PdfSchedule.REHEARSALS -> "rehearsals";
			case PdfSchedule.BOOKINGS -> "bookings";
			case PdfSchedule.PERFORMANCES -> "performances";
			case PdfSchedule.AUDITIONS -> "auditions";
			case PdfSchedule.FITTINGS -> "fittings";
			case PdfSchedule.LESSONS -> "lessons";
			default -> "classes";
		};

	}

	/** A kind's name for screen readers, from its CSS name (the colors carry it for sighted people). */
	public static String label ( String css ) {

		return switch ( css ) {
			case "one-off" -> "One-off class";
			case "rehearsals" -> "Rehearsal";
			case "bookings" -> "Studio booking";
			case "performances" -> "Performance";
			case "auditions" -> "Audition";
			case "fittings" -> "Costume fitting";
			case "lessons" -> "Private lesson";
			default -> "Class";
		};

	}

	/** The calendar for these choices and slots; href gives what a slot opens (null: details only). */
	static View.Calendar build ( String base, Map<String, String> f, List<PdfSchedule.Slot> slots, Function<PdfSchedule.Slot, String> href ) {

		String view = f.get("view");
		LocalDate date = LocalDate.parse(f.get("date"), DAY), today = Core.Utilities.Chronos.today();
		List<View.Action> zoom = List.of(View.Action.link("Month", link(base, f, "view", PdfSchedule.MONTH)), View.Action.link("Week", link(base, f, "view", PdfSchedule.WEEK)),
			   View.Action.link("Day", link(base, f, "view", PdfSchedule.DAY)), View.Action.link("Today", link(base, f, "date", today.format(DAY))));
		List<String> legend = slots.stream().map(PdfSchedule.Slot::kind).distinct().toList();
		return switch ( view ) {
			case PdfSchedule.MONTH -> {
				LocalDate first = monday(date.withDayOfMonth(1)), last = monday(date.withDayOfMonth(date.lengthOfMonth())).plusDays(6);
				List<View.Day> days = new ArrayList<>();
				for ( LocalDate d = first; !d.isAfter(last); d = d.plusDays(1) ) {
					boolean other = d.getMonth() != date.getMonth(), monday = d.getDayOfWeek().getValue() == 1;
					days.add(new View.Day(String.valueOf(d.getDayOfMonth()), link(base, f, "view", PdfSchedule.DAY, "date", d.format(DAY)),
						   monday ? "Week of " + d.format(SHORT) : null, monday ? link(base, f, "view", PdfSchedule.WEEK, "date", d.format(DAY)) : null, other, d.equals(today),
						   other ? List.of() : items(slots, d, href, true)));
				}
				yield new View.Calendar(view, date.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + date.getYear(),
					   View.Action.link("‹ " + date.minusMonths(1).getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH), link(base, f, "date", date.minusMonths(1).withDayOfMonth(1).format(DAY))),
					   View.Action.link(date.plusMonths(1).getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " ›", link(base, f, "date", date.plusMonths(1).withDayOfMonth(1).format(DAY))),
					   zoom, days, List.of(), 0, 0, List.of(), legend);
			}
			case PdfSchedule.DAY -> {
				List<PdfSchedule.Slot> today_ = slots.stream().filter(s -> s.date().equals(date)).toList();
				List<PdfSchedule.Slot> elsewhere = today_.stream().filter(s -> s.allDay() || s.studio().isBlank()).toList();
				List<PdfSchedule.Slot> placed = today_.stream().filter(s -> !elsewhere.contains(s) && !s.cancelled()).toList();
				List<String> rooms = PdfSchedule.rooms(f);
				for ( PdfSchedule.Slot s : placed ) if ( !rooms.contains(s.studio()) ) rooms.add(s.studio());
				int firstHour = placed.stream().mapToInt(s -> s.start().getHour()).min().orElse(15);
				int lastHour = placed.stream().mapToInt(s -> s.drawnEnd().getHour() + (s.drawnEnd().getMinute() > 0 ? 1 : 0)).max().orElse(21);
				if ( lastHour - firstHour < 4 ) lastHour = Math.min(24, firstHour + 4);
				List<View.Item> blocks = new ArrayList<>();
				for ( PdfSchedule.Slot s : placed )
					blocks.add(item(s, href, false, rooms.indexOf(s.studio()), minutes(s.start(), firstHour), minutes(s.drawnEnd(), firstHour)));
				List<View.Item> others = new ArrayList<>();
				for ( PdfSchedule.Slot s : elsewhere ) others.add(item(s, href, false, -1, 0, 0));
				for ( PdfSchedule.Slot s : today_ ) if ( s.cancelled() && !elsewhere.contains(s) ) others.add(item(s, href, false, -1, 0, 0)); // cancelled: listed, not drawn
				View.Day day = new View.Day(date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ", " + date.format(DAY), null,
					   "Week of " + monday(date).format(SHORT), link(base, f, "view", PdfSchedule.WEEK), false, date.equals(today), blocks);
				yield new View.Calendar(view, day.label(), View.Action.link("‹ " + date.minusDays(1).format(SHORT), link(base, f, "date", date.minusDays(1).format(DAY))),
					   View.Action.link(date.plusDays(1).format(SHORT) + " ›", link(base, f, "date", date.plusDays(1).format(DAY))), zoom, List.of(day), rooms, firstHour, lastHour, others, legend);
			}
			default -> {
				LocalDate monday = monday(date);
				List<View.Day> days = new ArrayList<>();
				for ( int i = 0; i < 7; i++ ) {
					LocalDate d = monday.plusDays(i);
					days.add(new View.Day(d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.format(SHORT), link(base, f, "view", PdfSchedule.DAY, "date", d.format(DAY)),
						   null, null, false, d.equals(today), items(slots, d, href, false)));
				}
				yield new View.Calendar(PdfSchedule.WEEK, "Week of " + monday.format(DAY), View.Action.link("‹ " + monday.minusWeeks(1).format(SHORT), link(base, f, "date", monday.minusWeeks(1).format(DAY))),
					   View.Action.link(monday.plusWeeks(1).format(SHORT) + " ›", link(base, f, "date", monday.plusWeeks(1).format(DAY))), zoom, days, List.of(), 0, 0, List.of(), legend);
			}
		};

	}

	private static List<View.Item> items ( List<PdfSchedule.Slot> slots, LocalDate day, Function<PdfSchedule.Slot, String> href, boolean month ) {

		return slots.stream().filter(s -> s.date().equals(day)).map(s -> item(s, href, month, -1, 0, 0)).toList();

	}

	private static View.Item item ( PdfSchedule.Slot s, Function<PdfSchedule.Slot, String> href, boolean month, int room, int from, int to ) {

		List<String> detail = new ArrayList<>();
		for ( String d : List.of(s.studio(), Entities.TopLevelEntities.SchedulesRegistry.showTeachers(s.teacher()), String.join(", ", s.levels())) ) if ( !d.isBlank() ) detail.add(d);
		return new View.Item(month ? PdfSchedule.shortTime(s.start(), false) : PdfSchedule.span(s), s.name(), css(s.kind()), String.join(" · ", detail), s.note(), s.cancelled(),
			   href == null ? null : href.apply(s), room, from, to);

	}

	private static int minutes ( LocalTime time, int firstHour ) { return (time.getHour() - firstHour) * 60 + time.getMinute(); }

	private static LocalDate monday ( LocalDate date ) { return date.minusDays(date.getDayOfWeek().getValue() - 1); }

}
