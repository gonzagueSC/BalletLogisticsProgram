package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.ObjectEntities.PerformanceRegistry;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import io.nayuki.qrcodegen.QrCode;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Ticketing: general admission per performance. Staff with Productions turn ticketing on for a show, set each
 * performance's capacity and the ticket types (a price for every performance or for one; staff-only types are comps),
 * and share the public link. Buyers pay by card on the studio's own Stripe account (seats are held for the 30 minutes
 * Checkout stays open), the money is booked as "Recital tickets", and the tickets arrive by email with a QR code each:
 * a check-in link that door staff open on their phone. When the venue runs its own ticketing, the studio emails the
 * venue's tickets from the order instead. Buyers may ask for seats in words; the studio answers from the order. Refunds
 * need Finances and close the show's set number of hours before the performance, keeping its refund fee. A show can give
 * each performer's family free tickets, claimed in the portal.
 */
final class TicketPages {

	private TicketPages () { }

	private static final String BASE = "/tickets";
	private static final int MAX_PER_TYPE = 20, HOLD_MINUTES = 40; // Checkout lasts 31 minutes; a little longer covers its last moment
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

	record Event( long id, String production, boolean open, boolean buyerPaysFee, boolean venueTickets, int refundHours, long refundFee, int performerComps, String details ) { }

	record Type( long id, String name, String performance, long price, boolean isPublic ) {

		boolean forPerformance ( String p ) { return performance == null || performance.equals(p); }

		String label () { return name + (performance == null ? "" : ", " + performance + " only") + " (" + Ledger.money(price) + ")"; }

	}

	record Order( long id, String performance, String kind, String name, String email, String phone, String seatRequest, String seatReply, String status, long subtotal, long fee,
	              String intent, long refunded, Instant venueSent, Instant created, String origin ) {

		long total () { return subtotal + fee; }

	}

	record Ticket( long id, long order, String type, long price, String code, Instant used ) { }

	static void register ( Web.Site site ) {

		LoginLimiter buyers = new LoginLimiter();

		// ---- check-in at the door (before /tickets/{e}: "check" isn't an event) ----
		site.get(BASE + "/check/{code}", ctx -> checkIn(ctx, false));
		site.post(BASE + "/check/{code}", ctx -> checkIn(ctx, true));

		site.get(BASE, TicketPages::list);
		site.post(BASE, ctx -> run(ctx, null, ( store, e ) -> {
			String production = form(ctx, "production");
			if ( !productions().productionExists(production) ) return refuse(ctx, BASE, "Choose one of the studio's shows.");
			Long id = Sql.one(store, "insert into ticket_events (studio_id, production) values ({studio}, ?) on conflict (studio_id, production) do update set production = excluded.production returning id", production);
			return BASE + "/" + id;
		}));
		site.get(BASE + "/{e}", TicketPages::overview);
		site.post(BASE + "/{e}/settings", ctx -> run(ctx, ctx.pathParam("e"), ( store, e ) -> {
			String hours = form(ctx, "refund_hours"), comps = form(ctx, "comps");
			Long fee = cents(form(ctx, "refund_fee"));
			if ( !hours.matches("\\d{1,4}") || fee == null || !comps.matches("\\d|10") || form(ctx, "details").length() > 1000 )
				return refuse(ctx, page(e), "Refunds close a whole number of hours before the show; the refund fee is in dollars; free performer tickets are 0 to 10 per dancer.");
			Sql.update(store, "update ticket_events set open = ?, buyer_pays_fee = ?, venue_tickets = ?, refund_hours = ?, refund_fee = ?, performer_comps = ?, details = ? where studio_id = {studio} and id = ?",
				   "On sale".equals(form(ctx, "open")), "The buyer (a service fee)".equals(form(ctx, "fee")), "The venue's own tickets".equals(form(ctx, "tickets")), Integer.parseInt(hours), fee,
				   Integer.parseInt(comps), form(ctx, "details"), e.id());
			return page(e);
		}));
		site.post(BASE + "/{e}/capacity", ctx -> run(ctx, ctx.pathParam("e"), ( store, e ) -> {
			String performance = form(ctx, "performance"), capacity = form(ctx, "capacity");
			if ( !performances(e).contains(performance) || !capacity.matches("[1-9]\\d{0,4}") ) return refuse(ctx, page(e), "Choose a performance and its number of seats.");
			Sql.update(store, "insert into ticket_performances (studio_id, event_id, performance, capacity) values ({studio}, ?, ?, ?) on conflict (event_id, performance) do update set capacity = excluded.capacity",
				   e.id(), performance, Integer.parseInt(capacity));
			return page(e);
		}));
		site.post(BASE + "/{e}/types", ctx -> run(ctx, ctx.pathParam("e"), ( store, e ) -> {
			if ( ctx.queryParam("remove") != null ) {
				Sql.update(store, "delete from ticket_types where studio_id = {studio} and event_id = ? and id = ?", e.id(), number(ctx.queryParam("remove")));
				return page(e);
			}
			String name = form(ctx, "name"), performance = form(ctx, "performance");
			Long price = cents(form(ctx, "price"));
			if ( name.isEmpty() || name.length() > 40 || price == null || !performance.equals(EVERY) && !performances(e).contains(performance) )
				return refuse(ctx, page(e), "A ticket type needs a name, a price in dollars ($0 for free) and its performance (or every performance).");
			Sql.update(store, "insert into ticket_types (studio_id, event_id, name, performance, price, public) values ({studio}, ?, ?, ?, ?, ?)", e.id(), name,
				   performance.equals(EVERY) ? null : performance, price, !"Staff only (comps)".equals(form(ctx, "who")));
			return page(e);
		}));
		site.post(BASE + "/{e}/comps", ctx -> run(ctx, ctx.pathParam("e"), ( store, e ) -> {
			String performance = form(ctx, "performance"), count = form(ctx, "count"), email = form(ctx, "email"), name = form(ctx, "name");
			Type type = types(store, e).stream().filter(t -> t.name().equals(form(ctx, "type")) && t.forPerformance(performance)).findFirst().orElse(null);
			if ( type == null || !count.matches("[1-9]|1\\d|20") || name.isEmpty() || name.length() > 80 || !Mail.isAddress(email) )
				return refuse(ctx, page(e), "Comps need a performance, a ticket type for it, 1 to 20 tickets, a name and an email.");
			if ( left(store, e, performance) < Integer.parseInt(count) ) return refuse(ctx, page(e), "There aren't that many seats left for " + performance + ".");
			long order = create(store, e, performance, "comp", name, email, "", "", List.of(type), List.of(Integer.parseInt(count)), 0, true, site.origin(ctx));
			Sql.update(store, "update ticket_orders set issued_by = ? where studio_id = {studio} and id = ?", SignedIn.adminID(), order);
			issued(store, ServerMain.studioKey(ctx), e, order);
			return page(e) + "/orders/" + order;
		}));
		site.get(BASE + "/{e}/door", ctx -> {
			if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
			PostgresStore store = Uploads.store();
			Event e = store == null ? null : event(store, ctx.pathParam("e"));
			String performance = ctx.queryParam("performance");
			if ( e == null || !performances(e).contains(performance) ) {
				Web.notFound(ctx);
				return;
			}
			ctx.contentType("application/pdf").header("Content-Disposition", "attachment; filename=\"door-list.pdf\"").result(doorList(store, e, performance));
		});
		site.get(BASE + "/{e}/orders/{o}", TicketPages::orderPage);
		site.post(BASE + "/{e}/orders/{o}/reply", ctx -> onOrder(ctx, PERM_PRODUCTIONS, ( store, e, o ) -> {
			String reply = form(ctx, "reply");
			if ( reply.isEmpty() || reply.length() > 1000 ) return refuse(ctx, orderPath(e, o), "Write the seats (up to 1,000 characters).");
			Sql.update(store, "update ticket_orders set seat_reply = ? where studio_id = {studio} and id = ?", sealed(store, reply), o.id());
			Mail.queue(store, studioName(), new Mail.Message(o.email(), Payments.studioEmail(store, ServerMain.studioKey(ctx)), "Your seats: " + e.production(),
				   "Hello " + o.name() + ",\n\nAbout your seats for " + e.production() + " (" + o.performance() + "):\n\n" + reply), null);
			return orderPath(e, o);
		}));
		site.post(BASE + "/{e}/orders/{o}/venue", ctx -> onOrder(ctx, PERM_PRODUCTIONS, ( store, e, o ) -> {
			byte[] file = Uploads.bytes(ctx.uploadedFile("tickets"));
			if ( file == null || !"application/pdf".equals(Uploads.type(file, false)) ) return refuse(ctx, orderPath(e, o), "Choose the venue's tickets as a PDF of up to 10 MB.");
			if ( !o.status().equals("paid") ) return refuse(ctx, orderPath(e, o), "Only a paid order gets tickets.");
			Mail.queue(store, studioName(), new Mail.Message(o.email(), Payments.studioEmail(store, ServerMain.studioKey(ctx)), "Your tickets: " + e.production(),
				   "Hello " + o.name() + ",\n\nYour tickets for " + e.production() + " (" + when(e, o.performance()) + ") are attached.", "tickets.pdf", Base64.getEncoder().encodeToString(file)), null);
			Sql.update(store, "update ticket_orders set venue_sent = now() where studio_id = {studio} and id = ?", o.id());
			ServerMain.LOG.info("Venue tickets sent: studio=" + ServerMain.studioKey(ctx) + " order=" + o.id() + " admin=" + SignedIn.adminID());
			return orderPath(e, o);
		}));
		site.post(BASE + "/{e}/orders/{o}/resend", ctx -> onOrder(ctx, PERM_PRODUCTIONS, ( store, e, o ) -> {
			if ( !o.status().equals("paid") || e.venueTickets() ) return refuse(ctx, orderPath(e, o), "Only a paid order's own tickets can be sent again.");
			email(store, ServerMain.studioKey(ctx), e, o, false);
			return orderPath(e, o);
		}));
		site.post(BASE + "/{e}/orders/{o}/refund", ctx -> onOrder(ctx, PERM_FINANCES, ( store, e, o ) -> {
			String problem = refundProblem(e, o);
			if ( problem != null ) return refuse(ctx, orderPath(e, o), problem);
			refund(site, ctx, store, e, o);
			return orderPath(e, o);
		}));

		// ---- the public page ----
		site.config().routes.get(BASE + "/{e}/buy", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> buyPage(ctx, null)));
		site.config().routes.post(BASE + "/{e}/buy", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			PostgresStore store = Uploads.store();
			Event e = store == null ? null : event(store, ctx.pathParam("e"));
			if ( e == null || !e.open() ) {
				Web.notFound(ctx);
				return;
			}
			String performance = form(ctx, "performance"), name = form(ctx, "name"), email = form(ctx, "email"), phone = form(ctx, "phone"), seats = form(ctx, "seats");
			List<Type> chosen = new ArrayList<>();
			List<Integer> counts = new ArrayList<>();
			boolean badCount = false;
			for ( Type t : types(store, e) ) {
				String q = form(ctx, "q" + t.id());
				if ( q.isEmpty() || q.equals("0") || !t.isPublic() ) continue;
				if ( !q.matches("\\d{1,2}") || Integer.parseInt(q) > MAX_PER_TYPE || !t.forPerformance(performance) ) badCount = true;
				else {
					chosen.add(t);
					counts.add(Integer.parseInt(q));
				}
			}
			int wanted = counts.stream().mapToInt(Integer::intValue).sum();
			long subtotal = 0;
			for ( int n = 0; n < chosen.size(); n++ ) subtotal += chosen.get(n).price() * counts.get(n);
			long fee = subtotal > 0 && e.buyerPaysFee() ? Payments.fee(Payments.CARD, subtotal) : 0;
			String address = "tickets@" + ServerMain.studioKey(ctx) + "@" + ServerMain.clientIp(ctx);
			String problem = buyers.waitSeconds(address) > 0 ? "Too many orders from this address. Try again later."
				   : !capacities(store, e).containsKey(performance) ? "Choose a performance."
				   : badCount ? "Choose up to " + MAX_PER_TYPE + " of each ticket type, from those for that performance."
				   : wanted == 0 ? "Choose how many tickets."
				   : left(store, e, performance) < wanted ? "Sorry, there aren't " + wanted + " seats left for " + performance + "."
				   : name.isEmpty() || name.length() > 80 ? "Enter your name." : !Mail.isAddress(email) ? "Enter an email address so we can send the tickets."
				   : phone.length() > 40 || seats.length() > 500 ? "Keep the phone and seat request shorter."
				   : subtotal > 0 && !CardPayments.available(site, ctx) ? "Online payment isn't set up yet; ask the studio." : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				buyPage(ctx, problem);
				return;
			}
			buyers.failed(address);
			long order = create(store, e, performance, "sale", name, email, phone, seats, chosen, counts, fee, subtotal == 0, site.origin(ctx));
			if ( subtotal == 0 ) {
				issued(store, ServerMain.studioKey(ctx), e, order);
				Web.render(ctx, ParentPages.outside(ctx, new View("Tickets booked", null).add(View.Block.note(null, "Thank you! We've emailed your tickets to " + email + ".", List.of()))));
				return;
			}
			String account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx)).connected(), back = site.origin(ctx) + BASE + "/" + e.id() + "/buy";
			List<Type> lineTypes = chosen;
			long feeCents = fee;
			BillingPages.redirectTo(ctx, () -> {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("mode", "payment");
				params.put("payment_method_types[0]", "card");
				int line = 0;
				for ( ; line < lineTypes.size(); line++ ) {
					params.put("line_items[" + line + "][price_data][currency]", Zones.currency());
					params.put("line_items[" + line + "][price_data][unit_amount]", String.valueOf(lineTypes.get(line).price()));
					params.put("line_items[" + line + "][price_data][product_data][name]", lineTypes.get(line).name() + " ticket: " + e.production() + ", " + performance);
					params.put("line_items[" + line + "][quantity]", String.valueOf(counts.get(line)));
				}
				if ( feeCents > 0 ) {
					params.put("line_items[" + line + "][price_data][currency]", Zones.currency());
					params.put("line_items[" + line + "][price_data][unit_amount]", String.valueOf(feeCents));
					params.put("line_items[" + line + "][price_data][product_data][name]", "Service fee");
					params.put("line_items[" + line + "][quantity]", "1");
				}
				params.put("expires_at", String.valueOf(Instant.now().getEpochSecond() + 31 * 60));
				params.put("customer_email", email);
				params.put("metadata[studio]", ServerMain.studioKey(ctx));
				params.put("metadata[kind]", "tickets");
				params.put("metadata[order]", String.valueOf(order));
				params.put("success_url", back + "?paid=1");
				params.put("cancel_url", back);
				var session = site.stripe().post("v1/checkout/sessions", params, account);
				Sql.update(store, "update ticket_orders set stripe_session = ? where studio_id = {studio} and id = ?", session.path("id").asText(), order);
				return session.path("url").asText();
			});
		}));

		// ---- the parent portal: buy links, and performers' free tickets ----
		site.config().routes.get("/parent/tickets", ParentPages.parentPage(site, false, TicketPages::portal));
		site.config().routes.post("/parent/tickets/{e}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			Event e = store == null ? null : event(store, ctx.pathParam("e"));
			String parent = ParentPages.signedIn(ctx), performance = form(ctx, "performance");
			List<String> dancers = e == null ? List.of() : unclaimed(store, e, parent);
			if ( e == null || !e.open() || e.performerComps() == 0 || dancers.isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			int count = e.performerComps() * dancers.size();
			String email = ParentPages.parents().getFieldValue(parent, EMAIL);
			if ( !capacities(store, e).containsKey(performance) || left(store, e, performance) < count || !Mail.isAddress(email) ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				Web.render(ctx, new View("Not booked", "/parent/tickets").add(View.Block.note(null, "Choose a performance with " + count + " seats left.", List.of(View.Action.link("Back", "/parent/tickets")))));
				return;
			}
			Type free = new Type(0, "Performer family", null, 0, false);
			long order = create(store, e, performance, "performer", ParentPages.parents().name(parent), email, "", "", List.of(free), List.of(count), 0, true, site.origin(ctx));
			for ( String d : dancers ) Sql.update(store, "insert into ticket_comp_claims (studio_id, event_id, student_id, order_id) values ({studio}, ?, ?, ?)", e.id(), d, order);
			issued(store, ServerMain.studioKey(ctx), e, order);
			ctx.redirect("/parent/tickets");
		}));

	}

	// ---- money ----

	/** A finished Checkout for tickets (a signed event from the studio's own Stripe account): paid once, booked, emailed. */
	static void paid ( Web.Site site, String key, long order, String session, String intent ) throws Exception {

		Core.Databases.Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A ticket payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				Order o = order(store, order);
				if ( o == null || !o.status().equals("pending") && !o.status().equals("cancelled") ) return null; // not ours, or already paid
				if ( !session.equals(Sql.rows(store, "select stripe_session from ticket_orders where studio_id = {studio} and id = ?", order).getFirst()[0]) ) return null;
				Sql.update(store, "update ticket_orders set payment_intent = ? where studio_id = {studio} and id = ?", intent, order);
				Event e = eventOf(store, order);
				issued(store, key, e, order); // a late payment for an order whose hold ran out still gets its tickets: the buyer paid
				return null;
			}));
		}

	}

	/** Checkout closed unpaid: the held seats go back. */
	static void expired ( Web.Site site, String key, long order, String session ) throws Exception {

		Core.Databases.Studio studio = site.studios().find(key);
		if ( studio == null ) return;
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> Sql.update((PostgresStore) studio.store(),
				   "update ticket_orders set status = 'cancelled' where studio_id = {studio} and id = ? and status = 'pending' and stripe_session = ?", order, session)));
		}

	}

	/** Marks the order paid, books what it took as Recital tickets, and emails the tickets. */
	private static void issued ( PostgresStore store, String key, Event e, long id ) throws Exception {

		Sql.update(store, "update ticket_orders set status = 'paid', paid = now() where studio_id = {studio} and id = ?", id);
		Order o = order(store, id);
		if ( o.total() > 0 )
			Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":tickets:" + id), Core.Utilities.Chronos.today(),
				   "Tickets: " + e.production() + ", " + o.performance() + " (order " + id + ")", o.kind().equals("sale") ? "Stripe" : "unknown", null,
				   List.of(new Ledger.Line(Ledger.account(store, Payments.CARD), o.total(), null), new Ledger.Line(Ledger.account(store, "tickets"), -o.total(), null))));
		email(store, key, e, o, true);
		ServerMain.LOG.info("Tickets issued: studio=" + key + " order=" + id + " kind=" + o.kind() + " cents=" + o.total());

	}

	/** Why the order can't be refunded now, or null. */
	private static String refundProblem ( Event e, Order o ) throws Exception {

		if ( !o.status().equals("paid") ) return "Only a paid order can be refunded or cancelled.";
		LocalDateTime starts = starts(e, o.performance());
		if ( starts != null && Core.Utilities.Chronos.now().isAfter(starts.minusHours(e.refundHours())) )
			return "Refunds for this performance closed " + (e.refundHours() == 0 ? "when it started." : e.refundHours() + " hours before it (Ticket settings).");
		if ( o.total() > 0 && (o.intent() == null || o.intent().isBlank()) ) return "This order has no card payment to refund; refund it in Stripe.";
		return null;

	}

	/** Sends the money back on the studio's Stripe account (less the show's refund fee), books it, voids the tickets and tells the buyer. */
	private static void refund ( Web.Site site, Context ctx, PostgresStore store, Event e, Order o ) throws Exception {

		String key = ServerMain.studioKey(ctx);
		long back = Math.max(0, o.total() - e.refundFee());
		if ( back > 0 ) {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("payment_intent", o.intent());
			params.put("amount", String.valueOf(back));
			params.put("metadata[studio]", key);
			params.put("metadata[order]", String.valueOf(o.id()));
			site.stripe().post("v1/refunds", params, Accounts.account(site.studios().database(), key).connected(), "ticket-refund-" + key + "-" + o.id());
			Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":tickets-refund:" + o.id()), Core.Utilities.Chronos.today(),
				   "Ticket refund: " + e.production() + ", " + o.performance() + " (order " + o.id() + ")", SignedIn.adminID(), null,
				   List.of(new Ledger.Line(Ledger.account(store, "tickets"), back, null), new Ledger.Line(Ledger.account(store, Payments.CARD), -back, null))));
		}
		Sql.update(store, "update ticket_orders set status = ?, refunded = ?, refunded_by = ? where studio_id = {studio} and id = ?", o.total() > 0 ? "refunded" : "cancelled", back, SignedIn.adminID(), o.id());
		Sql.update(store, "delete from ticket_comp_claims where studio_id = {studio} and order_id = ?", o.id());
		Mail.queue(store, studioName(), new Mail.Message(o.email(), Payments.studioEmail(store, key), (o.total() > 0 ? "Refund: " : "Cancelled: ") + e.production(),
			   "Hello " + o.name() + ",\n\nYour tickets for " + e.production() + " (" + o.performance() + ") are cancelled" + (back > 0 ? ", and " + Ledger.money(back)
			   + " is on its way back to your card" + (back < o.total() ? " (less the " + Ledger.money(o.total() - back) + " refund fee)" : "") + ". It usually shows within 5 to 10 days." : ".")), null);
		ServerMain.LOG.info("Tickets refunded: studio=" + key + " order=" + o.id() + " cents=" + back + " admin=" + SignedIn.adminID());

	}

	// ---- tickets ----

	/** Makes a pending order with its tickets (held until paid or the hold runs out). */
	private static long create ( PostgresStore store, Event e, String performance, String kind, String name, String email, String phone, String seats, List<Type> types, List<Integer> counts,
	                             long fee, boolean free, String origin ) throws Exception {

		long subtotal = 0;
		for ( int n = 0; n < types.size(); n++ ) subtotal += types.get(n).price() * counts.get(n);
		Long order = Sql.one(store, "insert into ticket_orders (studio_id, event_id, performance, kind, name, email, phone, seat_request, subtotal, fee, origin) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
			   e.id(), performance, kind, sealed(store, name), sealed(store, email), phone.isEmpty() ? null : sealed(store, phone), seats.isEmpty() ? null : sealed(store, seats), subtotal, fee, origin);
		for ( int n = 0; n < types.size(); n++ )
			for ( int k = 0; k < counts.get(n); k++ ) {
				byte[] code = new byte[18];
				RANDOM.nextBytes(code);
				Sql.update(store, "insert into tickets (studio_id, order_id, type, price, code) values ({studio}, ?, ?, ?, ?)", order, types.get(n).name(), types.get(n).price(),
					   Base64.getUrlEncoder().withoutPadding().encodeToString(code));
			}
		return order;

	}

	/** Emails the order's tickets: a PDF with a QR code per ticket, or (venue tickets) word that the venue's tickets follow. */
	private static void email ( PostgresStore store, String key, Event e, Order o, boolean once ) throws Exception {

		String when = when(e, o.performance()), seats = o.seatRequest() == null ? "" : "\n\nYour seat request: " + o.seatRequest()
			   + (o.seatReply() == null ? "\nThe studio will email you about your seats." : "\nThe studio's answer: " + o.seatReply());
		String text = "Hello " + o.name() + ",\n\nThank you! " + tally(store, o.id()) + " for " + e.production() + ", " + when + "." + (e.details().isEmpty() ? "" : "\n\n" + e.details()) + seats;
		Mail.Message m = e.venueTickets()
			   ? new Mail.Message(o.email(), Payments.studioEmail(store, key), "Your order: " + e.production(), text + "\n\nThe venue issues the tickets; we'll email them to you.")
			   : new Mail.Message(o.email(), Payments.studioEmail(store, key), "Your tickets: " + e.production(), text + "\n\nYour tickets are attached: show the QR codes at the door, on your phone or printed.",
			   "tickets.pdf", Base64.getEncoder().encodeToString(ticketsPdf(store, e, o)));
		Mail.queue(store, studioName(), m, once ? "tickets:" + o.id() : null);

	}

	/** "2 Adult and 1 Child tickets" */
	private static String tally ( PostgresStore store, long order ) throws Exception {

		List<String> parts = new ArrayList<>();
		int all = 0;
		for ( Object[] r : Sql.rows(store, "select type, count(*) from tickets where studio_id = {studio} and order_id = ? group by type order by type", order) ) {
			parts.add(r[1] + " " + r[0]);
			all += ((Number) r[1]).intValue();
		}
		return String.join(" and ", parts) + (all == 1 ? " ticket" : " tickets");

	}

	static byte[] ticketsPdf ( PostgresStore store, Event e, Order o ) throws Exception {

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document document = new Document(PageSize.LETTER, 54, 54, 54, 54);
		PdfWriter writer = PdfWriter.getInstance(document, out);
		document.open();
		Font big = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18), text = FontFactory.getFont(FontFactory.HELVETICA, 12), small = FontFactory.getFont(FontFactory.HELVETICA, 9);
		List<Ticket> tickets = tickets(store, o.id());
		for ( int n = 0; n < tickets.size(); n++ ) {
			Ticket t = tickets.get(n);
			if ( n > 0 ) document.newPage();
			document.add(new Paragraph(studioName(), text));
			document.add(new Paragraph(e.production(), big));
			document.add(new Paragraph(when(e, o.performance()), text));
			document.add(new Paragraph(t.type() + " · General admission · " + o.name(), text));
			if ( !e.details().isEmpty() ) document.add(new Paragraph(e.details(), small));
			document.add(new Paragraph("Ticket " + (n + 1) + " of " + tickets.size() + " · " + t.code().substring(0, 6).toUpperCase(Locale.US), small));
			drawQr(writer.getDirectContent(), QrCode.encodeText(o.origin() + BASE + "/check/" + t.code(), QrCode.Ecc.MEDIUM), 54, 300, 216); // below the text, which ends well above y=516
		}
		document.close();
		return out.toByteArray();

	}

	/** Draws the code as filled squares, size points wide, with its lower left corner at (x, y) and a quiet border. */
	static void drawQr ( PdfContentByte canvas, QrCode qr, float x, float y, float size ) {

		float module = size / (qr.size + 8);
		canvas.setRGBColorFill(0, 0, 0);
		for ( int row = 0; row < qr.size; row++ )
			for ( int col = 0; col < qr.size; col++ )
				if ( qr.getModule(col, row) ) canvas.rectangle(x + (col + 4) * module, y + size - (row + 5) * module, module, module);
		canvas.fill();

	}

	/** The door list for one performance: every paid order, its tickets and seats, with a box to tick. */
	private static byte[] doorList ( PostgresStore store, Event e, String performance ) throws Exception {

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document document = new Document(PageSize.LETTER, 36, 36, 36, 36);
		PdfWriter.getInstance(document, out);
		document.open();
		Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14), text = FontFactory.getFont(FontFactory.HELVETICA, 10), head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10);
		document.add(new Paragraph(e.production() + ": door list, " + when(e, performance), title));
		PdfPTable table = new PdfPTable(new float[]{ 3, 3, 3, 1 });
		table.setWidthPercentage(100);
		table.setSpacingBefore(12);
		for ( String h : List.of("Name", "Tickets", "Seats", "In") ) table.addCell(new com.lowagie.text.Phrase(h, head));
		List<Order> orders = new ArrayList<>(orders(store, e).stream().filter(o -> o.performance().equals(performance) && o.status().equals("paid")).toList());
		orders.sort(java.util.Comparator.comparing(o -> o.name().toLowerCase(Locale.US)));
		for ( Order o : orders ) {
			table.addCell(new com.lowagie.text.Phrase(o.name(), text));
			table.addCell(new com.lowagie.text.Phrase(tally(store, o.id()), text));
			table.addCell(new com.lowagie.text.Phrase(o.seatReply() != null ? o.seatReply() : o.seatRequest() != null ? "Asked: " + o.seatRequest() : "", text));
			table.addCell(new com.lowagie.text.Phrase("", text));
		}
		document.add(table);
		document.close();
		return out.toByteArray();

	}

	private static void checkIn ( Context ctx, boolean admit ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		PostgresStore store = Uploads.store();
		String code = ctx.pathParam("code");
		List<Object[]> rows = store == null || !code.matches("[A-Za-z0-9_-]{24}") ? List.of() : Sql.rows(store,
			   "select t.id, t.type, t.used, o.id, o.status, o.performance, e.production from tickets t join ticket_orders o on o.id = t.order_id join ticket_events e on e.id = o.event_id "
			   + "where t.studio_id = {studio} and t.code = ?", code);
		if ( rows.isEmpty() ) {
			Web.render(ctx, new View("Not a valid ticket", BASE).add(View.Block.note(null, "This code isn't one of the studio's tickets. Don't let them in on it.", List.of())));
			return;
		}
		Object[] r = rows.getFirst();
		long ticket = ((Number) r[0]).longValue();
		String about = r[6] + ", " + r[5] + " · " + r[1];
		if ( !"paid".equals(r[4]) ) {
			Web.render(ctx, new View("Not valid: " + r[4], BASE).add(View.Block.note(null, about + ". This ticket's order is " + r[4] + ".", List.of())));
			return;
		}
		if ( r[2] != null ) {
			Instant used = ((java.sql.Timestamp) r[2]).toInstant();
			Web.render(ctx, new View("Already used", BASE).add(View.Block.note(null, about + ". It was scanned in at " + TIME.format(used.atZone(Core.Utilities.Chronos.zone())) + ".", List.of())));
			return;
		}
		if ( admit ) {
			int done = Sql.update(store, "update tickets set used = now(), used_by = ? where studio_id = {studio} and id = ? and used is null", SignedIn.adminID(), ticket);
			Web.render(ctx, new View(done == 1 ? "Admitted" : "Already used", BASE).add(View.Block.note(null, about + ".", List.of())));
			return;
		}
		Web.render(ctx, new View("Valid ticket", BASE).add(View.Block.note(null, about + ". Order " + r[3] + ".", List.of(View.Action.post("Admit", BASE + "/check/" + code)))));

	}

	// ---- reading ----

	private static final String EVENT = "select id, production, open, buyer_pays_fee, venue_tickets, refund_hours, refund_fee, performer_comps, details from ticket_events where studio_id = {studio}";

	private static Event event ( Object[] r ) {

		return new Event(((Number) r[0]).longValue(), (String) r[1], (Boolean) r[2], (Boolean) r[3], (Boolean) r[4], ((Number) r[5]).intValue(), ((Number) r[6]).longValue(), ((Number) r[7]).intValue(), (String) r[8]);

	}

	static Event event ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Object[]> rows = Sql.rows(store, EVENT + " and id = ?", Long.parseLong(id));
		return rows.isEmpty() || !productions().productionExists((String) rows.getFirst()[1]) ? null : event(rows.getFirst());

	}

	private static Event eventOf ( PostgresStore store, long order ) throws Exception {

		return event(Sql.rows(store, EVENT + " and id = (select event_id from ticket_orders where studio_id = {studio} and id = ?)", order).getFirst());

	}

	static List<Event> events ( PostgresStore store ) throws Exception {

		List<Event> events = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, EVENT + " order by production") ) if ( productions().productionExists((String) r[1]) ) events.add(event(r));
		return events;

	}

	static List<Type> types ( PostgresStore store, Event e ) throws Exception {

		List<Type> types = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, performance, price, public from ticket_types where studio_id = {studio} and event_id = ? order by public desc, price desc, name", e.id()) )
			types.add(new Type(((Number) r[0]).longValue(), (String) r[1], (String) r[2], ((Number) r[3]).longValue(), (Boolean) r[4]));
		return types;

	}

	/** Each performance on sale (with a capacity) and its seats, in the show's order. */
	static Map<String, Integer> capacities ( PostgresStore store, Event e ) throws Exception {

		Map<String, Integer> set = new LinkedHashMap<>(), ordered = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select performance, capacity from ticket_performances where studio_id = {studio} and event_id = ?", e.id()) ) set.put((String) r[0], ((Number) r[1]).intValue());
		for ( String p : performances(e) ) if ( set.containsKey(p) ) ordered.put(p, set.get(p));
		return ordered;

	}

	/**
	 * Seats taken: paid orders, and orders still in Checkout.
	 * shortcut: no oversell because each studio's requests run one at a time (ServerMain.inStudio) in one process; a second server needs a database lock here.
	 */
	private static int taken ( PostgresStore store, Event e, String performance ) throws Exception {

		Long n = Sql.one(store, "select count(*) from tickets t join ticket_orders o on o.id = t.order_id where t.studio_id = {studio} and o.event_id = ? and o.performance = ? "
			   + "and (o.status = 'paid' or o.status = 'pending' and o.created > now() - make_interval(mins => ?))", e.id(), performance, HOLD_MINUTES);
		return n == null ? 0 : n.intValue();

	}

	private static int left ( PostgresStore store, Event e, String performance ) throws Exception {

		Integer capacity = capacities(store, e).get(performance);
		return capacity == null ? 0 : Math.max(0, capacity - taken(store, e, performance));

	}

	private static final String ORDER = "select id, performance, kind, name, email, phone, seat_request, seat_reply, status, subtotal, fee, payment_intent, refunded, venue_sent, created, origin from ticket_orders where studio_id = {studio}";

	private static Order order ( PostgresStore store, Object[] r ) {

		return new Order(((Number) r[0]).longValue(), (String) r[1], (String) r[2], opened(store, r[3]), opened(store, r[4]), opened(store, r[5]), r[6] == null ? null : opened(store, r[6]),
			   r[7] == null ? null : opened(store, r[7]), (String) r[8], ((Number) r[9]).longValue(), ((Number) r[10]).longValue(), (String) r[11], ((Number) r[12]).longValue(),
			   r[13] == null ? null : ((java.sql.Timestamp) r[13]).toInstant(), ((java.sql.Timestamp) r[14]).toInstant(), (String) r[15]);

	}

	private static Order order ( PostgresStore store, long id ) throws Exception {

		List<Object[]> rows = Sql.rows(store, ORDER + " and id = ?", id);
		return rows.isEmpty() ? null : order(store, rows.getFirst());

	}

	static List<Order> orders ( PostgresStore store, Event e ) throws Exception {

		List<Order> orders = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, ORDER + " and event_id = ? and status <> 'cancelled' order by id desc", e.id()) ) orders.add(order(store, r));
		return orders;

	}

	private static List<Ticket> tickets ( PostgresStore store, long order ) throws Exception {

		List<Ticket> tickets = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, type, price, code, used from tickets where studio_id = {studio} and order_id = ? order by id", order) )
			tickets.add(new Ticket(((Number) r[0]).longValue(), order, (String) r[1], ((Number) r[2]).longValue(), (String) r[3], r[4] == null ? null : ((java.sql.Timestamp) r[4]).toInstant()));
		return tickets;

	}

	private static List<String> performances ( Event e ) throws Exception { return production(e).getAllPerformances(); }

	private static ProductionEntity production ( Event e ) throws Exception { return productions().getProduction(e.production()); }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	/** When the performance starts (the show's date and time), or null when the show hasn't set a date. */
	private static LocalDateTime starts ( Event e, String performance ) throws Exception {

		PerformanceRegistry r = production(e).getPerformancesRegistry();
		String id = r.getPerformanceID(performance);
		LocalDate day = r.getFieldValue(id, DATE);
		LocalTime time = r.getFieldValue(id, START_TIME);
		return day == null ? null : day.atTime(time == null ? LocalTime.MIDNIGHT : time);

	}

	/** "Friday evening, 05/14/2027 at 7:00 PM" */
	private static String when ( Event e, String performance ) throws Exception {

		PerformanceRegistry r = production(e).getPerformancesRegistry();
		String id = r.getPerformanceID(performance);
		LocalDate day = r.getFieldValue(id, DATE);
		LocalTime time = r.getFieldValue(id, START_TIME);
		return performance + (day == null ? "" : ", " + day.format(StudentPages.DAY)) + (time == null ? "" : " at " + time.format(TIME));

	}

	/** The family's dancers in the show whose free tickets aren't claimed yet. */
	private static List<String> unclaimed ( PostgresStore store, Event e, String parent ) throws Exception {

		List<String> inShow = new ArrayList<>();
		ProductionEntity p = production(e);
		for ( var occasion : ShowOrder.dancers(p, p.getAllRoles()).values() ) for ( List<String> who : occasion.values() ) for ( String s : who ) if ( !inShow.contains(s) ) inShow.add(s);
		List<String> claimed = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select student_id from ticket_comp_claims where studio_id = {studio} and event_id = ?", e.id()) ) claimed.add((String) r[0]);
		return ParentPages.parents().children(parent).stream().filter(inShow::contains).filter(s -> !claimed.contains(s)).toList();

	}

	private static byte[] sealed ( PostgresStore store, String text ) { return store.seal(text.getBytes(StandardCharsets.UTF_8), "ticket-buyer"); }

	private static String opened ( PostgresStore store, Object sealed ) { return sealed == null ? "" : new String(store.open((byte[]) sealed, "ticket-buyer"), StandardCharsets.UTF_8); }

	private static String studioName () { return EntityMapper.get(ConfigEntity.class).studioName(); }

	/** The studio's data download: every order. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("show,performance,order,kind,name,email,phone,status,tickets,subtotal,fee,refunded,seat_request,seat_reply\n");
		for ( Event e : events(store) )
			for ( Order o : orders(store, e) )
				csv.append(String.join(",", java.util.stream.Stream.of(e.production(), o.performance(), String.valueOf(o.id()), o.kind(), o.name(), o.email(), o.phone(), o.status(), tally(store, o.id()),
					   Payments.dollars(o.subtotal()), Payments.dollars(o.fee()), Payments.dollars(o.refunded()), o.seatRequest() == null ? "" : o.seatRequest(), o.seatReply() == null ? "" : o.seatReply())
					   .map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	// ---- helpers ----

	private static final String EVERY = "Every performance";

	interface Work { String run ( PostgresStore store, Event event ) throws Exception; }

	interface OrderWork { String run ( PostgresStore store, Event event, Order order ) throws Exception; }

	private static void run ( Context ctx, String id, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		PostgresStore store = Uploads.store();
		Event e = store == null || id == null ? null : event(store, id);
		if ( store == null || id != null && e == null ) {
			Web.notFound(ctx);
			return;
		}
		String next = work.run(store, e);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static void onOrder ( Context ctx, Core.Utilities.EntityField permission, OrderWork work ) throws Exception {

		if ( !Web.allowed(ctx, permission) ) return;
		PostgresStore store = Uploads.store();
		Event e = store == null ? null : event(store, ctx.pathParam("e"));
		Order o = e == null || !ctx.pathParam("o").matches("\\d{1,18}") ? null : order(store, Long.parseLong(ctx.pathParam("o")));
		if ( o == null || eventOf(store, o.id()).id() != e.id() ) {
			Web.notFound(ctx);
			return;
		}
		String next = work.run(store, e, o);
		if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	/** Dollars typed ("15", "$15.00", "" for 0) as cents, or null when it isn't an amount from $0 to $10,000. */
	private static Long cents ( String text ) {

		if ( text.isEmpty() ) return 0L;
		try {
			long c = Ledger.cents(text.replace("$", "").replace(",", ""));
			return c < 0 || c > 1_000_000 ? null : c;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static Long number ( String text ) { return text != null && text.matches("\\d{1,18}") ? Long.parseLong(text) : -1L; }

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

	private static String page ( Event e ) { return BASE + "/" + e.id(); }

	private static String orderPath ( Event e, Order o ) { return page(e) + "/orders/" + o.id(); }

	private static String status ( Order o ) {

		return switch ( o.status() ) {
			case "pending" -> "Paying";
			case "paid" -> o.kind().equals("comp") ? "Comp" : o.kind().equals("performer") ? "Performer family" : "Paid";
			case "refunded" -> "Refunded " + Ledger.money(o.refunded());
			default -> "Cancelled";
		};

	}

	// ---- pages ----

	private static void list ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.render(ctx, new View("Tickets", null).add(View.Block.note(null, "Ticketing needs the PointeHQ service.", List.of())));
			return;
		}
		List<View.Row> rows = new ArrayList<>();
		java.util.Set<Long> archivedIds = new java.util.HashSet<>();
		for ( Object[] r : Sql.rows(store, "select id from ticket_events where studio_id = {studio} and archived") ) archivedIds.add(((Number) r[0]).longValue());
		boolean archived = Archives.archived(ctx);
		for ( Event e : events(store) ) {
			if ( archivedIds.contains(e.id()) != archived ) continue;
			int sold = 0;
			for ( String p : capacities(store, e).keySet() ) sold += taken(store, e, p);
			rows.add(new View.Row(List.of(View.Cell.link(e.production(), page(e)), View.Cell.of(e.open() ? "On sale" : "Not on sale"), View.Cell.of(String.valueOf(sold))), List.of()));
		}
		View view = new View("Tickets", null).add(View.Block.table(archived ? "Archived" : null, new View.Table(List.of("Show", "", "Tickets"), rows, archived ? "None archived." : "No shows have ticketing yet."),
			   List.of(Archives.toggle(ctx, BASE))));
		List<String> shows = productions().getAllProductions();
		if ( !shows.isEmpty() )
			view.add(View.Block.form("Sell tickets for a show", "General admission per performance, paid by card to the studio and booked as Recital tickets.",
				   new View.Inline(BASE, List.of(new View.Filter("production", "Show", shows.getFirst(), shows)), "Start")));
		Web.render(ctx, view);

	}

	private static void overview ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		PostgresStore store = Uploads.store();
		Event e = store == null ? null : event(store, ctx.pathParam("e"));
		if ( e == null ) {
			Web.notFound(ctx);
			return;
		}
		Map<String, Integer> capacities = capacities(store, e);
		List<String> performances = performances(e);
		List<Type> types = types(store, e);
		View view = new View("Tickets: " + e.production(), BASE);
		List<View.Action> share = new ArrayList<>();
		if ( e.open() ) share.add(View.Action.link("Public ticket page", page(e) + "/buy"));
		view.add(View.Block.facts(null, List.of(new View.Fact("Sales", e.open() ? "On sale: share the public ticket page's link, or put it on the studio's website" : "Not on sale"),
			   new View.Fact("Card fee", e.buyerPaysFee() ? "Added for the buyer as a service fee" : "Paid by the studio"),
			   new View.Fact("Tickets", e.venueTickets() ? "The venue's own: email them from each order" : "Emailed with a QR code each, checked in at the door"),
			   new View.Fact("Refunds", "Until " + (e.refundHours() == 0 ? "the show starts" : e.refundHours() + " hours before") + (e.refundFee() > 0 ? ", keeping " + Ledger.money(e.refundFee()) + " per order" : ", no fee")),
			   new View.Fact("Performers' families", e.performerComps() == 0 ? "No free tickets" : e.performerComps() + " free per dancer, claimed in the portal")), share));
		if ( performances.isEmpty() ) view.add(View.Block.note(null, "Add the show's performances on its page first.", List.of(View.Action.link("The show", "/productions/" + ProductionPages.seg(e.production())))));
		List<View.Row> seats = new ArrayList<>();
		for ( String p : performances ) {
			Integer capacity = capacities.get(p);
			int taken = capacity == null ? 0 : taken(store, e, p);
			seats.add(new View.Row(List.of(View.Cell.of(when(e, p)), View.Cell.of(capacity == null ? "Not on sale" : taken + " of " + capacity + (taken >= capacity ? " (sold out)" : ""))),
				   capacity == null ? List.of() : List.of(View.Action.link("Door list", page(e) + "/door?performance=" + StudentPages.enc(p)))));
		}
		view.add(View.Block.table("Performances", new View.Table(List.of("Performance", "Seats sold"), seats, "No performances yet."), List.of()));
		if ( !performances.isEmpty() )
			view.add(View.Block.form("Seats for a performance", "Only performances with seats go on sale.", new View.Inline(page(e) + "/capacity",
				   List.of(new View.Filter("performance", "Performance", performances.getFirst(), performances), new View.Filter("capacity", "Seats", "", null)), "Save")));
		List<View.Row> typeRows = new ArrayList<>();
		for ( Type t : types )
			typeRows.add(new View.Row(List.of(View.Cell.of(t.name()), View.Cell.of(t.performance() == null ? EVERY : t.performance()), View.Cell.of(Ledger.money(t.price())),
				   View.Cell.of(t.isPublic() ? "Anyone" : "Staff only (comps)")), List.of(View.Action.link("Edit", page(e) + "/types/" + t.id()),
				   View.Action.danger("Remove", page(e) + "/types?remove=" + t.id(), "Remove the " + t.name() + " ticket type? Tickets already sold keep it; it just can't be bought any more."))));
		view.add(View.Block.table("Ticket types", new View.Table(List.of("Type", "Performance", "Price", "Sold to"), typeRows, "No ticket types yet."), List.of()));
		List<String> forPerformances = new ArrayList<>(List.of(EVERY));
		forPerformances.addAll(performances);
		view.add(View.Block.form("Add a ticket type", "Adult, Child, Senior, or anything you like. For a different price at one performance, add the type again for it.", new View.Inline(page(e) + "/types",
			   List.of(new View.Filter("name", "Type", "", null), new View.Filter("performance", "Performance", EVERY, forPerformances), new View.Filter("price", "Price (" + Zones.symbol() + ")", "", null),
				   new View.Filter("who", "Sold to", "Anyone", List.of("Anyone", "Staff only (comps)"))), "Add")));
		if ( !capacities.isEmpty() && !types.isEmpty() ) {
			List<String> typeNames = types.stream().map(Type::name).distinct().toList(), onSale = new ArrayList<>(capacities.keySet());
			view.add(View.Block.form("Give comp tickets", "Free tickets, emailed like any others.", new View.Inline(page(e) + "/comps", List.of(new View.Filter("performance", "Performance", onSale.getFirst(), onSale),
				   new View.Filter("type", "Type", typeNames.getLast(), typeNames), new View.Filter("count", "How many", "2", null), new View.Filter("name", "Name", "", null), new View.Filter("email", "Email", "", null)), "Give")));
		}
		List<View.Row> orderRows = new ArrayList<>();
		for ( Order o : orders(store, e) )
			orderRows.add(new View.Row(List.of(View.Cell.link("#" + o.id(), orderPath(e, o)), View.Cell.of(o.name()), View.Cell.of(o.performance()), View.Cell.of(tally(store, o.id())),
				   View.Cell.of(Ledger.money(o.total())), new View.Cell(status(o) + (o.seatRequest() != null && o.seatReply() == null ? " · seat request" : ""), null, o.seatRequest() != null && o.seatReply() == null && o.status().equals("paid"))), List.of()));
		view.add(View.Block.table("Orders", new View.Table(List.of("Order", "Name", "Performance", "Tickets", "Total", "Status"), orderRows, "No orders yet."), List.of()));
		view.add(View.Block.form("Ticket settings", null, new View.Inline(page(e) + "/settings", List.of(new View.Filter("open", "Sales", e.open() ? "On sale" : "Not on sale", List.of("Not on sale", "On sale")),
			   new View.Filter("fee", "Who pays the card fee", e.buyerPaysFee() ? "The buyer (a service fee)" : "The studio", List.of("The studio", "The buyer (a service fee)")),
			   new View.Filter("tickets", "Tickets", e.venueTickets() ? "The venue's own tickets" : "QR codes from PointeHQ", List.of("QR codes from PointeHQ", "The venue's own tickets")),
			   new View.Filter("refund_hours", "Refunds close (hours before)", String.valueOf(e.refundHours()), null), new View.Filter("refund_fee", "Refund fee per order (" + Zones.symbol() + ")", Payments.dollars(e.refundFee()), null),
			   new View.Filter("comps", "Free tickets per dancer (0: none)", String.valueOf(e.performerComps()), null), new View.Filter("details", "Venue, address, doors", e.details(), null)), "Save")));
		view.add(Archives.card(store, Archives.TICKETS, e.id(), "ticketed show"));
		Web.render(ctx, view);

	}

	private static void orderPage ( Context ctx ) throws Exception {

		onOrder(ctx, PERM_PRODUCTIONS, ( store, e, o ) -> {
			View view = new View("Order " + o.id() + ": " + o.name(), page(e));
			List<View.Fact> facts = new ArrayList<>(List.of(new View.Fact("Performance", when(e, o.performance())), new View.Fact("Tickets", tally(store, o.id())),
				   new View.Fact("Total", Ledger.money(o.total()) + (o.fee() > 0 ? " (with a " + Ledger.money(o.fee()) + " service fee)" : "")), new View.Fact("Status", status(o)),
				   new View.Fact("Email", o.email())));
			if ( !o.phone().isEmpty() ) facts.add(new View.Fact("Phone", o.phone()));
			if ( o.seatRequest() != null ) facts.add(new View.Fact("Seat request", o.seatRequest()));
			if ( o.seatReply() != null ) facts.add(new View.Fact("Seats sent", o.seatReply()));
			if ( e.venueTickets() ) facts.add(new View.Fact("Venue tickets", o.venueSent() == null ? "Not sent yet" : "Sent " + o.venueSent().atZone(Core.Utilities.Chronos.zone()).toLocalDate().format(StudentPages.DAY)));
			List<View.Action> actions = new ArrayList<>();
			if ( o.status().equals("paid") && !e.venueTickets() ) actions.add(View.Action.post("Email the tickets again", orderPath(e, o) + "/resend"));
			if ( o.status().equals("paid") && control.Session.allows(PERM_FINANCES) && refundProblem(e, o) == null )
				actions.add(View.Action.danger(o.total() > 0 ? "Refund" : "Cancel tickets", orderPath(e, o) + "/refund", o.total() > 0 ? "Refund " + Ledger.money(Math.max(0, o.total() - e.refundFee()))
					   + (e.refundFee() > 0 ? " (keeping the " + Ledger.money(Math.min(e.refundFee(), o.total())) + " refund fee)" : "") + " to the buyer's card and cancel the tickets?" : "Cancel these tickets?"));
			view.add(View.Block.facts(null, facts, actions));
			if ( !e.venueTickets() ) {
				List<View.Row> rows = new ArrayList<>();
				for ( Ticket t : tickets(store, o.id() ) )
					rows.add(new View.Row(List.of(View.Cell.of(t.type()), View.Cell.of(t.code().substring(0, 6).toUpperCase(Locale.US)),
						   View.Cell.of(t.used() == null ? "" : "In at " + TIME.format(t.used().atZone(Core.Utilities.Chronos.zone())))), List.of()));
				view.add(View.Block.table("Tickets", new View.Table(List.of("Type", "Code", "Checked in"), rows, "No tickets."), List.of()));
			}
			if ( o.status().equals("paid") && o.seatRequest() != null )
				view.add(View.Block.form("Answer the seat request", "Emailed to the buyer, and shown on the door list.", new View.Inline(orderPath(e, o) + "/reply",
					   List.of(new View.Filter("reply", "Seats", o.seatReply() == null ? "" : o.seatReply(), null)), "Send")));
			if ( o.status().equals("paid") && e.venueTickets() )
				view.add(View.Block.form("Send the venue's tickets", "Upload the tickets the venue issued for this order, as one PDF; they're emailed to the buyer.",
					   new View.Inline(orderPath(e, o) + "/venue", List.of(View.Filter.file("tickets", "Tickets (PDF)", Uploads.PDF)), "Send")));
			Web.render(ctx, view);
			return "";
		});

	}

	private static void buyPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		Event e = store == null ? null : event(store, ctx.pathParam("e"));
		if ( e == null || !e.open() ) {
			Web.notFound(ctx);
			return;
		}
		View view = new View("Tickets: " + e.production(), null);
		if ( "1".equals(ctx.queryParam("paid")) ) view.add(View.Block.note(null, "Thank you! Your tickets are on their way to your email.", List.of()));
		List<View.Row> rows = new ArrayList<>();
		List<String> available = new ArrayList<>();
		for ( String p : capacities(store, e).keySet() ) {
			int left = left(store, e, p);
			if ( left > 0 ) available.add(p);
			rows.add(new View.Row(List.of(View.Cell.of(when(e, p)), View.Cell.of(left == 0 ? "Sold out" : left <= 20 ? left + " seats left" : "On sale")), List.of()));
		}
		view.add(View.Block.table(null, new View.Table(List.of("Performance", ""), rows, "No performances on sale yet."), List.of()));
		List<Type> types = types(store, e).stream().filter(Type::isPublic).toList();
		String fees = e.buyerPaysFee() ? " A card service fee is added at checkout." : "";
		view.add(View.Block.note(null, "General admission." + (e.details().isEmpty() ? "" : " " + e.details()) + fees, List.of()));
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		if ( !available.isEmpty() && !types.isEmpty() ) {
			List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("performance", "Performance", available.getFirst(), available)));
			for ( Type t : types ) fields.add(new View.Filter("q" + t.id(), t.label(), "0", null));
			fields.addAll(List.of(new View.Filter("name", "Your name", "", null), new View.Filter("email", "Email (for the tickets)", "", null), new View.Filter("phone", "Phone (optional)", "", null),
				   new View.Filter("seats", "Seat request (optional): how many together, aisle, wheelchair space", "", null)));
			boolean paid = types.stream().anyMatch(t -> t.price() > 0);
			view.add(View.Block.form("Buy tickets", null, new View.Inline(BASE + "/" + e.id() + "/buy", fields, paid ? "Continue to payment" : "Book")));
		}
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	private static void portal ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String parent = ParentPages.signedIn(ctx);
		View view = new View("Tickets", null);
		boolean any = false;
		for ( Event e : events(store) ) {
			if ( !e.open() ) continue;
			any = true;
			view.add(View.Block.note(e.production(), e.details().isEmpty() ? null : e.details(), List.of(View.Action.link("Buy tickets", BASE + "/" + e.id() + "/buy"))));
			List<String> dancers = e.performerComps() == 0 ? List.of() : unclaimed(store, e, parent);
			List<String> onSale = new ArrayList<>();
			for ( String p : capacities(store, e).keySet() ) if ( left(store, e, p) >= e.performerComps() * dancers.size() ) onSale.add(p);
			if ( !dancers.isEmpty() && !onSale.isEmpty() ) {
				List<String> names = new ArrayList<>();
				for ( String d : dancers ) names.add(EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getDisplay(d));
				view.add(View.Block.form("Free tickets for " + String.join(" and ", names), (e.performerComps() * dancers.size()) + " free tickets for the family, for one performance, emailed to you.",
					   new View.Inline("/parent/tickets/" + e.id(), List.of(new View.Filter("performance", "Performance", onSale.getFirst(), onSale)), "Get the tickets")));
			}
		}
		if ( !any ) view.add(View.Block.note(null, "No shows have tickets on sale right now.", List.of()));
		Web.render(ctx, view);

	}

}
