package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.http.Context;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Tuition by card: each studio connects its own Stripe account (Stripe Connect), so the money goes straight to the
 * studio and card details never touch this server. A parent pays on Stripe's page; the signed event from the studio's
 * account records the payment as a tuition entry, once, however often Stripe sends it.
 */
final class CardPayments {

	private CardPayments () { }

	static final String METHOD = "Card";
	private static final String BY = "Online card payment";

	static void register ( Web.Site site ) {

		site.get("/settings/card-payments", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			View view = new View("Card Payments", "/settings");
			if ( account == null || site.stripe() == null ) {
				Web.render(ctx, view.add(View.Block.note(null, "Card payments aren't set up on this server.", List.of())));
				return;
			}
			if ( account.cardPayments() ) view.add(View.Block.note("On", "Parents can pay their balance by card from their PointeHQ page. Payments go to the studio's own "
				   + "Stripe account and appear in tuition as card payments.", List.of(View.Action.post("Open Stripe setup", "/settings/card-payments/connect"),
				   View.Action.danger("Turn off", "/settings/card-payments/off", "Stop taking card payments? Parents won't see the Pay button. The Stripe account isn't changed."))));
			else if ( account.connected() != null ) view.add(View.Block.note("Off", "The studio's Stripe account is connected. Finish Stripe's setup (business and bank details), "
				   + "then turn card payments on.", List.of(View.Action.post("Open Stripe setup", "/settings/card-payments/connect"), View.Action.post("Turn on", "/settings/card-payments/on"))));
			else view.add(View.Block.note("Not connected", "Connect the studio's own Stripe account (or create one) so parents can pay their balance by card. The money goes "
				   + "straight to the studio.", List.of(View.Action.post("Connect Stripe", "/settings/card-payments/connect"))));
			Web.render(ctx, view);
		});
		site.post("/settings/card-payments/connect", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account == null || site.stripe() == null ) {
				Web.notFound(ctx);
				return;
			}
			String back = site.origin(ctx) + "/settings/card-payments";
			BillingPages.redirectTo(ctx, () -> {
				String connected = account.connected(); // kept once made, so payments to it are always recognised
				if ( connected == null ) {
					Map<String, String> params = new LinkedHashMap<>(Map.of("type", "standard"));
					if ( !account.email().isBlank() ) params.put("email", account.email());
					connected = site.stripe().post("v1/accounts", params, null).path("id").asText();
					Accounts.update(site.studios().database(), "update studios set stripe_account = ? where id = ?", connected, account.id());
					ServerMain.LOG.info("Stripe account connected: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
				}
				return site.stripe().post("v1/account_links", Map.of("account", connected, "refresh_url", back, "return_url", back, "type", "account_onboarding"), null).path("url").asText();
			});
		});
		site.post("/settings/card-payments/on", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account == null || account.connected() == null || site.stripe() == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( !site.stripe().get("v1/accounts/" + account.connected(), null).path("charges_enabled").asBoolean(false) ) {
				Web.render(ctx, new View("Card Payments", "/settings/card-payments").add(View.Block.note(null, "Stripe hasn't finished checking the studio's account yet. "
					   + "Open Stripe setup to see what's missing, or try again in a little while.", List.of(View.Action.link("Back", "/settings/card-payments")))));
				return;
			}
			Accounts.update(site.studios().database(), "update studios set card_payments = true where id = ?", account.id());
			ServerMain.LOG.info("Card payments on: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			ctx.redirect("/settings/card-payments");
		});
		site.post("/settings/card-payments/off", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account != null ) Accounts.update(site.studios().database(), "update studios set card_payments = false where id = ?", account.id());
			ServerMain.LOG.info("Card payments off: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			ctx.redirect("/settings/card-payments");
		});

	}

	/** True when this studio takes card payments. */
	static boolean available ( Web.Site site, Context ctx ) {

		if ( site.stripe() == null ) return false;
		Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
		return account != null && account.connected() != null && account.cardPayments();

	}

	/** Sends a parent to Stripe to pay amount (dollars) of student's tuition to the studio's own account. */
	static void pay ( Web.Site site, Context ctx, String student, double amount, String back ) {

		Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
		if ( account == null || account.connected() == null || !account.cardPayments() || site.stripe() == null ) {
			Web.notFound(ctx);
			return;
		}
		String name = EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student);
		BillingPages.redirectTo(ctx, () -> {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("mode", "payment");
			params.put("line_items[0][price_data][currency]", "usd"); // shortcut: US dollars only; add a studio currency setting for studios elsewhere
			params.put("line_items[0][price_data][unit_amount]", String.valueOf(Math.round(amount * 100)));
			params.put("line_items[0][price_data][product_data][name]", "Tuition: " + name);
			params.put("line_items[0][quantity]", "1");
			params.put("metadata[studio]", ServerMain.studioKey(ctx));
			params.put("metadata[student]", student);
			params.put("success_url", site.origin(ctx) + back);
			params.put("cancel_url", site.origin(ctx) + back);
			return site.stripe().post("v1/checkout/sessions", params, account.connected()).path("url").asText();
		});

	}

	/** A signed event from a studio's own Stripe account: a paid Checkout becomes a card payment in tuition, once. */
	static void received ( Web.Site site, JsonNode event ) throws Exception {

		JsonNode session = event.path("data").path("object");
		if ( !event.path("type").asText().equals("checkout.session.completed") || !"payment".equals(session.path("mode").asText())
			   || !"paid".equals(session.path("payment_status").asText()) ) return;
		String key = session.path("metadata").path("studio").asText(), student = session.path("metadata").path("student").asText(), id = session.path("id").asText();
		Accounts.Account account = Accounts.account(site.studios().database(), key);
		if ( account == null || !event.path("account").asText().equals(account.connected()) ) { // only the studio's own account can pay into its tuition
			ServerMain.LOG.warning("Card payment ignored: account " + event.path("account").asText() + " isn't studio " + key + "'s (session " + id + ")");
			return;
		}
		Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A card payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		String amount = String.format(java.util.Locale.US, "%.2f", session.path("amount_total").asLong() / 100.0);
		synchronized ( studio ) { // one request at a time per studio (ServerMain.inStudio), so a repeat sees the first
			studio.run(() -> SignedIn.run(null, () -> {
				if ( !EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().contains(student) ) {
					ServerMain.LOG.warning("Card payment for an unknown student: studio=" + key + " session=" + id);
					return null;
				}
				TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
				String note = "Stripe " + id;
				if ( entries.forStudent(student).stream().anyMatch(e -> note.equals(entries.getFieldValue(e, NOTES))) ) return null; // already recorded
				entries.recordPayment(student, amount, null, METHOD, note, BY);
				ServerMain.LOG.info("Card payment recorded: studio=" + key + " student=" + student + " amount=" + amount);
				return null;
			}));
		}

	}

}
