package server;

import Core.Databases.EntityMapper;
import Core.Databases.Studio;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import javax.sql.DataSource;
import java.io.File;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Database check: runs against a real PostgreSQL in a throwaway schema (TEST_DATABASE_URL, TEST_DATABASE_USER,
 * TEST_DATABASE_PASSWORD; skipped when unset). Imports the compatibility sample as two studios and checks that old
 * data reads the same, changes persist, studios can't see each other's documents, folder listings can't be widened
 * with LIKE wildcards, suspended studios aren't served and a failed import leaves nothing behind.
 */
public final class DatabaseCheck {

	private static int failures = 0;

	public static void main ( String[] args ) throws Exception {

		String url = System.getenv("TEST_DATABASE_URL");
		if ( url == null || url.isBlank() ) {
			System.out.println("Database check skipped: TEST_DATABASE_URL isn't set.");
			return;
		}
		Path sample = Path.of(args.length > 0 ? args[0] : "compat/data-v1");
		String schema = "check_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		DataSource database = Database.connect(url, System.getenv("TEST_DATABASE_USER"), System.getenv("TEST_DATABASE_PASSWORD"), schema);
		try {
			run(database, testKeys(schema), sample);
		} finally {
			try ( Connection c = database.getConnection() ) { c.createStatement().execute("drop schema " + schema + " cascade; drop schema if exists " + schema + "_keys cascade"); }
			((AutoCloseable) database).close();
		}
		System.out.println(failures == 0 ? "Database check passed." : failures + " database check(s) failed.");
		System.exit(failures == 0 ? 0 : 1);

	}

	/** Studio keys for a check: their own throwaway schema (dropped with schema + "_keys") and a random master key. */
	static Keys testKeys ( String schema ) {

		byte[] master = new byte[32];
		new java.security.SecureRandom().nextBytes(master);
		return new Keys(Database.connect(System.getenv("TEST_DATABASE_URL"), System.getenv("TEST_DATABASE_USER"), System.getenv("TEST_DATABASE_PASSWORD"), schema + "_keys", Database.KEYS), master);

	}

	private static void run ( DataSource database, Keys keys, Path sample ) throws Exception {

		check(true, "a fresh schema is created from the migrations");
		String alpha = Importer.importStudio(sample, "alpha", database, keys), beta = Importer.importStudio(sample, "beta", database, keys);
		check(alpha.startsWith("Imported \"alpha\": 3 students, 1 admins, 5 running classes, 3 tuition entries."), "the sample imports with the same numbers as on the desktop: " + alpha);
		check(beta.startsWith("Imported \"beta\""), "a second studio imports");
		try {
			Importer.importStudio(sample, "alpha", database, keys);
			check(false, "importing over an existing studio is refused");
		} catch ( IllegalStateException refused ) {
			check(refused.getMessage().contains("already exists"), "importing over an existing studio is refused");
		}

		StudioDirectory studios = StudioDirectory.inDatabase(database, keys);
		Studio a = studios.find("alpha"), b = studios.find("beta");
		String ana = a.run(() -> EntityMapper.get(StudentsRegistryEntity.class).findID("Ana Lopez", "2015-03-01"));
		check(Math.abs(a.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana)) + 25) < 0.005, "old data reads the same from the database (tuition balance)");
		check(a.run(() -> EntityMapper.get(SchedulesRegistry.class).getClassesOn(LocalDate.of(2026, 11, 30)).stream()
			   .anyMatch(c -> "Ballet 1".equals(c.get(Core.Utilities.DataConstants.NAME)) && startsAt(c.get(Core.Utilities.DataConstants.START_TIME), LocalTime.of(16, 30)))),
			   "a one-day class change applies from the database");
		check(a.run(() -> Reports.ReportCatalog.REPORTS.values().stream().allMatch(r -> {
			try {
				r.parts(r.defaultSettings());
				return true;
			} catch ( Exception e ) {
				return false;
			}
		})), "every report builds from database data");

		// changes persist: reopen everything from the database and look again
		a.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).recordPayment(ana, "40", "11/30/2026", "Cash", "", "director"));
		StudioDirectory reopened = StudioDirectory.inDatabase(database, keys);
		double afterA = reopened.find("alpha").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana));
		double afterB = reopened.find("beta").run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana));
		check(Math.abs(afterA - 15) < 0.005 && Math.abs(afterB + 25) < 0.005, "a payment is saved for alpha only: " + afterA + " / " + afterB);

		// encrypted at rest: nothing readable in the database, a sealed document can't be moved, appends and old plain rows still work
		check(count(database, "select count(*) from documents where content is not null") == 0
			   && count(database, "select count(*) from documents where position(convert_to('Lopez', 'UTF8') in sealed) > 0") == 0, "studio data is stored encrypted, with no readable names");
		File stolen = new File(a.folder(), "Data/stolen");
		try ( Writer w = a.store().writer(stolen, false) ) { w.write("alpha only"); }
		execute(database, "insert into documents (studio_id, path, sealed) select (select id from studios where subdomain = 'beta'), path, sealed from documents "
			   + "where path = 'Data/stolen'; insert into documents (studio_id, path, sealed) select studio_id, 'Data/moved', sealed from documents where path = 'Data/stolen' "
			   + "and studio_id = (select id from studios where subdomain = 'alpha')");
		check(unreadable(b.store(), new File(b.folder(), "Data/stolen")) && unreadable(a.store(), new File(a.folder(), "Data/moved")),
			   "a sealed document copied to another studio or path can't be opened");
		execute(database, "delete from documents where path in ('Data/stolen', 'Data/moved')");
		File log = new File(a.folder(), "Data/appended");
		for ( String part : List.of("one,", "two") ) try ( Writer w = a.store().writer(log, true) ) { w.write(part); }
		check(text(a.store(), log).equals("one,two"), "appending to an encrypted document keeps what was there");
		execute(database, "insert into documents (studio_id, path, content) values ((select id from studios where subdomain = 'alpha'), 'Data/plain', 'saved before encryption')");
		PostgresStore.sealPlainDocuments(database, keys);
		check(text(a.store(), new File(a.folder(), "Data/plain")).equals("saved before encryption") && count(database, "select count(*) from documents where content is not null") == 0,
			   "documents saved before encryption are sealed at start-up and read the same");

		// documents are per studio, and paths can't leave the studio
		File betaRoot = b.folder();
		try ( Writer w = b.store().writer(new File(betaRoot, "Data/only-beta"), false) ) { w.write("secret"); }
		check(!a.store().exists(new File(a.folder(), "Data/only-beta")), "alpha can't see beta's documents");
		try {
			a.store().exists(new File(a.folder(), "../beta/Data/only-beta"));
			check(false, "a path with .. can't reach another studio");
		} catch ( SecurityException refused ) {
			check(true, "a path with .. can't reach another studio");
		}

		// LIKE wildcards in names can't widen a listing
		for ( String path : List.of("Data/a_b/x", "Data/aXb/y", "Data/a%b/z") )
			try ( Writer w = a.store().writer(new File(a.folder(), path), false) ) { w.write(""); }
		List<String> listed = a.store().children(new File(a.folder(), "Data/a_b")).stream().map(File::getName).toList();
		check(listed.equals(List.of("x")), "a folder listing matches its name exactly, not as a pattern: " + listed);

		// suspended studios aren't served
		execute(database, "update studios set status = 'suspended' where subdomain = 'beta'");
		StudioDirectory afterSuspend = StudioDirectory.inDatabase(database, keys);
		check(afterSuspend.find("beta") == null && afterSuspend.find("alpha") != null, "a suspended studio isn't served");

		// a failed import leaves nothing behind (data from a newer app version is refused after copying)
		Path future = Files.createTempDirectory("pointehq-future");
		copy(sample, future);
		Path config = future.resolve("config");
		Files.writeString(config, Files.readString(config).replaceFirst("\"data_version\":(null|\"\\d+\")", "\"data_version\":\"99\""));
		try {
			Importer.importStudio(future, "future", database, keys);
			check(false, "a failed import is refused");
		} catch ( IllegalStateException refused ) {
			check(count(database, "select count(*) from studios where subdomain = 'future'") == 0
				   && count(database, "select count(*) from documents d where not exists (select 1 from studios s where s.id = d.studio_id)") == 0, "a failed import leaves nothing behind");
		}

		// a key that can't be made (its database unreachable) leaves no studio behind, so the address stays free
		try {
			Importer.newStudio(database, new Keys(database, new byte[32]), "nokey", ""); // the studios' database has no key table
			check(false, "a studio without a key is refused");
		} catch ( IllegalStateException refused ) {
			check(count(database, "select count(*) from studios where subdomain = 'nokey'") == 0, "a studio whose key can't be made isn't kept");
		}

		// the way back: alpha (with its web payment) goes out as a desktop folder that imports again the same
		Path out = Files.createTempDirectory("pointehq-export").resolve("alpha");
		check(Exporter.exportStudio(database, keys, "alpha", out).startsWith("Exported \"alpha\""), "a studio exports to a new folder");
		check(Files.isRegularFile(out.resolve("config")) && Files.isDirectory(out.resolve("Data")), "the export has the desktop's layout");
		Files.writeString(out.resolve(Importer.MOVED_MARKER), "alpha.pointehq.com"); // as on a desktop switched to the web
		check(Importer.importStudio(out, "gamma", database, keys).startsWith("Imported \"gamma\": 3 students"), "the exported folder imports again");
		Studio gamma = StudioDirectory.inDatabase(database, keys).find("gamma");
		check(Math.abs(gamma.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana)) - 15) < 0.005, "the export includes what was entered on the web");
		check(!gamma.store().exists(new File(gamma.folder(), Importer.MOVED_MARKER)), "the desktop's moved note isn't imported");
		for ( String[] refused : List.of(new String[] { "alpha", out.toString() }, new String[] { "nobody", out.resolveSibling("nobody").toString() }) )
			try {
				Exporter.exportStudio(database, keys, refused[0], Path.of(refused[1]));
				check(false, "export refused: " + refused[0]);
			} catch ( IllegalStateException e ) {
				check(!Files.exists(Path.of(refused[1])) || refused[0].equals("alpha"), "export refused, nothing written: " + e.getMessage());
			}
		try ( Stream<Path> left = Files.list(out.getParent()) ) {
			check(left.map(p -> p.getFileName().toString()).toList().equals(List.of("alpha")), "a refused export leaves no partial folder");
		}

	}

	private static boolean startsAt ( String stored, LocalTime time ) {

		try {
			return Core.Utilities.Chronos.getStandardizedTime(stored).equals(time);
		} catch ( Core.Utilities.AppWarning e ) {
			return false;
		}

	}

	private static String text ( Core.Databases.Store store, File file ) throws Exception {

		try ( java.io.Reader r = store.reader(file) ) {
			java.io.StringWriter w = new java.io.StringWriter();
			r.transferTo(w);
			return w.toString();
		}

	}

	private static boolean unreadable ( Core.Databases.Store store, File file ) {

		try {
			text(store, file);
			return false;
		} catch ( Exception refused ) {
			return true;
		}

	}

	private static void execute ( DataSource database, String sql ) throws Exception {

		try ( Connection c = database.getConnection() ) { c.createStatement().execute(sql); }

	}

	static long count ( DataSource database, String sql ) throws Exception {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(sql); ResultSet r = q.executeQuery() ) {
			r.next();
			return r.getLong(1);
		}

	}

	private static void check ( boolean ok, String what ) {

		System.out.println((ok ? "PASS " : "FAIL ") + what);
		if ( !ok ) failures++;

	}

	private static void copy ( Path from, Path to ) throws Exception {

		try ( Stream<Path> files = Files.walk(from) ) {
			for ( Path file : files.sorted(Comparator.naturalOrder()).toList() ) {
				Path target = to.resolve(from.relativize(file).toString());
				if ( Files.isDirectory(file) ) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		}

	}

}
