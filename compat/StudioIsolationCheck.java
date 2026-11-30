import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Studio isolation check: two studios open in one program (as on the server) must never see each other's data or
 * signed-in admin, even on two threads at once, and a studio can't reach files outside its own folder. The build runs
 * it with the compatibility check. Usage: java -cp <classes and lib jars> StudioIsolationCheck compat/data-v1
 */
public final class StudioIsolationCheck {

	private static int failures = 0;

	public static void main ( String[] args ) throws Throwable {

		System.setProperty("java.awt.headless", "true");
		Path sample = Path.of(args.length > 0 ? args[0] : "compat/data-v1");
		File folderA = copy(sample), folderB = copy(sample);
		Studio a = new Studio(folderA), b = new Studio(folderB);

		a.run(() -> { EntityMapper.get(ConfigEntity.class).setStudio("Studio A", "1 A St"); return null; });
		b.run(() -> { EntityMapper.get(ConfigEntity.class).setStudio("Studio B", "2 B St"); return null; });
		check(a.run(() -> EntityMapper.get(ConfigEntity.class).studioName()).equals("Studio A")
			   && b.run(() -> EntityMapper.get(ConfigEntity.class).studioName()).equals("Studio B"), "each studio keeps its own settings");
		check(a.run(() -> EntityMapper.get(ConfigEntity.class)) != b.run(() -> EntityMapper.get(ConfigEntity.class)), "each studio has its own registries");

		String ana = a.run(() -> EntityMapper.get(StudentsRegistryEntity.class).findID("Ana Lopez", "2015-03-01"));
		a.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).recordPayment(ana, "40", "11/29/2026", "Cash", "", "director"));
		double balanceA = a.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana));
		double balanceB = b.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana));
		check(Math.abs(balanceA - 15) < 0.005 && Math.abs(balanceB + 25) < 0.005, "a payment in one studio doesn't touch the other: " + balanceA + " / " + balanceB);

		Reports.Report<?> statements = Reports.ReportCatalog.REPORTS.get("statements");
		String dueA = a.run(() -> SignedIn.run("ADMIN-0001", () -> statements.parts(statements.defaultSettings()).stream()
			   .filter(p -> p.section().heading().equals("Ana Lopez")).findFirst().get().section().total()[0]));
		String dueB = b.run(() -> SignedIn.run("ADMIN-0001", () -> statements.parts(statements.defaultSettings()).stream()
			   .filter(p -> p.section().heading().equals("Ana Lopez")).findFirst().get().section().total()[0]));
		check(dueA.equals("Credit") && dueB.equals("Balance due"), "reports read the current studio's data: " + dueA + " / " + dueB);

		// two studios, two signed-in admins, two threads at the same time
		CountDownLatch both = new CountDownLatch(2);
		AtomicReference<String> seenA = new AtomicReference<>(), seenB = new AtomicReference<>();
		Thread ta = Thread.ofVirtual().start(() -> seenA.set(work(a, "ADMIN-A", both))), tb = Thread.ofVirtual().start(() -> seenB.set(work(b, "ADMIN-B", both)));
		ta.join();
		tb.join();
		check("Studio A|ADMIN-A".equals(seenA.get()) && "Studio B|ADMIN-B".equals(seenB.get()), "at the same time on two threads, each sees only its own studio and admin: " + seenA + " / " + seenB);
		check(SignedIn.adminID() == null, "nobody is signed in outside a request");

		try {
			a.store().exists(new File(folderB, "config"));
			check(false, "a studio can't reach another studio's files");
		} catch ( SecurityException refused ) {
			check(true, "a studio can't reach another studio's files");
		}
		try {
			a.store().exists(new File(folderA, "../" + folderB.getName() + "/config"));
			check(false, "a path with .. can't climb out of the studio");
		} catch ( SecurityException refused ) {
			check(true, "a path with .. can't climb out of the studio");
		}

		System.out.println(failures == 0 ? "Studio isolation check passed." : failures + " studio isolation check(s) failed.");
		System.exit(failures == 0 ? 0 : 1);

	}

	/** Inside a studio and a signed-in admin: wait until both threads are inside, then report what this one sees. */
	private static String work ( Studio studio, String admin, CountDownLatch both ) {

		try {
			return studio.run(() -> SignedIn.run(admin, () -> {
				both.countDown();
				both.await();
				return EntityMapper.get(ConfigEntity.class).studioName() + "|" + SignedIn.adminID();
			}));
		} catch ( InterruptedException e ) {
			return "interrupted";
		}

	}

	private static void check ( boolean ok, String what ) {

		System.out.println((ok ? "PASS " : "FAIL ") + what);
		if ( !ok ) failures++;

	}

	private static File copy ( Path from ) throws IOException {

		Path to = Files.createTempDirectory("ballet-studio");
		try ( Stream<Path> files = Files.walk(from) ) {
			for ( Path file : files.sorted(Comparator.naturalOrder()).toList() ) {
				Path target = to.resolve(from.relativize(file).toString());
				if ( Files.isDirectory(file) ) Files.createDirectories(target);
				else Files.copy(file, target);
			}
		}
		return to.toFile();

	}

}
