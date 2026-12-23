package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import control.Session;
import io.javalin.http.Context;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Selling at the front desk (Sales permission). Items have a price, an optional barcode and a low-stock number; stock
 * is counted per storage location (Settings > Locations), and every change is logged. The register keeps one open
 * cart per person: a USB barcode scanner types into its search box, the most-sold items are big buttons, and a sale is
 * paid by charging the family's account, the card saved for auto-pay, Stripe Checkout on the desk computer, or recorded
 * only (cash, or a card taken elsewhere). Paid sales take the stock off, land in Books as front-desk sales (and sales tax
 * owed, when the studio charges tax), and email a receipt; there's an 80 mm receipt page for a receipt printer. A refund
 * goes back the way it was paid and returns the stock.
 */
public final class Sales {

	private Sales () { }

	static final String BASE = "/sales";
	private static final String SCAN = "register-scan", SCAN_CHOICES = "register-choices";
	private static final String ITEMS = BASE + "/items", STOCK = BASE + "/stock", HISTORY = BASE + "/history", REPORT = BASE + "/report", SETTINGS = BASE + "/settings";
	static final String WALK_IN = "walk-in";
	private static final int TILES = 8;
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.US);

	/** How a sale is paid: the code kept, and the label the register shows. */
	static final Map<String, String> METHODS = new LinkedHashMap<>();

	static {
		METHODS.put("account", "Charge the family's account");
		METHODS.put("saved card", "The family's saved card");
		METHODS.put("stripe", "Card at Stripe, on this computer");
		METHODS.put("cash", "Cash");
		METHODS.put("card elsewhere", "Card taken on another device");
	}

	public record Item( long id, String name, String barcode, long price, boolean taxable, Integer lowStock, boolean active ) { }

	public record Line( long id, long item, String name, long price, boolean taxable, int qty, Long left ) {

		/** "Only 2 left here" when the cart holds more than the location's count says it has; the sale still goes through (counts drift). */
		public String shortNote () {
			return left == null || qty <= left ? null : left <= 0 ? "None left here by the count" : "Only " + left + " left here by the count";
		}

		long total () { return price * qty; }

		public String money () { return Ledger.money(total()); }

	}

	public record Sale( long id, long location, String status, String student, String buyer, String email, String method, long subtotal, long tax, long total, String session, String intent,
	             String soldBy, java.time.Instant created, java.time.Instant paid ) {

		public String who () {
			return student != null ? EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student) + "'s family" : buyer == null || buyer.isBlank() ? "Walk-in" : buyer;
		}

		public String paidHow () { return method == null ? "" : METHODS.get(method); }

		public String when () { return (paid == null ? created : paid).atZone(Core.Utilities.Chronos.zone()).format(WHEN); }

	}

	public record Place( long id, String name ) { }

	/** What the register template draws. */
	public record Register( List<Place> places, long at, List<Item> tiles, List<Item> choices, List<Line> lines, String subtotal, String tax, String total, boolean taxed, List<String[]> buyers,
	                 List<String[]> methods, String message, Sale done, Sale waiting, List<String> low ) {

		public String placeName () { return places.stream().filter(p -> p.id() == at).map(Place::name).findFirst().orElse(""); }

	}

	static void register ( Web.Site site ) {

		// ---- the register ----
		site.get(BASE, ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			jakarta.servlet.http.HttpSession session = ctx.req().getSession(false);
			String scan = ServerMain.sessionValue(ctx, SCAN, null), choices = ServerMain.sessionValue(ctx, SCAN_CHOICES, "");
			if ( session != null ) {
				session.removeAttribute(SCAN);
				session.removeAttribute(SCAN_CHOICES);
			}
			List<String> ids = List.of(choices.split(","));
			register(ctx, store, scan, scan == null ? List.of() : items(store, true).stream().filter(i -> ids.contains(String.valueOf(i.id()))).toList());
		});
		site.post(BASE + "/cart", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Place place = store == null ? null : place(store, form(ctx, "at"));
			if ( place == null ) {
				Web.notFound(ctx);
				return;
			}
			String code = form(ctx, "code"), itemId = form(ctx, "item");
			List<Item> found = itemId.matches("\\d{1,18}") ? items(store, true).stream().filter(i -> i.id() == Long.parseLong(itemId)).toList() : find(store, code);
			if ( found.size() != 1 ) { // shown once on the register page, so a refresh doesn't send the scan again
				ctx.req().getSession().setAttribute(SCAN, found.isEmpty() ? (code.isEmpty() ? "Scan a barcode or type part of an item's name." : "Nothing on sale is called or scanned as \"" + code + "\".")
					   : "Several items match \"" + code + "\". Pick one.");
				ctx.req().getSession().setAttribute(SCAN_CHOICES, found.stream().map(i -> String.valueOf(i.id())).collect(java.util.stream.Collectors.joining(",")));
				ctx.redirect(BASE + "?at=" + place.id());
				return;
			}
			long cart = cart(store, place.id());
			Sql.update(store, "insert into sale_lines (studio_id, sale_id, item_id, name, price, taxable, qty) values ({studio}, ?, ?, ?, ?, ?, 1) "
				   + "on conflict (sale_id, item_id) do update set qty = least(999, sale_lines.qty + 1)", cart, found.getFirst().id(), found.getFirst().name(), found.getFirst().price(), found.getFirst().taxable());
			ctx.redirect(BASE + "?at=" + place.id());
		});
		site.post(BASE + "/cart/{line}/{change}", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Sale cart = store == null ? null : open(store);
			String line = ctx.pathParam("line"), change = ctx.pathParam("change");
			if ( cart == null || !line.matches("\\d{1,18}") || !List.of("more", "less", "remove").contains(change) ) {
				Web.notFound(ctx);
				return;
			}
			long id = Long.parseLong(line);
			if ( change.equals("more") ) Sql.update(store, "update sale_lines set qty = least(999, qty + 1) where studio_id = {studio} and sale_id = ? and id = ?", cart.id(), id);
			else if ( change.equals("less") ) Sql.update(store, "update sale_lines set qty = qty - 1 where studio_id = {studio} and sale_id = ? and id = ? and qty > 1", cart.id(), id);
			else Sql.update(store, "delete from sale_lines where studio_id = {studio} and sale_id = ? and id = ?", cart.id(), id);
			ctx.redirect(BASE + "?at=" + cart.location());
		});
		site.post(BASE + "/checkout", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Sale cart = store == null ? null : open(store);
			if ( cart == null ) {
				Web.notFound(ctx);
				return;
			}
			checkout(site, ctx, store, cart);
		});
		site.post(BASE + "/{id}/stop-waiting", ctx -> { // the family changed their mind at Stripe's page: the cart comes back
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Sale s = store == null ? null : sale(store, ctx.pathParam("id"));
			if ( s == null || !s.status().equals("pending") ) {
				Web.notFound(ctx);
				return;
			}
			try {
				if ( s.session() != null ) site.stripe().post("v1/checkout/sessions/" + s.session() + "/expire", Map.of(), connected(site, ctx));
			} catch ( IOException e ) { // Stripe refuses to expire a finished payment: then it's paid, and its event records it
				ServerMain.LOG.info("Sale checkout couldn't be expired (probably paid): studio=" + ServerMain.studioKey(ctx) + " sale=" + s.id());
				register(ctx, store, "Stripe says this sale was already paid; it shows as paid in a moment.", List.of());
				return;
			}
			boolean other = Sql.one(store, "select count(*) from sales where studio_id = {studio} and sold_by = ? and status = 'open'", s.soldBy()) > 0;
			Sql.update(store, "update sales set status = ?, stripe_session = null where studio_id = {studio} and id = ? and status = 'pending'", other ? "cancelled" : "open", s.id());
			ctx.redirect(BASE + "?at=" + s.location());
		});

		// ---- items ----
		site.get(ITEMS, ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			Map<Long, Long> counts = new HashMap<>();
			for ( Object[] r : Sql.rows(store, "select item_id, sum(count) from sale_stock where studio_id = {studio} group by item_id") ) counts.put(((Number) r[0]).longValue(), ((Number) r[1]).longValue());
			List<View.Row> rows = new ArrayList<>();
			for ( Item i : items(store, false) ) {
				long count = counts.getOrDefault(i.id(), 0L);
				rows.add(new View.Row(List.of(View.Cell.of(i.name()), View.Cell.of(i.barcode() == null ? "" : i.barcode()), View.Cell.of(Ledger.money(i.price())), View.Cell.of(i.taxable() ? "Yes" : "No"),
					   new View.Cell(String.valueOf(count), null, i.lowStock() != null && count <= i.lowStock()), View.Cell.of(i.lowStock() == null ? "" : String.valueOf(i.lowStock())),
					   View.Cell.of(i.active() ? "On sale" : "Not sold")), List.of(View.Action.link("Edit", ITEMS + "/" + i.id()),
					   i.active() ? View.Action.post("Stop selling", ITEMS + "/" + i.id() + "/stop") : View.Action.post("Sell again", ITEMS + "/" + i.id() + "/start"))));
			}
			Web.render(ctx, new View("Items", BASE).add(View.Block.table(null, new View.Table(List.of("Item", "Barcode", "Price", "Taxed", "In stock", "Low at", ""), rows, "No items yet."),
				   List.of(View.Action.link("Stock", STOCK), View.Action.link("Register", BASE))))
				   .add(View.Block.form("New item", "Anything the studio sells: merch, shoes, costumes for sale. A barcode is optional; with one, a USB scanner adds the item at the register. "
					   + "\"Low at\" warns when the stock across every location reaches that number.", new View.Inline(ITEMS, itemFields(null), "Add item"))));
		});
		site.post(ITEMS, ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			saveItem(ctx, store, null);
		});
		site.get(ITEMS + "/{id}", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Item i = store == null ? null : item(store, ctx.pathParam("id"));
			if ( i == null ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Edit " + i.name(), ITEMS).add(View.Block.form(null, "Sales already made keep the price they were sold at.", new View.Inline(ITEMS + "/" + i.id(), itemFields(i), "Save"))));
		});
		site.post(ITEMS + "/{id}", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Item i = store == null ? null : item(store, ctx.pathParam("id"));
			if ( i == null ) {
				Web.notFound(ctx);
				return;
			}
			saveItem(ctx, store, i);
		});
		for ( String change : List.of("start", "stop") )
			site.post(ITEMS + "/{id}/" + change, ctx -> {
				if ( !Web.allowed(ctx, PERM_SALES) ) return;
				PostgresStore store = Uploads.store();
				Item i = store == null ? null : item(store, ctx.pathParam("id"));
				if ( i == null ) {
					Web.notFound(ctx);
					return;
				}
				Sql.update(store, "update sale_items set active = ? where studio_id = {studio} and id = ?", change.equals("start"), i.id());
				ctx.redirect(ITEMS);
			});

		// ---- stock ----
		site.get(STOCK, ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			List<Place> places = places(store);
			if ( places.isEmpty() ) {
				Web.render(ctx, noPlaces(new View("Stock", ITEMS)));
				return;
			}
			Map<String, Integer> counts = counts(store);
			List<Item> items = items(store, false);
			List<View.Row> rows = new ArrayList<>();
			for ( Item i : items ) {
				List<View.Cell> cells = new ArrayList<>(List.of(View.Cell.of(i.name())));
				int total = 0;
				for ( Place p : places ) {
					int n = counts.getOrDefault(i.id() + ":" + p.id(), 0);
					total += n;
					cells.add(View.Cell.of(String.valueOf(n)));
				}
				cells.add(new View.Cell(String.valueOf(total), null, i.lowStock() != null && total <= i.lowStock()));
				rows.add(new View.Row(cells, List.of()));
			}
			List<String> columns = new ArrayList<>(List.of("Item"));
			places.forEach(p -> columns.add(p.name()));
			columns.add("Total");
			List<String> itemNames = items.stream().filter(Item::active).map(Item::name).toList(), placeNames = places.stream().map(Place::name).toList();
			View view = new View("Stock", ITEMS).add(View.Block.table(null, new View.Table(columns, rows, "No items yet."), places.stream()
				   .map(p -> View.Action.link("Count " + p.name(), STOCK + "/count?at=" + p.id())).toList()));
			if ( !itemNames.isEmpty() ) view.add(View.Block.form("Stock received", "New stock that arrived at a location.", new View.Inline(STOCK + "/received",
					   List.of(new View.Filter("item", "Item", itemNames.getFirst(), itemNames), new View.Filter("place", "At", placeNames.getFirst(), placeNames), new View.Filter("count", "How many", "", null)), "Add to stock")))
				   .add(View.Block.form("Move stock", "From one location to another; both sides are logged.", new View.Inline(STOCK + "/move",
					   List.of(new View.Filter("item", "Item", itemNames.getFirst(), itemNames), new View.Filter("from", "From", placeNames.getFirst(), placeNames),
						   new View.Filter("to", "To", placeNames.getLast(), placeNames), new View.Filter("count", "How many", "", null)), "Move")));
			List<View.Row> moves = new ArrayList<>();
			for ( Object[] r : Sql.rows(store, "select m.at, i.name, m.location_id, m.change, m.reason, m.sale_id, m.by from stock_moves m join sale_items i on i.id = m.item_id "
				   + "where m.studio_id = {studio} order by m.at desc, m.id desc limit 50") )
				moves.add(new View.Row(List.of(View.Cell.of(((Timestamp) r[0]).toInstant().atZone(Core.Utilities.Chronos.zone()).format(WHEN)), View.Cell.of((String) r[1]),
					   View.Cell.of(places.stream().filter(p -> p.id() == ((Number) r[2]).longValue()).map(Place::name).findFirst().orElse("")),
					   View.Cell.of((((Number) r[3]).intValue() > 0 ? "+" : "") + r[3]), r[5] == null ? View.Cell.of((String) r[4]) : View.Cell.link(r[4] + " (sale #" + r[5] + ")", BASE + "/" + r[5]),
					   View.Cell.of(who((String) r[6]))), List.of()));
			Web.render(ctx, view.add(View.Block.table("Latest changes", new View.Table(List.of("When", "Item", "Location", "Change", "Why", "By"), moves, "No stock changes yet."), List.of())));
		});
		site.post(STOCK + "/received", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Item i = store == null ? null : named(store, form(ctx, "item"));
			Place p = store == null ? null : placeNamed(store, form(ctx, "place"));
			Integer count = count(form(ctx, "count"));
			if ( i == null || p == null || count == null || count < 1 ) {
				refuse(ctx, STOCK, "Pick an item and a location, and how many arrived (1 to 100,000).");
				return;
			}
			move(store, i.id(), p.id(), count, "received", null, SignedIn.adminID());
			ctx.redirect(STOCK);
		});
		site.post(STOCK + "/move", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Item i = store == null ? null : named(store, form(ctx, "item"));
			Place from = store == null ? null : placeNamed(store, form(ctx, "from")), to = store == null ? null : placeNamed(store, form(ctx, "to"));
			Integer count = count(form(ctx, "count"));
			if ( i == null || from == null || to == null || from.id() == to.id() || count == null || count < 1 ) {
				refuse(ctx, STOCK, "Pick an item, two different locations, and how many to move (1 to 100,000).");
				return;
			}
			move(store, i.id(), from.id(), -count, "moved out", null, SignedIn.adminID());
			move(store, i.id(), to.id(), count, "moved in", null, SignedIn.adminID());
			ctx.redirect(STOCK);
		});
		site.get(STOCK + "/count", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Place p = store == null ? null : place(store, ctx.queryParam("at"));
			if ( p == null ) {
				Web.notFound(ctx);
				return;
			}
			Map<String, Integer> counts = counts(store);
			List<View.Filter> fields = items(store, true).stream().map(i -> new View.Filter("count-" + i.id(), i.name(), String.valueOf(counts.getOrDefault(i.id() + ":" + p.id(), 0)), null)).toList();
			Web.render(ctx, new View("Count " + p.name(), STOCK).add(fields.isEmpty() ? View.Block.note(null, "No items on sale yet.", List.of())
				   : View.Block.form(null, "Type what's on the shelves now. Every difference is posted in one go and logged as a count.", new View.Inline(STOCK + "/count?at=" + p.id(), fields, "Save the count"))));
		});
		site.post(STOCK + "/count", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Place p = store == null ? null : place(store, ctx.queryParam("at"));
			if ( p == null ) {
				Web.notFound(ctx);
				return;
			}
			Map<String, Integer> counts = counts(store);
			Map<Long, Integer> changes = new LinkedHashMap<>();
			for ( Item i : items(store, true) ) {
				String typed = form(ctx, "count-" + i.id());
				if ( typed.isEmpty() ) continue;
				Integer n = count(typed);
				if ( n == null ) {
					refuse(ctx, STOCK + "/count?at=" + p.id(), "Each count is a whole number from 0 to 100,000 (" + i.name() + ").");
					return;
				}
				int now = counts.getOrDefault(i.id() + ":" + p.id(), 0);
				if ( n != now ) changes.put(i.id(), n - now);
			}
			for ( var c : changes.entrySet() ) move(store, c.getKey(), p.id(), c.getValue(), "counted", null, SignedIn.adminID());
			ctx.redirect(STOCK);
		});

		// ---- the report and settings ----
		site.get(REPORT, ctx -> {
			if ( !Session.allows(PERM_FINANCES) && !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			report(ctx, store);
		});
		site.get(SETTINGS, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Sales tax", BASE).add(View.Block.form(null, "One rate for the studio, added to items marked taxed. 0 turns sales tax off. "
				   + "Tax collected shows in Books as \"Sales tax owed\".", new View.Inline(SETTINGS, List.of(new View.Filter("rate", "Sales tax (%)", percent(taxBp(store)), null)), "Save"))));
		});
		site.post(SETTINGS, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String rate = form(ctx, "rate").replace("%", "").strip();
			if ( store == null || !rate.matches("\\d{1,2}(\\.\\d{1,2})?") || Math.round(Double.parseDouble(rate) * 100) > 3000 ) {
				refuse(ctx, SETTINGS, "Sales tax is a percent from 0 to 30, like 8.25.");
				return;
			}
			Sql.update(store, "insert into sale_settings (studio_id, tax_bp) values ({studio}, ?) on conflict (studio_id) do update set tax_bp = excluded.tax_bp", (int) Math.round(Double.parseDouble(rate) * 100));
			ServerMain.LOG.info("Sales tax changed: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			ctx.redirect(SETTINGS);
		});


		// ---- sales (last: /sales/{id} would catch /sales/items and the rest) ----
		site.get(HISTORY, ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = new ArrayList<>();
			for ( Sale s : sales(store, "and status <> 'open' order by created desc limit 200") )
				rows.add(new View.Row(List.of(View.Cell.link("#" + s.id(), BASE + "/" + s.id()), View.Cell.of(s.when()), View.Cell.of(s.who()), View.Cell.of(s.paidHow()),
					   View.Cell.of(Ledger.money(s.total())), View.Cell.of(state(s))), List.of()));
			Web.render(ctx, new View("Sales", BASE).add(View.Block.table(null, new View.Table(List.of("Sale", "When", "Buyer", "Paid by", "Total", ""), rows, "No sales yet."),
				   List.of(View.Action.link("Register", BASE), View.Action.link("Report", REPORT)))));
		});
		site.get(BASE + "/{id}", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Sale s = store == null ? null : sale(store, ctx.pathParam("id"));
			if ( s == null || s.status().equals("open") ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = lines(store, s.id()).stream().map(l -> new View.Row(List.of(View.Cell.of(l.name()), View.Cell.of(String.valueOf(l.qty())), View.Cell.of(Ledger.money(l.price())),
				   View.Cell.of(l.money())), List.<View.Action>of())).toList();
			List<View.Action> actions = new ArrayList<>(List.of(View.Action.link("Receipt", BASE + "/" + s.id() + "/receipt")));
			if ( s.status().equals("paid") ) actions.add(View.Action.danger("Refund", BASE + "/" + s.id() + "/refund", "Refund sale #" + s.id() + " (" + Ledger.money(s.total()) + ")? "
				   + refundWay(s) + " The items go back into stock."));
			Web.render(ctx, new View("Sale #" + s.id(), HISTORY).add(View.Block.facts(null, List.of(new View.Fact("When", s.when(), null), new View.Fact("Buyer", s.who(), null),
				   new View.Fact("Paid by", s.paidHow(), null), new View.Fact("Location", placeName(store, s.location()), null), new View.Fact("Rung up by", who(s.soldBy()), null),
				   new View.Fact("Status", state(s), null)), actions))
				   .add(View.Block.table("Items", new View.Table(List.of("Item", "Qty", "Price", "Total"), rows, ""), List.of()))
				   .add(View.Block.facts(null, List.of(new View.Fact("Subtotal", Ledger.money(s.subtotal()), null), new View.Fact("Sales tax", Ledger.money(s.tax()), null),
					   new View.Fact("Total", Ledger.money(s.total()), null)), List.of())));
		});
		site.get(BASE + "/{id}/receipt", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Sale s = store == null ? null : sale(store, ctx.pathParam("id"));
			if ( s == null || s.status().equals("open") ) {
				Web.notFound(ctx);
				return;
			}
			Map<String, Object> values = new HashMap<>();
			values.put("studio", EntityMapper.get(ConfigEntity.class).studioName());
			values.put("sale", s);
			values.put("lines", lines(store, s.id()));
			values.put("subtotal", Ledger.money(s.subtotal()));
			values.put("tax", s.tax() == 0 ? null : Ledger.money(s.tax()));
			values.put("total", Ledger.money(s.total()));
			values.put("back", BASE + "?at=" + s.location());
			Web.html(ctx, "receipt.jte", values);
		});
		site.post(BASE + "/{id}/refund", ctx -> {
			if ( !Web.allowed(ctx, PERM_SALES) ) return;
			PostgresStore store = Uploads.store();
			Sale s = store == null ? null : sale(store, ctx.pathParam("id"));
			if ( s != null && s.status().equals("refunded") ) {
				refuse(ctx, BASE + "/" + s.id(), "Sale #" + s.id() + " is already refunded. Nothing more was taken back.");
				return;
			}
			if ( s == null || !s.status().equals("paid") ) {
				Web.notFound(ctx);
				return;
			}
			if ( (s.method().equals("stripe") || s.method().equals("saved card")) && s.total() > 0 ) {
				if ( s.intent() == null || site.stripe() == null ) {
					refuse(ctx, BASE + "/" + s.id(), "This sale has no card payment to refund here; refund it in Stripe.");
					return;
				}
				Map<String, String> params = new LinkedHashMap<>(Map.of("payment_intent", s.intent(), "metadata[studio]", ServerMain.studioKey(ctx), "metadata[sale]", String.valueOf(s.id())));
				site.stripe().post("v1/refunds", params, connected(site, ctx), "sale-refund-" + ServerMain.studioKey(ctx) + "-" + s.id());
			}
			refunded(store, s, SignedIn.adminID());
			ServerMain.LOG.info("Sale refunded: studio=" + ServerMain.studioKey(ctx) + " sale=" + s.id() + " cents=" + s.total() + " admin=" + SignedIn.adminID());
			ctx.redirect(BASE + "/" + s.id());
		});
	}

	// ---- the register page ----

	private static void register ( Context ctx, PostgresStore store, String message, List<Item> choices ) throws Exception {

		List<Place> places = places(store);
		if ( places.isEmpty() ) {
			Web.render(ctx, noPlaces(new View("Register", null)));
			return;
		}
		Sale cart = open(store);
		Place asked = place(store, ctx.queryParam("at"));
		long at = asked != null ? asked.id() : cart != null ? cart.location() : places.getFirst().id();
		if ( cart != null && cart.location() != at ) Sql.update(store, "update sales set location_id = ? where studio_id = {studio} and id = ?", at, cart.id());
		List<Line> lines = cart == null ? List.of() : lines(store, cart.id(), at);
		long[] sums = sums(lines, taxBp(store));
		Sale done = sale(store, ctx.queryParam("done"));
		if ( done != null && !done.soldBy().equals(SignedIn.adminID()) ) done = null;
		List<Sale> waiting = sales(store, "and status = 'pending' and sold_by = ? order by created desc limit 1", SignedIn.adminID());
		List<String[]> buyers = new ArrayList<>();
		buyers.add(new String[]{ WALK_IN, "Walk-in (no family)" });
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		students.getOrderedIDs().stream().map(id -> new String[]{ id, students.getDisplay(id) }).sorted((a, b) -> a[1].compareToIgnoreCase(b[1])).forEach(buyers::add);
		List<String[]> methods = METHODS.entrySet().stream().map(e -> new String[]{ e.getKey(), e.getValue() }).toList();
		Map<String, Object> values = new HashMap<>();
		values.put("frame", Web.frame(ctx));
		values.put("r", new Register(places, at, tiles(store, at), choices, lines, Ledger.money(sums[0]), Ledger.money(sums[1]), Ledger.money(sums[2]), taxBp(store) > 0, buyers, methods, message,
			   done, waiting.isEmpty() ? null : waiting.getFirst(), low(store)));
		Web.html(ctx, "register.jte", values);

	}

	/** The most-sold items at this location in the last 90 days, then the rest, as big buttons. */
	private static List<Item> tiles ( PostgresStore store, long at ) throws Exception {

		List<Item> on = items(store, true), tiles = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select l.item_id from sale_lines l join sales s on s.id = l.sale_id where s.studio_id = {studio} and s.status = 'paid' and s.location_id = ? "
			   + "and s.paid > now() - interval '90 days' group by l.item_id order by sum(l.qty) desc limit " + TILES, at) )
			on.stream().filter(i -> i.id() == ((Number) r[0]).longValue()).findFirst().ifPresent(tiles::add);
		for ( Item i : on ) if ( tiles.size() < TILES && !tiles.contains(i) ) tiles.add(i);
		return tiles;

	}

	/** "Item: 2 left" for each item at or below its low-stock number (across every location). */
	private static List<String> low ( PostgresStore store ) throws Exception {

		List<String> low = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select i.name, coalesce(sum(s.count), 0) from sale_items i left join sale_stock s on s.item_id = i.id where i.studio_id = {studio} and i.active "
			   + "and i.low_stock is not null group by i.id, i.name, i.low_stock having coalesce(sum(s.count), 0) <= i.low_stock order by i.name") )
			low.add(r[0] + ": " + r[1] + " left");
		return low;

	}

	/** Items on sale low on stock, for Today (Sales). */
	static int lowCount ( PostgresStore store ) throws Exception { return store == null ? 0 : low(store).size(); }

	// ---- paying ----

	private static void checkout ( Web.Site site, Context ctx, PostgresStore store, Sale cart ) throws Exception {

		List<Line> lines = lines(store, cart.id());
		String buyer = form(ctx, "buyer"), name = form(ctx, "name"), email = form(ctx, "email"), method = form(ctx, "method");
		boolean walkIn = buyer.equals(WALK_IN), card = CardPayments.available(site, ctx);
		String problem = lines.isEmpty() ? "The cart is empty."
			   : !METHODS.containsKey(method) ? "Pick how it's paid."
			   : !walkIn && !EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().contains(buyer) ? "Pick the family (by a dancer's name) or Walk-in."
			   : walkIn && (method.equals("account") || method.equals("saved card")) ? "A walk-in has no account or saved card: take the card at Stripe or record the payment."
			   : name.length() > 80 ? "The buyer's name is up to 80 characters."
			   : !email.isEmpty() && !Mail.isAddress(email) ? "That email address doesn't look right."
			   : (method.equals("stripe") || method.equals("saved card")) && !card ? "This studio doesn't take card payments through PointeHQ yet (Settings > Card Payments)." : null;
		long[] sums = sums(lines, taxBp(store));
		if ( problem == null && (method.equals("stripe") || method.equals("saved card")) && sums[2] < Autopay.SMALLEST ) problem = "Stripe's smallest card payment is " + Ledger.money(Autopay.SMALLEST) + ".";
		Autopay.Running saved = null;
		if ( problem == null && method.equals("saved card") ) {
			saved = Autopay.running(store, Families.of(store, buyer));
			if ( saved == null || !saved.method().equals(Payments.CARD) ) problem = "This family has no card saved for auto-pay.";
		}
		if ( problem != null ) {
			ctx.status(400);
			register(ctx, store, problem, List.of());
			return;
		}
		String student = walkIn ? null : buyer;
		Sql.update(store, "update sales set student = ?, buyer = ?, email = ?, method = ?, subtotal = ?, tax = ?, total = ? where studio_id = {studio} and id = ? and status = 'open'",
			   student, walkIn && !name.isEmpty() ? name : null, email.isEmpty() ? null : email, method, sums[0], sums[1], sums[2], cart.id());
		Sale s = sale(store, String.valueOf(cart.id()));
		String key = ServerMain.studioKey(ctx), by = SignedIn.adminID();
		switch ( method ) {
			case "account" -> {
				if ( s.total() > 0 ) EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, Payments.dollars(s.total()), "Front-desk sale #" + s.id() + ": " + summary(lines), Session.adminName());
				booked(store, s, "other_income", by); // the charge lands in Other income; this moves it to Front-desk sales and Sales tax owed
				finish(store, key, s, by);
			}
			case "cash", "card elsewhere" -> {
				booked(store, s, method.equals("cash") ? "cash" : "bank", by);
				finish(store, key, s, by);
			}
			case "saved card" -> {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("amount", String.valueOf(s.total()));
				params.put("currency", Zones.currency());
				params.put("customer", saved.customer());
				params.put("payment_method", saved.paymentMethod());
				params.put("payment_method_types[0]", "card");
				params.put("off_session", "true");
				params.put("confirm", "true");
				params.put("description", "Front-desk sale #" + s.id());
				params.put("metadata[studio]", key);
				params.put("metadata[kind]", "sale");
				params.put("metadata[sale]", String.valueOf(s.id()));
				JsonNode intent;
				try {
					intent = site.stripe().post("v1/payment_intents", params, connected(site, ctx), "sale-" + key + "-" + s.id() + "-" + s.total() + "-" + saved.paymentMethod()); // a changed cart or card after a decline is a new charge
				} catch ( IOException e ) {
					ServerMain.LOG.info("Sale card charge failed: studio=" + key + " sale=" + s.id() + " " + e.getMessage());
					ctx.status(400);
					register(ctx, store, e.getMessage().contains(" 402 ") ? "The saved card was declined. Try another way to pay." : "Stripe couldn't be reached. Try again in a minute.", List.of());
					return;
				}
				if ( !intent.path("status").asText().equals("succeeded") ) {
					ctx.status(400);
					register(ctx, store, "The saved card needs the family's approval, so it can't be charged here. Try another way to pay.", List.of());
					return;
				}
				Sql.update(store, "update sales set payment_intent = ? where studio_id = {studio} and id = ?", intent.path("id").asText(), s.id());
				booked(store, s, Payments.CARD, by);
				finish(store, key, s, by);
			}
			case "stripe" -> {
				String back = site.origin(ctx) + BASE + "?done=" + s.id();
				BillingPages.redirectTo(ctx, () -> {
					Map<String, String> params = new LinkedHashMap<>();
					params.put("mode", "payment");
					params.put("payment_method_types[0]", "card");
					int n = 0;
					for ( Line l : lines ) {
						params.put("line_items[" + n + "][price_data][currency]", Zones.currency());
						params.put("line_items[" + n + "][price_data][unit_amount]", String.valueOf(l.price()));
						params.put("line_items[" + n + "][price_data][product_data][name]", l.name());
						params.put("line_items[" + n + "][quantity]", String.valueOf(l.qty()));
						n++;
					}
					if ( s.tax() > 0 ) {
						params.put("line_items[" + n + "][price_data][currency]", Zones.currency());
						params.put("line_items[" + n + "][price_data][unit_amount]", String.valueOf(s.tax()));
						params.put("line_items[" + n + "][price_data][product_data][name]", "Sales tax");
						params.put("line_items[" + n + "][quantity]", "1");
					}
					params.put("expires_at", String.valueOf(java.time.Instant.now().getEpochSecond() + 31 * 60));
					if ( s.email() != null ) params.put("customer_email", s.email());
					params.put("metadata[studio]", key);
					params.put("metadata[kind]", "sale");
					params.put("metadata[sale]", String.valueOf(s.id()));
					params.put("success_url", back);
					params.put("cancel_url", back);
					JsonNode session = site.stripe().post("v1/checkout/sessions", params, connected(site, ctx));
					Sql.update(store, "update sales set status = 'pending', stripe_session = ? where studio_id = {studio} and id = ?", session.path("id").asText(), s.id()); // only now: if Stripe fails, the cart stays open
					return session.path("url").asText();
				});
				return;
			}
			default -> throw new IllegalStateException(method);
		}
		ServerMain.LOG.info("Sale: studio=" + key + " sale=" + s.id() + " method=" + method + " cents=" + s.total() + " admin=" + by);
		ctx.redirect(BASE + "?at=" + s.location() + "&done=" + s.id());

	}

	/** A finished Checkout for a sale (a signed event from the studio's own Stripe account): booked and finished once. */
	static void paid ( Web.Site site, String key, long sale, String session, String intent ) throws Exception {

		Core.Databases.Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("A sale payment arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				Sale s = sale(store, String.valueOf(sale));
				if ( s == null || !s.status().equals("pending") || !session.equals(s.session()) ) return null; // not ours, or already done
				Sql.update(store, "update sales set payment_intent = ? where studio_id = {studio} and id = ?", intent, s.id());
				booked(store, s, Payments.CARD, "Stripe");
				finish(store, key, s, s.soldBy());
				ServerMain.LOG.info("Sale paid at Stripe: studio=" + key + " sale=" + s.id() + " cents=" + s.total());
				return null;
			}));
		}

	}

	/** Checkout closed unpaid: the sale is dropped (the cart was rung up into it). */
	static void expired ( Web.Site site, String key, long sale, String session ) throws Exception {

		Core.Databases.Studio studio = site.studios().find(key);
		if ( studio == null ) return;
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> Sql.update((PostgresStore) studio.store(),
				   "update sales set status = 'cancelled' where studio_id = {studio} and id = ? and status = 'pending' and stripe_session = ?", sale, session)));
		}

	}

	/** The sale in Books: the money (from) against Front-desk sales and Sales tax owed. Once per sale. */
	private static void booked ( PostgresStore store, Sale s, String from, String by ) throws Exception {

		if ( s.total() == 0 ) return;
		List<Ledger.Line> lines = new ArrayList<>(List.of(new Ledger.Line(Ledger.account(store, from), s.total(), s.student())));
		if ( s.subtotal() > 0 ) lines.add(new Ledger.Line(Ledger.account(store, "sales"), -s.subtotal(), null));
		if ( s.tax() > 0 ) lines.add(new Ledger.Line(Ledger.account(store, "sales_tax"), -s.tax(), null));
		Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":sale:" + s.id()), Core.Utilities.Chronos.today(), "Front-desk sale #" + s.id(), by, null, lines));

	}

	/** Paid: the stock comes off the sale's location, and the receipt is emailed. */
	private static void finish ( PostgresStore store, String key, Sale s, String by ) throws Exception {

		if ( Sql.update(store, "update sales set status = 'paid', paid = now() where studio_id = {studio} and id = ? and status in ('open', 'pending')", s.id()) == 0 ) return;
		List<Line> lines = lines(store, s.id());
		for ( Line l : lines ) move(store, l.item(), s.location(), -l.qty(), "sold", s.id(), by);
		String to = s.email() != null ? s.email() : s.student() == null ? null : ParentPages.parents().parentsOf(s.student()).stream().filter(p -> ParentPages.parents().isActive(p))
			   .map(p -> ParentPages.parents().<String>getFieldValue(p, EMAIL)).filter(Mail::isAddress).findFirst().orElse(null);
		if ( to == null ) return;
		StringBuilder body = new StringBuilder("Thank you for your purchase.\n\n");
		for ( Line l : lines ) body.append(l.qty()).append(" × ").append(l.name()).append("   ").append(l.money()).append('\n');
		if ( s.tax() > 0 ) body.append("\nSubtotal   ").append(Ledger.money(s.subtotal())).append("\nSales tax   ").append(Ledger.money(s.tax()));
		body.append("\nTotal   ").append(Ledger.money(s.total())).append("\n\nPaid by: ").append(s.method().equals("account") ? "charged to your family's account" : METHODS.get(s.method()).toLowerCase(Locale.US))
			   .append("\nSale #").append(s.id()).append(", ").append(Core.Utilities.Chronos.today().format(StudentPages.DAY)).append('\n');
		Mail.queue(store, EntityMapper.get(ConfigEntity.class).studioName(), new Mail.Message(to, Payments.studioEmail(store, key), "Your receipt from " + EntityMapper.get(ConfigEntity.class).studioName(),
			   body.toString()), "sale:" + s.id());

	}

	/** Money back the way it came (the card refund itself is made by the caller), the entry in Books reversed, the stock returned. */
	private static void refunded ( PostgresStore store, Sale s, String by ) throws Exception {

		if ( Sql.update(store, "update sales set status = 'refunded', refunded = now(), refunded_by = ? where studio_id = {studio} and id = ? and status = 'paid'", by, s.id()) == 0 ) return;
		if ( s.total() > 0 ) {
			if ( s.method().equals("account") ) // the credit lands in Discounts and credits; the reversal below takes it back out of there
				EntityMapper.get(TuitionEntriesRegistry.class).adjust(s.student(), true, Payments.dollars(s.total()), "Refund of front-desk sale #" + s.id(), Session.adminName());
			Ledger.Entry paid = Ledger.entry(store, Ledger.idFor(store.studio() + ":sale:" + s.id()));
			List<Ledger.Line> back = paid.lines().stream().map(l -> new Ledger.Line(l.account(), -l.cents(), l.student())).toList();
			long discounts = Ledger.account(store, "discounts");
			if ( s.method().equals("account") ) back = back.stream().map(l -> l.cents() < 0 ? new Ledger.Line(discounts, l.cents(), l.student()) : l).toList();
			Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":sale-refund:" + s.id()), Core.Utilities.Chronos.today(), "Refund of front-desk sale #" + s.id(), by, paid.id(), back));
		}
		for ( Line l : lines(store, s.id()) ) move(store, l.item(), s.location(), l.qty(), "refunded", s.id(), by);

	}

	private static String refundWay ( Sale s ) {

		return switch ( s.method() ) {
			case "account" -> "It's credited back to the family's account.";
			case "saved card", "stripe" -> "The card is refunded at Stripe.";
			case "cash" -> "Give the cash back.";
			default -> "Refund the card on the device that took it.";
		};

	}

	private static String state ( Sale s ) {

		return switch ( s.status() ) {
			case "pending" -> "Waiting for Stripe";
			case "refunded" -> "Refunded";
			case "cancelled" -> "Not paid";
			default -> "Paid";
		};

	}

	/** subtotal, tax and total in cents, tax rounded half up on the taxed lines together. */
	static long[] sums ( List<Line> lines, int taxBp ) {

		long subtotal = 0, taxed = 0;
		for ( Line l : lines ) {
			subtotal += l.total();
			if ( l.taxable() ) taxed += l.total();
		}
		long tax = (taxed * taxBp + 5000) / 10000;
		return new long[]{ subtotal, tax, subtotal + tax };

	}

	private static String summary ( List<Line> lines ) {

		return String.join(", ", lines.stream().map(l -> (l.qty() > 1 ? l.qty() + " × " : "") + l.name()).toList());

	}

	// ---- stock ----

	private static void move ( PostgresStore store, long item, long place, int change, String reason, Long sale, String by ) throws Exception {

		Sql.update(store, "insert into sale_stock (studio_id, item_id, location_id, count) values ({studio}, ?, ?, ?) on conflict (item_id, location_id) do update set count = sale_stock.count + excluded.count",
			   item, place, change);
		Sql.update(store, "insert into stock_moves (studio_id, item_id, location_id, change, reason, sale_id, by) values ({studio}, ?, ?, ?, ?, ?, ?)", item, place, change, reason, sale, by == null ? "unknown" : by);

	}

	/** "item:location" to the count there. */
	private static Map<String, Integer> counts ( PostgresStore store ) throws Exception {

		Map<String, Integer> counts = new HashMap<>();
		for ( Object[] r : Sql.rows(store, "select item_id, location_id, count from sale_stock where studio_id = {studio}") ) counts.put(r[0] + ":" + r[1], ((Number) r[2]).intValue());
		return counts;

	}

	/** True when the storage location holds stock or has sales, so it can't be removed. */
	static boolean inUse ( PostgresStore store, long place ) throws Exception {

		return Sql.one(store, "select (select count(*) from sale_stock where studio_id = {studio} and location_id = ?) + (select count(*) from sales where studio_id = {studio} and location_id = ?)",
			   place, place) > 0;

	}

	// ---- the report ----

	private static void report ( Context ctx, PostgresStore store ) throws Exception {

		LocalDate today = Core.Utilities.Chronos.today(), to = StudentPages.date(ctx.queryParam("to"), today), from = StudentPages.date(ctx.queryParam("from"), today.minusDays(89));
		if ( from == null ) from = today.minusDays(89);
		if ( to == null || to.isBefore(from) ) to = today;
		List<Place> places = places(store);
		List<Item> items = items(store, false);
		String placeName = ctx.queryParam("place") == null ? "" : ctx.queryParam("place"), itemName = ctx.queryParam("item") == null ? "" : ctx.queryParam("item");
		Place place = placeNamed(store, placeName);
		Item item = named(store, itemName);
		boolean monthly = ChronoUnit.DAYS.between(from, to) > 120;
		List<Object> values = new ArrayList<>(List.of(Timestamp.from(from.atStartOfDay(Core.Utilities.Chronos.zone()).toInstant()), Timestamp.from(to.plusDays(1).atStartOfDay(Core.Utilities.Chronos.zone()).toInstant())));
		String where = "s.studio_id = {studio} and s.status = 'paid' and s.paid >= ? and s.paid < ?";
		if ( place != null ) {
			where += " and s.location_id = ?";
			values.add(place.id());
		}
		if ( item != null ) {
			where += " and l.item_id = ?";
			values.add(item.id());
		}
		// item filter: the money is that item's lines (no tax); otherwise the sales' totals
		String amount = item != null ? "l.price * l.qty" : "s.total";
		String from_ = item != null ? "sales s join sale_lines l on l.sale_id = s.id" : "sales s";
		Map<LocalDate, Long> byPeriod = new java.util.TreeMap<>();
		for ( LocalDate d = start(from, monthly); !d.isAfter(to); d = monthly ? d.plusMonths(1) : d.plusWeeks(1) ) byPeriod.put(d, 0L);
		Map<Long, Long> byPlace = new HashMap<>();
		long total = 0, count = 0;
		java.util.Set<Long> seen = new java.util.HashSet<>();
		for ( Object[] r : Sql.rows(store, "select s.id, s.paid, s.location_id, " + amount + " from " + from_ + " where " + where, values.toArray()) ) {
			long cents = ((Number) r[3]).longValue();
			LocalDate day = ((Timestamp) r[1]).toInstant().atZone(Core.Utilities.Chronos.zone()).toLocalDate();
			byPeriod.merge(start(day, monthly), cents, Long::sum);
			byPlace.merge(((Number) r[2]).longValue(), cents, Long::sum);
			total += cents;
			if ( seen.add(((Number) r[0]).longValue()) ) count++;
		}
		DateTimeFormatter label = DateTimeFormatter.ofPattern(monthly ? "MMM yyyy" : "MMM d", Locale.US);
		List<View.Filter> filters = List.of(new View.Filter("from", "From", from.toString(), null, "date"), new View.Filter("to", "To", to.toString(), null, "date"),
			   new View.Filter("place", "Location", placeName, prepend(places.stream().map(Place::name).toList())), new View.Filter("item", "Item", itemName, prepend(items.stream().map(Item::name).toList())));
		View view = new View("Sales report", BASE).add(new View.Block(null, null, List.of(), List.of(), filters, null, null))
			   .add(View.Block.chart(monthly ? "Sales by month" : "Sales by week", null, List.of(new View.Fact("Sales", Ledger.money(total), null), new View.Fact("Number of sales", String.valueOf(count), null),
				   new View.Fact("Average sale", count == 0 ? "–" : Ledger.money(total / count), null)), new View.Chart("line", byPeriod.keySet().stream().map(d -> d.format(label)).toList(),
				   List.of(new View.Chart.Series(item == null ? "Sales" : item.name(), byPeriod.values().stream().map(Long::doubleValue).toList())), "money"), List.of()));
		if ( place == null && places.size() > 1 )
			view.add(View.Block.chart("By location", null, List.of(), new View.Chart("bars", places.stream().map(Place::name).toList(),
				   List.of(new View.Chart.Series("Sales", places.stream().map(p -> (double) byPlace.getOrDefault(p.id(), 0L)).toList())), "money"), List.of()));
		List<Object> topValues = new ArrayList<>(values);
		String topWhere = where.replace(" and l.item_id = ?", "");
		if ( item != null ) topValues.removeLast();
		List<View.Row> top = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select l.name, sum(l.qty), sum(l.price * l.qty) from sales s join sale_lines l on l.sale_id = s.id where " + topWhere
			   + " group by l.name order by sum(l.price * l.qty) desc limit 20", topValues.toArray()) )
			top.add(new View.Row(List.of(View.Cell.of((String) r[0]), View.Cell.of(String.valueOf(r[1])), View.Cell.of(Ledger.money(((Number) r[2]).longValue()))), List.of()));
		Web.render(ctx, view.add(View.Block.table("Best sellers", new View.Table(List.of("Item", "Sold", "Sales (before tax)"), top, "Nothing sold in these dates."), List.of())));

	}

	private static LocalDate start ( LocalDate d, boolean monthly ) { return monthly ? d.withDayOfMonth(1) : d.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)); }

	private static List<String> prepend ( List<String> names ) {

		List<String> all = new ArrayList<>(List.of(""));
		all.addAll(names);
		return all;

	}

	// ---- items ----

	private static List<View.Filter> itemFields ( Item i ) {

		return List.of(new View.Filter("name", "Name", i == null ? "" : i.name(), null), new View.Filter("barcode", "Barcode (optional)", i == null || i.barcode() == null ? "" : i.barcode(), null),
			   new View.Filter("price", "Price (" + Zones.symbol() + ")", i == null ? "" : Payments.dollars(i.price()), null),
			   new View.Filter("taxable", "Sales tax", i == null || i.taxable() ? "Taxed" : "Not taxed", List.of("Taxed", "Not taxed")),
			   new View.Filter("low", "Low at (optional)", i == null || i.lowStock() == null ? "" : String.valueOf(i.lowStock()), null));

	}

	private static void saveItem ( Context ctx, PostgresStore store, Item i ) throws Exception {

		String name = form(ctx, "name"), barcode = form(ctx, "barcode"), price = form(ctx, "price").replace("$", ""), low = form(ctx, "low");
		Integer lowStock = low.isEmpty() ? null : count(low);
		String back = i == null ? ITEMS : ITEMS + "/" + i.id();
		if ( name.isEmpty() || name.length() > 80 || !barcode.isEmpty() && !barcode.matches("[A-Za-z0-9.-]{1,40}") || !price.matches("\\d{1,5}(\\.\\d{1,2})?") || !low.isEmpty() && lowStock == null ) {
			refuse(ctx, back, "An item needs a name (up to 80 characters) and a price in dollars. A barcode is letters, digits, dots and dashes; \"Low at\" is a whole number.");
			return;
		}
		Long clash = Sql.one(store, "select count(*) from sale_items where studio_id = {studio} and id <> ? and (lower(name) = lower(?) or lower(barcode) = lower(?))", i == null ? -1 : i.id(), name, barcode.isEmpty() ? null : barcode);
		if ( clash > 0 ) {
			refuse(ctx, back, "Another item already has that name or barcode.");
			return;
		}
		long cents = Ledger.cents(price);
		boolean taxable = !"Not taxed".equals(form(ctx, "taxable"));
		if ( i == null ) Sql.update(store, "insert into sale_items (studio_id, name, barcode, price, taxable, low_stock) values ({studio}, ?, ?, ?, ?, ?)", name, barcode.isEmpty() ? null : barcode, cents, taxable, lowStock);
		else Sql.update(store, "update sale_items set name = ?, barcode = ?, price = ?, taxable = ?, low_stock = ? where studio_id = {studio} and id = ?", name, barcode.isEmpty() ? null : barcode, cents, taxable, lowStock, i.id());
		ctx.redirect(ITEMS);

	}

	static List<Item> items ( PostgresStore store, boolean onSale ) throws Exception {

		List<Item> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, barcode, price, taxable, low_stock, active from sale_items where studio_id = {studio}" + (onSale ? " and active" : "") + " order by lower(name)") )
			list.add(new Item(((Number) r[0]).longValue(), (String) r[1], (String) r[2], ((Number) r[3]).longValue(), (Boolean) r[4], r[5] == null ? null : ((Number) r[5]).intValue(), (Boolean) r[6]));
		return list;

	}

	/** A scanned barcode (upper or lower case alike), else items on sale whose name has the text in it. */
	private static List<Item> find ( PostgresStore store, String code ) throws Exception {

		if ( code.isEmpty() ) return List.of();
		List<Item> on = items(store, true);
		List<Item> scanned = on.stream().filter(i -> code.equalsIgnoreCase(i.barcode())).toList();
		if ( !scanned.isEmpty() ) return scanned;
		List<Item> exact = on.stream().filter(i -> i.name().equalsIgnoreCase(code)).toList();
		return !exact.isEmpty() ? exact : on.stream().filter(i -> i.name().toLowerCase(Locale.ROOT).contains(code.toLowerCase(Locale.ROOT))).toList();

	}

	private static Item item ( PostgresStore store, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : items(store, false).stream().filter(i -> i.id() == Long.parseLong(id)).findFirst().orElse(null);

	}

	private static Item named ( PostgresStore store, String name ) throws Exception {

		return items(store, false).stream().filter(i -> i.name().equals(name)).findFirst().orElse(null);

	}

	// ---- sales and places ----

	/** This person's open cart, or null. */
	private static Sale open ( PostgresStore store ) throws Exception {

		List<Sale> open = sales(store, "and status = 'open' and sold_by = ?", SignedIn.adminID());
		return open.isEmpty() ? null : open.getFirst();

	}

	/** This person's open cart at the location, made if there's none. */
	private static long cart ( PostgresStore store, long place ) throws Exception {

		Sql.update(store, "insert into sales (studio_id, location_id, sold_by) values ({studio}, ?, ?) on conflict (studio_id, sold_by) where status = 'open' do nothing", place, SignedIn.adminID());
		Sql.update(store, "update sales set location_id = ? where studio_id = {studio} and sold_by = ? and status = 'open'", place, SignedIn.adminID());
		return Sql.one(store, "select id from sales where studio_id = {studio} and sold_by = ? and status = 'open'", SignedIn.adminID());

	}

	/** Sales matching more (an extra condition, its values after). */
	private static List<Sale> sales ( PostgresStore store, String more, Object... values ) throws Exception {

		List<Sale> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, location_id, status, student, buyer, email, method, subtotal, tax, total, stripe_session, payment_intent, sold_by, created, paid from sales "
			   + "where studio_id = {studio} " + more, values) )
			list.add(new Sale(((Number) r[0]).longValue(), ((Number) r[1]).longValue(), (String) r[2], (String) r[3], (String) r[4], (String) r[5], (String) r[6], ((Number) r[7]).longValue(),
				   ((Number) r[8]).longValue(), ((Number) r[9]).longValue(), (String) r[10], (String) r[11], (String) r[12], ((Timestamp) r[13]).toInstant(), r[14] == null ? null : ((Timestamp) r[14]).toInstant()));
		return list;

	}

	private static Sale sale ( PostgresStore store, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : sales(store, "and id = ?", Long.parseLong(id)).stream().findFirst().orElse(null);

	}

	private static List<Line> lines ( PostgresStore store, long sale ) throws Exception { return lines(store, sale, null); }

	/** A sale's lines; with a location, each carries how many that location has by the stock count. */
	private static List<Line> lines ( PostgresStore store, long sale, Long at ) throws Exception {

		List<Line> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select l.id, l.item_id, l.name, l.price, l.taxable, l.qty, (select coalesce(sum(k.count), 0) from sale_stock k where k.studio_id = l.studio_id and k.item_id = l.item_id and k.location_id = ?) "
			   + "from sale_lines l where l.studio_id = {studio} and l.sale_id = ? order by l.id", at == null ? -1L : at, sale) )
			list.add(new Line(((Number) r[0]).longValue(), ((Number) r[1]).longValue(), (String) r[2], ((Number) r[3]).longValue(), (Boolean) r[4], ((Number) r[5]).intValue(),
				   at == null ? null : ((Number) r[6]).longValue()));
		return list;

	}

	private static List<Place> places ( PostgresStore store ) throws Exception {

		return Locations.places(store, "storage").stream().map(p -> new Place(p.id(), p.name())).toList();

	}

	private static Place place ( PostgresStore store, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : places(store).stream().filter(p -> p.id() == Long.parseLong(id)).findFirst().orElse(null);

	}

	private static Place placeNamed ( PostgresStore store, String name ) throws Exception {

		return places(store).stream().filter(p -> p.name().equals(name)).findFirst().orElse(null);

	}

	private static String placeName ( PostgresStore store, long id ) throws Exception {

		return places(store).stream().filter(p -> p.id() == id).map(Place::name).findFirst().orElse("");

	}

	private static View noPlaces ( View view ) {

		return view.add(View.Block.note(null, "Stock is counted per storage location: add one first (the front desk, a closet, a storage unit).",
			   List.of(View.Action.link("Add a storage location", Locations.PAGE))));

	}

	public static String money ( long cents ) { return Ledger.money(cents); }

	static int taxBp ( PostgresStore store ) throws Exception {

		Long bp = Sql.one(store, "select tax_bp from sale_settings where studio_id = {studio}");
		return bp == null ? 0 : bp.intValue();

	}

	private static String percent ( int bp ) { return new java.math.BigDecimal(bp).movePointLeft(2).stripTrailingZeros().toPlainString(); }

	private static String who ( String admin ) {

		String name = admin == null ? null : EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class).getFieldValue(admin, USERNAME);
		return name == null || name.isBlank() ? admin == null ? "" : admin : name;

	}

	private static String connected ( Web.Site site, Context ctx ) { return Accounts.account(site.studios().database(), ServerMain.studioKey(ctx)).connected(); }

	/** Every sale line, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("sale,paid,status,method,student,buyer,item,qty,price,sale_tax,sale_total\n");
		for ( Object[] r : Sql.rows(store, "select s.id, s.paid, s.status, s.method, s.student, s.buyer, l.name, l.qty, l.price, s.tax, s.total from sales s join sale_lines l on l.sale_id = s.id "
			   + "where s.studio_id = {studio} and s.status <> 'open' order by s.id, l.id") )
			csv.append(String.join(",", java.util.stream.Stream.of(String.valueOf(r[0]), r[1] == null ? "" : String.valueOf(r[1]), (String) r[2], String.valueOf(r[3]), r[4] == null ? "" : (String) r[4],
				   r[5] == null ? "" : (String) r[5], (String) r[6], String.valueOf(r[7]), Payments.dollars(((Number) r[8]).longValue()), Payments.dollars(((Number) r[9]).longValue()),
				   Payments.dollars(((Number) r[10]).longValue())).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	private static Integer count ( String text ) {

		return text.matches("\\d{1,6}") && Integer.parseInt(text) <= 100_000 ? Integer.parseInt(text) : null;

	}

	private static String form ( Context ctx, String name ) {

		String v = ctx.formParam(name) == null ? ctx.queryParam(name) : ctx.formParam(name);
		return v == null ? "" : v.strip();

	}

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

}
