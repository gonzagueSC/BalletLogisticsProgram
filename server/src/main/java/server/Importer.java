package server;

import Core.Databases.EntityMapper;
import Core.Databases.Migrations;
import Core.Databases.Studio;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Brings a studio's desktop data folder onto the server, unchanged. Run by hand, never a public upload:
 *   Importer <desktop data folder> <studio subdomain> [DATA_DIR]
 * It checks the folder is PointeHQ data and not suspiciously large, refuses links and anything that would overwrite an
 * existing studio, copies the files, runs the migrations, and prints a summary to compare with the desktop app.
 */
public final class Importer {

	private Importer () { }

	private static final int MOST_FILES = 50_000;
	private static final long MOST_BYTES = 1_000_000_000L; // 1 GB: far beyond any studio's data, so anything bigger is a mistake

	public static void main ( String[] args ) throws Exception {

		System.setProperty("pointehq.server", "true");
		System.setProperty("java.awt.headless", "true");
		if ( args.length < 2 ) {
			System.err.println("Usage: Importer <desktop data folder> <studio subdomain> [DATA_DIR]");
			System.exit(2);
		}
		Path dataDir = Path.of(args.length > 2 ? args[2] : System.getenv().getOrDefault("DATA_DIR", "server-data"));
		System.out.println(importStudio(Path.of(args[0]), args[1], dataDir));

	}

	/** Copies source into dataDir/key as a new studio and returns its summary; throws with the reason if it can't. */
	static String importStudio ( Path source, String key, Path dataDir ) throws Exception {

		if ( !StudioDirectory.validKey(key) ) throw new IllegalArgumentException("\"" + key + "\" isn't a usable subdomain: lowercase letters, digits and hyphens.");
		if ( !Files.isRegularFile(source.resolve("config")) || !Files.isDirectory(source.resolve("Data")) )
			throw new IllegalArgumentException(source + " doesn't look like PointeHQ data (no config file and Data folder).");
		Path target = dataDir.resolve(key);
		if ( Files.exists(target) ) throw new IllegalStateException("The studio \"" + key + "\" already exists; nothing was changed.");

		List<Path> files;
		try ( Stream<Path> all = Files.walk(source) ) { files = all.toList(); }
		long bytes = 0;
		for ( Path file : files ) {
			if ( Files.isSymbolicLink(file) ) throw new SecurityException("The data folder contains a link (" + source.relativize(file) + "); refusing to follow it.");
			if ( Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ) bytes += Files.size(file);
		}
		if ( files.size() > MOST_FILES || bytes > MOST_BYTES ) throw new IllegalArgumentException("The data folder is far larger than a studio's data; check it's the right folder.");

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

		Studio studio = new Studio(target.toFile());
		return studio.run(() -> {
			if ( !Migrations.run() ) throw new IllegalStateException("This data was saved by a newer version of PointeHQ than the server; update the server first.");
			return "Imported \"" + key + "\": "
				   + EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().size() + " students, "
				   + EntityMapper.get(AdminRegistry.class).getAllAdminNames().size() + " admins, "
				   + EntityMapper.get(SchedulesRegistry.class).getActiveClassIDs().size() + " running classes, "
				   + EntityMapper.get(TuitionEntriesRegistry.class).getOrderedIDs().size() + " tuition entries.";
		});

	}

	private static void deleteTree ( Path root ) throws IOException {

		if ( !Files.exists(root) ) return;
		try ( Stream<Path> all = Files.walk(root) ) {
			for ( Path p : all.sorted(java.util.Comparator.reverseOrder()).toList() ) Files.deleteIfExists(p);
		}

	}

}
