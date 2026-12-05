package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Volunteers, mostly for shows. Anyone with an account here can volunteer; the studio approves them, and before working a
 * show they finish its trainings (for every show, that show, or its venue). A show has jobs, each needing some people per
 * performance; approved, trained volunteers sign up for shifts, whoever runs the event checks them in, and each
 * checked-in shift counts its hours toward the volunteer's family. A show can require hours per family, with a fee per
 * missing hour that staff add once, after the show. Volunteers get a reminder the day before a shift.
 */
final class Volunteers {

	private Volunteers () { }

	static final List<String> USUAL_JOBS = List.of("Costume changer", "Seamstress", "Chaperone");

	record Volunteer( String account, String phone, String forText, Long family, String status, LocalDate checkedOn, LocalDate checkExpires, LocalDate joined ) {

		boolean approved () { return status.equals("approved"); }

		/** "Checked 01/04/2027, until 01/04/2029", or "Not checked". */
		String check () {

			if ( checkedOn == null ) return "Not checked";
			return "Checked " + checkedOn.format(StudentPages.DAY) + (checkExpires == null ? "" : checkExpires.isBefore(LocalDate.now()) ? ", expired " + checkExpires.format(StudentPages.DAY)
				   : ", until " + checkExpires.format(StudentPages.DAY));

		}

	}

	record Training( long id, String name, String kind, String scope, String scopeName, String formId, String link, String instructions ) {

		String what () { return kind.equals("sign") ? "Sign a form" : kind.equals("read") ? "Read or watch" : "Outside course"; }

	}

	record Job( long id, String production, String name, Integer needed, double hours ) { }

	record Shift( long job, String performance, String account, boolean checkedIn ) { }

	// ---- a small SQL helper: every query is per studio, written {studio} (our own number, never anything sent) ----

	private static String scoped ( PostgresStore store, String sql ) { return sql.replace("{studio}", String.valueOf(store.studio())); }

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

	private static String opened ( PostgresStore store, Object sealed, String about ) {

		return sealed == null ? "" : new String(store.open((byte[]) sealed, about), StandardCharsets.UTF_8);

	}

	private static byte[] sealed ( PostgresStore store, String text, String about ) {

		return text == null || text.isBlank() ? null : store.seal(text.strip().getBytes(StandardCharsets.UTF_8), about);

	}

	private static LocalDate day ( Object value ) { return value == null ? null : ((java.sql.Date) value).toLocalDate(); }

	// ---- volunteers ----

	private static final String VOLUNTEER = "select account, phone, for_text, family_id, status, checked_on, check_expires, joined from volunteers where studio_id = {studio}";

	private static Volunteer volunteer ( PostgresStore store, Object[] r ) {

		return new Volunteer((String) r[0], opened(store, r[1], "volunteer-phone"), opened(store, r[2], "volunteer-for"), r[3] == null ? null : ((Number) r[3]).longValue(),
			   (String) r[4], day(r[5]), day(r[6]), ((java.sql.Timestamp) r[7]).toLocalDateTime().toLocalDate());

	}

	static Volunteer volunteer ( PostgresStore store, String account ) throws SQLException {

		List<Object[]> rows = rows(store, VOLUNTEER + " and account = ?", account);
		return rows.isEmpty() ? null : volunteer(store, rows.getFirst());

	}

	static List<Volunteer> all ( PostgresStore store ) throws SQLException {

		List<Volunteer> list = new ArrayList<>();
		for ( Object[] r : rows(store, VOLUNTEER + " order by status = 'approved', joined") ) list.add(volunteer(store, r));
		return list;

	}

	/** Signs an account up to volunteer (pending until the studio approves); signing up again only updates the phone and who it's for. */
	static void join ( PostgresStore store, String account, String phone, String forText, Long family ) throws SQLException {

		update(store, """
			   insert into volunteers (studio_id, account, phone, for_text, family_id) values ({studio}, ?, ?, ?, ?)
			   on conflict (studio_id, account) do update set phone = coalesce(excluded.phone, volunteers.phone), for_text = coalesce(excluded.for_text, volunteers.for_text),
			   family_id = coalesce(volunteers.family_id, excluded.family_id)""", account, sealed(store, phone, "volunteer-phone"), sealed(store, forText, "volunteer-for"), family);

	}

	static void decide ( PostgresStore store, String account, String status, String admin ) throws SQLException {

		update(store, "update volunteers set status = ?, decided_by = ?, decided = now() where studio_id = {studio} and account = ?",
			   status, admin, account);

	}

	static void family ( PostgresStore store, String account, Long family ) throws SQLException {

		update(store, "update volunteers set family_id = ? where studio_id = {studio} and account = ?", family, account);

	}

	/** Records a background check (on and expires), or clears it (on null). */
	static void backgroundCheck ( PostgresStore store, String account, LocalDate on, LocalDate expires, String admin ) throws SQLException {

		update(store, "update volunteers set checked_on = ?, check_expires = ?, checked_by = ? where studio_id = {studio} and account = ?",
			   on == null ? null : java.sql.Date.valueOf(on), expires == null ? null : java.sql.Date.valueOf(expires), on == null ? null : admin, account);

	}

	/** True when the signed-in admin may mark background checks: the top role, or a role the studio chose. */
	static boolean mayCheck ( PostgresStore store ) throws SQLException {

		String role = EntityMapper.get(AdminRegistry.class).roleOf(SignedIn.adminID());
		if ( role == null ) return false;
		if ( EntityMapper.get(AdminRolesRegistry.class).isTopRole(role) ) return true;
		return !rows(store, "select 1 from background_check_roles where studio_id = {studio} and role_id = ?", role).isEmpty();

	}

	static Set<String> checkRoles ( PostgresStore store ) throws SQLException {

		Set<String> roles = new LinkedHashSet<>();
		for ( Object[] r : rows(store, "select role_id from background_check_roles where studio_id = {studio}") ) roles.add((String) r[0]);
		return roles;

	}

	static void checkRole ( PostgresStore store, String role, boolean allowed ) throws SQLException {

		update(store, allowed ? "insert into background_check_roles (studio_id, role_id) values ({studio}, ?) on conflict do nothing"
			   : "delete from background_check_roles where studio_id = {studio} and role_id = ?", role);

	}

	// ---- venues ----

	static Map<Long, String> venues ( PostgresStore store ) throws SQLException {

		Map<Long, String> venues = new LinkedHashMap<>();
		for ( Object[] r : rows(store, "select id, name from venues where studio_id = {studio} order by name") ) venues.put(((Number) r[0]).longValue(), (String) r[1]);
		return venues;

	}

	static Long venue ( PostgresStore store, String production ) throws SQLException {

		List<Object[]> rows = rows(store, "select venue_id from show_venues where studio_id = {studio} and production = ?", production);
		return rows.isEmpty() ? null : ((Number) rows.getFirst()[0]).longValue();

	}

	/** Sets the show's venue: one of the studio's (venue), or a new one by name. */
	static void venue ( PostgresStore store, String production, Long venue, String newName ) throws SQLException {

		if ( newName != null && !newName.isBlank() ) venue = ((Number) rows(store, "insert into venues (studio_id, name) values ({studio}, ?) returning id", newName.strip()).getFirst()[0]).longValue();
		if ( venue == null || !venues(store).containsKey(venue) ) return;
		update(store, "insert into show_venues (studio_id, production, venue_id) values ({studio}, ?, ?) on conflict (studio_id, production) do update set venue_id = excluded.venue_id", production, venue);

	}

	// ---- trainings ----

	private static final String TRAINING = "select id, name, kind, scope, scope_name, form_id, link, instructions from trainings where studio_id = {studio} and not retired";

	private static Training training ( Object[] r ) {

		return new Training(((Number) r[0]).longValue(), (String) r[1], (String) r[2], (String) r[3], (String) r[4], (String) r[5], (String) r[6], (String) r[7]);

	}

	static List<Training> trainings ( PostgresStore store ) throws SQLException {

		List<Training> list = new ArrayList<>();
		for ( Object[] r : rows(store, TRAINING + " order by id") ) list.add(training(r));
		return list;

	}

	static Training training ( PostgresStore store, long id ) throws SQLException {

		List<Object[]> rows = rows(store, TRAINING + " and id = ?", id);
		return rows.isEmpty() ? null : training(rows.getFirst());

	}

	/** The trainings a show needs: every show's, its own, and its venue's. */
	static List<Training> required ( PostgresStore store, String production ) throws SQLException {

		Long venue = venue(store, production);
		return trainings(store).stream().filter(t -> t.scope().equals("all") || t.scope().equals("show") && t.scopeName().equals(production)
			   || t.scope().equals("venue") && venue != null && t.scopeName().equals(String.valueOf(venue))).toList();

	}

	static long addTraining ( PostgresStore store, String name, String kind, String scope, String scopeName, String formId, String link, String instructions ) throws SQLException {

		return ((Number) rows(store, "insert into trainings (studio_id, name, kind, scope, scope_name, form_id, link, instructions) values ({studio}, ?, ?, ?, ?, ?, ?, ?) returning id",
			   name, kind, scope, scopeName, formId, link, instructions).getFirst()[0]).longValue();

	}

	/** The trainings an account has finished: training → how ("signed", "confirmed", "proof", "staff"). */
	static Map<Long, String> done ( PostgresStore store, String account ) throws SQLException {

		Map<Long, String> done = new HashMap<>();
		for ( Object[] r : rows(store, "select training_id, how from training_done where studio_id = {studio} and account = ?", account) ) done.put(((Number) r[0]).longValue(), (String) r[1]);
		return done;

	}

	static Long proof ( PostgresStore store, long training, String account ) throws SQLException {

		List<Object[]> rows = rows(store, "select proof_file from training_done where studio_id = {studio} and training_id = ? and account = ? and proof_file is not null", training, account);
		return rows.isEmpty() ? null : ((Number) rows.getFirst()[0]).longValue();

	}

	static void finish ( PostgresStore store, long training, String account, String how, String typedName, Long proofFile, String admin ) throws SQLException {

		update(store, """
			   insert into training_done (studio_id, training_id, account, how, typed_name, proof_file, by_admin) values ({studio}, ?, ?, ?, ?, ?, ?)
			   on conflict (training_id, account) do update set how = excluded.how, typed_name = excluded.typed_name, proof_file = excluded.proof_file, by_admin = excluded.by_admin, at = now()""",
			   training, account, how, sealed(store, typedName, "training"), proofFile, admin);

	}

	/** Why the account can't work this show yet (waiting for approval, trainings left); empty when they can. */
	static List<String> notYet ( PostgresStore store, String account, String production ) throws SQLException {

		List<String> why = new ArrayList<>();
		Volunteer v = volunteer(store, account);
		if ( v == null ) why.add("Sign up to volunteer first");
		else if ( v.status().equals("declined") ) why.add("The studio didn't take this volunteer on");
		else if ( !v.approved() ) why.add("Waiting for the studio's approval");
		Map<Long, String> done = done(store, account);
		for ( Training t : required(store, production) ) if ( !done.containsKey(t.id()) ) why.add("Training to finish: " + t.name());
		return why;

	}

	// ---- jobs and shifts ----

	static List<Job> jobs ( PostgresStore store, String production ) throws SQLException {

		List<Job> jobs = new ArrayList<>();
		for ( Object[] r : rows(store, "select id, production, name, needed, hours from volunteer_jobs where studio_id = {studio} and production = ? order by id", production) )
			jobs.add(new Job(((Number) r[0]).longValue(), (String) r[1], (String) r[2], r[3] == null ? null : ((Number) r[3]).intValue(), ((Number) r[4]).doubleValue()));
		return jobs;

	}

	static Job job ( PostgresStore store, long id ) throws SQLException {

		List<Object[]> rows = rows(store, "select production from volunteer_jobs where studio_id = {studio} and id = ?", id);
		return rows.isEmpty() ? null : jobs(store, (String) rows.getFirst()[0]).stream().filter(j -> j.id() == id).findFirst().orElse(null);

	}

	static List<Shift> shifts ( PostgresStore store, String production ) throws SQLException {

		List<Shift> shifts = new ArrayList<>();
		for ( Object[] r : rows(store, "select s.job_id, s.performance, s.account, s.checked_in is not null from volunteer_shifts s join volunteer_jobs j on j.id = s.job_id "
			   + "where s.studio_id = {studio} and j.production = ? order by s.performance, j.id", production) )
			shifts.add(new Shift(((Number) r[0]).longValue(), (String) r[1], (String) r[2], (Boolean) r[3]));
		return shifts;

	}

	/** Signs a volunteer up for a shift; false when the job's spots for that performance are taken. */
	static boolean signUp ( PostgresStore store, Job job, String performance, String account ) throws SQLException {

		if ( job.needed() != null && rows(store, "select 1 from volunteer_shifts where studio_id = {studio} and job_id = ? and performance = ?", job.id(), performance).size() >= job.needed() ) return false;
		update(store, "insert into volunteer_shifts (studio_id, job_id, performance, account) values ({studio}, ?, ?, ?) on conflict do nothing", job.id(), performance, account);
		return true;

	}

	static void checkIn ( PostgresStore store, long job, String performance, String account, String admin, boolean came ) throws SQLException {

		update(store, "update volunteer_shifts set checked_in = " + (came ? "now()" : "null") + ", checked_by = ? where studio_id = {studio} and job_id = ? and performance = ? and account = ?",
			   came ? admin : null, job, performance, account);

	}

	// ---- hours per family ----

	/** hours each family owes for the show, fee per missing hour (cents), and whether it was charged. */
	static Object[] requirement ( PostgresStore store, String production ) throws SQLException {

		List<Object[]> rows = rows(store, "select hours, fee_per_hour, charged from volunteer_requirements where studio_id = {studio} and production = ?", production);
		return rows.isEmpty() ? new Object[]{ 0.0, 0L, false } : new Object[]{ ((Number) rows.getFirst()[0]).doubleValue(), ((Number) rows.getFirst()[1]).longValue(), rows.getFirst()[2] != null };

	}

	/** The checked-in hours each family's volunteers worked for the show. */
	static Map<Long, Double> familyHours ( PostgresStore store, String production ) throws SQLException {

		Map<Long, Double> hours = new HashMap<>();
		for ( Object[] r : rows(store, "select v.family_id, sum(j.hours) from volunteer_shifts s join volunteer_jobs j on j.id = s.job_id join volunteers v on v.studio_id = s.studio_id and v.account = s.account "
			   + "where s.studio_id = {studio} and j.production = ? and s.checked_in is not null and v.family_id is not null group by v.family_id", production) )
			hours.put(((Number) r[0]).longValue(), ((Number) r[1]).doubleValue());
		return hours;

	}

	/** The families with a dancer cast in the show. */
	static List<Long> showFamilies ( PostgresStore store, ProductionEntity p ) throws Exception {

		Set<Long> families = new LinkedHashSet<>();
		for ( String role : p.getAllRoles() ) for ( String s : p.getStudentsByRole(role) ) families.add(Families.of(store, s));
		return new ArrayList<>(families);

	}

	/** Adds the fee for missing hours to each family short of the show's requirement, once; returns how many families. */
	static int charge ( PostgresStore store, String production, ProductionEntity p, String admin ) throws Exception {

		Object[] req = requirement(store, production);
		double owed = (double) req[0];
		long fee = (long) req[1];
		if ( (boolean) req[2] || owed <= 0 || fee <= 0 ) return 0;
		Map<Long, Double> worked = familyHours(store, production);
		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		int charged = 0;
		for ( long family : showFamilies(store, p) ) {
			double missing = owed - worked.getOrDefault(family, 0.0);
			Families.Family f = Families.find(store, family);
			if ( missing <= 0 || f == null || f.students().isEmpty() ) continue;
			long cents = Math.round(missing * fee);
			entries.adjust(f.students().getFirst(), false, Payments.dollars(cents), "Volunteer hours short for " + production + ": " + hours(owed - missing) + " of " + hours(owed) + " hours", admin);
			charged++;
		}
		update(store, "update volunteer_requirements set charged = now() where studio_id = {studio} and production = ?", production);
		return charged;

	}

	static String hours ( double h ) { return h == Math.rint(h) ? String.valueOf((long) h) : String.format(java.util.Locale.US, "%.1f", h); }

	// ---- reminders ----

	/** The day before each performance, emails everyone with a shift in it (once). Hourly; safe to repeat. */
	static void remind ( StudioDirectory studios, LocalDate today, java.util.function.Function<String, String> origin ) throws Exception {

		if ( studios.database() == null ) return;
		List<String> keys = new ArrayList<>();
		try ( Connection c = studios.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select distinct s.subdomain from studios s join volunteer_shifts v on v.studio_id = s.id"); ResultSet r = q.executeQuery() ) {
			while ( r.next() ) keys.add(r.getString(1));
		}
		for ( String key : keys ) {
			Studio studio = studios.find(key);
			if ( studio == null ) continue;
			try {
				synchronized ( studio ) {
					studio.run(() -> SignedIn.run(null, () -> {
						remind((PostgresStore) studio.store(), key, today.plusDays(1), origin.apply(key));
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Volunteer reminders failed for a studio: studio=" + key, e);
			}
		}

	}

	private static void remind ( PostgresStore store, String key, LocalDate tomorrow, String origin ) throws Exception {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		String studioName = EntityMapper.get(ConfigEntity.class).studioName();
		for ( Object[] r : rows(store, "select distinct j.production from volunteer_shifts s join volunteer_jobs j on j.id = s.job_id where s.studio_id = {studio}") ) {
			String production = (String) r[0];
			if ( !productions.productionExists(production) ) continue;
			ProductionEntity p = productions.getProduction(production);
			Map<Long, Job> jobs = new HashMap<>();
			for ( Job j : jobs(store, production) ) jobs.put(j.id(), j);
			for ( Shift s : shifts(store, production) ) {
				if ( !tomorrow.equals(date(p, s.performance())) || !parents.getOrderedIDs().contains(s.account()) ) continue;
				String email = parents.getFieldValue(s.account(), EMAIL);
				if ( !Mail.isAddress(email) ) continue;
				Mail.queue(store, studioName, new Mail.Message(email, Payments.studioEmail(store, key), "Tomorrow: " + jobs.get(s.job()).name() + " for " + production,
					   "Hello " + parents.name(s.account()) + ",\n\nA reminder that you're volunteering tomorrow as " + jobs.get(s.job()).name() + " for " + production + " (" + s.performance()
					   + "). Thank you!\n\nYour shifts: " + origin + "/parent/volunteer"), "shift-reminder:" + s.job() + ":" + s.performance() + ":" + s.account());
			}
		}

	}

	/** Volunteers, their shifts and trainings, for the studio's data download. */
	static String csv ( PostgresStore store ) throws SQLException {

		StringBuilder csv = new StringBuilder("kind,account,detail,status,when\n");
		for ( Volunteer v : all(store) )
			csv.append(String.join(",", Rosters.cell("volunteer"), Rosters.cell(v.account()), Rosters.cell(v.phone() + (v.family() == null ? "" : "; family " + v.family())),
				   Rosters.cell(v.status() + "; " + v.check()), Rosters.cell(v.joined().toString()))).append('\n');
		for ( Object[] r : rows(store, "select s.account, j.production || ': ' || j.name || ', ' || s.performance, case when s.checked_in is null then 'signed up' else 'checked in' end, "
			   + "coalesce(s.checked_in::text, '') from volunteer_shifts s join volunteer_jobs j on j.id = s.job_id where s.studio_id = {studio} order by 2") )
			csv.append(String.join(",", Rosters.cell("shift"), Rosters.cell((String) r[0]), Rosters.cell((String) r[1]), Rosters.cell((String) r[2]), Rosters.cell((String) r[3]))).append('\n');
		for ( Object[] r : rows(store, "select d.account, t.name, d.how, d.at::text from training_done d join trainings t on t.id = d.training_id where d.studio_id = {studio} order by 1, 2") )
			csv.append(String.join(",", Rosters.cell("training"), Rosters.cell((String) r[0]), Rosters.cell((String) r[1]), Rosters.cell((String) r[2]), Rosters.cell((String) r[3]))).append('\n');
		return csv.toString();

	}

	/** A performance's date, or null. */
	static LocalDate date ( ProductionEntity p, String performance ) {

		try {
			var registry = p.getPerformancesRegistry();
			String date = registry.getEntryValue(registry.getPerformanceID(performance), DATE.getName());
			return date == null || date.isBlank() ? null : LocalDate.parse(date);
		} catch ( Exception unknown ) {
			return null;
		}

	}

}
