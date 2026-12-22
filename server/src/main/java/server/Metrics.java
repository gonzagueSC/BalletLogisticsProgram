package server;

import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AttendanceRegistry;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * The studio's headline numbers, one definition each, shared by Today's tiles, goals, Stats and the weekly email.
 * Runs inside a studio (its entities and store).
 */
final class Metrics {

	private Metrics () { }

	/** A number goals can track: its key, how it reads, who may see it, the page it belongs to and its unit. */
	record Kind( String key, String label, EntityField permission, String page, String unit ) {

		static Kind of ( String key ) { return KINDS.stream().filter(k -> k.key.equals(key)).findFirst().orElse(null); }

	}

	static final List<Kind> KINDS = List.of(
		   new Kind("students", "Active students", PERM_STUDENTS, "/students", "count"),
		   new Kind("revenue", "Income in the last 30 days", PERM_FINANCES, "/tuition", "money"),
		   new Kind("retention", "Students who came back", PERM_STUDENTS, "/students", "percent"),
		   new Kind("trials", "Trials who joined", PERM_STUDENTS, "/trials", "percent"),
		   new Kind("fill", "Class fill", PERM_SCHEDULES, "/schedules", "percent"),
		   new Kind("tickets", "Tickets sold", PERM_PRODUCTIONS, "/tickets", "count"));

	/** Where a kind stands today (production only for tickets); null when there's nothing to measure yet. */
	static Double now ( PostgresStore store, String kind, String production, LocalDate today ) throws Exception {

		return switch ( kind ) {
			case "students" -> (double) BillingPages.billableStudents();
			case "revenue" -> (double) income(store, today.minusDays(29), today);
			case "retention" -> retention(today.minusDays(29), today);
			case "trials" -> trials(store, today.minusDays(89), today);
			case "fill" -> fill(store);
			case "tickets" -> (double) tickets(store).getOrDefault(production, 0L);
			default -> null;
		};

	}

	/** Income booked between from and to (inclusive), in cents, after discounts and credits. */
	static long income ( PostgresStore store, LocalDate from, LocalDate to ) throws SQLException {

		Long cents = Sql.one(store, "select coalesce(-sum(l.cents), 0) from ledger_lines l join ledger_entries e on e.id = l.entry_id join ledger_accounts a on a.id = l.account_id"
			   + " where l.studio_id = {studio} and a.kind = 'income' and e.happened_on between ? and ?", java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
		return cents == null ? 0 : cents;

	}

	/** Income by account name between from and to (inclusive) in cents, biggest first; discounts and credits left out. */
	static Map<String, Long> incomeBySource ( PostgresStore store, LocalDate from, LocalDate to ) throws SQLException {

		Map<String, Long> by = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select a.name, -sum(l.cents) from ledger_lines l join ledger_entries e on e.id = l.entry_id join ledger_accounts a on a.id = l.account_id"
			   + " where l.studio_id = {studio} and a.kind = 'income' and a.code is distinct from 'discounts' and e.happened_on between ? and ? group by a.name having -sum(l.cents) > 0 order by 2 desc",
			   java.sql.Date.valueOf(from), java.sql.Date.valueOf(to)) )
			by.put((String) r[0], ((Number) r[1]).longValue());
		return by;

	}

	/**
	 * Of the students who checked in during the same number of days just before from, the percent who checked in again
	 * between from and to; null when nobody came before.
	 */
	static Double retention ( LocalDate from, LocalDate to ) throws Exception {

		long days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
		Set<String> before = new HashSet<>(), after = new HashSet<>();
		for ( AttendanceRegistry.Visit v : AttendanceRegistry.visits(from.minusDays(days), to, null) ) (v.date().isBefore(from) ? before : after).add(v.studentID());
		if ( before.isEmpty() ) return null;
		long back = before.stream().filter(after::contains).count();
		return back * 100.0 / before.size();

	}

	/** Trials whose class fell between from and to: booked, came (no-shows left out) and joined. */
	static long[] trialFunnel ( PostgresStore store, LocalDate from, LocalDate to ) throws SQLException {

		Object[] r = Sql.rows(store, "select count(*), count(*) filter (where outcome in ('student', 'no_more')), count(*) filter (where outcome = 'student')"
			   + " from trials where studio_id = {studio} and status = 'booked' and class_date between ? and ?", java.sql.Date.valueOf(from), java.sql.Date.valueOf(to)).getFirst();
		return new long[]{ ((Number) r[0]).longValue(), ((Number) r[1]).longValue(), ((Number) r[2]).longValue() };

	}

	/** The percent of booked trials (class between from and to) who became students; null with none booked. */
	static Double trials ( PostgresStore store, LocalDate from, LocalDate to ) throws SQLException {

		long[] f = trialFunnel(store, from, to);
		return f[0] == 0 ? null : f[2] * 100.0 / f[0];

	}

	/** Each running class that has a limit: name, enrolled, limit. */
	record Fill( String name, int enrolled, int most ) { }

	static List<Fill> fills ( PostgresStore store ) throws Exception {

		Map<String, String> levels = Rosters.activeLevels();
		var changes = Rosters.changes(store);
		Rosters.Limits limits = Rosters.limits(store);
		List<Fill> fills = new ArrayList<>();
		for ( Rosters.SchoolClass c : Rosters.classes().values() ) {
			Rosters.Count count = Rosters.count(c, Rosters.roster(c, levels, changes).size(), limits);
			if ( count.most() != null && count.most() > 0 ) fills.add(new Fill(c.name(), count.enrolled(), count.most()));
		}
		return fills;

	}

	/** Places taken across the classes that have a limit, as a percent; null when no class has one. */
	static Double fill ( PostgresStore store ) throws Exception {

		List<Fill> fills = fills(store);
		int most = fills.stream().mapToInt(Fill::most).sum();
		return most == 0 ? null : fills.stream().mapToInt(Fill::enrolled).sum() * 100.0 / most;

	}

	/** Tickets sold (paid orders) by production. */
	static Map<String, Long> tickets ( PostgresStore store ) throws SQLException {

		Map<String, Long> by = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select e.production, count(t.id) from tickets t join ticket_orders o on o.id = t.order_id join ticket_events e on e.id = o.event_id"
			   + " where o.studio_id = {studio} and o.status = 'paid' group by e.production order by e.production") )
			by.put((String) r[0], ((Number) r[1]).longValue());
		return by;

	}

	static final List<String> AGES = List.of("0–30 days", "31–60 days", "61–90 days", "Over 90 days");

	/**
	 * What families owe, in cents, by how old the charges are: each family's balance is matched against its newest
	 * charges first, so what's left unpaid is the oldest.
	 */
	static long[] owedByAge ( PostgresStore store, LocalDate today ) throws SQLException {

		Map<Long, Long> left = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select l.account_id, sum(l.cents) from ledger_lines l join ledger_accounts a on a.id = l.account_id"
			   + " where l.studio_id = {studio} and a.family_id is not null group by l.account_id having sum(l.cents) > 0") )
			left.put(((Number) r[0]).longValue(), ((Number) r[1]).longValue());
		long[] ages = new long[AGES.size()];
		if ( left.isEmpty() ) return ages;
		for ( Object[] r : Sql.rows(store, "select l.account_id, e.happened_on, l.cents from ledger_lines l join ledger_entries e on e.id = l.entry_id join ledger_accounts a on a.id = l.account_id"
			   + " where l.studio_id = {studio} and a.family_id is not null and l.cents > 0 order by e.happened_on desc, e.recorded_at desc") ) {
			long account = ((Number) r[0]).longValue(), owed = left.getOrDefault(account, 0L);
			if ( owed <= 0 ) continue;
			long part = Math.min(owed, ((Number) r[2]).longValue());
			left.put(account, owed - part);
			long days = java.time.temporal.ChronoUnit.DAYS.between(((java.sql.Date) r[1]).toLocalDate(), today);
			ages[days <= 30 ? 0 : days <= 60 ? 1 : days <= 90 ? 2 : 3] += part;
		}
		return ages;

	}

	/** Keeps today's active-student count, and returns the count from about a month ago (the newest kept 28 or more days back), or null. */
	static Integer studentsMonthAgo ( PostgresStore store, int now, LocalDate today ) throws SQLException {

		Sql.update(store, "insert into studio_numbers (studio_id, day, active_students) values ({studio}, ?, ?) on conflict (studio_id, day) do update set active_students = excluded.active_students",
			   java.sql.Date.valueOf(today), now);
		Long then = Sql.one(store, "select active_students from studio_numbers where studio_id = {studio} and day <= ? order by day desc limit 1", java.sql.Date.valueOf(today.minusDays(28)));
		return then == null ? null : then.intValue();

	}

	/** "+6", "−3" or "no change", for a count; in points for percents; in money for cents. */
	static String change ( String unit, double now, double before ) {

		double d = now - before;
		if ( Math.abs(d) < ("percent".equals(unit) ? 0.5 : 0.005) ) return "no change";
		String size = switch ( unit ) {
			case "percent" -> Math.round(Math.abs(d)) + " pts";
			case "money" -> Ledger.money(Math.round(Math.abs(d)));
			default -> String.valueOf(Math.round(Math.abs(d)));
		};
		return (d > 0 ? "+" : "−") + size;

	}

}
