package server;

import com.fasterxml.jackson.databind.JsonNode;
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

	static void register ( Web.Site site ) {

		site.get("/settings/billing", ctx -> billing(site, ctx));
		site.post("/settings/billing/subscribe", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account == null || site.stripe() == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( "ok".equals(account.billing()) && account.subscription() != null ) { // a second subscription would charge twice
				ctx.redirect("/settings/billing");
				return;
			}
			String back = site.origin(ctx) + "/settings/billing";
			redirectTo(ctx, checkout(site.stripe(), account.id(), account.customer(), account.email(), back, back));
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
			case "unpaid" -> "Payment missing since " + DAY.format(account.unpaidSince().atZone(ZoneId.systemDefault()))
				   + ". The studio becomes read-only " + Accounts.GRACE_DAYS + " days after that; nothing is ever deleted.";
			default -> "No subscription on file (billed by arrangement)";
		};
		List<View.Action> actions = new java.util.ArrayList<>();
		if ( !"ok".equals(account.billing()) ) actions.add(View.Action.post("Subscribe", "/settings/billing/subscribe")); // also after a cancelled subscription
		if ( account.customer() != null ) actions.add(View.Action.post("Manage card and invoices", "/settings/billing/manage"));
		Web.render(ctx, view.add(View.Block.facts("PointeHQ subscription", List.of(new View.Fact("Plan", "PointeHQ, monthly"), new View.Fact("Status", status)), actions)));

	}

	/** A Stripe Checkout page for the monthly plan; its finished event (studio = studioId) turns the subscription on. */
	static Call checkout ( Stripe stripe, long studioId, String customer, String email, String success, String cancel ) {

		return () -> checkoutSession(stripe, studioId, customer, email, success, cancel).path("url").asText();

	}

	/** The Checkout session itself (its id and url). */
	static JsonNode checkoutSession ( Stripe stripe, long studioId, String customer, String email, String success, String cancel ) throws Exception {

		Map<String, String> params = new LinkedHashMap<>();
		params.put("mode", "subscription");
		params.put("line_items[0][price]", stripe.price);
		params.put("line_items[0][quantity]", "1");
		params.put("client_reference_id", String.valueOf(studioId));
		params.put("subscription_data[metadata][studio]", String.valueOf(studioId));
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
			ServerMain.LOG.warning("Stripe webhook refused (bad or old signature): ip=" + ctx.ip());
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
			ServerMain.LOG.info("Subscription started: studio id=" + studio);
		} else if ( database != null && type.startsWith("customer.subscription.") )
			currentStatus(site, object.path("metadata").path("studio").asLong(0), object.path("id").asText());
		ctx.result("ok");

	}

}
