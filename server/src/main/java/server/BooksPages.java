package server;

import Core.Databases.SignedIn;
import Core.Utilities.Chronos;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static Core.Utilities.DataConstants.PERM_FINANCES;

/**
 * The studio's books (Finances permission): every account's balance, the latest entries, money spent and money in
 * that isn't tuition (tuition comes in through students' pages, the kiosk and card payments), the studio's own
 * accounts, and undoing an entry with its opposite. Tuition entries are undone by voiding or adjusting instead.
 */
final class BooksPages {

	private BooksPages () { }

	static final String BASE = "/books";
	private static final List<String> KINDS = List.of("asset", "liability", "income", "expense", "equity");
	private static final List<String> HEADINGS = List.of("What the studio has", "What it owes", "Money in", "Money out", "Owner");

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			List<Ledger.Account> accounts = Ledger.accounts(store);
			var balances = Ledger.balances(store);
			View view = new View("Books", null);
			for ( int k = 0; k < KINDS.size(); k++ ) {
				String kind = KINDS.get(k);
				boolean debit = kind.equals("asset") || kind.equals("expense"); // shown so a normal balance is positive
				List<View.Row> rows = new ArrayList<>();
				for ( Ledger.Account a : accounts ) if ( a.kind().equals(kind) )
					rows.add(new View.Row(List.of(View.Cell.link(a.name(), BASE + "/accounts/" + a.id()), View.Cell.of(Ledger.money((debit ? 1 : -1) * balances.getOrDefault(a.id(), 0L)))), List.of()));
				if ( kind.equals("asset") ) rows.add(new View.Row(List.of(View.Cell.link("Owed by families, less credits", "/students/families"), View.Cell.of(Ledger.money(familiesOwe(store, balances)))), List.of()));
				if ( !rows.isEmpty() ) view.add(View.Block.table(HEADINGS.get(k), new View.Table(List.of("Account", "Balance"), rows, ""), List.of()));
			}
			view.add(View.Block.form("Record money out", "An expense: rent, payroll, costumes, card fees…", new View.Inline(BASE + "/out", List.of(
				   new View.Filter("date", "Date", Core.Utilities.Chronos.today().format(StudentPages.DAY), null), new View.Filter("amount", "Amount", "", null),
				   new View.Filter("from", "Paid from", "Bank", names(accounts, "asset")), new View.Filter("to", "For", "", names(accounts, "expense", "equity")),
				   new View.Filter("note", "Note", "", null)), "Record")));
			view.add(View.Block.form("Record money in", "Income that isn't a family's tuition, or the owner putting money in.", new View.Inline(BASE + "/in", List.of(
				   new View.Filter("date", "Date", Core.Utilities.Chronos.today().format(StudentPages.DAY), null), new View.Filter("amount", "Amount", "", null),
				   new View.Filter("to", "Into", "Bank", names(accounts, "asset")), new View.Filter("from", "From", "", names(accounts, "income", "equity")),
				   new View.Filter("note", "Note", "", null)), "Record")));
			view.add(movements(store, null, 30, "Latest entries"));
			view.add(View.Block.form("Add an account", "For something the standard accounts don't cover.", new View.Inline(BASE + "/accounts", List.of(
				   new View.Filter("name", "Name", "", null), new View.Filter("kind", "Kind", "expense", KINDS)), "Add")));
			Web.render(ctx, view);
		});
		for ( boolean out : new boolean[]{ true, false } ) site.post(BASE + (out ? "/out" : "/in"), ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			List<Ledger.Account> accounts = Ledger.accounts(store);
			Ledger.Account asset = byName(accounts, out ? ctx.formParam("from") : ctx.formParam("to"), "asset");
			Ledger.Account other = out ? byName(accounts, ctx.formParam("to"), "expense", "equity") : byName(accounts, ctx.formParam("from"), "income", "equity");
			String note = ctx.formParam("note") == null ? "" : ctx.formParam("note").strip();
			long cents;
			LocalDate on;
			try {
				cents = Ledger.cents(String.valueOf(ctx.formParam("amount")).strip().replace("$", "").replace(",", ""));
				on = Chronos.getStandardizedDate(ctx.formParam("date"));
			} catch ( Exception e ) {
				cents = 0;
				on = null;
			}
			if ( asset == null || other == null || cents <= 0 || on == null || note.length() > 200 ) {
				refused(ctx, "Choose both accounts, a date and an amount above zero (the note up to 200 characters).");
				return;
			}
			if ( on.isAfter(Core.Utilities.Chronos.today().plusYears(1)) || on.getYear() < 1990 ) { // most likely a typo (2062 for 2026)
				refused(ctx, "The date " + on.format(StudentPages.DAY) + " is more than a year ahead (or before 1990). Check the year.");
				return;
			}
			Ledger.post(store, new Ledger.Entry(UUID.randomUUID(), on, note.isEmpty() ? other.name() : note, SignedIn.adminID(), null,
				   out ? List.of(new Ledger.Line(other.id(), cents, null), new Ledger.Line(asset.id(), -cents, null))
					   : List.of(new Ledger.Line(asset.id(), cents, null), new Ledger.Line(other.id(), -cents, null))));
			ServerMain.LOG.info("Books entry: studio=" + ServerMain.studioKey(ctx) + " " + (out ? "out" : "in") + " " + cents + " cents admin=" + Session.adminName());
			ctx.redirect(BASE);
		});
		site.post(BASE + "/accounts", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			try {
				Ledger.addAccount(store, ctx.formParam("kind"), ctx.formParam("name"));
			} catch ( IllegalArgumentException e ) {
				refused(ctx, e.getMessage());
				return;
			}
			ctx.redirect(BASE);
		});
		site.get(BASE + "/accounts/{account}", ctx -> {
			PostgresStore store = store(ctx);
			Ledger.Account a = store == null ? null : account(ctx, store);
			if ( a == null ) return;
			Long family = Sql.one(store, "select count(*) from ledger_accounts where studio_id = {studio} and id = ? and family_id is not null", a.id());
			View view = new View(a.name(), BASE).add(movements(store, a, 0, null));
			if ( family == null || family == 0 ) view.add(View.Block.form("Rename", "Entries keep their account; only its name changes.",
				   new View.Inline(BASE + "/accounts/" + a.id(), List.of(new View.Filter("name", "Name", a.name(), null)), "Rename")));
			Web.render(ctx, view);
		});
		site.post(BASE + "/accounts/{account}", ctx -> {
			PostgresStore store = store(ctx);
			Ledger.Account a = store == null ? null : account(ctx, store);
			if ( a == null ) return;
			String name = ctx.formParam("name") == null ? "" : ctx.formParam("name").strip();
			if ( name.isEmpty() || name.length() > 100 || Ledger.accounts(store).stream().anyMatch(x -> x.id() != a.id() && x.name().equalsIgnoreCase(name)) ) {
				refused(ctx, "Choose a name of up to 100 characters that no other account has.");
				return;
			}
			Sql.update(store, "update ledger_accounts set name = ? where studio_id = {studio} and id = ? and family_id is null", name, a.id());
			ctx.redirect(BASE + "/accounts/" + a.id());
		});
		site.post(BASE + "/entries/{entry}/reverse", ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			UUID id;
			try {
				id = UUID.fromString(ctx.pathParam("entry"));
			} catch ( IllegalArgumentException e ) {
				id = null;
			}
			Ledger.Entry entry = id == null ? null : Ledger.entry(store, id);
			if ( entry == null || entry.memo().startsWith("{") || entry.reverses() != null ) { // tuition is voided or adjusted on the student's page
				Web.notFound(ctx);
				return;
			}
			try {
				Ledger.reverse(store, id, UUID.randomUUID(), Core.Utilities.Chronos.today(), "Undoes: " + entry.memo(), SignedIn.adminID());
			} catch ( java.sql.SQLException e ) { // reversed already (the database allows one reversal)
				refused(ctx, "That entry was already undone.");
				return;
			}
			ServerMain.LOG.info("Books entry reversed: studio=" + ServerMain.studioKey(ctx) + " entry=" + id + " admin=" + Session.adminName());
			ctx.redirect(BASE);
		});

	}

	/**
	 * An account's entries (or every entry, with no account). On an account's page a plus sign is what makes its balance
	 * grow the way an owner reads it: money in for a bank, money earned for income, more owed for a debt; the books
	 * themselves keep debits and credits.
	 */
	private static View.Block movements ( PostgresStore store, Ledger.Account account, int limit, String heading ) throws Exception {

		boolean credit = account != null && List.of("income", "liability", "equity").contains(account.kind());
		List<View.Row> rows = new ArrayList<>();
		for ( Ledger.Movement m : Ledger.movements(store, account == null ? null : account.id(), limit) ) {
			boolean tuition = m.memo().startsWith("{");
			List<View.Action> actions = tuition || m.reverses() != null || m.reversed() ? List.of()
				   : List.of(View.Action.danger("Undo", BASE + "/entries/" + m.entry() + "/reverse", "Undo this entry? An opposite entry is added; this one stays in the books."));
			rows.add(new View.Row(List.of(View.Cell.of(m.on().format(StudentPages.DAY)), View.Cell.of(FamilyPages.describe(m.memo()) + (m.reversed() ? " (undone)" : "")),
				   View.Cell.of((account == null ? "" : (credit ? -m.cents() : m.cents()) >= 0 ? "+" : "−") + Ledger.money(Math.abs(m.cents())))), actions));
		}
		String column = account == null ? "Amount" : switch ( account.kind() ) {
			case "income" -> "Earned (+) or taken back (−)";
			case "expense" -> "Spent (+) or refunded (−)";
			case "liability" -> "Owed (+) or paid off (−)";
			case "equity" -> "Put in (+) or taken out (−)";
			default -> "In (+) or out (−)";
		};
		return View.Block.table(heading, new View.Table(List.of("Date", "What", column), rows, "No entries yet."), List.of());

	}

	private static long familiesOwe ( PostgresStore store, java.util.Map<Long, Long> balances ) throws Exception {

		long total = 0;
		for ( Families.Family f : Families.all(store) ) total += balances.getOrDefault(Ledger.familyAccount(store, Families.key(f.id())), 0L);
		return total;

	}

	private static List<String> names ( List<Ledger.Account> accounts, String... kinds ) {

		List<String> k = List.of(kinds);
		return accounts.stream().filter(a -> k.contains(a.kind())).map(Ledger.Account::name).toList();

	}

	private static Ledger.Account byName ( List<Ledger.Account> accounts, String name, String... kinds ) {

		List<String> k = List.of(kinds);
		return accounts.stream().filter(a -> k.contains(a.kind()) && a.name().equals(name)).findFirst().orElse(null);

	}

	private static Ledger.Account account ( Context ctx, PostgresStore store ) throws Exception {

		String id = ctx.pathParam("account");
		Ledger.Account a = id.matches("\\d{1,18}") ? Ledger.accounts(store).stream().filter(x -> x.id() == Long.parseLong(id)).findFirst().orElse(null) : null;
		if ( a == null ) Web.notFound(ctx);
		return a;

	}

	private static PostgresStore store ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Books", null).add(View.Block.note(null, "The books need the PointeHQ service.", List.of())));
		return store;

	}

	private static void refused ( Context ctx, String message ) {

		ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
		Web.render(ctx, new View("Not saved", BASE).add(View.Block.note(null, message, List.of(View.Action.link("Back", BASE)))));

	}

}
