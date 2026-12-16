package server;

import Core.Databases.Studio;
import Core.Utilities.Chronos;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each studio's time zone and currency (set in Settings > Time zone and currency): Chronos reads the zone through its
 * hook and TuitionEntriesRegistry formats money through its own, both for the studio of the request. Outside a studio
 * (the public site, the hourly jobs between studios) the server's zone and US dollars apply.
 */
final class Zones {

	private Zones () { }

	/** The zones offered, by region; any other IANA zone the studio already has stays too. */
	static final List<String> ZONES = List.of("America/New_York", "America/Chicago", "America/Denver", "America/Phoenix", "America/Los_Angeles", "America/Anchorage",
		   "Pacific/Honolulu", "America/Puerto_Rico", "America/Toronto", "America/Winnipeg", "America/Edmonton", "America/Vancouver", "America/Halifax",
		   "America/Mexico_City", "America/Monterrey", "America/Cancun", "America/Chihuahua", "America/Hermosillo", "America/Tijuana",
		   "Europe/London", "Europe/Dublin", "Europe/Lisbon", "Europe/Madrid", "Europe/Paris", "Europe/Berlin", "Europe/Rome", "Europe/Amsterdam", "Europe/Brussels",
		   "Europe/Zurich", "Europe/Vienna", "Europe/Stockholm", "Europe/Warsaw", "Europe/Athens");

	/** The currencies offered, with how amounts look in each. */
	static final Map<String, Locale> CURRENCIES = Map.of("usd", Locale.US, "mxn", Locale.US, "cad", Locale.US, "eur", Locale.GERMANY, "gbp", Locale.UK);

	static final List<String> CURRENCY_NAMES = List.of("US dollar (USD)", "Mexican peso (MXN)", "Canadian dollar (CAD)", "Euro (EUR)", "Pound sterling (GBP)");

	private record Setting( ZoneId zone, String currency ) { }

	private static final Map<Long, Setting> CACHE = new ConcurrentHashMap<>(); // shortcut: per server; another server sees a change after its restart or a cache miss

	/** Points Chronos and money formatting at the current studio's settings. */
	static void install () {

		Chronos.zone = () -> setting() == null ? null : setting().zone();
		Entities.TopLevelEntities.TuitionEntriesRegistry.formatter = Zones::format;

	}

	/** The studio's currency code (lowercase, as Stripe wants it); "usd" outside a studio. */
	static String currency () { return setting() == null ? "usd" : setting().currency(); }

	/** The currency's symbol as amounts show it ($, MX$, CA$, €, £). */
	static String symbol () {

		String code = currency();
		return Currency.getInstance(code.toUpperCase(Locale.ROOT)).getSymbol(CURRENCIES.get(code));

	}

	/** An amount in the studio's currency and its usual style (MX$1,234.56, 1.234,56 €, £1,234.56). */
	static String format ( double amount ) {

		String code = currency();
		NumberFormat f = NumberFormat.getCurrencyInstance(CURRENCIES.get(code));
		f.setCurrency(Currency.getInstance(code.toUpperCase(Locale.ROOT)));
		return f.format(amount);

	}

	/** Bank payments (ACH) only work in US dollars. */
	static boolean bankPayments () { return currency().equals("usd"); }

	/**
	 * The hourly jobs work out "today" once, on the server's clock; this is that day at the current studio (a day ahead
	 * or behind near midnight), keeping any test date the job was given.
	 */
	static LocalDate local ( LocalDate serverToday ) { return serverToday.plusDays(ChronoUnit.DAYS.between(LocalDate.now(ZoneId.systemDefault()), Chronos.today())); }

	static void forget ( long studio ) { CACHE.remove(studio); }

	private static final String PAGE = "/settings/locale", SERVER = "The server's own";

	/** Settings > Time zone and currency (Admins & Settings). The currency is locked once any money is on record. */
	static void register ( Web.Site site ) {

		site.get(PAGE, ctx -> {
			if ( !Web.allowed(ctx, Core.Utilities.DataConstants.PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			Setting s = setting();
			java.util.List<String> zones = new java.util.ArrayList<>(java.util.List.of(SERVER + " (" + ZoneId.systemDefault() + ")"));
			zones.addAll(ZONES);
			if ( s.zone() != null && !ZONES.contains(s.zone().getId()) ) zones.add(s.zone().getId());
			boolean locked = moneyOnRecord(store);
			java.util.List<View.Filter> fields = new java.util.ArrayList<>(java.util.List.of(new View.Filter("zone", "Time zone", s.zone() == null ? zones.getFirst() : s.zone().getId(), zones)));
			if ( !locked ) fields.add(new View.Filter("currency", "Currency", name(s.currency()), CURRENCY_NAMES));
			Web.render(ctx, new View("Time zone and currency", "/settings")
				   .add(View.Block.facts(null, java.util.List.of(new View.Fact("Today here", Chronos.today().format(StudentPages.DAY)), new View.Fact("Currency", name(s.currency()) + (locked ? " (locked: money is on record)" : ""))), java.util.List.of()))
				   .add(View.Block.form(null, "The time zone sets \"today\" for the studio: check-ins, the schedule, reminders and every date shown. The currency is how amounts show and what "
					   + "families pay in; it can change only until the first charge or payment is recorded, because amounts are never converted. Bank payments (ACH) are for US dollars only. "
					   + "Your PointeHQ subscription stays in US dollars.", new View.Inline(PAGE, fields, "Save"))));
		});
		site.post(PAGE, ctx -> {
			if ( !Web.allowed(ctx, Core.Utilities.DataConstants.PERM_ADMINS) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			String zone = ctx.formParam("zone") == null ? "" : ctx.formParam("zone"), currencyName = ctx.formParam("currency");
			String zoneId = zone.startsWith(SERVER) ? null : zone;
			if ( zoneId != null && !ZONES.contains(zoneId) && (setting().zone() == null || !setting().zone().getId().equals(zoneId)) ) {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", PAGE).add(View.Block.note(null, "Choose one of the time zones listed.", java.util.List.of(View.Action.link("Back", PAGE)))));
				return;
			}
			String currency = currencyName == null ? setting().currency() : code(currencyName);
			if ( currency == null || !currency.equals(setting().currency()) && moneyOnRecord(store) ) {
				ctx.status(400);
				Web.render(ctx, new View("Not saved", PAGE).add(View.Block.note(null, "Choose one of the currencies listed. Once money is on record the currency can't change, since amounts are never converted.",
					   java.util.List.of(View.Action.link("Back", PAGE)))));
				return;
			}
			try ( var c = store.database().getConnection(); var q = c.prepareStatement("update studios set time_zone = ?, currency = ? where id = ?") ) {
				q.setString(1, zoneId);
				q.setString(2, currency);
				q.setLong(3, store.studio());
				q.executeUpdate();
			}
			forget(store.studio());
			ServerMain.LOG.info("Time zone and currency: studio=" + ServerMain.studioKey(ctx) + " zone=" + zoneId + " currency=" + currency);
			ctx.redirect(PAGE);
		});

	}

	/** Any charge, payment or other entry in the studio's books. */
	private static boolean moneyOnRecord ( PostgresStore store ) throws Exception {

		Long n = Sql.one(store, "select count(*) from ledger_lines where studio_id = {studio}");
		return n != null && n > 0;

	}

	private static String name ( String code ) { return CURRENCY_NAMES.stream().filter(n -> n.endsWith("(" + code.toUpperCase(Locale.ROOT) + ")")).findFirst().orElse(code); }

	private static String code ( String name ) {

		return CURRENCY_NAMES.contains(name) ? name.substring(name.lastIndexOf('(') + 1, name.length() - 1).toLowerCase(Locale.ROOT) : null;

	}

	private static Setting setting () {

		PostgresStore store;
		try {
			store = Studio.current().store() instanceof PostgresStore s ? s : null;
		} catch ( IllegalStateException noStudio ) {
			return null;
		}
		if ( store == null ) return null;
		return CACHE.computeIfAbsent(store.studio(), id -> {
			try ( var c = store.database().getConnection(); var q = c.prepareStatement("select time_zone, currency from studios where id = ?") ) {
				q.setLong(1, id);
				try ( var r = q.executeQuery() ) {
					if ( !r.next() ) return new Setting(null, "usd");
					String zone = r.getString(1);
					return new Setting(zone == null ? null : ZoneId.of(zone), r.getString(2));
				}
			} catch ( Exception e ) {
				throw new IllegalStateException("Couldn't read the studio's time zone", e);
			}
		});

	}

}
