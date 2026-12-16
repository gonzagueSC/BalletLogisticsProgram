package server;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Small per-studio queries: the studio is written {studio} in the SQL (our own number, never anything sent) and the
 * values are bound in order. For the web-only tables (volunteers, backstage, show auditions, intensives).
 */
final class Sql {

	private Sql () { }

	/** {studio} is the studio's id; current_date is today in the studio's time zone (the database's own clock may be elsewhere). */
	private static String scoped ( PostgresStore store, String sql ) {

		return sql.replace("{studio}", String.valueOf(store.studio())).replace("current_date", "date '" + Core.Utilities.Chronos.today() + "'");

	}

	static int update ( PostgresStore store, String sql, Object... values ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(scoped(store, sql)) ) {
			for ( int i = 0; i < values.length; i++ ) q.setObject(i + 1, values[i]);
			return q.executeUpdate();
		}

	}

	static List<Object[]> rows ( PostgresStore store, String sql, Object... values ) throws SQLException {

		List<Object[]> rows = new ArrayList<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(scoped(store, sql)) ) {
			for ( int i = 0; i < values.length; i++ ) q.setObject(i + 1, values[i]);
			try ( ResultSet r = q.executeQuery() ) {
				int n = r.getMetaData().getColumnCount();
				while ( r.next() ) {
					Object[] row = new Object[n];
					for ( int i = 0; i < n; i++ ) row[i] = r.getObject(i + 1);
					rows.add(row);
				}
			}
		}
		return rows;

	}

	/** The first column of the first row as a number, or null. */
	static Long one ( PostgresStore store, String sql, Object... values ) throws SQLException {

		List<Object[]> rows = rows(store, sql, values);
		return rows.isEmpty() || rows.getFirst()[0] == null ? null : ((Number) rows.getFirst()[0]).longValue();

	}

}
