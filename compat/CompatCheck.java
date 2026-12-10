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
		java.util.regex.Matcher stamp = java.util.regex.Pattern.compile("\"data_version\":\"(\\d+)\"").matcher(Files.readString(data.resolve("config")));
		int saved = stamp.find() ? Integer.parseInt(stamp.group(1)) : 0;
		System.out.println("Data saved at version " + saved);
		if ( saved < 2 ) {
			Path roles = data.resolve("Data/.AdminDetails/adminRoles"); // two more version-1 roles, to see version 2's defaults on them
			Files.writeString(roles, Files.readString(roles).replaceFirst("}}\\s*$", "},\"ADMIN-ROLE-0002\":{\"name\":\"Teacher\",\"counts_as_teacher\":\"true\",\"top_role\":null},"
				   + "\"ADMIN-ROLE-0003\":{\"name\":\"Front desk\",\"counts_as_teacher\":\"false\",\"top_role\":null}}\n"));
			Files.writeString(data.resolve("Data/.AdminDetails/parents"), "TYPE:COMPJSON\n{\"PARENT-00001\":{\"email\":\"pat@example.com\",\"children\":\"STUDENT-0001\"}}\n"); // as Phase 6 (still version 1) saved it
		}

		EntityMapper.getInstance();
		check(Migrations.run(), "old data is understood and migrated");
		check("".equals(String.valueOf((Object) EntityMapper.get(ParentsRegistry.class).getFieldValue("PARENT-00001", SELF))), "existing parent accounts are marked as parents");
		AdminRolesRegistry roleRegistry = EntityMapper.get(AdminRolesRegistry.class);
		check("18".equals(String.valueOf((Object) EntityMapper.get(ConfigEntity.class).getFieldValue(ADULT_AGE))), "the adult age (18) is written into the data");
		if ( saved < 2 ) check("true".equals(String.valueOf((Object) roleRegistry.getFieldValue("ADMIN-ROLE-0001", PERM_MEDICAL)))
			   && "true".equals(String.valueOf((Object) roleRegistry.getFieldValue("ADMIN-ROLE-0002", PERM_MEDICAL)))
			   && "false".equals(String.valueOf((Object) roleRegistry.getFieldValue("ADMIN-ROLE-0003", PERM_MEDICAL))),
			   "version 2 gives Medical documents to the top role and teacher roles, and writes it off for the others");
		check(roleRegistry.allows("ADMIN-ROLE-0001", PERM_MESSAGES) && (saved >= 2 || !roleRegistry.allows("ADMIN-ROLE-0003", PERM_MESSAGES))
			   && roleRegistry.allows("ADMIN-ROLE-0001", PERM_INJURIES) && (saved >= 2 || !roleRegistry.allows("ADMIN-ROLE-0003", PERM_INJURIES)),
			   "Messages and Injuries (missing from old data) are on for the top role and off for the others until given");
		StudentPinsRegistry pins = EntityMapper.get(StudentPinsRegistry.class);
		if ( saved == 2 ) check(pins.isStarter("STUDENT-0001") && pins.matches("STUDENT-0001", "1357"),
			   "version 3 makes every saved PIN a starting one (it still works), so the student chooses their own at the kiosk");
		check(EntityMapper.get(FormsRegistry.class).getOrderedIDs().isEmpty(), "old data has no forms yet");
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
