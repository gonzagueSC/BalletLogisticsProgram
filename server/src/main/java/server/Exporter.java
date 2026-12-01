package server;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * The way back: writes a studio from the database out as a desktop data folder, including everything entered on the web.
 * Run by hand: Exporter <studio subdomain> <new folder> (with the server's DATABASE_* , KEYS_DATABASE_* and MASTER_KEY set).
 * The folder must not exist yet; it only appears once complete. Pictures were never imported, so the studio logo is
 * added again on the desktop.
 */
public final class Exporter {

	private Exporter () { }

	public static void main ( String[] args ) throws Exception {

		System.setProperty("pointehq.server", "true");
		System.setProperty("java.awt.headless", "true");
		if ( args.length != 2 || System.getenv("DATABASE_URL") == null ) {
			System.err.println("Usage: Exporter <studio subdomain> <new folder>, with DATABASE_URL, DATABASE_USER and DATABASE_PASSWORD set.");
			System.exit(2);
		}
		System.out.println(exportStudio(Database.fromEnvironment(), Keys.fromEnvironment(), args[0], Path.of(args[1])));

	}

	/** Receives each document of a studio export: its path inside the studio and its text. */
	interface Documents {

		void take ( String path, String text ) throws IOException;

	}

	/** Every document of the studio, opened with its key, in one query (a consistent copy even while the server runs); returns how many. */
	static int documents ( DataSource database, Keys keys, String key, Documents out ) throws Exception {

		int count = 0;
		try ( Connection c = database.getConnection();
		      PreparedStatement q = c.prepareStatement("select d.studio_id, d.path, d.sealed from documents d join studios s on s.id = d.studio_id where s.subdomain = ?") ) {
			q.setString(1, key);
			try ( ResultSet r = q.executeQuery() ) {
				javax.crypto.SecretKey studioKey = null;
				long studio = 0;
				while ( r.next() ) {
					if ( studioKey == null ) studioKey = keys.of(studio = r.getLong(1));
					if ( r.getString(2).equals(TuitionLedger.PATH) ) continue; // from before the ledger: the view below replays it
					out.take(r.getString(2), PostgresStore.open(studioKey, r.getLong(1), r.getString(2), r.getBytes(3)));
					count++;
				}
				if ( studioKey != null ) { // tuition lives in the ledger: written out as the desktop's tuition file
					out.take(TuitionLedger.PATH, new TuitionLedger(new PostgresStore(database, keys, studio, new java.io.File("/pointehq-studios", key))).read());
					count++;
				}
			}
		}
		return count;

	}

	static String exportStudio ( DataSource database, Keys keys, String key, Path target ) throws Exception {

		if ( !StudioDirectory.validKey(key) ) throw new IllegalArgumentException("\"" + key + "\" isn't a studio subdomain.");
		target = target.toAbsolutePath().normalize();
		if ( Files.exists(target) ) throw new IllegalStateException(target + " already exists; choose a new folder so nothing is overwritten.");
		Files.createDirectories(target.getParent());
		Path staging = Files.createTempDirectory(target.getParent(), "." + target.getFileName() + "-exporting-");
		int written;
		try {
			written = documents(database, keys, key, ( path, text ) -> {
				Path file = staging.resolve(path).normalize();
				if ( !file.startsWith(staging) || file.equals(staging) ) throw new SecurityException("A stored path leaves the studio's folder: " + path);
				Files.createDirectories(file.getParent());
				Files.writeString(file, text, StandardCharsets.UTF_8);
			});
			if ( written == 0 ) throw new IllegalStateException("There's no studio \"" + key + "\" with data to export.");
			Files.move(staging, target);
		} catch ( Exception e ) {
			deleteTree(staging);
			throw e;
		}
		return "Exported \"" + key + "\": " + written + " files to " + target + ". Add the studio logo again in the desktop's settings.";

	}

	private static void deleteTree ( Path root ) throws IOException {

		try ( Stream<Path> all = Files.walk(root) ) {
			for ( Path p : all.sorted(Comparator.reverseOrder()).toList() ) Files.deleteIfExists(p);
		}

	}

}
