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
import java.util.Map;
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
		String[] render = Database.jdbc("postgresql://owner:p%40ss:w@dpg-x.oregon-postgres.render.com:5432/pointehq?sslmode=require", null, null);
		check(java.util.Arrays.equals(render, new String[] { "jdbc:postgresql://dpg-x.oregon-postgres.render.com:5432/pointehq?sslmode=require", "owner", "p@ss:w" }),
			  "Render's postgresql:// address becomes a JDBC address with the login apart");
		check(java.util.Arrays.equals(Database.jdbc("postgresql://owner:secret@dpg-x/db", "pointehq_app", "own"), new String[] { "jdbc:postgresql://dpg-x/db", "pointehq_app", "own" }),
			  "a separately set user keeps its own password");
		check(Database.jdbc(url, "u", "p")[0].equals(url), "a jdbc: address is used as it is");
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

		ledger(database, (PostgresStore) a.store(), (PostgresStore) b.store());
		tuitionInLedger(database, keys, a, ana);
		mail(database, keys, (PostgresStore) a.store());
		rosters(a, (PostgresStore) a.store());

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

	/** The ledger: balanced entries only, recorded once, never changed, reversible, per studio, and exact over thousands of entries. */
	private static void ledger ( DataSource database, PostgresStore alpha, PostgresStore beta ) throws Exception {

		check(Ledger.cents("12.5") == 1250 && Ledger.cents("-3") == -300 && Ledger.cents("0.005") == 1 && Ledger.cents("-0.005") == -1 && Ledger.cents("19.994") == 1999
			   && refused(() -> Ledger.cents("1e5")) && refused(() -> Ledger.cents("12,50")), "amounts become whole cents, half a cent rounding away from zero");
		Ledger.standardAccounts(alpha);
		Ledger.standardAccounts(alpha);
		check(count(database, "select count(*) from ledger_accounts where code is not null and studio_id = " + alpha.studio()) == Ledger.STANDARD.size(), "a studio gets its standard accounts once");
		long bank = Ledger.account(alpha, "bank"), tuition = Ledger.account(alpha, "tuition"), family = Ledger.familyAccount(alpha, "FAMILY-0001");
		java.util.UUID charge = java.util.UUID.randomUUID(), pay = java.util.UUID.randomUUID();
		boolean first = Ledger.post(alpha, new Ledger.Entry(charge, LocalDate.of(2026, 12, 1), "December tuition for Ana", "ADMIN-0001", null,
			   List.of(new Ledger.Line(family, 12000, "STUDENT-0001"), new Ledger.Line(tuition, -12000, "STUDENT-0001"))));
		boolean again = Ledger.post(alpha, new Ledger.Entry(charge, LocalDate.of(2026, 12, 1), "December tuition for Ana", "ADMIN-0001", null,
			   List.of(new Ledger.Line(family, 12000, "STUDENT-0001"), new Ledger.Line(tuition, -12000, "STUDENT-0001"))));
		Ledger.post(alpha, new Ledger.Entry(pay, LocalDate.of(2026, 12, 2), "Paid", "ADMIN-0001", null, List.of(new Ledger.Line(bank, 5000, null), new Ledger.Line(family, -5000, "STUDENT-0001"))));
		check(first && !again && Ledger.balance(alpha, family) == 7000 && Ledger.balance(alpha, tuition) == -12000 && Ledger.balance(alpha, bank) == 5000,
			   "an entry moves money between accounts, and posting the same entry again records it once");
		check(count(database, "select count(*) from ledger_entries where position(convert_to('Ana', 'UTF8') in memo) > 0") == 0, "entry notes are stored encrypted");
		check(refused(() -> Ledger.post(alpha, new Ledger.Entry(java.util.UUID.randomUUID(), LocalDate.now(), "", "x", null, List.of(new Ledger.Line(bank, 100, null), new Ledger.Line(tuition, -99, null))))),
			   "an unbalanced entry is refused");
		check(refused(() -> execute(database, "begin; insert into ledger_entries (id, studio_id, happened_on, memo, recorded_by) values ('" + java.util.UUID.randomUUID() + "', "
			   + alpha.studio() + ", current_date, '\\x00', 'sql'); insert into ledger_lines (studio_id, entry_id, account_id, cents) select studio_id, id, " + bank
			   + ", 100 from ledger_entries where recorded_by = 'sql'; commit")) && count(database, "select count(*) from ledger_entries where recorded_by = 'sql'") == 0,
			   "the database itself refuses an unbalanced entry, even written by hand");
		check(refused(() -> execute(database, "update ledger_lines set cents = 1 where account_id = " + bank)) && refused(() -> execute(database, "delete from ledger_entries where id = '" + pay + "'")),
			   "the database refuses to change or remove ledger entries");
		java.util.UUID undo = java.util.UUID.randomUUID();
		check(Ledger.reverse(alpha, pay, undo, LocalDate.of(2026, 12, 3), "Bounced", "ADMIN-0001") && Ledger.balance(alpha, bank) == 0 && Ledger.balance(alpha, family) == 12000
			   && refused(() -> Ledger.reverse(alpha, pay, java.util.UUID.randomUUID(), LocalDate.now(), "Twice", "x")), "a mistake is undone by a reversing entry, once");
		long betaBank = Ledger.account(beta, "bank");
		check(refused(() -> Ledger.post(alpha, new Ledger.Entry(java.util.UUID.randomUUID(), LocalDate.now(), "", "x", null, List.of(new Ledger.Line(betaBank, 100, null), new Ledger.Line(tuition, -100, null)))))
			   && Ledger.balance(beta, tuition) == 0, "an entry can't touch another studio's accounts, and one studio's balances aren't another's");

		java.util.Random random = new java.util.Random(20261201);
		List<Long> accounts = Ledger.STANDARD.stream().filter(a -> !a[0].equals("cash")) // the tuition check below reads the cash account
			   .map(a -> { try { return Ledger.account(alpha, a[0]); } catch ( java.sql.SQLException e ) { throw new IllegalStateException(e); } }).toList();
		java.util.Map<Long, java.math.BigDecimal> expected = new java.util.HashMap<>();
		Ledger.balances(alpha).forEach(( account, cents ) -> expected.put(account, java.math.BigDecimal.valueOf(cents, 2)));
		for ( int i = 0; i < 2000; i++ ) {
			long from = accounts.get(random.nextInt(accounts.size())), to = accounts.get(random.nextInt(accounts.size()));
			if ( from == to ) continue;
			String amount = random.nextInt(100000) + "." + String.format("%03d", random.nextInt(1000)); // three decimals, so every rounding case comes up
			long cents = Ledger.cents(amount);
			if ( cents == 0 ) continue;
			Ledger.post(alpha, new Ledger.Entry(java.util.UUID.randomUUID(), LocalDate.of(2026, 1, 1).plusDays(i % 365), "generated " + i, "check", null,
				   List.of(new Ledger.Line(from, cents, null), new Ledger.Line(to, -cents, null))));
			java.math.BigDecimal exact = new java.math.BigDecimal(amount).setScale(2, java.math.RoundingMode.HALF_UP);
			expected.merge(from, exact, java.math.BigDecimal::add);
			expected.merge(to, exact.negate(), java.math.BigDecimal::add);
		}
		java.util.Map<Long, Long> balances = Ledger.balances(alpha);
		check(balances.values().stream().mapToLong(Long::longValue).sum() == 0
			   && balances.entrySet().stream().allMatch(e -> expected.getOrDefault(e.getKey(), java.math.BigDecimal.ZERO).movePointRight(2).longValueExact() == e.getValue()),
			   "over 2,000 generated entries, the books balance to the cent and every account matches an exact decimal sum");

	}

	/** Tuition lives in the ledger: imported history is posted there, payments land in the right account, entries can't change, families move with their balance. */
	private static void tuitionInLedger ( DataSource database, Keys keys, Studio alpha, String ana ) throws Exception {

		PostgresStore store = (PostgresStore) alpha.store();
		check(count(database, "select count(*) from documents where path = '" + TuitionLedger.PATH + "'") == 0
			   && count(database, "select count(*) from ledger_lines l join ledger_accounts a on a.id = l.account_id where a.family_id is not null and l.studio_id = " + store.studio()) >= 3,
			   "imported tuition goes into the ledger; no tuition file is stored");
		long family = Families.of(store, ana);
		check(Families.owes(store, family) == -1500 && Ledger.balance(store, Ledger.account(store, "cash")) >= 4000,
			   "a payment recorded on the web lowers the family's balance and goes into the cash account (Ana: owed $25, paid $40)");
		File file = new File(alpha.folder(), TuitionLedger.PATH);
		String now = text(store, file);
		check(refused(() -> { try ( Writer w = store.writer(file, false) ) { w.write(now.replaceFirst("\"amount\":\"[^\"]*\"", "\"amount\":\"-999.0\"")); } })
			   && Families.owes(store, family) == -1500 && refused(() -> store.delete(file)), "a tuition entry can't be changed or deleted");

		long other = Families.of(store, "STUDENT-0002");
		long before = Families.owes(store, other);
		Families.move(store, ana, other, "check");
		double anaBalance = alpha.run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana)); // the same registry, still in memory
		check(Families.owes(store, family) == 0 && Families.owes(store, other) == before - 1500 && Math.abs(anaBalance - 15) < 0.005
			   && Math.abs(new Studio(alpha.folder(), new PostgresStore(database, keys, store.studio(), alpha.folder())).run(() -> EntityMapper.get(TuitionEntriesRegistry.class).balance(ana)) - 15) < 0.005,
			   "moving a student to a sibling's family takes their balance along; the student's own tuition reads the same");

		long zeta = Importer.newStudio(database, keys, "zeta", "");
		File root = new File("/pointehq-studios", "zeta");
		String old = "TYPE:COMPJSON\n{\"ENTRY-000001\":{\"student\":\"STUDENT-0001\",\"date\":\"2026-01-05\",\"entry_kind\":\"Starting balance\",\"amount\":\"-10.0\",\"decided_by\":\"update\"},"
			   + "\"ENTRY-000002\":{\"student\":\"STUDENT-0001\",\"date\":\"2026-01-06\",\"entry_kind\":\"Payment\",\"amount\":\"10.0\",\"decided_by\":\"director\",\"method\":\"Cash\"}}";
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("insert into documents (studio_id, path, sealed) values (?, ?, ?)") ) {
			q.setLong(1, zeta);
			q.setString(2, TuitionLedger.PATH);
			q.setBytes(3, PostgresStore.seal(keys.of(zeta), zeta, TuitionLedger.PATH, old));
			q.executeUpdate();
		}
		PostgresStore zetaStore = new PostgresStore(database, keys, zeta, root);
		String replayed = text(zetaStore, new File(root, TuitionLedger.PATH));
		check(replayed.contains("ENTRY-000001") && replayed.contains("ENTRY-000002") && Ledger.balance(zetaStore, Ledger.account(zetaStore, "cash")) == 1000
			   && Ledger.balance(zetaStore, Ledger.account(zetaStore, "opening")) == -1000 && count(database, "select count(*) from documents where studio_id = " + zeta) == 0
			   && text(new PostgresStore(database, keys, zeta, root), new File(root, TuitionLedger.PATH)).equals(replayed),
			   "a tuition file from before the ledger is replayed into it once, then removed, and reads the same afterwards");
		Importer.discard(database, keys, zeta);

	}

	interface Attempt { void run () throws Exception; }

	private static boolean refused ( Attempt attempt ) {

		try {
			attempt.run();
			return false;
		} catch ( Exception refused ) {
			return true;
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

	/** Email: queued once, stored encrypted, sent as the studio via PointeHQ, cleared once sent, retried after a failure, stopped by a refusal, recorded without an email service. */
	private static void mail ( DataSource database, Keys keys, PostgresStore alpha ) throws Exception {

		List<String> seen = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		java.util.Queue<Integer> answers = new java.util.concurrent.ConcurrentLinkedQueue<>();
		com.sun.net.httpserver.HttpServer resend = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		resend.createContext("/emails", exchange -> {
			seen.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8) + " " + exchange.getRequestHeaders().getFirst("Authorization")
				   + " " + exchange.getRequestHeaders().getFirst("Idempotency-Key"));
			Integer code = answers.poll();
			exchange.sendResponseHeaders(code == null ? 200 : code, -1);
			exchange.close();
		});
		resend.start();
		try {
			Mail.Sender sender = new Mail.Sender(java.net.URI.create("http://127.0.0.1:" + resend.getAddress().getPort() + "/"), "re_check", "notices@pointehq.test");
			boolean first = Mail.queue(alpha, "Riverside \"Ballet\"", new Mail.Message("laura@example.com", "office@riverside.test", "Auto-pay\r\nBcc: x", "Hello"), "check:1");
			boolean again = Mail.queue(alpha, "Riverside Ballet", new Mail.Message("laura@example.com", null, "Auto-pay", "Hello"), "check:1");
			check(first && !again, "the same email is queued only once");
			check(count(database, "select count(*) from mail_outbox where position(convert_to('laura@example.com', 'UTF8') in message) > 0") == 0, "a waiting email is stored encrypted");
			check(refused(() -> Mail.queue(alpha, "x", new Mail.Message("not an address", null, "s", "t"), null)), "an email to something that isn't an address is refused");
			int sent = Mail.flush(database, keys, sender);
			String body = seen.isEmpty() ? "" : seen.getFirst();
			check(sent == 1 && body.contains("\"from\":\"\\\"Riverside Ballet via PointeHQ\\\" <notices@pointehq.test>\"") && body.contains("\"reply_to\":\"office@riverside.test\"")
				   && body.contains("\"subject\":\"Auto-pay Bcc: x\"") && body.contains("Bearer re_check") && body.contains("pointehq-mail-"),
				   "an email goes out as the studio via PointeHQ, replies go to the studio, and the subject stays one line: " + body);
			check(count(database, "select count(*) from mail_outbox where once = 'check:1' and status = 'sent' and message is null") == 1, "a sent email's contents are cleared");
			check(Mail.flush(database, keys, sender) == 0 && seen.size() == 1, "a sent email isn't sent again");

			answers.add(500);
			Mail.queue(alpha, "Riverside Ballet", new Mail.Message("b@example.com", null, "Retry", "x"), "check:2");
			Mail.flush(database, keys, sender);
			check(count(database, "select count(*) from mail_outbox where once = 'check:2' and status = 'queued' and tries = 1 and next_try > now()") == 1, "a failed send waits and tries again later");
			execute(database, "update mail_outbox set next_try = now() where once = 'check:2'");
			Mail.flush(database, keys, sender);
			check(count(database, "select count(*) from mail_outbox where once = 'check:2' and status = 'sent'") == 1, "the next try sends it");

			answers.add(422);
			Mail.queue(alpha, "Riverside Ballet", new Mail.Message("c@example.com", null, "Refused", "x"), "check:3");
			Mail.flush(database, keys, sender);
			check(count(database, "select count(*) from mail_outbox where once = 'check:3' and status = 'failed' and message is null") == 1, "a refused email stops at once and keeps nothing");

			Mail.queue(alpha, "Riverside Ballet", new Mail.Message("d@example.com", null, "Recorded", "x"), "check:4");
			Mail.flush(database, keys, null);
			check(count(database, "select count(*) from mail_outbox where once = 'check:4' and status = 'skipped' and message is not null") == 1
				   && Mail.recent(database, keys, 10).stream().anyMatch(r -> r[5].equals("d@example.com · Recorded")), "without an email service, emails are recorded (readable on /ops) and not sent");
		} finally {
			resend.stop(0);
			execute(database, "delete from mail_outbox");
		}

	}

	/** Rosters: by level, changed by hand (and a change back is forgotten), limits from the class, level and room, and the levels a student may join. */
	private static void rosters ( Studio a, PostgresStore store ) throws Exception {

		a.run(() -> {
			Map<String, String> levels = Rosters.activeLevels();
			Rosters.SchoolClass c = Rosters.classes().values().stream().filter(x -> x.levels().size() == 1).findFirst().orElse(null);
			if ( c == null ) {
				check(false, "the sample has a single-level class for the roster checks");
				return null;
			}
			List<String> byLevel = levels.entrySet().stream().filter(e -> c.levels().contains(e.getValue())).map(Map.Entry::getKey).toList();
			check(Rosters.roster(c, levels, Rosters.changes(store)).equals(byLevel) && !byLevel.isEmpty(), "a class's roster starts as the active students at its level: " + byLevel);
			String inside = byLevel.getFirst();
			Rosters.enroll(store, c, inside, false);
			boolean out = !Rosters.roster(c, levels, Rosters.changes(store)).contains(inside) && !Rosters.classesOf(store, inside).contains(c);
			Rosters.enroll(store, c, inside, true);
			check(out && Rosters.roster(c, levels, Rosters.changes(store)).contains(inside) && count(store.database(), "select count(*) from roster_changes") == 0,
				   "taking a student out of their level's class works, and putting them back leaves no change behind");
			Rosters.SchoolClass other = new Rosters.SchoolClass("x", "Another level's class", List.of("Another level"), c.room(), "", "", "");
			Rosters.enroll(store, other, inside, true);
			check(Rosters.roster(other, levels, Rosters.changes(store)).equals(List.of(inside)), "a student can be added to a class of another level");
			Rosters.limit(store, Rosters.ROOM, c.room(), 30);
			Rosters.limit(store, Rosters.LEVEL_LIMIT, c.levels().getFirst(), 2);
			Rosters.Count level = Rosters.count(c, 3, Rosters.limits(store));
			Rosters.limit(store, Rosters.CLASS, c.name(), 5);
			Rosters.Count own = Rosters.count(c, 3, Rosters.limits(store));
			Rosters.SchoolClass combined = new Rosters.SchoolClass("x", "Combined", List.of(c.levels().getFirst(), "Another level"), c.room(), "", "", "");
			Rosters.Count room = Rosters.count(combined, 31, Rosters.limits(store));
			check(level.most() == 2 && level.over() && own.most() == 5 && !own.full() && room.most() == 30 && room.over() && room.from().equals(c.room()),
				   "a class's own limit wins; a single-level class takes the smaller of its level's and room's; a class of several levels just has to fit the room");
			Rosters.limit(store, Rosters.CLASS, c.name(), null);
			check(Rosters.limits(store).of(Rosters.CLASS, c.name()) == null, "an empty limit clears it");

			var levelsRegistry = EntityMapper.get(Entities.TopLevelEntities.LevelsRegistry.class);
			String added = levelsRegistry.createLevel("Check Level Up", 1, 1); // the sample has one level; a second one to climb to
			List<String> order = Rosters.levelOrder();
			check(order.size() >= 2 && order.getLast().equals("Check Level Up"), "levels are ordered lowest first: " + order);
			if ( order.size() >= 2 ) check(Rosters.allowedLevels(order.getFirst(), false).equals(List.of(order.getFirst())) && Rosters.allowedLevels(order.getFirst(), true).equals(order.subList(0, 2))
				   && Rosters.allowedLevels(order.getLast(), false).equals(order), "students may join classes at their level or below, and one level up while in review for promotion");
			levelsRegistry.deleteLevel(added);
			Rosters.review(store, inside, true);
			boolean reviewing = Rosters.inReview(store, inside);
			Rosters.review(store, inside, false);
			check(reviewing && !Rosters.inReview(store, inside), "the promotion review mark is set and cleared");
			check(Rosters.csv(store).contains("\"roster\",\"Another level's class\",\"" + inside + "\",\"added\"") && Rosters.csv(store).contains("room limit"), "the data download includes roster changes and limits");
			execute(store.database(), "delete from roster_changes; delete from class_limits");
			return null;
		});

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

	/** The first column of the first row, as text. */
	static String value ( DataSource database, String sql ) throws Exception {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(sql); ResultSet r = q.executeQuery() ) {
			return r.next() ? r.getString(1) : null;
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
