package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.StudentsRegistryEntity;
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
			if ( account.cardPayments() ) {
				Payments.Settings s = Payments.settings(site.studios().database(), account.id());
				List<String> days = java.util.stream.IntStream.rangeClosed(1, 28).mapToObj(String::valueOf).toList();
				view.add(View.Block.form("Bank payments and auto-pay", "Bank payments (ACH) cost the studio 0.8% at Stripe (at most $5), cards about 2.9% + 30¢. Turn on ACH Direct Debit in the "
					   + "studio's Stripe Dashboard (Settings → Payment methods) before turning bank payments on. Many US states limit card surcharges; check yours before families pay the card fee.",
					   new View.Inline("/settings/payments", List.of(new View.Filter("bank", "Bank payments", s.bank() ? "On" : "Off", List.of("Off", "On")),
						   new View.Filter("card_fee", "Card processing fee", s.cardFeeFamily() ? "Family pays" : "Studio pays", List.of("Studio pays", "Family pays")),
						   new View.Filter("bank_fee", "Bank processing fee", s.bankFeeFamily() ? "Family pays" : "Studio pays", List.of("Studio pays", "Family pays")),
						   new View.Filter("returned_fee", "Returned bank payment fee (" + Zones.symbol() + ")", Payments.dollars(s.returnedFee()), null),
						   new View.Filter("autopay", "Auto-pay", s.autopay() ? "On" : "Off", List.of("Off", "On")),
						   new View.Filter("day", "Auto-pay charges on day", String.valueOf(s.autopayDay()), days),
						   new View.Filter("card_autopay", "Auto-pay by card", s.cardAutopay() ? "Allowed" : "Bank accounts only", List.of("Allowed", "Bank accounts only"))), "Save")));
			}
			else if ( account.connected() != null ) view.add(View.Block.note("Off", "The studio's Stripe account is connected. Finish Stripe's setup (business and bank details), "
				   + "then turn card payments on.", List.of(View.Action.post("Open Stripe setup", "/settings/card-payments/connect"), View.Action.post("Turn on", "/settings/card-payments/on"))));
			else view.add(View.Block.note("Not connected", "Connect the studio's own Stripe account (or create one) so parents can pay their balance by card or bank. "
				   + "During Stripe's setup the studio enters the bank account the money is paid out to.", List.of(View.Action.post("Connect Stripe", "/settings/card-payments/connect"))));
			if ( account.connected() != null ) view.add(View.Block.note("Where the money goes", "Stripe pays card and bank payments out to the bank account the studio entered in "
				   + "Stripe's setup, on Stripe's payout schedule. PointeHQ never sees or stores bank numbers: to check or change that account, open your Stripe payouts.",
				   List.of(View.Action.link("Open your Stripe payouts", "https://dashboard.stripe.com/settings/payouts"))));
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
		site.post("/settings/payments", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account == null || !account.cardPayments() ) {
				Web.notFound(ctx);
				return;
			}
			long returned;
			int day;
			try {
				returned = Ledger.cents(ctx.formParamAsClass("returned_fee", String.class).getOrDefault("0").strip().replace("$", ""));
				day = Integer.parseInt(ctx.formParamAsClass("day", String.class).getOrDefault(""));
			} catch ( RuntimeException e ) {
				returned = -1;
				day = 0;
			}
			if ( returned < 0 || returned > 100_000 || day < 1 || day > 28 ) {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", "/settings/card-payments").add(View.Block.note(null, "The returned payment fee is an amount from $0 to $1,000, and the day is from 1 to 28.",
					   List.of(View.Action.link("Back", "/settings/card-payments")))));
				return;
			}
			Payments.save(site.studios().database(), account.id(), new Payments.Settings("On".equals(ctx.formParam("bank")), "Family pays".equals(ctx.formParam("card_fee")),
				   "Family pays".equals(ctx.formParam("bank_fee")), returned, "On".equals(ctx.formParam("autopay")), day, !"Bank accounts only".equals(ctx.formParam("card_autopay"))));
			ServerMain.LOG.info("Payment settings changed: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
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

	/** Sends a parent to Stripe to pay amount (dollars) of student's tuition by card or bank to the studio's own account, plus the processing fee when the family pays it. */
	static void pay ( Web.Site site, Context ctx, String student, double amount, String back, String method ) throws Exception {

		Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
		if ( account == null || account.connected() == null || !account.cardPayments() || site.stripe() == null ) {
			Web.notFound(ctx);
			return;
		}
		Payments.Settings settings = Payments.settings(site.studios().database(), account.id());
		if ( method.equals(Payments.BANK) && !settings.bank() ) {
			Web.notFound(ctx);
			return;
		}
		String name = EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student);
		long cents = Math.round(amount * 100), fee = settings.fee(method, cents);
		BillingPages.redirectTo(ctx, () -> {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("mode", "payment");
			params.put("payment_method_types[0]", method.equals(Payments.BANK) ? "us_bank_account" : "card");
			params.put("line_items[0][price_data][currency]", Zones.currency());
			params.put("line_items[0][price_data][unit_amount]", String.valueOf(cents));
			params.put("line_items[0][price_data][product_data][name]", "Tuition: " + name);
			params.put("line_items[0][quantity]", "1");
			if ( fee > 0 ) {
				params.put("line_items[1][price_data][currency]", Zones.currency());
				params.put("line_items[1][price_data][unit_amount]", String.valueOf(fee));
				params.put("line_items[1][price_data][product_data][name]", "Processing fee");
				params.put("line_items[1][quantity]", "1");
			}
			params.put("metadata[studio]", ServerMain.studioKey(ctx));
			params.put("metadata[student]", student);
			params.put("metadata[method]", method);
			params.put("metadata[tuition]", String.valueOf(cents));
			params.put("success_url", site.origin(ctx) + back);
			params.put("cancel_url", site.origin(ctx) + back);
			return site.stripe().post("v1/checkout/sessions", params, account.connected()).path("url").asText();
		});

	}

	/**
	 * A signed event from a studio's own Stripe account, and only from that studio's: a finished Checkout records a card
	 * payment (or a bank payment, pending) or starts auto-pay; later events clear or bounce a bank payment.
	 */
	static void received ( Web.Site site, JsonNode event ) throws Exception {

		JsonNode object = event.path("data").path("object"), meta = object.path("metadata");
		String key = meta.path("studio").asText(), id = object.path("id").asText();
		if ( key.isEmpty() ) return; // not one of ours
		Accounts.Account account = Accounts.account(site.studios().database(), key);
		if ( account == null || !event.path("account").asText().equals(account.connected()) ) { // only the studio's own account can pay into its tuition
			ServerMain.LOG.warning("Stripe event ignored: account " + event.path("account").asText() + " isn't studio " + key + "'s (" + id + ")");
			return;
		}
		boolean bank = Payments.BANK.equals(meta.path("method").asText()), autopay = "autopay".equals(meta.path("kind").asText());
		switch ( event.path("type").asText() ) {
			case "checkout.session.completed" -> {
				if ( "sale".equals(meta.path("kind").asText()) ) {
					if ( "paid".equals(object.path("payment_status").asText()) ) Sales.paid(site, key, meta.path("sale").asLong(0), id, object.path("payment_intent").asText(""));
				} else if ( "lesson".equals(meta.path("kind").asText()) ) Lessons.held(site, key, meta.path("request").asLong(0), id, object.path("payment_intent").asText(""));
				else if ( "masterclass".equals(meta.path("kind").asText()) ) {
					if ( "paid".equals(object.path("payment_status").asText()) ) MasterclassPages.paid(site, key, meta.path("signup").asLong(0), id, object.path("payment_intent").asText(""));
				} else if ( "trial".equals(meta.path("kind").asText()) ) {
					if ( "paid".equals(object.path("payment_status").asText()) ) TrialPages.paid(site, key, meta.path("trial").asLong(0), id, object.path("payment_intent").asText(""));
				} else if ( "tickets".equals(meta.path("kind").asText()) ) {
					if ( "paid".equals(object.path("payment_status").asText()) ) TicketPages.paid(site, key, meta.path("order").asLong(0), id, object.path("payment_intent").asText(""));
				} else if ( "intensive".equals(meta.path("kind").asText()) ) {
					if ( "paid".equals(object.path("payment_status").asText()) ) IntensivePages.paid(site, key, meta.path("intensive").asLong(0), meta.path("dancer").asLong(0));
				} else if ( "audition".equals(meta.path("kind").asText()) ) {
					if ( "paid".equals(object.path("payment_status").asText()) ) ShowAuditionPages.paid(site, key, meta.path("audition").asLong(0), meta.path("dancer").asLong(0));
				} else if ( "setup".equals(object.path("mode").asText()) ) Autopay.setUp(site, key, account.connected(), object);
				else if ( "payment".equals(object.path("mode").asText()) ) {
					boolean paid = "paid".equals(object.path("payment_status").asText());
					long cents = meta.path("tuition").asText().matches("\\d{1,9}") ? Long.parseLong(meta.path("tuition").asText()) : object.path("amount_total").asLong();
					if ( paid || bank ) Payments.received(site, key, id, bank ? Payments.BANK : Payments.CARD, paid, cents, meta.path("student").asText(), null);
				}
			}
			case "checkout.session.expired" -> {
				if ( "tickets".equals(meta.path("kind").asText()) ) TicketPages.expired(site, key, meta.path("order").asLong(0), id);
				else if ( "trial".equals(meta.path("kind").asText()) ) TrialPages.expired(site, key, meta.path("trial").asLong(0), id);
				else if ( "sale".equals(meta.path("kind").asText()) ) Sales.expired(site, key, meta.path("sale").asLong(0), id);
				else if ( "lesson".equals(meta.path("kind").asText()) ) Lessons.notHeld(site, key, meta.path("request").asLong(0), id);
				else if ( "masterclass".equals(meta.path("kind").asText()) ) MasterclassPages.expired(site, key, meta.path("signup").asLong(0), id);
			}
			case "checkout.session.async_payment_succeeded" -> Payments.cleared(site, key, id);
			case "checkout.session.async_payment_failed" -> Payments.bounced(site, key, id);
			case "payment_intent.succeeded" -> { if ( autopay ) Payments.cleared(site, key, id); }
			case "payment_intent.payment_failed" -> { if ( autopay ) Payments.bounced(site, key, id); }
			default -> { }
		}

	}

}
