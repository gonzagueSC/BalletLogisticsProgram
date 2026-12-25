package server;

import Core.Databases.EntityMapper;
import Core.Databases.Migrations;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Brings a studio's desktop data folder onto the server, unchanged. Run by hand, or from a sign-up's upload (PublicSite):
 *   Importer <desktop data folder> <studio subdomain> [DATA_DIR]
 * With DATABASE_URL (and DATABASE_USER, DATABASE_PASSWORD) set it imports into the database; otherwise into a folder
 * under DATA_DIR (development). It checks the folder is PointeHQ data and not suspiciously large, refuses links and
 * anything that would overwrite an existing studio, copies the files, runs the migrations, and prints a summary to
 * compare with the desktop app. A studio isn't served until its import has finished.
 */
public final class Importer {

	private Importer () { }

	private static final int MOST_FILES = 50_000;
	static final String UPLOADS = "Uploads/"; // in a web download: uploaded files and signatures.csv, never imported as data
	static final String MOVED_MARKER = "movedTo"; // the file the desktop checks at start (control.Main.movedTo)
	private static final long MOST_BYTES = 1_000_000_000L; // 1 GB: far beyond any studio's data, so anything bigger is a mistake

	public static void main ( String[] args ) throws Exception {

		System.setProperty("pointehq.server", "true");
		System.setProperty("java.awt.headless", "true");
		if ( args.length < 2 ) {
			System.err.println("Usage: Importer <desktop data folder> <studio subdomain> [DATA_DIR]");
			System.exit(2);
		}
		Path source = Path.of(args[0]);
		if ( System.getenv("DATABASE_URL") != null ) System.out.println(importStudio(source, args[1], Database.fromEnvironment(), Keys.fromEnvironment()));
		else System.out.println(importStudio(source, args[1], Path.of(args.length > 2 ? args[2] : System.getenv().getOrDefault("DATA_DIR", "server-data"))));

	}

	/** The files of a desktop data folder, after checking it's safe and sensible to import. */
	private static List<Path> checkedFiles ( Path source, String key ) throws IOException {

		if ( !StudioDirectory.validKey(key) ) throw new IllegalArgumentException("\"" + key + "\" isn't a usable subdomain: lowercase letters, digits and hyphens.");
		if ( !Files.isRegularFile(source.resolve("config")) || !Files.isDirectory(source.resolve("Data")) )
			throw new IllegalArgumentException(source + " doesn't look like PointeHQ data (no config file and Data folder).");
		List<Path> files;
		try ( Stream<Path> all = Files.walk(source) ) { files = all.toList(); }
		long bytes = 0;
		for ( Path file : files ) {
			if ( Files.isSymbolicLink(file) ) throw new SecurityException("The data folder contains a link (" + source.relativize(file) + "); refusing to follow it.");
			if ( Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ) bytes += Files.size(file);
		}
		if ( files.size() > MOST_FILES || bytes > MOST_BYTES ) throw new IllegalArgumentException("The data folder is far larger than a studio's data; check it's the right folder.");
		Path moved = source.resolve(MOVED_MARKER); // the desktop's "moved to the web" note stays on the desktop
		return files.stream().filter(f -> !f.equals(moved)).toList();

	}

	/** Development: copies source into dataDir/key as a new studio and returns its summary. */
	static String importStudio ( Path source, String key, Path dataDir ) throws Exception {

		List<Path> files = checkedFiles(source, key);
		Path target = dataDir.resolve(key);
		if ( Files.exists(target) ) throw new IllegalStateException("The studio \"" + key + "\" already exists; nothing was changed.");
		Files.createDirectories(dataDir);
		Path staging = Files.createTempDirectory(dataDir, "." + key + "-importing-"); // only renamed into place once complete
		try {
			for ( Path file : files ) {
				Path copy = staging.resolve(source.relativize(file).toString());
				if ( Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS) ) Files.createDirectories(copy);
				else Files.copy(file, copy, LinkOption.NOFOLLOW_LINKS);
			}
			Files.move(staging, target);
		} catch ( IOException e ) {
			deleteTree(staging);
			throw e;
		}
		return summary(key, new Studio(target.toFile()), List.of());

	}

	/** Production: loads source into the database as a new studio, served only once complete; returns its summary. */
	static String importStudio ( Path source, String key, DataSource database, Keys keys ) throws Exception { return importStudio(source, key, database, keys, "active", ""); }

	/** As above, leaving the studio in status ("active", or "pending" for a sign-up until its first payment). */
	static String importStudio ( Path source, String key, DataSource database, Keys keys, String status, String email ) throws Exception {

		List<Path> files = checkedFiles(source, key);
		long id = newStudio(database, keys, key, email);
		File root = new File("/pointehq-studios", key);
		PostgresStore store = new PostgresStore(database, keys, id, root);
		List<String> skipped = new ArrayList<>();
		try {
			for ( Path file : files ) {
				if ( !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ) continue;
				String relative = source.relativize(file).toString();
				if ( relative.replace(File.separatorChar, '/').startsWith(UPLOADS) ) { // a web download's files and signatures: kept by the studio, not data
					skipped.add(relative);
					continue;
				}
				String text = utf8(Files.readAllBytes(file));
				if ( text == null ) { // pictures (the studio logo): not data, uploaded again in the web admin
					skipped.add(relative);
					continue;
				}
				try ( Writer out = store.writer(new File(root, relative), false) ) { out.write(text); }
			}
			String result = summary(key, new Studio(root, store), skipped);
			Accounts.update(database, "update studios set status = ? where id = ?", status, id);
			return result;
		} catch ( Exception e ) {
			discard(database, keys, id); // a failed import leaves nothing behind
			throw e;
		}

	}

	/** A new, not yet served studio row with its own encryption key; refused when the subdomain is taken. */
	static long newStudio ( DataSource database, Keys keys, String key, String email ) throws SQLException {

		try ( Connection c = database.getConnection();
		      PreparedStatement q = c.prepareStatement("insert into studios (subdomain, email) values (?, ?) on conflict (subdomain) do nothing returning id") ) {
			q.setString(1, key);
			q.setString(2, email);
			try ( ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) throw new IllegalStateException("The studio \"" + key + "\" already exists; nothing was changed.");
				long id = r.getLong(1);
				try {
					keys.create(id);
				} catch ( RuntimeException e ) { // no key, no studio: the address stays free
					Accounts.update(database, "delete from studios where id = ?", id);
					throw e;
				}
				return id;
			}
		}

	}

	/** Removes a studio and all its documents, its key first (a failed import, an unpaid sign-up, a deleted studio). */
	static void discard ( DataSource database, Keys keys, long id ) throws SQLException {

		keys.destroy(id);
		try ( Connection c = database.getConnection() ) {
			c.setAutoCommit(false);
			try {
				try ( PreparedStatement q = c.prepareStatement("select set_config('pointehq.erasing_studio', ?, true)") ) { // lets this transaction remove signatures and form files
					q.setString(1, String.valueOf(id));
					q.executeQuery();
				}
				for ( String sql : List.of("delete from ledger_lines where studio_id = ?", "delete from ledger_entries where studio_id = ?",
					   "delete from ledger_accounts where studio_id = ?", "delete from family_students where studio_id = ?", "delete from roster_changes where studio_id = ?",
					   "delete from class_limits where studio_id = ?", "delete from promotion_reviews where studio_id = ?", "delete from mail_outbox where studio_id = ?", "delete from autopay_runs where studio_id = ?",
					   "delete from autopays where studio_id = ?", "delete from autopay_authorizations where studio_id = ?", "delete from stripe_payments where studio_id = ?",
					   "delete from payment_settings where studio_id = ?", "delete from quick_change_overrides where studio_id = ?",
					   "delete from piece_roles where studio_id = ?", "delete from show_pieces where studio_id = ?", "delete from show_settings where studio_id = ?", "delete from training_done where studio_id = ?",
					   "delete from trainings where studio_id = ?", "delete from scholarship_uses where studio_id = ?", "delete from scholarship_awards where studio_id = ?",
					   "delete from scholarship_funds where studio_id = ?", "delete from volunteer_hour_outcomes where studio_id = ?", "delete from volunteer_periods where studio_id = ?",
					   "delete from volunteer_hour_logs where studio_id = ?", "delete from volunteer_shifts where studio_id = ?", "delete from volunteer_jobs where studio_id = ?",
					   "delete from volunteer_requirements where studio_id = ?", "delete from show_venues where studio_id = ?", "delete from dressing_assignments where studio_id = ?",
					   "delete from dressing_rooms where studio_id = ?", "delete from backstage_now where studio_id = ?", "delete from venues where studio_id = ?",
					   "delete from background_check_roles where studio_id = ?", "delete from volunteers where studio_id = ?", "delete from account_links where studio_id = ?", "delete from tuition_charges where studio_id = ?", "delete from tuition_prices where studio_id = ?", "delete from tuition_settings where studio_id = ?", "delete from masterclass_signups where studio_id = ?", "delete from masterclasses where studio_id = ?", "delete from guest_teachers where studio_id = ?",
					   "delete from punch_alerts where studio_id = ?", "delete from punch_cards where studio_id = ?", "delete from punch_card_types where studio_id = ?", "delete from strikes where studio_id = ?", "delete from strike_settings where studio_id = ?", "delete from meeting_slots where studio_id = ?", "delete from two_step_devices where studio_id = ?", "delete from two_step where studio_id = ?", "delete from workspaces where studio_id = ?", "delete from offline_payments where studio_id = ?", "delete from active_weeks where studio_id = ?", "delete from goals where studio_id = ?", "delete from languages where studio_id = ?", "delete from pay_lines where studio_id = ?", "delete from pay_periods where studio_id = ?", "delete from pay_setups where studio_id = ?", "delete from pay_settings where studio_id = ?", "delete from stock_moves where studio_id = ?", "delete from sale_lines where studio_id = ?", "delete from sales where studio_id = ?", "delete from sale_stock where studio_id = ?", "delete from sale_items where studio_id = ?", "delete from sale_settings where studio_id = ?", "delete from travel_times where studio_id = ?", "delete from kiosk_campuses where studio_id = ?", "delete from room_campuses where studio_id = ?", "delete from locations where studio_id = ?", "delete from campuses where studio_id = ?", "delete from closures where studio_id = ?", "delete from lessons where studio_id = ?", "delete from lesson_request_students where studio_id = ?", "delete from lesson_requests where studio_id = ?", "delete from lesson_blocks where studio_id = ?", "delete from lesson_rates where studio_id = ?", "delete from lesson_settings where studio_id = ?", "delete from fitting_dancers where studio_id = ?", "delete from fittings where studio_id = ?", "delete from production_fee_charges where studio_id = ?", "delete from production_fees where studio_id = ?", "delete from costume_set_pieces where studio_id = ?", "delete from costume_sets where studio_id = ?", "delete from costume_lists where studio_id = ?", "delete from costume_pieces where studio_id = ?", "delete from costume_colors where studio_id = ?", "delete from costume_tags where studio_id = ?", "delete from costume_alterations where studio_id = ?", "delete from costume_checkouts where studio_id = ?", "delete from costume_rentals where studio_id = ?", "delete from cover_uses where studio_id = ?", "delete from covers where studio_id = ?", "delete from season_registrations where studio_id = ?", "delete from seasons where studio_id = ?", "delete from late_fees where studio_id = ?", "delete from calendar_feeds where studio_id = ?", "delete from statement_years where studio_id = ?", "delete from late_fee_rules where studio_id = ?", "delete from waitlist where studio_id = ?", "delete from substitutes where studio_id = ?", "delete from studio_numbers where studio_id = ?", "delete from weekly_email_off where studio_id = ?", "delete from report_cards where studio_id = ?", "delete from report_skills where studio_id = ?", "delete from terms where studio_id = ?", "delete from injuries where studio_id = ?", "delete from absences where studio_id = ?", "delete from message_pauses where studio_id = ?", "delete from message_reports where studio_id = ?", "delete from messages where studio_id = ?", "delete from message_reads where studio_id = ?",
					   "delete from trials where studio_id = ?", "delete from trial_levels where studio_id = ?", "delete from trial_settings where studio_id = ?",
					   "delete from ticket_comp_claims where studio_id = ?", "delete from tickets where studio_id = ?", "delete from ticket_orders where studio_id = ?",
					   "delete from ticket_types where studio_id = ?", "delete from ticket_performances where studio_id = ?", "delete from ticket_events where studio_id = ?",
					   "delete from intensive_applications where studio_id = ?", "delete from intensive_sessions where studio_id = ?",
					   "delete from intensive_levels where studio_id = ?", "delete from intensives where studio_id = ?", "delete from callbacks where studio_id = ?",
					   "delete from audition_marks where studio_id = ?", "delete from auditioner_roles where studio_id = ?", "delete from auditioners where studio_id = ?",
					   "delete from audition_roles where studio_id = ?", "delete from show_auditions where studio_id = ?", "delete from reports where studio_id = ?", "delete from families where studio_id = ?",
					   "delete from signatures where studio_id = ?", "delete from studio_setup where studio_id = ?", "delete from files where studio_id = ?", "delete from documents where studio_id = ?", "delete from studios where id = ?") )
					try ( PreparedStatement q = c.prepareStatement(sql) ) {
						q.setLong(1, id);
						q.executeUpdate();
					}
				c.commit();
			} catch ( SQLException e ) {
				c.rollback();
				throw e;
			}
		}

	}

	/** Runs the migrations inside the studio and describes what was imported. */
	private static String summary ( String key, Studio studio, List<String> skipped ) throws Exception {

		return studio.run(() -> {
			if ( !Migrations.run() ) throw new IllegalStateException("This data was saved by a newer version of PointeHQ than the server; update the server first.");
			return "Imported \"" + key + "\": "
				   + EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().size() + " students, "
				   + EntityMapper.get(AdminRegistry.class).getAllAdminNames().size() + " admins, "
				   + EntityMapper.get(SchedulesRegistry.class).getActiveClassIDs().size() + " running classes, "
				   + EntityMapper.get(TuitionEntriesRegistry.class).getOrderedIDs().size() + " tuition entries."
				   + (skipped.isEmpty() ? "" : " Not imported (pictures, to upload again): " + String.join(", ", skipped) + ".");
		});

	}

	/** The text in bytes, or null when they aren't valid UTF-8 text (a picture). */
	private static String utf8 ( byte[] bytes ) {

		try {
			return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
				   .decode(ByteBuffer.wrap(bytes)).toString();
		} catch ( CharacterCodingException e ) {
			return null;
		}

	}

	private static void deleteTree ( Path root ) throws IOException {

		if ( !Files.exists(root) ) return;
		try ( Stream<Path> all = Files.walk(root) ) {
			for ( Path p : all.sorted(java.util.Comparator.reverseOrder()).toList() ) Files.deleteIfExists(p);
		}

	}

}
