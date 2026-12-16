package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Payments through a studio's own Stripe account, by card or bank (ACH), as one-off payments or auto-pay. Each is
 * recorded once as tuition payments. A bank payment counts as soon as it starts, marked pending; if it bounces, its
 * payments are voided, the studio's returned-payment fee is added and the studio is emailed. Settings say whether bank
 * payments are on, who pays each processing fee (the studio, or the family on top), and auto-pay's day.
 */
final class Payments {

	private Payments () { }

	static final String CARD = "card", BANK = "bank";

	record Settings( boolean bank, boolean cardFeeFamily, boolean bankFeeFamily, long returnedFee, boolean autopay, int autopayDay, boolean cardAutopay ) {

		static final Settings NONE = new Settings(false, false, false, 0, false, 1, true);

		/** What the family adds for this method's processing fee (0 when the studio pays it). */
		long fee ( String method, long cents ) { return (method.equals(BANK) ? bankFeeFamily : cardFeeFamily) ? Payments.fee(method, cents) : 0; }

	}

	private static Settings stored ( DataSource database, long studio ) throws SQLException {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(
			   "select bank, card_fee, bank_fee, returned_fee, autopay, autopay_day, card_autopay from payment_settings where studio_id = ?") ) {
			q.setLong(1, studio);
			try ( ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) return Settings.NONE;
				return new Settings(r.getBoolean(1), "family".equals(r.getString(2)), "family".equals(r.getString(3)), r.getLong(4), r.getBoolean(5), r.getInt(6), r.getBoolean(7));
			}
		}

	}

	/** The studio's payment settings; bank payments (ACH) only in US dollars, so another currency has none (and auto-pay is by card). */
	static Settings settings ( DataSource database, long studio ) throws SQLException {

		Settings s = stored(database, studio);
		return Zones.bankPayments() ? s : new Settings(false, s.cardFeeFamily(), false, s.returnedFee(), s.autopay(), s.autopayDay(), true);

	}

	static void save ( DataSource database, long studio, Settings s ) throws SQLException {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("""
			   insert into payment_settings (studio_id, bank, card_fee, bank_fee, returned_fee, autopay, autopay_day, card_autopay) values (?, ?, ?, ?, ?, ?, ?, ?)
			   on conflict (studio_id) do update set bank = excluded.bank, card_fee = excluded.card_fee, bank_fee = excluded.bank_fee, returned_fee = excluded.returned_fee,
			   autopay = excluded.autopay, autopay_day = excluded.autopay_day, card_autopay = excluded.card_autopay""") ) {
			q.setLong(1, studio);
			q.setBoolean(2, s.bank());
			q.setString(3, s.cardFeeFamily() ? "family" : "studio");
			q.setString(4, s.bankFeeFamily() ? "family" : "studio");
			q.setLong(5, s.returnedFee());
			q.setBoolean(6, s.autopay());
			q.setInt(7, s.autopayDay());
			q.setBoolean(8, s.cardAutopay());
			q.executeUpdate();
		}

	}

	/**
	 * The fee to add so the studio still receives cents after Stripe's: card 2.9% + 30¢, bank 0.8% capped at $5.
	 * shortcut: Stripe's US list prices; a studio with other rates from Stripe would need its own.
	 */
	static long fee ( String method, long cents ) {

		if ( method.equals(BANK) ) return Math.min(500, (long) Math.ceil(cents / 0.992) - cents);
		return (long) Math.ceil((cents + 30) / 0.971) - cents;

	}

	static String dollars ( long cents ) { return String.format(Locale.US, "%.2f", cents / 100.0); }

	/** "Card" or "ACH": how the tuition payment is labelled (both land in the ledger's "Card payments (at Stripe)"). */
	private static String label ( String method ) { return method.equals(BANK) ? TuitionLedger.ACH : CardPayments.METHOD; }

	/** Records a payment Stripe reports, once, in the studio (with its lock held): paid, or pending while a bank payment clears. */
	static void received ( Web.Site site, String key, String stripeId, String method, boolean paid, long cents, String student, Long family ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) { // one request at a time per studio (ServerMain.inStudio), so a repeat sees the first
			studio.run(() -> SignedIn.run(null, () -> {
				record((PostgresStore) studio.store(), stripeId, method, paid, cents, student, family);
				return null;
			}));
		}

	}

	/** As received, already in the studio. A repeat (or a pending payment reported paid) changes only its status. */
	static void record ( PostgresStore store, String stripeId, String method, boolean paid, long cents, String student, Long family ) throws Exception {

		String[] row = row(store, stripeId);
		if ( row != null ) {
			if ( paid && row[0].equals("pending") ) status(store, stripeId, "paid");
			return;
		}
		if ( student != null && !EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().contains(student) ) {
			ServerMain.LOG.warning("A payment for an unknown student: studio=" + store.studio() + " payment=" + stripeId);
			return;
		}
		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		String note = "Stripe " + stripeId;
		List<String> ids = new ArrayList<>();
		for ( String s : EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs() ) // recorded before a crash, just not marked: don't record twice
			for ( String e : entries.forStudent(s) ) if ( note.equals(entries.getFieldValue(e, NOTES)) ) ids.add(e);
		if ( ids.isEmpty() ) {
			Map<String, Long> split = student != null ? Map.of(student, cents) : split(store, family, cents);
			if ( split.isEmpty() ) {
				ServerMain.LOG.warning("A payment for no known student: studio=" + store.studio() + " payment=" + stripeId);
				return;
			}
			for ( var part : split.entrySet() )
				ids.add(entries.recordPayment(part.getKey(), dollars(part.getValue()), null, label(method), note, method.equals(BANK) ? "Online bank payment" : "Online card payment"));
		}
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "insert into stripe_payments (studio_id, stripe_id, method, status, cents, family_id, entries) values (?, ?, ?, ?, ?, ?, ?)") ) {
			q.setLong(1, store.studio());
			q.setString(2, stripeId);
			q.setString(3, method);
			q.setString(4, paid ? "paid" : "pending");
			q.setLong(5, cents);
			if ( family == null ) q.setNull(6, java.sql.Types.BIGINT);
			else q.setLong(6, family);
			q.setString(7, String.join(" ", ids));
			q.executeUpdate();
		}
		ServerMain.LOG.info("Payment recorded: studio=" + store.studio() + " method=" + method + (paid ? "" : " pending") + " cents=" + cents);

	}

	/** A family's payment over its students: each pays what they owe, the rest (a credit) goes to the first. */
	private static Map<String, Long> split ( PostgresStore store, Long family, long cents ) throws SQLException {

		Map<String, Long> split = new LinkedHashMap<>();
		Families.Family f = family == null ? null : Families.find(store, family);
		if ( f == null || f.students().isEmpty() ) return split;
		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		long left = cents;
		for ( String s : f.students() ) {
			long owes = Math.round(-entries.balance(s) * 100);
			if ( owes <= 0 || left <= 0 ) continue;
			long part = Math.min(owes, left);
			split.put(s, part);
			left -= part;
		}
		if ( left > 0 ) split.merge(f.students().getFirst(), left, Long::sum);
		return split;

	}

	/** A pending bank payment cleared. */
	static void cleared ( Web.Site site, String key, String stripeId ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A payment cleared for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			PostgresStore store = (PostgresStore) studio.store();
			String[] row = row(store, stripeId);
			if ( row != null && row[0].equals("pending") ) status(store, stripeId, "paid");
			Autopay.settled(store, stripeId, "paid");
		}

	}

	/** A bank payment bounced (or an auto-pay was refused later): its payments voided, the returned-payment fee added, the studio told. */
	static void bounced ( Web.Site site, String key, String stripeId ) throws Exception {

		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A payment bounced for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				String[] row = row(store, stripeId);
				if ( row == null || !row[0].equals("pending") ) return null; // never recorded, or already settled
				TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
				List<String> ids = Arrays.stream(row[1].split(" ")).filter(s -> !s.isBlank()).toList();
				for ( String id : ids ) if ( entries.voidOf(id) == null ) entries.voidPayment(id, "Bank payment returned (" + "Stripe " + stripeId + ")", "Stripe");
				long fee = settings(store.database(), store.studio()).returnedFee();
				String first = ids.isEmpty() ? null : entries.getFieldValue(ids.getFirst(), STUDENT);
				if ( fee > 0 && first != null ) entries.adjust(first, false, dollars(fee), "Returned bank payment fee", "Stripe");
				status(store, stripeId, "failed");
				Autopay.settled(store, stripeId, "failed");
				String who = first == null ? "a family" : EntityMapper.get(StudentsRegistryEntity.class).getDisplay(first);
				toStudio(store, key, "A bank payment was returned", "A bank payment of " + Ledger.money(Long.parseLong(row[2])) + " for " + who
					   + " was returned by the bank. It has been taken off their tuition" + (fee > 0 ? ", and the returned-payment fee of " + Ledger.money(fee) + " added" : "")
					   + ". Their family may want to pay another way.", "bounce:" + stripeId);
				ServerMain.LOG.info("Payment returned: studio=" + key + " payment voided");
				return null;
			}));
		}

	}

	/** status, entries, cents of a recorded payment, or null. */
	private static String[] row ( PostgresStore store, String stripeId ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select status, entries, cents from stripe_payments where studio_id = ? and stripe_id = ?") ) {
			q.setLong(1, store.studio());
			q.setString(2, stripeId);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? new String[]{ r.getString(1), r.getString(2), String.valueOf(r.getLong(3)) } : null;
			}
		}

	}

	private static void status ( PostgresStore store, String stripeId, String status ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("update stripe_payments set status = ?, updated = now() where studio_id = ? and stripe_id = ?") ) {
			q.setString(1, status);
			q.setLong(2, store.studio());
			q.setString(3, stripeId);
			q.executeUpdate();
		}

	}

	/** The tuition payment IDs still clearing (bank payments), to mark them "pending". */
	static Set<String> pending ( PostgresStore store ) throws SQLException {

		Set<String> ids = new HashSet<>();
		if ( store == null ) return ids;
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select entries from stripe_payments where studio_id = ? and status = 'pending'") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) for ( String id : r.getString(1).split(" ") ) if ( !id.isBlank() ) ids.add(id);
			}
		}
		return ids;

	}

	/** The studio's own email (its account's), for replies; null when it has none. */
	static String studioEmail ( PostgresStore store, String key ) {

		Accounts.Account account = Accounts.account(store.database(), key);
		return account != null && Mail.isAddress(account.email()) ? account.email() : null;

	}

	/** Emails the studio (its account's email), in the studio; once makes a repeat harmless. Nothing when it has no email. */
	static void toStudio ( PostgresStore store, String key, String subject, String text, String once ) throws Exception {

		Accounts.Account account = Accounts.account(store.database(), key);
		if ( account == null || !Mail.isAddress(account.email()) ) return;
		Mail.queue(store, EntityMapper.get(ConfigEntity.class).studioName(), new Mail.Message(account.email(), null, subject, text + "\n\n(Sent by PointeHQ.)"), once);

	}

	/** The Stripe payments and auto-pay agreements, for the studio's data download. */
	static String csv ( PostgresStore store ) throws SQLException {

		StringBuilder csv = new StringBuilder("kind,id,method,status,cents,family,when,detail\n");
		try ( Connection c = store.database().getConnection() ) {
			try ( PreparedStatement q = c.prepareStatement("select stripe_id, method, status, cents, family_id, updated, entries from stripe_payments where studio_id = ? order by updated") ) {
				q.setLong(1, store.studio());
				try ( ResultSet r = q.executeQuery() ) {
					while ( r.next() ) line(csv, "payment", r.getString(1), r.getString(2), r.getString(3), String.valueOf(r.getLong(4)), r.getString(5), r.getString(6), r.getString(7));
				}
			}
			try ( PreparedStatement q = c.prepareStatement("select id, method, family_id, at, parent_id, typed_name, wording from autopay_authorizations where studio_id = ? order by id") ) {
				q.setLong(1, store.studio());
				try ( ResultSet r = q.executeQuery() ) {
					while ( r.next() ) line(csv, "auto-pay agreement", r.getString(1), r.getString(2), "", "", r.getString(3), r.getString(4),
						   r.getString(5) + ": " + new String(store.open(r.getBytes(6), "autopay"), java.nio.charset.StandardCharsets.UTF_8) + ": " + r.getString(7));
				}
			}
		}
		return csv.toString();

	}

	private static void line ( StringBuilder csv, String... cells ) {

		csv.append(String.join(",", Arrays.stream(cells).map(Rosters::cell).toList())).append('\n');

	}

}
