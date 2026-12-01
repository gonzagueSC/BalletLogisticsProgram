package server;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A studio's books, double-entry (the ledger_* tables): every money event is an entry whose lines move money between
 * accounts and add up to zero. Money is whole cents. Entries are never changed: reverse() undoes one with its opposite.
 * Each entry's ID is chosen by the caller, so posting the same event twice (a retried webhook) records it once.
 */
final class Ledger {

	private Ledger () { }

	/** The accounts every studio starts with (a studio can add its own): code, kind, name. */
	static final List<String[]> STANDARD = List.of(
		   new String[]{ "bank", "ASSET", "Bank" }, new String[]{ "cash", "ASSET", "Cash drawer" }, new String[]{ "card", "ASSET", "Card payments (at Stripe)" },
		   new String[]{ "tuition", "INCOME", "Tuition" }, new String[]{ "rental", "INCOME", "Studio rental" }, new String[]{ "costumes", "INCOME", "Costume fees" },
		   new String[]{ "productions", "INCOME", "Production and recital fees" }, new String[]{ "other_income", "INCOME", "Other income" },
		   new String[]{ "discounts", "INCOME", "Discounts and credits" },
		   new String[]{ "rent", "EXPENSE", "Rent" }, new String[]{ "payroll", "EXPENSE", "Payroll" }, new String[]{ "supplies", "EXPENSE", "Costumes and supplies" },
		   new String[]{ "card_fees", "EXPENSE", "Card fees" }, new String[]{ "other_expenses", "EXPENSE", "Other expenses" },
		   new String[]{ "opening", "EQUITY", "Opening balance" }, new String[]{ "owner", "EQUITY", "Owner's money in and out" });

	/** One line of an entry: an account, cents (positive: debit, money arriving in an asset or spent on an expense), and the student it was for (or null). */
	record Line( long account, long cents, String student ) { }

	record Entry( UUID id, LocalDate on, String memo, String by, UUID reverses, List<Line> lines ) { }

	/** "12.50" or "-3" as cents; refused when it isn't a plain amount. Half a cent and up rounds away from zero. */
	static long cents ( String amount ) {

		if ( amount == null || !amount.strip().matches("-?\\d{1,12}(\\.\\d{1,6})?") ) throw new IllegalArgumentException("Not an amount: " + amount);
		return new BigDecimal(amount.strip()).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();

	}

	/** Gives the studio its standard accounts (those it's missing). */
	static void standardAccounts ( PostgresStore store ) throws SQLException {

		try ( Connection c = store.database().getConnection();
		      PreparedStatement q = c.prepareStatement("insert into ledger_accounts (studio_id, code, kind, name) values (?, ?, ?, ?) on conflict (studio_id, code) do nothing") ) {
			for ( String[] a : STANDARD ) {
				q.setLong(1, store.studio());
				q.setString(2, a[0]);
				q.setString(3, a[1].toLowerCase());
				q.setString(4, a[2]);
				q.addBatch();
			}
			q.executeBatch();
		}

	}

	/** The standard account with this code. */
	static long account ( PostgresStore store, String code ) throws SQLException {

		Long id = one(store, "select id from ledger_accounts where studio_id = ? and code = ?", code);
		if ( id == null ) {
			standardAccounts(store);
			id = one(store, "select id from ledger_accounts where studio_id = ? and code = ?", code);
		}
		if ( id == null ) throw new IllegalArgumentException("No standard account " + code);
		return id;

	}

	/** The family's "owes" account, made the first time it's needed. */
	static long familyAccount ( PostgresStore store, String family ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "insert into ledger_accounts (studio_id, kind, name, family_id) values (?, 'asset', ?, ?) on conflict (studio_id, family_id) do nothing") ) {
			q.setLong(1, store.studio());
			q.setString(2, "Owed by " + family);
			q.setString(3, family);
			q.executeUpdate();
		}
		return one(store, "select id from ledger_accounts where studio_id = ? and family_id = ?", family);

	}

	/**
	 * Records the entry, once: posting the same ID again changes nothing and returns false. Refused unless it has two
	 * or more non-zero lines that add up to zero, all in this studio's accounts (the database checks this too).
	 */
	static boolean post ( PostgresStore store, Entry entry ) throws SQLException {

		if ( entry.lines().size() < 2 || entry.lines().stream().mapToLong(Line::cents).sum() != 0 || entry.lines().stream().anyMatch(l -> l.cents() == 0) )
			throw new IllegalArgumentException("An entry needs two or more lines that add up to zero.");
		try ( Connection c = store.database().getConnection() ) {
			c.setAutoCommit(false);
			try {
				try ( PreparedStatement q = c.prepareStatement("""
					   insert into ledger_entries (id, studio_id, happened_on, memo, recorded_by, reverses) values (?, ?, ?, ?, ?, ?) on conflict (id) do nothing""") ) {
					q.setObject(1, entry.id());
					q.setLong(2, store.studio());
					q.setObject(3, entry.on());
					q.setBytes(4, store.seal(entry.memo().getBytes(StandardCharsets.UTF_8), "ledger:" + entry.id()));
					q.setString(5, entry.by());
					q.setObject(6, entry.reverses());
					if ( q.executeUpdate() == 0 ) { // already recorded (or the ID is another studio's: then nothing here changes either)
						c.rollback();
						return false;
					}
				}
				try ( PreparedStatement q = c.prepareStatement("insert into ledger_lines (studio_id, entry_id, account_id, cents, student_id) values (?, ?, ?, ?, ?)") ) {
					for ( Line l : entry.lines() ) {
						q.setLong(1, store.studio());
						q.setObject(2, entry.id());
						q.setLong(3, l.account());
						q.setLong(4, l.cents());
						q.setString(5, l.student());
						q.addBatch();
					}
					q.executeBatch();
				}
				c.commit(); // the database's balance check runs here
				return true;
			} catch ( SQLException | RuntimeException e ) {
				c.rollback();
				throw e;
			}
		}

	}

	/** Undoes an entry with its exact opposite (id: the reversal's own ID); false when it was already reversed by that ID. */
	static boolean reverse ( PostgresStore store, UUID original, UUID id, LocalDate on, String memo, String by ) throws SQLException {

		Entry old = entry(store, original);
		if ( old == null ) throw new IllegalArgumentException("No entry " + original);
		List<Line> opposite = old.lines().stream().map(l -> new Line(l.account(), -l.cents(), l.student())).toList();
		return post(store, new Entry(id, on, memo, by, original, opposite));

	}

	/** The entry with its lines, or null. */
	static Entry entry ( PostgresStore store, UUID id ) throws SQLException {

		try ( Connection c = store.database().getConnection();
		      PreparedStatement q = c.prepareStatement("select happened_on, memo, recorded_by, reverses from ledger_entries where studio_id = ? and id = ?");
		      PreparedStatement l = c.prepareStatement("select account_id, cents, student_id from ledger_lines where studio_id = ? and entry_id = ? order by id") ) {
			q.setLong(1, store.studio());
			q.setObject(2, id);
			try ( ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) return null;
				List<Line> lines = new ArrayList<>();
				l.setLong(1, store.studio());
				l.setObject(2, id);
				try ( ResultSet lr = l.executeQuery() ) {
					while ( lr.next() ) lines.add(new Line(lr.getLong(1), lr.getLong(2), lr.getString(3)));
				}
				return new Entry(id, r.getObject(1, LocalDate.class), new String(store.open(r.getBytes(2), "ledger:" + id), StandardCharsets.UTF_8), r.getString(3),
					   r.getObject(4, UUID.class), lines);
			}
		}

	}

	/** An account's balance in cents (debits minus credits). */
	static long balance ( PostgresStore store, long account ) throws SQLException {

		Long cents = one(store, "select coalesce(sum(cents), 0) from ledger_lines where studio_id = ? and account_id = ?", account);
		return cents == null ? 0 : cents;

	}

	/** Every account's balance in cents, by account ID. */
	static Map<Long, Long> balances ( PostgresStore store ) throws SQLException {

		Map<Long, Long> balances = new LinkedHashMap<>();
		try ( Connection c = store.database().getConnection();
		      PreparedStatement q = c.prepareStatement("select account_id, sum(cents) from ledger_lines where studio_id = ? group by account_id order by account_id") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) balances.put(r.getLong(1), r.getLong(2));
			}
		}
		return balances;

	}

	/** A stable entry ID for an outside event (include the studio: "12:stripe:cs_…"), so the same event always maps to the same entry. */
	static UUID idFor ( String source ) { return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8)); }

	private static Long one ( PostgresStore store, String sql, Object value ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			q.setLong(1, store.studio());
			q.setObject(2, value);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? r.getLong(1) : null;
			}
		}

	}

}
