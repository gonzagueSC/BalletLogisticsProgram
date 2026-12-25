package server;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * What PointeHQ keeps about each studio outside its data (the studios table): subscription standing, Stripe IDs and its
 * own web address. Only with a database; studios kept as folders (development) are always in good standing.
 */
final class Accounts {

	private Accounts () { }

	static final int GRACE_DAYS = 14;
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH);

	/** Whether the studio may save changes; notice is the line admins see while a payment is missing (null when none). */
	record Standing( boolean readOnly, String notice ) {

		static final Standing OK = new Standing(false, null);

	}

	/**
	 * One studio's row: its ID, status, billing state, and Stripe IDs (null until set): customer and subscription
	 * (the monthly fee), the Checkout page a sign-up was sent to, and the studio's own account for tuition cards;
	 * deleteAfter is when the studio is deleted, when a top-level admin asked for that.
	 */
	record Account( long id, String status, String billing, Instant unpaidSince, String email, String customer, String subscription, String checkout,
	                String connected, boolean cardPayments, Instant deleteAfter, java.time.LocalDate paidUntil ) { }

	/** Days after an offline-paid studio's paid-until date before it becomes read-only. */
	static final int OFFLINE_GRACE_DAYS = 7;

	static Account account ( DataSource database, String key ) {

		if ( database == null ) return null;
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("""
			   select id, status, billing, unpaid_since, email, stripe_customer, stripe_subscription, checkout_session, stripe_account, card_payments, delete_after, paid_until
			   from studios where subdomain = ?""") ) {
			q.setString(1, key);
			try ( ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) return null;
				Timestamp since = r.getTimestamp(4), delete = r.getTimestamp(11);
				return new Account(r.getLong(1), r.getString(2), r.getString(3), since == null ? null : since.toInstant(), r.getString(5), r.getString(6),
					   r.getString(7), r.getString(8), r.getString(9), r.getBoolean(10), delete == null ? null : delete.toInstant(),
					   r.getDate(12) == null ? null : r.getDate(12).toLocalDate());
			}
		} catch ( SQLException e ) {
			throw new IllegalStateException("Couldn't read the studio's account", e);
		}

	}

	/** "December 31", in the server's time zone. */
	static String day ( Instant when ) { return DAY.format(when.atZone(Core.Utilities.Chronos.zone())); }

	static Standing standing ( DataSource database, String key, Instant now ) {

		Account account = account(database, key);
		if ( account != null && "pending".equals(account.status()) ) return new Standing(false, Setup.NOTICE);
		if ( account != null && account.deleteAfter() != null )
			return new Standing(true, "This studio will be deleted on " + day(account.deleteAfter())
				   + ". Until then it's read-only. An admin with the top role can cancel this under Settings > Delete studio.");
		if ( account != null && "free".equals(account.billing()) && account.paidUntil() != null ) { // paid by check or cash
			java.time.LocalDate today = now.atZone(Core.Utilities.Chronos.zone()).toLocalDate(), readOnly = account.paidUntil().plusDays(OFFLINE_GRACE_DAYS + 1);
			if ( !today.isAfter(account.paidUntil()) ) return Standing.OK;
			if ( !today.isBefore(readOnly) )
				return new Standing(true, "This studio is read-only until the next PointeHQ payment is recorded: everything can be seen and printed, but changes aren't saved. "
					   + "Send the payment, or pay by card under Settings > Billing.");
			return new Standing(false, "The PointeHQ payment was due " + DAY.format(account.paidUntil()) + ". Send it by " + DAY.format(readOnly.minusDays(1))
				   + ", or pay by card under Settings > Billing, or the studio becomes read-only (nothing is deleted).");
		}
		if ( account == null || !"unpaid".equals(account.billing()) || account.unpaidSince() == null ) return Standing.OK;
		Instant until = account.unpaidSince().plusSeconds(GRACE_DAYS * 86_400L);
		if ( now.isAfter(until) )
			return new Standing(true, "This studio is read-only until the PointeHQ subscription is paid: everything can be seen and printed, but changes aren't saved. Fix it under Settings > Billing.");
		return new Standing(false, "A PointeHQ payment didn't go through. Update the card under Settings > Billing by "
			   + day(until) + ", or the studio becomes read-only (nothing is deleted).");

	}

	/** The studio (subdomain) paying with this subscription, or null. */
	static String keyForSubscription ( DataSource database, String subscription ) {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select subdomain from studios where stripe_subscription = ? and status = 'active'") ) {
			q.setString(1, subscription);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? r.getString(1) : null;
			}
		} catch ( SQLException e ) {
			throw new IllegalStateException("Couldn't look up the subscription", e);
		}

	}

	/** The studio whose own address is host ("portal.eliteballet.com"), or null. */
	static String keyForDomain ( DataSource database, String host ) {

		if ( database == null || host == null ) return null;
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select subdomain from studios where custom_domain = ?") ) {
			q.setString(1, host.toLowerCase().replaceFirst(":\\d+$", ""));
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? r.getString(1) : null;
			}
		} catch ( SQLException e ) {
			throw new IllegalStateException("Couldn't look up the address", e);
		}

	}

	/**
	 * Checkout finished and paid: remember the Stripe customer and subscription, and serve a studio that was waiting for
	 * its first payment. Returns how many studios that matched (0: none, which the caller treats as an error).
	 */
	static int subscribed ( DataSource database, long studio, String customer, String subscription ) throws SQLException {

		return update(database, "update studios set status = case when status = 'pending' then 'active' else status end, stripe_customer = ?, stripe_subscription = ? where id = ?",
			   customer, subscription, studio);

	}

	/**
	 * The subscription's current status, as just read from Stripe (active, trialing, past_due, unpaid, canceled…), so
	 * events arriving late or twice can't leave an old state behind. Ignored for a subscription the studio replaced.
	 */
	static void subscriptionStatus ( DataSource database, long studio, String subscription, String status ) throws SQLException {

		boolean paid = "active".equals(status) || "trialing".equals(status);
		update(database, """
			   update studios set billing = ?, unpaid_since = case when ? then null else coalesce(unpaid_since, now()) end
			   where id = ? and (stripe_subscription is null or stripe_subscription = ?)""", paid ? "ok" : "unpaid", paid, studio, subscription);

	}

	static boolean exists ( DataSource database, String sql, Object... values ) throws SQLException {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			for ( int i = 0; i < values.length; i++ ) q.setObject(i + 1, values[i]);
			try ( ResultSet r = q.executeQuery() ) { return r.next(); }
		}

	}

	static int update ( DataSource database, String sql, Object... values ) throws SQLException {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			for ( int i = 0; i < values.length; i++ ) q.setObject(i + 1, values[i]);
			return q.executeUpdate();
		}

	}

}
