package server;

import Core.Databases.EntityMapper;
import Entities.ObjectEntities.CastRegistry;
import Entities.ObjectEntities.ProductionCostumesRegistry;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.CostumesRegistry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static Core.Utilities.DataConstants.*;

/**
 * A production's show in order, and its quick changes. A dancer's appearances are followed piece by piece for each
 * performance (the cast each one uses for each role), or for each cast when there are no performances yet. Going from
 * one piece to a later one in a different costume is a quick change; it's tight when fewer than N pieces lie between,
 * and a conflict when it's tight and none of the pieces between is long enough for it (an intermission always is). The
 * same costume in both, or the director's override, means no conflict. Every tight change is on the quick-change list.
 */
public final class ShowOrder {

	private ShowOrder () { }

	public record Piece( long id, int position, String name, boolean intermission, boolean longEnough, boolean pinned, List<String> roles ) {

		boolean breather () { return intermission || longEnough; }

	}

	/** A dancer going from one piece to a later one; occasions: the performances (or casts) it happens in. */
	record Change( String student, Piece from, String fromRole, Piece to, String toRole, int between, boolean conflict, boolean overridden, Set<String> occasions ) { }

	static List<Piece> pieces ( PostgresStore store, String production ) throws SQLException {

		Map<Long, List<String>> roles = new LinkedHashMap<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select r.piece_id, r.role from piece_roles r join show_pieces p on p.id = r.piece_id where p.studio_id = ? and p.production = ? order by r.role") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) roles.computeIfAbsent(r.getLong(1), k -> new ArrayList<>()).add(r.getString(2));
			}
		}
		List<Piece> pieces = new ArrayList<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select id, position, name, intermission, long_enough, pinned from show_pieces where studio_id = ? and production = ? order by position, id") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) pieces.add(new Piece(r.getLong(1), pieces.size(), r.getString(3), r.getBoolean(4), r.getBoolean(5), r.getBoolean(6), roles.getOrDefault(r.getLong(1), List.of())));
			}
		}
		return pieces;

	}

	static Piece piece ( PostgresStore store, String production, long id ) throws SQLException {

		return pieces(store, production).stream().filter(p -> p.id() == id).findFirst().orElse(null);

	}

	static long add ( PostgresStore store, String production, String name, boolean intermission, boolean longEnough ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
			   insert into show_pieces (studio_id, production, position, name, intermission, long_enough)
			   values (?, ?, (select coalesce(max(position) + 1, 0) from show_pieces where studio_id = ? and production = ?), ?, ?, ?) returning id""") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			q.setLong(3, store.studio());
			q.setString(4, production);
			q.setString(5, name);
			q.setBoolean(6, intermission);
			q.setBoolean(7, longEnough);
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				return r.getLong(1);
			}
		}

	}

	/** Runs one change to a piece (sql with ? for the value, then studio and piece). */
	static void change ( PostgresStore store, long piece, String sql, Object value ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			int i = 1;
			if ( value != null ) q.setObject(i++, value);
			q.setLong(i++, store.studio());
			q.setLong(i, piece);
			q.executeUpdate();
		}

	}

	/** Puts the pieces in this order; pinned pieces keep their places and the rest fill around them in the order given. */
	static void order ( PostgresStore store, String production, List<Long> wanted ) throws SQLException {

		List<Piece> now = pieces(store, production);
		List<Long> moving = new ArrayList<>(wanted.stream().filter(id -> now.stream().anyMatch(p -> p.id() == id && !p.pinned())).distinct().toList());
		for ( Piece p : now ) if ( !p.pinned() && !moving.contains(p.id()) ) moving.add(p.id()); // anything left out keeps going, at the end
		List<Long> result = new ArrayList<>();
		int next = 0;
		for ( Piece p : now ) result.add(p.pinned() ? p.id() : moving.get(next++));
		try ( Connection c = store.database().getConnection() ) {
			c.setAutoCommit(false);
			try ( PreparedStatement q = c.prepareStatement("update show_pieces set position = ? where studio_id = ? and id = ?") ) {
				for ( int i = 0; i < result.size(); i++ ) {
					q.setInt(1, i);
					q.setLong(2, store.studio());
					q.setLong(3, result.get(i));
					q.addBatch();
				}
				q.executeBatch();
				c.commit();
			} catch ( SQLException e ) {
				c.rollback();
				throw e;
			}
		}

	}

	static int gap ( PostgresStore store, String production ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select gap from show_settings where studio_id = ? and production = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? r.getInt(1) : 2;
			}
		}

	}

	static void gap ( PostgresStore store, String production, int gap ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "insert into show_settings (studio_id, production, gap) values (?, ?, ?) on conflict (studio_id, production) do update set gap = excluded.gap") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			q.setInt(3, gap);
			q.executeUpdate();
		}

	}

	/** Overrides a tight change (on), or takes the override back. */
	static void override ( PostgresStore store, String production, String student, long from, long to, String admin, boolean on ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(on
			   ? "insert into quick_change_overrides (studio_id, production, student_id, from_piece, to_piece, by_admin) values (?, ?, ?, ?, ?, ?) on conflict do nothing"
			   : "delete from quick_change_overrides where studio_id = ? and production = ? and student_id = ? and from_piece = ? and to_piece = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			q.setString(3, student);
			q.setLong(4, from);
			q.setLong(5, to);
			if ( on ) q.setString(6, admin);
			q.executeUpdate();
		}

	}

	private static Set<String> overrides ( PostgresStore store, String production ) throws SQLException {

		Set<String> keys = new HashSet<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select student_id, from_piece, to_piece from quick_change_overrides where studio_id = ? and production = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, production);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) keys.add(r.getString(1) + ":" + r.getLong(2) + ":" + r.getLong(3));
			}
		}
		return keys;

	}

	/** Who dances a role in each occasion: each performance (with the cast it uses for that role), or each cast when there are no performances. */
	static Map<String, Map<String, List<String>>> dancers ( ProductionEntity p, List<String> roles ) throws Exception {

		CastRegistry casts = p.getCastsRegistry();
		Map<String, Map<String, List<String>>> byOccasion = new LinkedHashMap<>();
		if ( !p.getAllPerformances().isEmpty() ) {
			for ( String performance : p.getAllPerformances() ) {
				Map<String, List<String>> byRole = new LinkedHashMap<>();
				for ( String role : roles ) {
					String cast = p.getCastFor(performance, role);
					byRole.put(role, "None".equals(cast) ? Arrays.asList(p.getStudentsByRole(role)) : casts.getStudents(casts.getCastID(cast), role));
				}
				byOccasion.put(performance, byRole);
			}
		} else {
			for ( String cast : p.getAllCasts() ) {
				Map<String, List<String>> byRole = new LinkedHashMap<>();
				for ( String role : roles ) byRole.put(role, casts.getStudents(casts.getCastID(cast), role));
				byOccasion.put(cast, byRole);
			}
		}
		return byOccasion;

	}

	/** Every tight change in the show (each with whether it's a conflict), in show order. */
	static List<Change> changes ( PostgresStore store, String production, ProductionEntity p ) throws Exception {

		List<Piece> pieces = pieces(store, production);
		int gap = gap(store, production);
		Set<String> overridden = overrides(store, production);
		List<String> roles = pieces.stream().flatMap(x -> x.roles().stream()).distinct().toList();
		ProductionCostumesRegistry costumes = p.getCostumeAssignments();
		Map<String, Change> found = new LinkedHashMap<>();
		for ( var occasion : dancers(p, roles).entrySet() ) {
			Map<String, List<Object[]>> trail = new LinkedHashMap<>(); // student → [piece, role] in show order
			for ( Piece piece : pieces )
				for ( String role : piece.roles() )
					for ( String s : occasion.getValue().getOrDefault(role, List.of()) ) trail.computeIfAbsent(s, k -> new ArrayList<>()).add(new Object[]{ piece, role });
			for ( var t : trail.entrySet() ) {
				List<Object[]> steps = t.getValue();
				for ( int i = 1; i < steps.size(); i++ ) {
					Piece a = (Piece) steps.get(i - 1)[0], b = (Piece) steps.get(i)[0];
					String ra = (String) steps.get(i - 1)[1], rb = (String) steps.get(i)[1];
					if ( a.id() == b.id() ) continue; // two roles in one piece: no change between them
					Set<String> wa = worn(costumes, ra, t.getKey()), wb = worn(costumes, rb, t.getKey());
					if ( !wa.isEmpty() && wa.equals(wb) ) continue; // the same costume: nothing to change
					int between = b.position() - a.position() - 1;
					if ( between >= gap ) continue;
					boolean breather = pieces.subList(a.position() + 1, b.position()).stream().anyMatch(Piece::breather);
					String key = t.getKey() + ":" + a.id() + ":" + b.id();
					Change known = found.get(key);
					if ( known != null ) known.occasions().add(occasion.getKey());
					else found.put(key, new Change(t.getKey(), a, ra, b, rb, between, !breather, overridden.contains(key), new TreeSet<>(Set.of(occasion.getKey()))));
				}
			}
		}
		return new ArrayList<>(found.values());

	}

	/** The costume pieces a student wears for a role (their inventory IDs). */
	private static Set<String> worn ( ProductionCostumesRegistry costumes, String role, String student ) {

		Set<String> ids = new TreeSet<>();
		for ( String a : costumes.forStudent(role, student) ) ids.add(costumes.getFieldValue(a, COSTUME));
		return ids;

	}

	/** "Tutu COSTUME-0003" style names for a student's costume in a role, or the role when no costume is assigned. */
	static String wearing ( ProductionEntity p, String role, String student ) {

		CostumesRegistry inventory = EntityMapper.get(CostumesRegistry.class);
		List<String> names = new ArrayList<>();
		for ( String id : worn(p.getCostumeAssignments(), role, student) ) names.add(inventory.idTaken(id) ? inventory.getFieldValue(id, NAME) : id);
		return names.isEmpty() ? role + " costume" : String.join(" + ", names);

	}

	/** The show's pieces, roles and overrides, for the studio's data download. */
	static String csv ( PostgresStore store ) throws SQLException {

		StringBuilder csv = new StringBuilder("production,position,piece,kind,roles,pinned\n");
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
			   select p.production, p.position, p.name, case when p.intermission then 'intermission' when p.long_enough then 'long enough for a change' else 'piece' end,
			   coalesce((select string_agg(role, '; ' order by role) from piece_roles r where r.piece_id = p.id), ''), p.pinned::text
			   from show_pieces p where p.studio_id = ? order by p.production, p.position""") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) csv.append(String.join(",", Rosters.cell(r.getString(1)), Rosters.cell(String.valueOf(r.getInt(2) + 1)), Rosters.cell(r.getString(3)),
					   Rosters.cell(r.getString(4)), Rosters.cell(r.getString(5)), Rosters.cell(r.getString(6)))).append('\n');
			}
		}
		return csv.toString();

	}

}
