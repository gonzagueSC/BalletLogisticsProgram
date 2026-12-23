package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Auto-pay: a parent signs an agreement (typed name, kept like a form signature), saves a card or bank account on
 * Stripe's page in the studio's own account, and from then on the family's whole balance is charged on the studio's
 * day each month. The parent is emailed 3 days before; a failed charge is tried once more 3 days later, then the parent
 * and the studio are told. Parents and admins can turn it off any time (the studio is told when a parent does). A
 * month is charged once, whatever happens (autopay_runs), and a family that starts after the notice day starts next month.
 */
final class Autopay {

	private Autopay () { }

	static final long SMALLEST = 50; // cents: Stripe's smallest charge

	record Running( long id, long family, String parent, String customer, String paymentMethod, String mandate, String method, String label, LocalDate started, long authorization ) { }

	/** The agreement a parent signs, exactly as kept. */
	static String wording ( String studioName, String method, int day ) {

		return "I authorize " + studioName + " to charge my " + (method.equals(Payments.BANK) ? "bank account" : "card") + ", through Stripe, for my family's full balance on the "
			   + ordinal(day) + " of each month. I'll get an email 3 days before each charge with the amount. If a charge fails it's tried once more 3 days later. "
			   + "I also authorize charges to my card for front-desk purchases my family approves at the studio. "
			   + "I can turn auto-pay off at any time from my PointeHQ page; a charge already started will finish.";

	}

	static String ordinal ( int day ) { return day + (day % 10 == 1 && day != 11 ? "st" : day % 10 == 2 && day != 12 ? "nd" : day % 10 == 3 && day != 13 ? "rd" : "th"); }

	static Running running ( PostgresStore store, long family ) throws SQLException {

		return all(store, "and family_id = " + family).stream().findFirst().orElse(null);

	}

	/** The running auto-pays (more: an extra condition with no outside values). */
	private static List<Running> all ( PostgresStore store, String more ) throws SQLException {

		List<Running> list = new ArrayList<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select id, family_id, parent_id, customer, payment_method, mandate, method, label, started, authorization_id from autopays where studio_id = ? and ended is null " + more + " order by id") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) list.add(new Running(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getString(7), r.getString(8),
					   r.getTimestamp(9).toInstant().atZone(Core.Utilities.Chronos.zone()).toLocalDate(), r.getLong(10)));
			}
		}
		return list;

	}

	/** Keeps the parent's agreement (never changed) and returns its ID. */
	static long agree ( PostgresStore store, long family, String parent, String method, String typedName, String wording, String ip ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "insert into autopay_authorizations (studio_id, family_id, parent_id, method, typed_name, wording, ip) values (?, ?, ?, ?, ?, ?, ?) returning id") ) {
			q.setLong(1, store.studio());
			q.setLong(2, family);
			q.setString(3, parent);
			q.setString(4, method);
			q.setBytes(5, store.seal(typedName.getBytes(StandardCharsets.UTF_8), "autopay"));
			q.setString(6, wording);
			q.setBytes(7, ip == null ? null : store.seal(ip.getBytes(StandardCharsets.UTF_8), "autopay-ip"));
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				return r.getLong(1);
			}
		}

	}

	/** The Stripe page that saves the card or bank account: a customer in the studio's account, then Checkout in setup mode. */
	static String checkout ( Stripe stripe, String account, String key, long family, String parent, String method, long authorization, String back ) throws IOException, InterruptedException {

		Map<String, String> customer = new LinkedHashMap<>(Map.of("metadata[studio]", key, "metadata[family]", String.valueOf(family)));
		String email = EntityMapper.get(ParentsRegistry.class).getFieldValue(parent, EMAIL);
		if ( Mail.isAddress(email) ) customer.put("email", email); // Stripe sends the bank's debit notices to it
		String id = stripe.post("v1/customers", customer, account, "autopay-customer-" + key + "-" + authorization).path("id").asText();
		Map<String, String> params = new LinkedHashMap<>();
		params.put("mode", "setup");
		params.put("currency", Zones.currency());
		params.put("customer", id);
		params.put("payment_method_types[0]", method.equals(Payments.BANK) ? "us_bank_account" : "card");
		params.put("metadata[studio]", key);
		params.put("metadata[family]", String.valueOf(family));
		params.put("metadata[parent]", parent);
		params.put("metadata[method]", method);
		params.put("metadata[authorization]", String.valueOf(authorization));
		params.put("success_url", back);
		params.put("cancel_url", back);
		return stripe.post("v1/checkout/sessions", params, account, "autopay-setup-" + key + "-" + authorization).path("url").asText();

	}

	/** Stripe saved it (a signed checkout.session.completed in setup mode): auto-pay starts, replacing the family's earlier one. Safe to receive twice. */
	static void setUp ( Web.Site site, String key, String account, JsonNode session ) throws Exception {

		JsonNode meta = session.path("metadata");
		long family = meta.path("family").asLong(0), authorization = meta.path("authorization").asLong(0);
		String parent = meta.path("parent").asText(), method = Payments.BANK.equals(meta.path("method").asText()) ? Payments.BANK : Payments.CARD;
		String setupIntent = session.path("setup_intent").asText();
		if ( !setupIntent.matches("seti_[A-Za-z0-9_]{1,100}") ) return;
		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("Auto-pay was set up for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			PostgresStore store = (PostgresStore) studio.store();
			try ( Connection c = store.database().getConnection() ) {
				c.setAutoCommit(false);
				try {
					try ( PreparedStatement q = c.prepareStatement("select 1 from autopay_authorizations a where a.studio_id = ? and a.id = ? and a.family_id = ? and a.parent_id = ? and a.method = ?"
						   + " and not exists (select 1 from autopays p where p.studio_id = a.studio_id and p.authorization_id = a.id)") ) {
						q.setLong(1, store.studio());
						q.setLong(2, authorization);
						q.setLong(3, family);
						q.setString(4, parent);
						q.setString(5, method);
						try ( ResultSet r = q.executeQuery() ) {
							if ( !r.next() ) { // already set up from this agreement (a repeat), or not one of ours
								c.rollback();
								return;
							}
						}
					}
					JsonNode intent = site.stripe().get("v1/setup_intents/" + setupIntent + "?expand%5B%5D=payment_method", account);
					JsonNode pm = intent.path("payment_method");
					String label = method.equals(Payments.BANK) ? pm.path("us_bank_account").path("bank_name").asText("Bank account") + " ending " + pm.path("us_bank_account").path("last4").asText()
						   : capital(pm.path("card").path("brand").asText("Card")) + " ending " + pm.path("card").path("last4").asText();
					try ( PreparedStatement q = c.prepareStatement("update autopays set ended = now(), ended_by = 'replaced' where studio_id = ? and family_id = ? and ended is null") ) {
						q.setLong(1, store.studio());
						q.setLong(2, family);
						q.executeUpdate();
					}
					try ( PreparedStatement q = c.prepareStatement(
						   "insert into autopays (studio_id, family_id, parent_id, customer, payment_method, mandate, method, label, authorization_id) values (?, ?, ?, ?, ?, ?, ?, ?, ?)") ) {
						q.setLong(1, store.studio());
						q.setLong(2, family);
						q.setString(3, parent);
						q.setString(4, intent.path("customer").asText(session.path("customer").asText()));
						q.setString(5, pm.path("id").asText(pm.asText()));
						q.setString(6, intent.path("mandate").isTextual() ? intent.path("mandate").asText() : null);
						q.setString(7, method);
						q.setString(8, label);
						q.setLong(9, authorization);
						q.executeUpdate();
					}
					c.commit();
					ServerMain.LOG.info("Auto-pay set up: studio=" + key + " family=" + family + " method=" + method);
				} catch ( Exception e ) {
					c.rollback();
					throw e;
				}
			}
		}

	}

	private static String capital ( String s ) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

	/** Turns the family's auto-pay off; false when it wasn't on. by: "parent:PARENT-0001" or "admin:ADMIN-0001". */
	static boolean end ( PostgresStore store, long family, String by ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("update autopays set ended = now(), ended_by = ? where studio_id = ? and family_id = ? and ended is null") ) {
			q.setString(1, by);
			q.setLong(2, store.studio());
			q.setLong(3, family);
			return q.executeUpdate() > 0;
		}

	}

	/** An auto-pay charge Stripe settled later (a bank payment clearing or bouncing). */
	static void settled ( PostgresStore store, String stripeId, String status ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("update autopay_runs set status = ? where studio_id = ? and stripe_id = ? and status = 'pending'") ) {
			q.setString(1, status);
			q.setLong(2, store.studio());
			q.setString(3, stripeId);
			q.executeUpdate();
		}

	}

	/** Runs auto-pay for every studio that uses it: notices, charges and retries due today. Hourly; safe to repeat. origin gives a studio's address for emails. */
	static void run ( StudioDirectory studios, Stripe stripe, LocalDate today, java.util.function.Function<String, String> origin ) throws Exception {

		if ( stripe == null || studios.database() == null ) return;
		List<String[]> due = new ArrayList<>();
		try ( Connection c = studios.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select s.subdomain, s.stripe_account from studios s join payment_settings p on p.studio_id = s.id where p.autopay and s.card_payments and s.stripe_account is not null");
		      ResultSet r = q.executeQuery() ) {
			while ( r.next() ) due.add(new String[]{ r.getString(1), r.getString(2) });
		}
		for ( String[] s : due ) {
			Studio studio = studios.find(s[0]);
			if ( studio == null ) continue; // not served (unpaid, suspended): nothing is charged
			try {
				// shortcut: Stripe is called while the studio's requests wait their turn (about a second per family charged);
				// move the charge outside the studio's turn if a studio ever has hundreds of families on auto-pay
				synchronized ( studio ) {
					studio.run(() -> SignedIn.run(null, () -> {
						studioRun(stripe, s[0], s[1], (PostgresStore) studio.store(), Zones.local(today), origin.apply(s[0]));
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, "Auto-pay failed for a studio: studio=" + s[0], e);
			}
		}

	}

	private static void studioRun ( Stripe stripe, String key, String account, PostgresStore store, LocalDate today, String origin ) throws Exception {

		Payments.Settings settings = Payments.settings(store.database(), store.studio());
		String month = today.toString().substring(0, 7);
		LocalDate due = today.withDayOfMonth(settings.autopayDay()), noticeOn = due.minusDays(3);
		for ( Running a : all(store, "") ) {
			try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
				   "insert into autopay_runs (studio_id, family_id, month) values (?, ?, ?) on conflict do nothing") ) {
				q.setLong(1, store.studio());
				q.setLong(2, a.family());
				q.setString(3, month);
				q.executeUpdate();
			}
			Object[] run = run(store, a.family(), month); // noticed, tries, next_try, status
			if ( !"waiting".equals(run[3]) ) continue;
			if ( a.started().isAfter(noticeOn) ) { // too late for this month's notice: the first charge is next month
				update(store, a.family(), month, "update autopay_runs set status = 'nothing' where studio_id = ? and family_id = ? and month = ?");
				continue;
			}
			long owes = Families.owes(store, a.family());
			long fee = settings.fee(a.method(), owes);
			if ( !(boolean) run[0] && !today.isBefore(noticeOn) ) {
				if ( owes >= SMALLEST ) toParent(store, key, a, "Auto-pay on " + due.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + " " + due.getDayOfMonth(),
					   "Auto-pay will charge " + Ledger.money(owes) + (fee > 0 ? " plus a " + Ledger.money(fee) + " processing fee" : "") + " to your " + a.label() + " on " + due.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d", java.util.Locale.ENGLISH))
					   + " for your family's balance. The amount is the balance on that day, so it changes if there are new charges or payments before then.\n\nTo turn auto-pay off, sign in at "
					   + origin + "/parent.", "autopay-notice:" + a.family() + ":" + month);
				update(store, a.family(), month, "update autopay_runs set noticed = true where studio_id = ? and family_id = ? and month = ?");
			}
			if ( today.isBefore(due) || run[2] != null && today.isBefore((LocalDate) run[2]) ) continue;
			if ( owes < SMALLEST ) {
				update(store, a.family(), month, "update autopay_runs set status = 'nothing' where studio_id = ? and family_id = ? and month = ?");
				continue;
			}
			charge(stripe, key, account, store, a, month, owes, fee, (int) run[1], today, origin);
		}

	}

	private static void charge ( Stripe stripe, String key, String account, PostgresStore store, Running a, String month, long owes, long fee, int tries, LocalDate today, String origin ) throws Exception {

		Map<String, String> params = new LinkedHashMap<>();
		params.put("amount", String.valueOf(owes + fee));
		params.put("currency", Zones.currency());
		params.put("customer", a.customer());
		params.put("payment_method", a.paymentMethod());
		params.put("payment_method_types[0]", a.method().equals(Payments.BANK) ? "us_bank_account" : "card");
		if ( a.mandate() != null ) params.put("mandate", a.mandate());
		params.put("off_session", "true");
		params.put("confirm", "true");
		params.put("description", "Tuition auto-pay");
		params.put("metadata[studio]", key);
		params.put("metadata[family]", String.valueOf(a.family()));
		params.put("metadata[month]", month);
		params.put("metadata[kind]", "autopay");
		params.put("metadata[tuition]", String.valueOf(owes));
		String id = null, status;
		try {
			JsonNode intent = stripe.post("v1/payment_intents", params, account, "autopay-" + store.studio() + "-" + a.family() + "-" + month + "-" + (tries + 1));
			id = intent.path("id").asText();
			status = intent.path("status").asText();
		} catch ( IOException e ) {
			if ( !e.getMessage().contains(" 402 ") ) { // Stripe couldn't be reached or answered oddly: the same try again next hour (same key, so never twice)
				ServerMain.LOG.warning("Auto-pay will try again: studio=" + key + " " + e.getMessage());
				return;
			}
			status = "declined";
		}
		if ( status.equals("succeeded") || status.equals("processing") ) {
			Payments.record(store, id, a.method(), status.equals("succeeded"), owes, null, a.family());
			try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
				   "update autopay_runs set tries = tries + 1, status = ?, stripe_id = ? where studio_id = ? and family_id = ? and month = ?") ) {
				q.setString(1, status.equals("succeeded") ? "paid" : "pending");
				q.setString(2, id);
				q.setLong(3, store.studio());
				q.setLong(4, a.family());
				q.setString(5, month);
				q.executeUpdate();
			}
			return;
		}
		boolean last = tries + 1 >= 2; // the first try and one more 3 days later
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "update autopay_runs set tries = tries + 1, status = ?, next_try = ? where studio_id = ? and family_id = ? and month = ?") ) {
			q.setString(1, last ? "failed" : "waiting");
			q.setDate(2, last ? null : Date.valueOf(today.plusDays(3)));
			q.setLong(3, store.studio());
			q.setLong(4, a.family());
			q.setString(5, month);
			q.executeUpdate();
		}
		ServerMain.LOG.info("Auto-pay declined: studio=" + key + " family=" + a.family() + (last ? " (gave up)" : " (tried again in 3 days)"));
		if ( !last ) return;
		String family = FamilyPages.name(Families.find(store, a.family()));
		toParent(store, key, a, "Auto-pay couldn't charge your " + a.label(), "Auto-pay tried twice to charge " + Ledger.money(owes + fee) + " to your " + a.label()
			   + " and it was declined both times. Please pay your balance at " + origin + "/parent, or set up auto-pay again with another card or bank account.", "autopay-failed:" + a.family() + ":" + month);
		Payments.toStudio(store, key, "Auto-pay failed for " + family, "Auto-pay was declined twice for " + family + " (" + Ledger.money(owes + fee)
			   + " this month). Their parent has been emailed.", "autopay-failed-studio:" + a.family() + ":" + month);

	}

	/** noticed, tries, next_try (a LocalDate or null), status. */
	private static Object[] run ( PostgresStore store, long family, String month ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "select noticed, tries, next_try, status from autopay_runs where studio_id = ? and family_id = ? and month = ?") ) {
			q.setLong(1, store.studio());
			q.setLong(2, family);
			q.setString(3, month);
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				return new Object[]{ r.getBoolean(1), r.getInt(2), r.getDate(3) == null ? null : r.getDate(3).toLocalDate(), r.getString(4) };
			}
		}

	}

	private static void update ( PostgresStore store, long family, String month, String sql ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			q.setLong(1, store.studio());
			q.setLong(2, family);
			q.setString(3, month);
			q.executeUpdate();
		}

	}

	/** Emails the parent who set up auto-pay, from the studio, replies going to the studio. */
	private static void toParent ( PostgresStore store, String key, Running a, String subject, String text, String once ) throws Exception {

		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		if ( !parents.getOrderedIDs().contains(a.parent()) ) return;
		String email = parents.getFieldValue(a.parent(), EMAIL);
		if ( !Mail.isAddress(email) ) return;
		Mail.queue(store, EntityMapper.get(ConfigEntity.class).studioName(), new Mail.Message(email, Payments.studioEmail(store, key), subject, "Hello " + parents.name(a.parent()) + ",\n\n" + text), once);

	}

}
