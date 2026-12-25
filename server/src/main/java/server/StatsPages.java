package server;

import Core.Databases.EntityMapper;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Metrics over time. Every chart reads by week (its days), by month (its weeks) or by year (its months), stepping earlier
 * and later. The Stats page holds the studio-wide charts, each shown to the roles that may see what it counts: check-ins
 * and their busiest hours, compliance by level and late arrivals (Attendance), new students and trials (Students),
 * tuition charged, paid and owed (Finances), and tickets and masterclass sign-ups (Productions). A student's page and a
 * class's page carry their own attendance chart.
 */
final class StatsPages {

	private StatsPages () { }

	private static final int GRACE_MINUTES = 5; // a check-in this long after the class starts isn't late

	/** The time a chart covers: "week", "month" or "year", around the day at. */
	record Period( String by, LocalDate at ) {

		static Period of ( Context ctx ) {

			String asked = ctx.queryParam("by"), by = asked != null && List.of("week", "month", "year").contains(asked) ? asked : "month";
			LocalDate at;
			try {
				at = ctx.queryParam("at") == null ? Core.Utilities.Chronos.today() : LocalDate.parse(ctx.queryParam("at"));
			} catch ( RuntimeException e ) {
				at = Core.Utilities.Chronos.today();
			}
			if ( at.getYear() < 2000 || at.getYear() > 2100 ) at = Core.Utilities.Chronos.today();
			return new Period(by, at);

		}

		LocalDate start () {

			return switch ( by ) {
				case "year" -> at.withDayOfYear(1);
				case "week" -> at.with(DayOfWeek.MONDAY);
				default -> at.withDayOfMonth(1);
			};

		}

		LocalDate end () {

			return switch ( by ) {
				case "year" -> at.with(TemporalAdjusters.lastDayOfYear());
				case "week" -> at.with(DayOfWeek.SUNDAY);
				default -> at.with(TemporalAdjusters.lastDayOfMonth());
			};

		}

		/** The chart's columns: a year's months, a month's weeks (clipped to the month), or a week's days. */
		List<LocalDate[]> buckets () {

			List<LocalDate[]> list = new ArrayList<>();
			switch ( by ) {
				case "year" -> { for ( int m = 1; m <= 12; m++ ) { YearMonth ym = YearMonth.of(at.getYear(), m); list.add(new LocalDate[]{ ym.atDay(1), ym.atEndOfMonth() }); } }
				case "week" -> { for ( int d = 0; d < 7; d++ ) { LocalDate day = start().plusDays(d); list.add(new LocalDate[]{ day, day }); } }
				default -> {
					for ( LocalDate d = start(); !d.isAfter(end()); ) {
						LocalDate last = d.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
						if ( last.isAfter(end()) ) last = end();
						list.add(new LocalDate[]{ d, last });
						d = last.plusDays(1);
					}
				}
			}
			return list;

		}

		List<String> labels () {

			List<String> labels = new ArrayList<>();
			for ( LocalDate[] b : buckets() )
				labels.add(switch ( by ) {
					case "year" -> b[0].getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
					case "week" -> b[0].getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + b[0].getDayOfMonth();
					default -> b[0].getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + b[0].getDayOfMonth() + (b[0].equals(b[1]) ? "" : "–" + b[1].getDayOfMonth());
				});
			return labels;

		}

		String title () {

			return switch ( by ) {
				case "year" -> String.valueOf(at.getYear());
				case "week" -> "Week of " + start().format(StudentPages.DAY);
				default -> at.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + at.getYear();
			};

		}

		Period shift ( int step ) {

			return new Period(by, switch ( by ) {
				case "year" -> at.plusYears(step);
				case "week" -> at.plusWeeks(step);
				default -> at.plusMonths(step);
			});

		}

		String query () { return "by=" + by + "&at=" + at; }

		/** Which bucket a day falls in, or -1. */
		int index ( LocalDate day ) {

			List<LocalDate[]> b = buckets();
			for ( int i = 0; i < b.size(); i++ ) if ( !day.isBefore(b.get(i)[0]) && !day.isAfter(b.get(i)[1]) ) return i;
			return -1;

		}

	}

	/** By week / month / year, then earlier, now and later: links back to path with the period in its address. */
	static List<View.Action> switcher ( String path, Period p ) {

		List<View.Action> actions = new ArrayList<>();
		for ( String by : List.of("week", "month", "year") ) {
			View.Action a = View.Action.link("By " + by, path + "?by=" + by + "&at=" + p.at());
			actions.add(by.equals(p.by()) ? a.asMain() : a);
		}
		actions.add(View.Action.link("← Earlier", path + "?" + p.shift(-1).query()));
		actions.add(View.Action.link("This " + p.by(), path + "?by=" + p.by() + "&at=" + Core.Utilities.Chronos.today()));
		actions.add(View.Action.link("Later →", path + "?" + p.shift(1).query()));
		return actions;

	}

	static void register ( Web.Site site ) {

		site.get("/stats", StatsPages::page);

	}

	// ---- the Stats page ----

	private static void page ( Context ctx ) throws Exception {

		boolean attendance = Session.allows(PERM_ATTENDANCE), students = Session.allows(PERM_STUDENTS), money = Session.allows(PERM_FINANCES), shows = Session.allows(PERM_PRODUCTIONS);
		if ( !attendance && !students && !money && !shows && !Web.allowed(ctx, PERM_ATTENDANCE) ) return;
		Period p = Period.of(ctx);
		View view = new View("Stats", null);
		view.add(View.Block.note(p.title(), "Every chart below covers this period. Hover or tab to a column for its numbers; each chart has a table too.", switcher("/stats", p)));
		List<AttendanceRegistry.Visit> visits = attendance ? AttendanceRegistry.visits(p.start(), p.end(), null) : List.of();
		if ( attendance ) {
			view.add(checkIns(p, visits));
			view.add(busiest(p, visits));
			view.add(complianceByLevel(p, visits));
			missed(p, visits).forEach(view::add);
			view.add(late(p, visits));
		}
		PostgresStore store = Uploads.store();
		if ( students ) {
			view.add(growth(p));
			view.add(retention(p));
			if ( store != null ) view.add(funnel(store, p));
		}
		if ( Session.allows(PERM_SCHEDULES) && store != null ) {
			View.Block fill = fill(store);
			if ( fill != null ) view.add(fill);
		}
		if ( money ) tuition(p).forEach(view::add);
		if ( money && store != null ) {
			view.add(income(store, p));
			view.add(owedByAge(store));
		}
		if ( shows && Uploads.store() != null ) view.add(events(p));
		Web.render(ctx, view);

	}

	private static View.Block checkIns ( Period p, List<AttendanceRegistry.Visit> visits ) {

		List<Double> counts = Charts.zeros(p.buckets().size());
		for ( AttendanceRegistry.Visit v : visits ) { int i = p.index(v.date()); if ( i >= 0 ) counts.set(i, counts.get(i) + 1); }
		return View.Block.chart("Check-ins", null, List.of(new View.Fact("In all", String.valueOf(visits.size()))),
			   new View.Chart("bars", p.labels(), List.of(new View.Chart.Series("Check-ins", counts)), "count"), List.of());

	}

	/** Check-ins by weekday and hour over the period: when the studio is busiest. */
	private static View.Block busiest ( Period p, List<AttendanceRegistry.Visit> visits ) {

		int first = 24, last = -1;
		for ( AttendanceRegistry.Visit v : visits ) if ( v.in() != null ) { first = Math.min(first, v.in().getHour()); last = Math.max(last, v.in().getHour()); }
		if ( last < 0 ) { first = 9; last = 20; }
		List<String> hours = new ArrayList<>();
		for ( int h = first; h <= last; h++ ) hours.add(LocalTime.of(h, 0).format(DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)));
		List<View.Chart.Series> rows = new ArrayList<>();
		for ( DayOfWeek d : DayOfWeek.values() ) {
			List<Double> counts = Charts.zeros(hours.size());
			for ( AttendanceRegistry.Visit v : visits ) if ( v.in() != null && v.date().getDayOfWeek() == d ) counts.set(v.in().getHour() - first, counts.get(v.in().getHour() - first) + 1);
			rows.add(new View.Chart.Series(d.getDisplayName(TextStyle.FULL, Locale.ENGLISH), counts));
		}
		return View.Block.chart("Busiest days and hours", "Check-ins by the hour they happened. Darker is busier.", List.of(), new View.Chart("grid", hours, rows, "count"), List.of());

	}

	/** Each level's average compliance (classes taken against those its level requires) in each column. */
	private static View.Block complianceByLevel ( Period p, List<AttendanceRegistry.Visit> visits ) throws Exception {

		Map<String, String> levels = Rosters.activeLevels();
		Map<String, List<String>> byLevel = new LinkedHashMap<>();
		for ( String l : EntityMapper.get(LevelsRegistry.class).getAllLevelNames() ) byLevel.put(l, new ArrayList<>());
		levels.forEach(( student, level ) -> byLevel.computeIfAbsent(level, k -> new ArrayList<>()).add(student));
		List<View.Chart.Series> rows = new ArrayList<>();
		List<LocalDate[]> buckets = p.buckets();
		for ( var level : byLevel.entrySet() ) {
			if ( level.getValue().isEmpty() ) continue;
			List<Double> scores = Charts.zeros(buckets.size());
			for ( int i = 0; i < buckets.size(); i++ ) {
				double sum = 0;
				for ( String s : level.getValue() ) sum += AttendanceRegistry.getComplianceScoreOverRange(buckets.get(i)[0], buckets.get(i)[1], s, visits);
				scores.set(i, sum / level.getValue().size());
			}
			rows.add(new View.Chart.Series(level.getKey(), scores));
		}
		if ( rows.isEmpty() ) return View.Block.note("Compliance by level", "No active students yet.", List.of());
		return View.Block.chart("Compliance by level", "Classes taken against the classes each level requires, on average. Darker is closer to (or past) 100%.", List.of(),
			   new View.Chart("grid", p.labels(), rows, "percent"), List.of());

	}

	/**
	 * Classes missed (required by the level but not taken, week by week, leave and excused days left out), as a grid by
	 * level, and the students who missed the most this period, so staff can reach out.
	 */
	private static List<View.Block> missed ( Period p, List<AttendanceRegistry.Visit> visits ) throws Exception {

		Map<String, String> levels = Rosters.activeLevels();
		if ( levels.isEmpty() ) return List.of();
		List<LocalDate[]> buckets = p.buckets();
		Map<String, List<Double>> byLevel = new LinkedHashMap<>();
		for ( String l : EntityMapper.get(LevelsRegistry.class).getAllLevelNames() ) if ( levels.containsValue(l) ) byLevel.put(l, Charts.zeros(buckets.size()));
		Map<String, Double> perStudent = new LinkedHashMap<>();
		for ( var e : levels.entrySet() ) {
			List<Double> row = byLevel.computeIfAbsent(e.getValue(), k -> Charts.zeros(buckets.size()));
			double total = 0;
			for ( int i = 0; i < buckets.size(); i++ ) {
				double m = AttendanceRegistry.missedOverRange(buckets.get(i)[0], buckets.get(i)[1], e.getKey(), visits);
				row.set(i, row.get(i) + m);
				total += m;
			}
			perStudent.put(e.getKey(), total);
		}
		double all = perStudent.values().stream().mapToDouble(Double::doubleValue).sum();
		List<View.Chart.Series> rows = byLevel.entrySet().stream().map(e -> new View.Chart.Series(e.getKey(), e.getValue())).toList();
		var students = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class);
		List<View.Row> most = perStudent.entrySet().stream().filter(e -> Math.round(e.getValue()) > 0).sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(10)
			   .map(e -> new View.Row(List.of(View.Cell.link(students.getDisplay(e.getKey()), "/students/" + e.getKey()), View.Cell.of(levels.get(e.getKey())),
				   View.Cell.of(String.valueOf(Math.round(e.getValue())))), List.of())).toList();
		return List.of(View.Block.chart("Missed classes", "Classes each level required but its students didn't take, counted week by week. Medical leave and excused "
				   + "absences don't count, nor days still ahead. Darker is more missed.", List.of(new View.Fact("Missed in all", String.valueOf(Math.round(all)))),
				   new View.Chart("grid", p.labels(), rows, "count"), List.of()),
			   View.Block.table("Most missed this " + p.by(), new View.Table(List.of("Student", "Level", "Classes missed"), most, "Nobody missed a class this " + p.by() + "."), List.of()));

	}

	/** The share of class check-ins more than a few minutes after the class started. */
	private static View.Block late ( Period p, List<AttendanceRegistry.Visit> visits ) throws Exception {

		List<Double> late = Charts.zeros(p.buckets().size()), known = Charts.zeros(p.buckets().size());
		Map<LocalDate, Map<String, LocalTime>> starts = new HashMap<>();
		SchedulesRegistry schedules = EntityMapper.get(SchedulesRegistry.class);
		for ( AttendanceRegistry.Visit v : visits ) {
			if ( v.in() == null || AttendanceRegistry.OPEN_PRACTICE.equals(v.className()) ) continue;
			Map<String, LocalTime> day = starts.get(v.date());
			if ( day == null ) {
				day = new HashMap<>();
				for ( Map<EntityField, String> c : schedules.getClassesOn(v.date()) ) {
					try {
						day.put(c.get(NAME), Chronos.getStandardizedTime(c.get(START_TIME)));
					} catch ( Exception unreadable ) { /* a class with no readable start time can't make anyone late */ }
				}
				starts.put(v.date(), day);
			}
			LocalTime start = day.get(v.className());
			int i = p.index(v.date());
			if ( start == null || i < 0 ) continue;
			known.set(i, known.get(i) + 1);
			if ( v.marks().contains("Late") || v.in().isAfter(start.plusMinutes(GRACE_MINUTES)) ) late.set(i, late.get(i) + 1);
		}
		List<Double> share = new ArrayList<>();
		double allLate = 0, allKnown = 0;
		for ( int i = 0; i < late.size(); i++ ) {
			share.add(known.get(i) == 0 ? 0 : late.get(i) / known.get(i) * 100);
			allLate += late.get(i);
			allKnown += known.get(i);
		}
		return View.Block.chart("Late arrivals", "Check-ins more than " + GRACE_MINUTES + " minutes after the class started or marked late on roll call, as a share of check-ins to scheduled classes.",
			   List.of(new View.Fact("Late in this period", allKnown == 0 ? "No check-ins" : Math.round(allLate / allKnown * 100) + "%")), new View.Chart("line", p.labels(), List.of(new View.Chart.Series("Late", share)), "percent"), List.of());

	}

	/** New students each column, trial classes booked, and trials that became students. */
	private static View.Block growth ( Period p ) throws Exception {

		int n = p.buckets().size();
		List<Double> joined = Charts.zeros(n), trials = Charts.zeros(n), became = Charts.zeros(n);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		for ( String id : students.getOrderedIDs() ) {
			LocalDate day = Chronos.birthDate(students.getFieldValue(id, DATE_JOINED));
			int i = day == null ? -1 : p.index(day);
			if ( i >= 0 ) joined.set(i, joined.get(i) + 1);
		}
		PostgresStore store = Uploads.store();
		if ( store != null ) {
			for ( Object[] r : Sql.rows(store, "select created::date, class_date, outcome from trials where studio_id = {studio} and status = 'booked' and class_date between ? and ?",
				   java.sql.Date.valueOf(p.start().minusDays(366)), java.sql.Date.valueOf(p.end().plusDays(366))) ) {
				int booked = p.index(((java.sql.Date) r[0]).toLocalDate()), held = p.index(((java.sql.Date) r[1]).toLocalDate());
				if ( booked >= 0 ) trials.set(booked, trials.get(booked) + 1);
				if ( held >= 0 && "student".equals(r[2]) ) became.set(held, became.get(held) + 1);
			}
		}
		List<View.Chart.Series> series = new ArrayList<>(List.of(new View.Chart.Series("New students", joined)));
		if ( store != null ) {
			series.add(new View.Chart.Series("Trials booked", trials));
			series.add(new View.Chart.Series("Trials who joined", became));
		}
		double t = trials.stream().mapToDouble(Double::doubleValue).sum(), b = became.stream().mapToDouble(Double::doubleValue).sum();
		List<View.Fact> facts = new ArrayList<>(List.of(new View.Fact("New students", String.valueOf(Math.round(joined.stream().mapToDouble(Double::doubleValue).sum())))));
		if ( store != null ) facts.add(new View.Fact("Trials who joined", t == 0 ? "No trials booked" : Math.round(b) + " of " + Math.round(t) + " (" + Math.round(b / t * 100) + "%)"));
		return View.Block.chart("New students and trials", null, facts, new View.Chart("bars", p.labels(), series, "count"), List.of());

	}

	/** Tuition charged and paid in each column, and what families owe at the end of each. Finances only. */
	private static List<View.Block> tuition ( Period p ) throws Exception {

		int n = p.buckets().size();
		List<Double> charged = Charts.zeros(n), paid = Charts.zeros(n), owed = Charts.zeros(n);
		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		List<LocalDate[]> buckets = p.buckets();
		for ( String e : entries.getOrderedIDs() ) {
			LocalDate day = entries.date(e);
			long cents = Math.round(entries.amount(e) * 100);
			String kind = entries.kind(e);
			int i = p.index(day);
			if ( i >= 0 ) {
				if ( PAYMENT.equals(kind) || VOID.equals(kind) ) paid.set(i, paid.get(i) + cents);
				else if ( cents < 0 ) charged.set(i, charged.get(i) - cents);
			}
			for ( int b = 0; b < n; b++ ) if ( !day.isAfter(buckets.get(b)[1]) ) owed.set(b, owed.get(b) - cents);
		}
		double in = paid.stream().mapToDouble(Double::doubleValue).sum(), out = charged.stream().mapToDouble(Double::doubleValue).sum();
		return List.of(
			   View.Block.chart("Tuition charged and paid", null, List.of(new View.Fact("Charged", Ledger.money(Math.round(out))), new View.Fact("Paid", Ledger.money(Math.round(in)))),
				   new View.Chart("bars", p.labels(), List.of(new View.Chart.Series("Charged", charged), new View.Chart.Series("Paid", paid)), "money"), List.of()),
			   View.Block.chart("What families owe", "The total owed at the end of each column (less any credit).", List.of(new View.Fact("Owed now", Ledger.money(Math.round(owed.getLast())))),
				   new View.Chart("line", p.labels(), List.of(new View.Chart.Series("Owed", owed)), "money"), List.of()));

	}

	/** In each column, the percent of students who came in the span just before it and came again in it. */
	private static View.Block retention ( Period p ) throws Exception {

		List<LocalDate[]> buckets = p.buckets();
		List<Double> back = new ArrayList<>();
		LocalDate today = Core.Utilities.Chronos.today();
		for ( LocalDate[] b : buckets ) {
			Double r = b[0].isAfter(today) ? null : Metrics.retention(b[0], b[1].isAfter(today) ? today : b[1]);
			back.add(r == null ? 0 : r);
		}
		Double whole = p.start().isAfter(today) ? null : Metrics.retention(p.start(), p.end().isAfter(today) ? today : p.end());
		return View.Block.chart("Students who came back", "Of the students who checked in during the same number of days just before each column, the percent who checked in again.",
			   List.of(new View.Fact("Over the period", whole == null ? "No check-ins before it" : Charts.format("percent", whole))),
			   new View.Chart("line", p.labels(), List.of(new View.Chart.Series("Came back", back)), "percent"), List.of());

	}

	/** Trials whose class fell in the period: booked, came, joined. */
	private static View.Block funnel ( PostgresStore store, Period p ) throws Exception {

		long[] f = Metrics.trialFunnel(store, p.start(), p.end());
		return View.Block.chart("Trial classes", "From booking to joining, for trials whose class falls in this period. No-shows don't count as came.",
			   List.of(new View.Fact("Joined", f[0] == 0 ? "No trials booked" : f[2] + " of " + f[0] + " (" + Math.round(f[2] * 100.0 / f[0]) + "%)")),
			   new View.Chart("bars", List.of("Booked", "Came", "Joined"), List.of(new View.Chart.Series("Trials", List.of((double) f[0], (double) f[1], (double) f[2]))), "count"), List.of());

	}

	/** How full each class with a limit is now. */
	private static View.Block fill ( PostgresStore store ) throws Exception {

		List<Metrics.Fill> fills = Metrics.fills(store);
		if ( fills.isEmpty() ) return null;
		List<String> names = new ArrayList<>();
		List<Double> shares = new ArrayList<>();
		for ( Metrics.Fill f : fills ) {
			names.add(f.name());
			shares.add(f.enrolled() * 100.0 / f.most());
		}
		return View.Block.chart("Class fill", "Places taken in each class that has a limit, as of today (not for the period).",
			   List.of(new View.Fact("All these classes", Charts.format("percent", Metrics.fill(store)))),
			   new View.Chart("bars", names, List.of(new View.Chart.Series("Places taken", shares)), "percent"), List.of());

	}

	/** Income in each column by where it came from: the two biggest sources, then everything else. */
	private static View.Block income ( PostgresStore store, Period p ) throws Exception {

		Map<String, Long> whole = Metrics.incomeBySource(store, p.start(), p.end());
		List<String> names = new ArrayList<>(whole.keySet());
		if ( names.size() > 3 ) { // three colors: the two biggest, then everything else
			names = new ArrayList<>(names.subList(0, 2));
			names.add("Everything else");
		}
		if ( names.isEmpty() ) names.add("Income");
		List<LocalDate[]> buckets = p.buckets();
		List<List<Double>> values = new ArrayList<>();
		for ( String ignored : names ) values.add(Charts.zeros(buckets.size()));
		for ( int b = 0; b < buckets.size(); b++ )
			for ( var e : Metrics.incomeBySource(store, buckets.get(b)[0], buckets.get(b)[1]).entrySet() ) {
				int i = names.indexOf(e.getKey()), at = i >= 0 ? i : names.size() - 1;
				values.get(at).set(b, values.get(at).get(b) + e.getValue());
			}
		List<View.Chart.Series> series = new ArrayList<>();
		for ( int i = 0; i < names.size(); i++ ) series.add(new View.Chart.Series(names.get(i), values.get(i)));
		return View.Block.chart("Income by source", "From the books, before discounts and credits.",
			   List.of(new View.Fact("In all", Ledger.money(whole.values().stream().mapToLong(Long::longValue).sum()))),
			   new View.Chart("bars", p.labels(), series, "money"), List.of());

	}

	/** What families owe now, by how old the unpaid charges are. */
	private static View.Block owedByAge ( PostgresStore store ) throws Exception {

		long[] ages = Metrics.owedByAge(store, Core.Utilities.Chronos.today());
		List<Double> values = new ArrayList<>();
		for ( long a : ages ) values.add((double) a);
		return View.Block.chart("What's owed, by age", "Each family's balance matched against its newest charges, so what's unpaid is the oldest. As of today.",
			   List.of(new View.Fact("Over 60 days", Ledger.money(ages[2] + ages[3]))), new View.Chart("bars", Metrics.AGES, List.of(new View.Chart.Series("Owed", values)), "money"), List.of());

	}

	/** Tickets sold and masterclass sign-ups in each column. Productions only. */
	private static View.Block events ( Period p ) throws Exception {

		int n = p.buckets().size();
		List<Double> tickets = Charts.zeros(n), signups = Charts.zeros(n);
		PostgresStore store = Uploads.store();
		java.sql.Timestamp from = java.sql.Timestamp.valueOf(p.start().atStartOfDay()), to = java.sql.Timestamp.valueOf(p.end().plusDays(1).atStartOfDay());
		for ( Object[] r : Sql.rows(store, "select o.paid::date, count(t.id) from ticket_orders o join tickets t on t.order_id = o.id where o.studio_id = {studio} and o.status = 'paid' and o.paid >= ? and o.paid < ? group by o.paid::date", from, to) ) {
			int i = p.index(((java.sql.Date) r[0]).toLocalDate());
			if ( i >= 0 ) tickets.set(i, tickets.get(i) + ((Number) r[1]).doubleValue());
		}
		for ( Object[] r : Sql.rows(store, "select created::date, count(*) from masterclass_signups where studio_id = {studio} and status = 'in' and created >= ? and created < ? group by created::date", from, to) ) {
			int i = p.index(((java.sql.Date) r[0]).toLocalDate());
			if ( i >= 0 ) signups.set(i, signups.get(i) + ((Number) r[1]).doubleValue());
		}
		return View.Block.chart("Tickets and masterclasses", null, List.of(new View.Fact("Tickets sold", String.valueOf(Math.round(tickets.stream().mapToDouble(Double::doubleValue).sum()))),
			   new View.Fact("Masterclass sign-ups", String.valueOf(Math.round(signups.stream().mapToDouble(Double::doubleValue).sum())))),
			   new View.Chart("bars", p.labels(), List.of(new View.Chart.Series("Tickets sold", tickets), new View.Chart.Series("Masterclass sign-ups", signups)), "count"), List.of());

	}

	// ---- on a student's and a class's page ----

	/** The student's hours in each column, with their total and compliance score for the period (as the desktop showed). */
	static View.Block forStudent ( Context ctx, String student ) throws Exception {

		Period p = Period.of(ctx);
		List<AttendanceRegistry.Visit> visits = AttendanceRegistry.visits(p.start(), p.end(), student);
		List<Double> hours = Charts.zeros(p.buckets().size());
		for ( AttendanceRegistry.Visit v : visits ) { int i = p.index(v.date()); if ( i >= 0 ) hours.set(i, hours.get(i) + v.minutes() / 60.0); }
		double total = hours.stream().mapToDouble(Double::doubleValue).sum();
		LocalDate until = p.end().isAfter(Core.Utilities.Chronos.today()) ? Core.Utilities.Chronos.today() : p.end(); // compliance counts only the days so far
		String compliance = until.isBefore(p.start()) ? "Not started" : Math.round(AttendanceRegistry.getComplianceScoreOverRange(p.start(), until, student, visits)) + "%";
		String missed = until.isBefore(p.start()) ? "Not started" : String.valueOf(Math.round(AttendanceRegistry.missedOverRange(p.start(), p.end(), student, visits)));
		return View.Block.chart("Attendance: " + p.title(), null, List.of(new View.Fact("Hours", Charts.format("hours", total)), new View.Fact("Compliance score", compliance),
			   new View.Fact("Missed classes", missed), new View.Fact("Check-ins", String.valueOf(visits.size()))), new View.Chart("bars", p.labels(), List.of(new View.Chart.Series("Hours", hours)), "hours"),
			   switcher("/students/" + student, p));

	}

	/** Check-ins to the class in each column, and how full it was: check-ins against its students times the meetings held. */
	static View.Block forClass ( Context ctx, Rosters.SchoolClass c, int enrolled ) throws Exception {

		Period p = Period.of(ctx);
		List<Double> came = Charts.zeros(p.buckets().size());
		for ( AttendanceRegistry.Visit v : AttendanceRegistry.visits(p.start(), p.end(), null) ) {
			int i = p.index(v.date());
			if ( i >= 0 && c.name().equals(v.className()) ) came.set(i, came.get(i) + 1);
		}
		int meetings = 0;
		SchedulesRegistry schedules = EntityMapper.get(SchedulesRegistry.class);
		LocalDate last = p.end().isAfter(Core.Utilities.Chronos.today()) ? Core.Utilities.Chronos.today() : p.end();
		for ( LocalDate d = p.start(); !d.isAfter(last); d = d.plusDays(1) )
			for ( Map<EntityField, String> held : schedules.getClassesOn(d) ) if ( c.name().equals(held.get(NAME)) ) { meetings++; break; }
		double total = came.stream().mapToDouble(Double::doubleValue).sum();
		String rate = meetings == 0 || enrolled == 0 ? "No meetings yet" : Math.round(total / ((double) meetings * enrolled) * 100) + "%";
		return View.Block.chart("Attendance: " + p.title(), "Check-ins to this class in each column.", List.of(new View.Fact("Check-ins", String.valueOf(Math.round(total))),
			   new View.Fact("Meetings held", String.valueOf(meetings)), new View.Fact("Attendance rate", rate)), new View.Chart("bars", p.labels(), List.of(new View.Chart.Series("Check-ins", came)), "count"),
			   switcher("/schedules/classes/" + c.id() + "/roster", p));

	}

}
