package server;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Show auditions: one audition class where each dancer tries out for the roles they chose. Numbers go out in sign-up
 * order (an outside dancer's once their fee is paid). Each judge marks each dancer against the rubric; a dancer's score
 * for a role is the judges' average with the role's own weights (a category not weighted counts once), from the callback
 * round when they had one for that role. The best for a role, as many as it needs, are recommended; casting stays the
 * director's choice. Callbacks are optional, per role, each with a time.
 */
final class ShowAuditions {

	private ShowAuditions () { }

	private static final JsonMapper JSON = JsonMapper.builder().build();

	record Category( String name, int max ) { }

	record Audition( long id, String name, String production, LocalDate heldOn, String details, boolean outside, long fee, boolean open, List<String> judges,
	                 List<Category> rubric, boolean callbacksPublished, boolean castPublished ) { }

	record Role( String role, int spots, Map<String, Double> weights ) { }

	record Auditioner( long id, Integer number, String student, String account, String name, String email, String phone, String video, boolean paid, boolean withdrawn, List<String> roles ) {

		String label () { return (number == null ? "–" : "#" + number) + " " + name; }

	}

	/** A dancer's score for a role, and whether it's from callbacks. */
	record Ranked( Auditioner who, double score, boolean callback ) { }

	private static <T> T read ( String json, TypeReference<T> type ) {

		try {
			return JSON.readValue(json, type);
		} catch ( Exception e ) {
			throw new IllegalStateException("A stored audition setting couldn't be read", e);
		}

	}

	static String json ( Object value ) {

		try {
			return JSON.writeValueAsString(value);
		} catch ( Exception e ) {
			throw new IllegalStateException(e);
		}

	}

	private static String opened ( PostgresStore store, Object sealed, String about ) { return sealed == null ? "" : new String(store.open((byte[]) sealed, about), StandardCharsets.UTF_8); }

	static byte[] sealed ( PostgresStore store, String text, String about ) { return text == null || text.isBlank() ? null : store.seal(text.strip().getBytes(StandardCharsets.UTF_8), about); }

	// ---- auditions ----

	private static final String AUDITION = "select id, name, production, held_on, details, outside, fee, open, judges, rubric, callbacks_published, cast_published from show_auditions where studio_id = {studio}";

	private static Audition audition ( Object[] r ) {

		List<String> judges = Arrays.stream(((String) r[8]).split(",")).map(String::strip).filter(j -> !j.isEmpty()).toList();
		return new Audition(((Number) r[0]).longValue(), (String) r[1], (String) r[2], r[3] == null ? null : ((java.sql.Date) r[3]).toLocalDate(), (String) r[4], (Boolean) r[5],
			   ((Number) r[6]).longValue(), (Boolean) r[7], judges, read((String) r[9], new TypeReference<List<Category>>() { }), r[10] != null, r[11] != null);

	}

	static List<Audition> all ( PostgresStore store ) throws SQLException {

		List<Audition> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, AUDITION + " order by held_on desc nulls last, id desc") ) list.add(audition(r));
		return list;

	}

	static Audition audition ( PostgresStore store, long id ) throws SQLException {

		List<Object[]> rows = Sql.rows(store, AUDITION + " and id = ?", id);
		return rows.isEmpty() ? null : audition(rows.getFirst());

	}

	static long create ( PostgresStore store, String name, String production, LocalDate heldOn, String details ) throws SQLException {

		return Sql.one(store, "insert into show_auditions (studio_id, name, production, held_on, details, rubric) values ({studio}, ?, ?, ?, ?, ?) returning id", name, production,
			   heldOn == null ? null : java.sql.Date.valueOf(heldOn), details, json(List.of(new Category("Technique", 10), new Category("Performance", 10))));

	}

	// ---- roles ----

	static List<Role> roles ( PostgresStore store, long audition ) throws SQLException {

		List<Role> roles = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select role, spots, weights from audition_roles where studio_id = {studio} and audition_id = ? order by role", audition) )
			roles.add(new Role((String) r[0], ((Number) r[1]).intValue(), read((String) r[2], new TypeReference<LinkedHashMap<String, Double>>() { })));
		return roles;

	}

	static void role ( PostgresStore store, long audition, String role, int spots, Map<String, Double> weights ) throws SQLException {

		Sql.update(store, "insert into audition_roles (studio_id, audition_id, role, spots, weights) values ({studio}, ?, ?, ?, ?) "
			   + "on conflict (audition_id, role) do update set spots = excluded.spots, weights = excluded.weights", audition, role, spots, json(weights));

	}

	/** "Acting=2, Technique=1.5" into weights for the rubric's categories; null when it doesn't read. */
	static Map<String, Double> weights ( String text, List<Category> rubric ) {

		Map<String, Double> weights = new LinkedHashMap<>();
		if ( text == null || text.isBlank() ) return weights;
		for ( String part : text.split(",") ) {
			String[] pair = part.split("=");
			if ( pair.length != 2 ) return null;
			String category = pair[0].strip();
			if ( rubric.stream().noneMatch(c -> c.name().equals(category)) ) return null;
			try {
				double w = Double.parseDouble(pair[1].strip());
				if ( w < 0 || w > 10 ) return null;
				weights.put(category, w);
			} catch ( NumberFormatException e ) {
				return null;
			}
		}
		return weights;

	}

	// ---- dancers ----

	static List<Auditioner> auditioners ( PostgresStore store, long audition ) throws SQLException {

		Map<Long, List<String>> roles = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select r.auditioner_id, r.role from auditioner_roles r join auditioners a on a.id = r.auditioner_id where r.studio_id = {studio} and a.audition_id = ? order by r.role", audition) )
			roles.computeIfAbsent(((Number) r[0]).longValue(), k -> new ArrayList<>()).add((String) r[1]);
		List<Auditioner> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, number, student_id, account, name, email, phone, video, paid, withdrawn from auditioners where studio_id = {studio} and audition_id = ? "
			   + "order by number nulls last, id", audition) ) {
			long id = ((Number) r[0]).longValue();
			list.add(new Auditioner(id, r[1] == null ? null : ((Number) r[1]).intValue(), (String) r[2], (String) r[3], opened(store, r[4], "auditioner"), opened(store, r[5], "auditioner-email"),
				   opened(store, r[6], "auditioner-phone"), (String) r[7], (Boolean) r[8], (Boolean) r[9], roles.getOrDefault(id, List.of())));
		}
		return list;

	}

	static Auditioner auditioner ( PostgresStore store, long audition, long id ) throws SQLException {

		return auditioners(store, audition).stream().filter(a -> a.id() == id).findFirst().orElse(null);

	}

	/** Signs a dancer up for these roles; paid ones get the next number now, unpaid ones when their fee is paid. Returns the dancer's id. */
	static long signUp ( PostgresStore store, long audition, String student, String account, String name, String email, String phone, String video, List<String> roles, boolean paid ) throws SQLException {

		long id = Sql.one(store, "insert into auditioners (studio_id, audition_id, student_id, account, name, email, phone, video, paid) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
			   audition, student, account, sealed(store, name, "auditioner"), sealed(store, email, "auditioner-email"), sealed(store, phone, "auditioner-phone"), video, paid);
		for ( String role : roles ) Sql.update(store, "insert into auditioner_roles (studio_id, auditioner_id, role) values ({studio}, ?, ?) on conflict do nothing", id, role);
		if ( paid ) number(store, audition, id);
		return id;

	}

	/** Gives the dancer the next number, once (a second call keeps theirs). */
	static int number ( PostgresStore store, long audition, long id ) throws SQLException {

		for ( int tries = 0; ; tries++ ) {
			Long have = Sql.one(store, "select number from auditioners where studio_id = {studio} and id = ?", id);
			if ( have != null ) return have.intValue();
			try {
				Sql.update(store, "update auditioners set number = (select coalesce(max(number), 0) + 1 from auditioners where studio_id = {studio} and audition_id = ?), paid = true "
					   + "where studio_id = {studio} and id = ? and number is null", audition, id);
			} catch ( SQLException taken ) { // someone took that number at the same moment: the next one
				if ( tries >= 5 ) throw taken;
			}
		}

	}

	// ---- marks and scores ----

	/** dancer → round → judge → category → mark. */
	static Map<Long, Map<Integer, Map<String, Map<String, Double>>>> marks ( PostgresStore store, long audition ) throws SQLException {

		Map<Long, Map<Integer, Map<String, Map<String, Double>>>> marks = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select m.auditioner_id, m.round, m.judge, m.scores from audition_marks m join auditioners a on a.id = m.auditioner_id where m.studio_id = {studio} and a.audition_id = ?", audition) )
			marks.computeIfAbsent(((Number) r[0]).longValue(), k -> new HashMap<>()).computeIfAbsent(((Number) r[1]).intValue(), k -> new LinkedHashMap<>())
				   .put((String) r[2], read((String) r[3], new TypeReference<LinkedHashMap<String, Double>>() { }));
		return marks;

	}

	static void mark ( PostgresStore store, long auditioner, int round, String judge, Map<String, Double> scores, String notes ) throws SQLException {

		Sql.update(store, "insert into audition_marks (studio_id, auditioner_id, round, judge, scores, notes) values ({studio}, ?, ?, ?, ?, ?) "
			   + "on conflict (auditioner_id, round, judge) do update set scores = excluded.scores, notes = excluded.notes, at = now()", auditioner, round, judge, json(scores), sealed(store, notes, "audition-notes"));

	}

	/** The judges' average of the weighted total; null when no judge marked them. */
	static Double score ( Map<String, Map<String, Double>> byJudge, Map<String, Double> weights ) {

		if ( byJudge == null || byJudge.isEmpty() ) return null;
		double sum = 0;
		for ( Map<String, Double> one : byJudge.values() ) for ( var c : one.entrySet() ) sum += c.getValue() * weights.getOrDefault(c.getKey(), 1.0);
		return sum / byJudge.size();

	}

	/** The dancers trying out for a role, best first, with their score (from callbacks when they had one for it). */
	static List<Ranked> ranked ( PostgresStore store, long audition, Role role ) throws SQLException {

		var marks = marks(store, audition);
		List<Long> calledBack = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select auditioner_id from callbacks where studio_id = {studio} and audition_id = ? and role = ?", audition, role.role()) ) calledBack.add(((Number) r[0]).longValue());
		List<Ranked> ranked = new ArrayList<>();
		for ( Auditioner a : auditioners(store, audition) ) {
			if ( a.withdrawn() || !a.roles().contains(role.role()) ) continue;
			Map<Integer, Map<String, Map<String, Double>>> mine = marks.getOrDefault(a.id(), Map.of());
			boolean callback = calledBack.contains(a.id()) && mine.containsKey(2);
			Double s = score(mine.get(callback ? 2 : 1), role.weights());
			ranked.add(new Ranked(a, s == null ? -1 : s, callback));
		}
		ranked.sort(Comparator.comparingDouble((Ranked r) -> -r.score()).thenComparing(r -> r.who().number() == null ? Integer.MAX_VALUE : r.who().number()));
		return ranked;

	}

	// ---- callbacks ----

	/** role → [dancer id, slot]. */
	static Map<String, List<Object[]>> callbacks ( PostgresStore store, long audition ) throws SQLException {

		Map<String, List<Object[]>> callbacks = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select role, auditioner_id, slot from callbacks where studio_id = {studio} and audition_id = ? order by role, slot", audition) )
			callbacks.computeIfAbsent((String) r[0], k -> new ArrayList<>()).add(new Object[]{ ((Number) r[1]).longValue(), r[2] });
		return callbacks;

	}

	/** Everything about the show auditions, for the studio's data download (names stay out: they're in the students' data or sealed). */
	static String csv ( PostgresStore store ) throws SQLException {

		StringBuilder csv = new StringBuilder("audition,number,student,roles,paid,withdrawn\n");
		for ( Object[] r : Sql.rows(store, "select s.name, a.number, coalesce(a.student_id, 'outside'), coalesce((select string_agg(role, '; ' order by role) from auditioner_roles x where x.auditioner_id = a.id), ''), "
			   + "a.paid::text, a.withdrawn::text from auditioners a join show_auditions s on s.id = a.audition_id where a.studio_id = {studio} order by s.id, a.number") )
			csv.append(String.join(",", Arrays.stream(r).map(v -> Rosters.cell(v == null ? "" : String.valueOf(v))).toList())).append('\n');
		return csv.toString();

	}

}
