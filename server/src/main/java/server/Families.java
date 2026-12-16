package server;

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
 * Families: the students billed together, with one balance ("owes" account in the ledger). A student starts in a family
 * of their own; the studio moves siblings together, and a moved student's balance goes with them in one ledger entry.
 */
final class Families {

	private Families () { }

	record Family( long id, String name, List<String> students ) { }

	/** The family's ledger key, "FAMILY-12". */
	static String key ( long family ) { return "FAMILY-" + family; }

	/** The student's family, made (just for them) the first time it's needed. */
	static long of ( PostgresStore store, String student ) throws SQLException {

		Long found = family(store, student);
		if ( found != null ) return found;
		try ( Connection c = store.database().getConnection() ) {
			c.setAutoCommit(false);
			try {
				long id;
				try ( PreparedStatement q = c.prepareStatement("insert into families (studio_id) values (?) returning id") ) {
					q.setLong(1, store.studio());
					try ( ResultSet r = q.executeQuery() ) {
						r.next();
						id = r.getLong(1);
					}
				}
				try ( PreparedStatement q = c.prepareStatement("insert into family_students (studio_id, student_id, family_id) values (?, ?, ?)") ) {
					q.setLong(1, store.studio());
					q.setString(2, student);
					q.setLong(3, id);
					q.executeUpdate();
				}
				c.commit();
				return id;
			} catch ( SQLException | RuntimeException e ) {
				c.rollback();
				throw e;
			}
		}

	}

	/** A new, empty family (a student moved into it makes it theirs). */
	static long fresh ( PostgresStore store ) throws SQLException {

		Long id = Sql.one(store, "insert into families (studio_id) values ({studio}) returning id");
		return id;

	}

	/** The student's family, or null when they don't have one yet. */
	static Long family ( PostgresStore store, String student ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select family_id from family_students where studio_id = ? and student_id = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, student);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? r.getLong(1) : null;
			}
		}

	}

	/** Every family that has students, with its own name (or null) and its students. */
	static List<Family> all ( PostgresStore store ) throws SQLException {

		Map<Long, Family> families = new LinkedHashMap<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
			   select f.id, f.name, s.student_id from families f join family_students s on s.family_id = f.id where f.studio_id = ? order by f.id, s.student_id""") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					long id = r.getLong(1);
					byte[] name = r.getBytes(2);
					families.computeIfAbsent(id, k -> new Family(k, name == null ? null : new String(store.open(name, "family:" + k), StandardCharsets.UTF_8), new ArrayList<>()))
						   .students().add(r.getString(3));
				}
			}
		}
		return new ArrayList<>(families.values());

	}

	static Family find ( PostgresStore store, long id ) throws SQLException {

		return all(store).stream().filter(f -> f.id() == id).findFirst().orElse(null);

	}

	/** Names the family (blank: named after its students again). */
	static void rename ( PostgresStore store, long family, String name ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("update families set name = ? where studio_id = ? and id = ?") ) {
			q.setBytes(1, name == null || name.isBlank() ? null : store.seal(name.strip().getBytes(StandardCharsets.UTF_8), "family:" + family));
			q.setLong(2, store.studio());
			q.setLong(3, family);
			q.executeUpdate();
		}

	}

	/**
	 * Moves the student into the family, taking what they owe (or their credit) along in one ledger entry (marked like
	 * tuition, so the books can't undo it apart from the move).
	 * shortcut: the entry and the move are two steps; if the server stops between them, moving again finishes it.
	 */
	static void move ( PostgresStore store, String student, long to, String by ) throws SQLException {

		long from = of(store, student);
		if ( from == to ) return;
		long fromAccount = Ledger.familyAccount(store, key(from)), toAccount = Ledger.familyAccount(store, key(to));
		long owed;
		try ( Connection c = store.database().getConnection();
		      PreparedStatement q = c.prepareStatement("select coalesce(sum(cents), 0) from ledger_lines where studio_id = ? and account_id = ? and student_id = ?") ) {
			q.setLong(1, store.studio());
			q.setLong(2, fromAccount);
			q.setString(3, student);
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				owed = r.getLong(1);
			}
		}
		if ( owed != 0 ) Ledger.post(store, new Ledger.Entry(UUID.randomUUID(), Core.Utilities.Chronos.today(), "{\"kind\":\"Moved to another family\"}", by, null,
			   List.of(new Ledger.Line(toAccount, owed, student), new Ledger.Line(fromAccount, -owed, student))));
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("update family_students set family_id = ? where studio_id = ? and student_id = ?") ) {
			q.setLong(1, to);
			q.setLong(2, store.studio());
			q.setString(3, student);
			q.executeUpdate();
		}

	}

	/** What the family owes, in cents (negative: it has credit). */
	static long owes ( PostgresStore store, long family ) throws SQLException { return Ledger.balance(store, Ledger.familyAccount(store, key(family))); }

}
