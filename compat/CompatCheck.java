import Core.Databases.EntityMapper;
import Core.Databases.Migrations;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.*;
import Reports.Report;
import Reports.ReportCatalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static Core.Utilities.DataConstants.*;

/**
 * Backwards-compatibility check: opens a frozen copy of data saved by an older version (compat/data-v1, from app
 * version 1.0.0) with the current code and checks it still reads the same. The build runs it before packaging, so a
 * change that breaks old data can't ship. Usage: java -cp <classes and lib jars> CompatCheck compat/data-v1
 */
public final class CompatCheck {

	private static int failures = 0;

	public static void main ( String[] args ) throws Exception {

		Path data = Files.createTempDirectory("ballet-compat");
		copy(Path.of(args.length > 0 ? args[0] : "compat/data-v1"), data); // the repo's copy is never written to
		System.setProperty("ballet.dataDir", data.toString()); // before any app class reads its data folder
		System.setProperty("java.awt.headless", "true");

		EntityMapper.getInstance();
		check(Migrations.run(), "old data is understood and migrated");
		check(EntityMapper.get(ConfigEntity.class).dataVersion() == Migrations.DATA_VERSION, "the data is stamped with this version");

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		check(admins.isValidAdmin("director", "pw"), "a saved admin can still log in");
		check(String.valueOf((Object) admins.getFieldValue(admins.getAdminID("director"), PASSWORD)).startsWith("pbkdf2$600000$"), "an older password hash is upgraded on login");
		control.Session.logIn(admins.getAdminID("director"));

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		String ana = students.findID("Ana Lopez", "2015-03-01");
		check(students.getOrderedIDs().size() == 3 && ana != null, "students load: " + students.getOrderedIDs().size());
		check(Math.abs(EntityMapper.get(TuitionEntriesRegistry.class).balance(ana) + 25) < 0.005, "tuition balances add up the same");
		check(EntityMapper.get(ConfigEntity.class).studioName().equals("Elite Ballet Academy"), "studio info loads");

		SchedulesRegistry classes = EntityMapper.get(SchedulesRegistry.class);
		LocalDate monday = LocalDate.of(2026, 11, 30);
		Map<EntityField, String> ballet = classes.getClassesOn(monday).stream().filter(c -> "Ballet 1".equals(c.get(NAME))).findFirst().orElse(null);
		check(ballet != null && Chronos.getStandardizedTime(ballet.get(START_TIME)).equals(LocalTime.of(16, 30)), "a one-day class change still applies");
		check(classes.getCancelledOn(monday.plusDays(1)).stream().anyMatch(c -> "Pointe".equals(c.get(NAME))), "a cancelled class stays cancelled");
		check(classes.getClassesOn(monday.plusDays(5)).stream().anyMatch(c -> "Stretch Workshop".equals(c.get(NAME))), "a one-off class still shows");

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		check(productions.productionExists("Nutcracker"), "productions load");
		AuditionsRegistry auditions = EntityMapper.get(AuditionsRegistry.class);
		String audition = auditions.newestFirst().getFirst();
		check(auditions.isPublished(audition) && EntityMapper.get(AuditionScoresRegistry.class).ranked(audition).size() == 2, "audition scores and rankings load");
		check(EntityMapper.get(BookingsRegistry.class).withStatus(APPROVED).size() == 1, "studio bookings load");

		for ( Report<?> report : ReportCatalog.REPORTS.values() ) {
			try {
				report.parts(control.Printing.settings(report.key));
			} catch ( Exception e ) {
				check(false, report.english + " builds from old data: " + e);
			}
		}
		check(Report.picked(control.Printing.settings("statements").filters(), "student").size() == 1, "a saved report preset still reads");

		EntityMapper.get(ConfigEntity.class).setDataVersion(Migrations.DATA_VERSION + 1);
		check(!Migrations.run(), "data from a newer version is refused, not changed");

		System.out.println(failures == 0 ? "Compatibility check passed." : failures + " compatibility check(s) failed.");
		System.exit(failures == 0 ? 0 : 1);

	}

	private static void check ( boolean ok, String what ) {

		System.out.println((ok ? "PASS " : "FAIL ") + what);
		if ( !ok ) failures++;

	}

	private static void copy ( Path from, Path to ) throws IOException {

		try ( Stream<Path> files = Files.walk(from) ) {
			for ( Path file : files.sorted(Comparator.naturalOrder()).toList() ) {
				Path target = to.resolve(from.relativize(file).toString());
				if ( Files.isDirectory(file) ) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		}

	}

}
