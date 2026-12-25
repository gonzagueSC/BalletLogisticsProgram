package server;

import com.fasterxml.jackson.databind.JsonNode;
import Core.Databases.EntityMapper;
import Core.Databases.Studio;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * The monthly subscription: Settings > Billing (subscribe through Stripe Checkout, or manage the card and invoices in
 * Stripe's portal), and the Stripe webhook. Access changes only from verified Stripe events, never from a page saying
 * "paid". An unpaid studio keeps everything; after the grace period it goes read-only (Accounts.standing).
 */
final class BillingPages {

	private BillingPages () { }

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

	/**
	 * The monthly price by how many students a studio has: up to {students, dollars}. Stripe holds the same tiers in one
	 * price (volume tiers, a flat amount each), billed with the student count as the quantity, so Stripe does the sums.
	 */
	static final int[][] TIERS = { { 100, 40 }, { 250, 70 }, { 500, 100 }, { 1000, 140 }, { 3000, 175 }, { Integer.MAX_VALUE, 205 } };

	/** What each campus past the first adds a month, in dollars; the Stripe price in STRIPE_CAMPUS_PRICE must match it. */
	static final int CAMPUS = 60;

	static int monthly ( int students ) {

		for ( int[] tier : TIERS ) if ( students <= tier[0] ) return tier[1];
		return TIERS[TIERS.length - 1][1];

	}

	/**
	 * The loyalty discount on the renewal after now: 2% for each full quarter of the current subscription, up to 20%.
	 * It follows the subscription, so it carries across tiers and a new subscription after a cancellation starts at 0.
	 */
	static int loyaltyPercent ( Instant start, Instant now ) {

		long renewal = java.time.temporal.ChronoUnit.MONTHS.between(start.atZone(ZoneId.of("UTC")), now.atZone(ZoneId.of("UTC"))) + 1;
		return loyaltyPercent(renewal);

	}

	/** The loyalty discount on a subscription's renewal'th renewal (0 is the first payment). */
	static int loyaltyPercent ( long renewal ) { return (int) Math.max(0, Math.min(20, 2 * (renewal / 3))); }

	/** The students the price counts (inside a studio): everyone not marked inactive. */
	static int billableStudents () {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		return (int) students.getOrderedIDs().stream().filter(id -> !"INACTIVE".equalsIgnoreCase(String.valueOf((Object) students.getFieldValue(id, ACTIVITY_STATUS)))).count();

	}

	static void register ( Web.Site site ) {

		site.get("/settings/billing", ctx -> billing(site, ctx));
		site.post("/settings/billing/subscribe", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account == null || site.stripe() == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( "ok".equals(account.billing()) && account.subscription() != null || account.deleteAfter() != null ) { // a second subscription would charge twice
				ctx.redirect("/settings/billing");
				return;
			}
			String back = site.origin(ctx) + "/settings/billing";
			int students = billableStudents(), campuses = Locations.extraCampuses(Uploads.store());
			Long freeUntil = freeUntil(account, Instant.now());
			redirectTo(ctx, () -> checkoutSession(site.stripe(), account.id(), account.customer(), account.email(), students, back, back, freeUntil, campuses).path("url").asText());
		});
		site.post("/settings/billing/manage", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account == null || account.customer() == null || site.stripe() == null ) {
				Web.notFound(ctx);
				return;
			}
			redirectTo(ctx, () -> site.stripe().post("v1/billing_portal/sessions", Map.of("customer", account.customer(), "return_url", site.origin(ctx) + "/settings/billing"), null).path("url").asText());
		});
		site.config().routes.post("/stripe/webhook", ctx -> webhook(site, ctx));

	}

	private static void billing ( Web.Site site, Context ctx ) {

		if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
		Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
		View view = new View("Billing", "/settings");
		if ( account == null || site.stripe() == null ) {
			Web.render(ctx, view.add(View.Block.note(null, "Billing isn't set up on this server.", List.of())));
			return;
		}
		String status = switch ( account.billing() ) {
			case "ok" -> "Paid up";
			case "unpaid" -> "Payment missing since " + DAY.format(account.unpaidSince().atZone(Core.Utilities.Chronos.zone()))
				   + ". The studio becomes read-only " + Accounts.GRACE_DAYS + " days after that; nothing is ever deleted.";
			default -> account.paidUntil() != null ? "Paid by check or cash through " + DAY.format(account.paidUntil()) + ". To pay by card instead, subscribe: the time already paid stays free."
				   : "No subscription on file (billed by arrangement)";
		};
		List<View.Action> actions = new java.util.ArrayList<>();
		if ( !"ok".equals(account.billing()) && account.deleteAfter() == null ) actions.add(View.Action.post("Subscribe", "/settings/billing/subscribe")); // also after a cancelled subscription
		if ( account.customer() != null ) actions.add(View.Action.post("Manage card and invoices", "/settings/billing/manage"));
		int students = billableStudents();
		Web.render(ctx, view.add(View.Block.facts("PointeHQ subscription", List.of(new View.Fact("Status", status), new View.Fact("Students", String.valueOf(students)),
			   new View.Fact("Price", "$" + monthly(students) + " a month at this count (counted again before each renewal), less the loyalty discount: 2% for every 3 months subscribed, up to 20%")), actions)));

	}

	/**
	 * A Stripe Checkout page for the monthly plan, priced by students (at least 1, the first tier); its finished event
	 * (studio = studioId) turns the subscription on. Returns the session (its id and url).
	 */
	static JsonNode checkoutSession ( Stripe stripe, long studioId, String customer, String email, int students, String success, String cancel ) throws Exception {

		return checkoutSession(stripe, studioId, customer, email, students, success, cancel, null, 0);

	}

	/**
	 * A studio paid by check or cash moving to card: the time already paid stays free (the card is first charged the day
	 * after paid-until), as epoch seconds; null when nothing is left or it's too soon for Stripe (it needs 2 days ahead).
	 */
	static Long freeUntil ( Accounts.Account account, Instant now ) {

		if ( !"free".equals(account.billing()) || account.paidUntil() == null ) return null;
		Instant end = account.paidUntil().plusDays(1).atStartOfDay(Core.Utilities.Chronos.zone()).toInstant();
		return end.isAfter(now.plus(java.time.Duration.ofDays(2))) ? end.getEpochSecond() : null;

	}

	/** As above; trialEnd (epoch seconds, or null) is when the first charge happens; campuses are those past the first. */
	static JsonNode checkoutSession ( Stripe stripe, long studioId, String customer, String email, int students, String success, String cancel, Long trialEnd, int campuses ) throws Exception {

		Map<String, String> params = new LinkedHashMap<>();
		params.put("mode", "subscription");
		params.put("line_items[0][price]", stripe.price);
		params.put("line_items[0][quantity]", String.valueOf(Math.max(1, students)));
		if ( stripe.campusPrice != null && campuses > 0 ) {
			params.put("line_items[1][price]", stripe.campusPrice);
			params.put("line_items[1][quantity]", String.valueOf(campuses));
		}
		params.put("client_reference_id", String.valueOf(studioId));
		params.put("subscription_data[metadata][studio]", String.valueOf(studioId));
		if ( trialEnd != null ) params.put("subscription_data[trial_end]", String.valueOf(trialEnd));
		params.put("success_url", success);
		params.put("cancel_url", cancel);
		if ( customer != null ) params.put("customer", customer);
		else if ( email != null && !email.isBlank() ) params.put("customer_email", email);
		return stripe.post("v1/checkout/sessions", params, null);

	}

	interface Call { String url () throws Exception; }

	/** Sends the browser to the Stripe page call makes; if Stripe can't be reached, says so plainly. */
	static void redirectTo ( Context ctx, Call call ) {

		String url;
		try {
			url = call.url();
		} catch ( Exception e ) {
			ServerMain.LOG.warning("Stripe call failed: " + e.getMessage());
			url = null;
		}
		if ( url == null || !url.startsWith("https://") ) {
			ctx.status(HttpStatus.BAD_GATEWAY).result("Stripe couldn't be reached. Please try again in a minute.");
			return;
		}
		ctx.redirect(url, HttpStatus.SEE_OTHER);

	}

	/**
	 * Before a renewal: counts the studio's students (and campuses past the first) and sets the subscription's quantities
	 * to match, from the next period on (no proration), with the loyalty discount it has earned. Stripe is called after the studio's turn, so a slow
	 * Stripe doesn't hold the studio up.
	 */
	private static void recount ( Web.Site site, String subscription ) throws Exception {

		if ( subscription == null || !subscription.matches("sub_[A-Za-z0-9]{1,100}") ) return;
		String key = Accounts.keyForSubscription(site.studios().database(), subscription);
		Studio studio = key == null ? null : site.studios().find(key);
		if ( studio == null ) {
			ServerMain.LOG.warning("A renewal for a subscription no served studio has: " + subscription);
			return;
		}
		int[] counts;
		synchronized ( studio ) { counts = studio.run(() -> new int[]{ billableStudents(), Locations.extraCampuses(Uploads.store()) }); }
		JsonNode current = site.stripe().get("v1/subscriptions/" + subscription, null), item = null, campusItem = null;
		for ( JsonNode i : current.path("items").path("data") ) {
			String price = i.path("price").path("id").asText();
			if ( site.stripe().campusPrice != null && price.equals(site.stripe().campusPrice) ) campusItem = i;
			else if ( item == null ) item = i; // the student price (the first other item)
		}
		if ( item == null ) return;
		String quantity = String.valueOf(Math.max(1, counts[0]));
		int campuses = site.stripe().campusPrice == null ? 0 : counts[1], billed = campusItem == null ? 0 : campusItem.path("quantity").asInt();
		int loyalty = loyaltyPercent(current.hasNonNull("start_date") ? Instant.ofEpochSecond(current.path("start_date").asLong()) : Instant.now(), Instant.now());
		if ( item.path("quantity").asText().equals(quantity) && campuses == billed && loyalty == 0 ) return;
		Map<String, String> params = new LinkedHashMap<>(Map.of("items[0][id]", item.path("id").asText(), "items[0][quantity]", quantity, "proration_behavior", "none"));
		if ( campusItem != null && campuses == 0 ) {
			params.put("items[1][id]", campusItem.path("id").asText());
			params.put("items[1][deleted]", "true");
		} else if ( campusItem != null ) {
			params.put("items[1][id]", campusItem.path("id").asText());
			params.put("items[1][quantity]", String.valueOf(campuses));
		} else if ( campuses > 0 ) {
			params.put("items[1][price]", site.stripe().campusPrice);
			params.put("items[1][quantity]", String.valueOf(campuses));
		}
		if ( loyalty > 0 ) {
			try { // one coupon per percentage, made the first time any studio reaches it
				site.stripe().post("v1/coupons", Map.of("id", "loyalty-" + loyalty, "percent_off", String.valueOf(loyalty), "duration", "forever", "name", "Loyalty " + loyalty + "%"), null);
			} catch ( java.io.IOException e ) {
				if ( !e.getMessage().contains("resource_already_exists") ) throw e;
			}
			params.put("discounts[0][coupon]", "loyalty-" + loyalty);
		}
		site.stripe().post("v1/subscriptions/" + subscription, params, null);
		ServerMain.LOG.info("Subscription recounted: studio=" + key + " students=" + counts[0] + " campuses=" + campuses + " loyalty=" + loyalty + "%");

	}

	/** Applies the subscription's status as Stripe has it now, whatever order its events arrive in. */
	private static void currentStatus ( Web.Site site, long studio, String subscription ) throws Exception {

		if ( subscription == null || !subscription.matches("sub_[A-Za-z0-9]{1,100}") ) return;
		String status = site.stripe().get("v1/subscriptions/" + subscription, null).path("status").asText();
		Accounts.subscriptionStatus(site.studios().database(), studio, subscription, status);
		ServerMain.LOG.info("Subscription " + status + ": studio id=" + studio);

	}

	/** Stripe's events: refused unless signed with our webhook secret; each one is safe to receive twice. */
	private static void webhook ( Web.Site site, Context ctx ) throws Exception {

		JsonNode event = site.stripe() == null ? null : site.stripe().verifiedEvent(ctx.body(), ctx.header("Stripe-Signature"), Instant.now());
		if ( event == null ) {
			ServerMain.LOG.warning("Stripe webhook refused (bad or old signature): ip=" + ServerMain.clientIp(ctx));
			ctx.status(HttpStatus.BAD_REQUEST).result("Refused.");
			return;
		}
		String type = event.path("type").asText();
		JsonNode object = event.path("data").path("object");
		DataSource database = site.studios().database();
		if ( event.hasNonNull("account") ) CardPayments.received(site, event); // from a studio's own Stripe account: tuition
		else if ( database != null && (type.equals("checkout.session.completed") || type.equals("checkout.session.async_payment_succeeded"))
			   && "subscription".equals(object.path("mode").asText()) ) {
			long studio = object.path("client_reference_id").asLong(0);
			String status = object.path("payment_status").asText(), subscription = object.path("subscription").asText(null);
			if ( !status.equals("paid") && !status.equals("no_payment_required") ) { // a bank debit still clearing: async_payment_succeeded follows
				ServerMain.LOG.info("Checkout finished, payment still clearing: studio id=" + studio);
				ctx.result("ok");
				return;
			}
			if ( Accounts.exists(database, "select 1 from studios where id = ? and billing = 'ok' and stripe_subscription is not null and stripe_subscription <> ?", studio, subscription) )
				ServerMain.LOG.severe("A second subscription was paid for studio id=" + studio + " (" + subscription + "); check Stripe and refund the extra one.");
			if ( Accounts.subscribed(database, studio, object.path("customer").asText(null), subscription) == 0 ) { // Stripe retries, and the log raises it
				ServerMain.LOG.severe("A paid Checkout for a studio that isn't there: studio id=" + studio + " session=" + object.path("id").asText());
				ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).result("Unknown studio.");
				return;
			}
			currentStatus(site, studio, subscription);
			Setup.paid(site, studio);
			ServerMain.LOG.info("Subscription started: studio id=" + studio);
		} else if ( database != null && type.equals("checkout.session.async_payment_failed") && "subscription".equals(object.path("mode").asText()) )
			Setup.bounced(site, object.path("client_reference_id").asLong(0), object.path("id").asText(), object.path("subscription").asText(null));
		else if ( database != null && type.startsWith("customer.subscription.") )
			currentStatus(site, object.path("metadata").path("studio").asLong(0), object.path("id").asText());
		else if ( database != null && type.equals("invoice.upcoming") ) // newer Stripe API versions moved the subscription under parent
			recount(site, object.hasNonNull("subscription") ? object.path("subscription").asText() : object.path("parent").path("subscription_details").path("subscription").asText(null));
		ctx.result("ok");

	}

}
