package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import Reports.PdfSchedule;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import control.Session;
import Core.Utilities.EntityField;
import io.javalin.http.Context;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Payroll, record-only (Finances). Each person's pay is set once, sealed: by the hour, a yearly salary, or office staff
 * at an hourly rate for set hours a week. For a pay period PointeHQ works out the lines from the schedule: the classes
 * and rehearsals the person taught (a substitute gets the class, cancelled days don't count), meetings booked with
 * them, a salary's share, office hours, masterclasses taught for a flat fee, and private lessons less the studio's
 * share. Salaried people see their hours at no extra pay; masterclasses and private lessons are on top for everyone.
 * Staff change any line or add a bonus, reimbursement or deduction, always with a reason; each person sees their own
 * lines and can flag one before the director (top role) approves the period. It's then marked paid (how: bank
 * transfer, check, cash...) and posted to Books as Payroll. No money moves through PointeHQ and no tax is withheld.
 */
final class Payroll {

	private Payroll () { }

	static final String BASE = "/payroll", MINE = BASE + "/mine";
	private static final ObjectMapper JSON = new ObjectMapper();
	static final Map<String, String> PERIODS = new LinkedHashMap<>(Map.of("weekly", "Weekly")); // code to label, in order

	static {
		PERIODS.put("biweekly", "Every 2 weeks");
		PERIODS.put("semimonthly", "Twice a month (1st and 16th)");
		PERIODS.put("monthly", "Monthly");
	}

	private static final Map<String, String> TYPES = Map.of("hourly", "By the hour", "salary", "Yearly salary", "office", "Office, set hours");
	private static final List<String> TYPE_ORDER = List.of("By the hour", "Yearly salary", "Office, set hours");
	private static final List<String> ONE_OFFS = List.of("Bonus", "Reimbursement", "Deduction");
	private static final List<String> PAID_HOW = List.of("Bank transfer", "Check", "Cash", "Zelle or Venmo", "Payroll service (Gusto, ADP…)", "Other");
	private static final Map<String, String> KINDS = Map.ofEntries(Map.entry("class", "Class"), Map.entry("rehearsal", "Rehearsal"), Map.entry("substitute", "Substitute class"),
		   Map.entry("meeting", "Meeting"), Map.entry("salary", "Salary"), Map.entry("office", "Office hours"), Map.entry("masterclass", "Masterclass"), Map.entry("lesson", "Private lesson"),
		   Map.entry("bonus", "Bonus"), Map.entry("reimbursement", "Reimbursement"), Map.entry("deduction", "Deduction"));

	record Settings( String period, LocalDate anchor, int lessonShare ) { }

	/** How one person is paid: type hourly, salary or office; cents an hour; cents a year; hours a week. */
	record Terms( String type, long rate, long salary, double hours ) {

		String label () {
			return switch ( type ) {
				case "salary" -> Ledger.money(salary) + " a year";
				case "office" -> Ledger.money(rate) + " an hour, " + Payroll.hours(hours) + " hours a week";
				default -> Ledger.money(rate) + " an hour";
			};
		}

	}

	record Period( long id, LocalDate starts, LocalDate ends, String status, String approvedBy, String paidHow ) {

		String label () { return starts.format(StudentPages.DAY) + " – " + ends.format(StudentPages.DAY); }

	}

	record Line( long id, String admin, String kind, String source, String about, LocalDate day, Integer minutes, long cents, String reason, String changedBy, String flag ) { }

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			Settings s = settings(store);
			List<View.Row> people = new ArrayList<>();
			for ( var e : setups(store).entrySet() )
				people.add(new View.Row(List.of(View.Cell.of(name(e.getKey())), View.Cell.of(TYPES.get(e.getValue().type())), View.Cell.of(e.getValue().label())),
					   List.of(View.Action.danger("Remove", BASE + "/people/" + e.getKey() + "/remove", "Stop working out pay for " + name(e.getKey()) + "? Periods already worked out keep their lines."))));
			List<View.Row> periods = new ArrayList<>();
			for ( Period p : periods(store, "order by starts desc limit 26") )
				periods.add(new View.Row(List.of(View.Cell.link(p.label(), BASE + "/" + p.id()), View.Cell.of(state(p)), View.Cell.of(Ledger.money(total(store, p.id(), null)))), List.of()));
			List<String> admins = new ArrayList<>(people().values());
			Web.render(ctx, new View("Payroll", null)
				   .add(View.Block.table("Pay periods", new View.Table(List.of("Period", "Status", "Total"), periods, "None worked out yet."),
					   List.of(View.Action.post("Work out the current period", BASE + "/periods?which=current"), View.Action.post("Work out the last period", BASE + "/periods?which=last"),
						   View.Action.link("Year totals", BASE + "/year"))))
				   .add(View.Block.table("Who's paid", new View.Table(List.of("Person", "Pay", ""), people, "Nobody yet: set someone's pay below."), List.of()))
				   .add(View.Block.form("Set someone's pay", "By the hour: classes, rehearsals, substitute classes and meetings at their rate. A yearly salary covers all of those. "
					   + "Office staff: their rate for set hours each week. Masterclasses (a flat fee, set on the masterclass) and private lessons are paid on top for everyone. "
					   + "Rates are stored sealed; only Finances and the person see them.", new View.Inline(BASE + "/people", List.of(new View.Filter("admin", "Person", admins.isEmpty() ? "" : admins.getFirst(), admins),
					   new View.Filter("type", "Pay", TYPE_ORDER.getFirst(), TYPE_ORDER), new View.Filter("rate", "Rate per hour (" + Zones.symbol() + ")", "", null),
					   new View.Filter("salary", "Yearly salary (" + Zones.symbol() + ")", "", null), new View.Filter("hours", "Hours a week (office)", "", null)), "Save")))
				   .add(View.Block.form("Pay periods and private lessons", "Changing the period only affects periods worked out from now on.", new View.Inline(BASE + "/settings",
					   List.of(new View.Filter("period", "Pay period", PERIODS.get(s.period()), List.copyOf(PERIODS.values())), new View.Filter("anchor", "A weekly or 2-week period starts on", s.anchor().toString(), null, "date"),
						   new View.Filter("share", "Studio's share of each private lesson (%)", String.valueOf(s.lessonShare()), null)), "Save"))));
		});
		site.post(BASE + "/settings", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String period = PERIODS.entrySet().stream().filter(e -> e.getValue().equals(form(ctx, "period"))).map(Map.Entry::getKey).findFirst().orElse(null), share = form(ctx, "share");
			LocalDate anchor = iso(form(ctx, "anchor"));
			if ( store == null || period == null || anchor == null || !share.matches("\\d{1,3}") || Integer.parseInt(share) > 100 ) {
				refuse(ctx, BASE, "Pick a pay period, a date a period starts on, and the studio's share as a percent from 0 to 100.");
				return;
			}
			Sql.update(store, "insert into pay_settings (studio_id, period, anchor, lesson_share) values ({studio}, ?, ?, ?) on conflict (studio_id) do update set period = excluded.period, "
				   + "anchor = excluded.anchor, lesson_share = excluded.lesson_share", period, Date.valueOf(anchor), Integer.parseInt(share));
			ServerMain.LOG.info("Payroll settings changed: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			ctx.redirect(BASE);
		});
		site.post(BASE + "/people", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String admin = personNamed(form(ctx, "admin")), type = TYPES.entrySet().stream().filter(e -> e.getValue().equals(form(ctx, "type"))).map(Map.Entry::getKey).findFirst().orElse(null);
			Long rate = cents(form(ctx, "rate")), salary = cents(form(ctx, "salary"));
			String hoursText = form(ctx, "hours");
			Double hours = hoursText.matches("\\d{1,2}(\\.\\d{1,2})?") && Double.parseDouble(hoursText) <= 80 ? Double.parseDouble(hoursText) : null;
			boolean ok = store != null && admin != null && type != null && switch ( type ) {
				case "salary" -> salary != null && salary > 0;
				case "office" -> rate != null && rate > 0 && hours != null && hours > 0;
				default -> rate != null && rate > 0;
			};
			if ( !ok ) {
				refuse(ctx, BASE, "Pick the person and how they're paid. By the hour needs a rate; a salary needs the yearly amount; office staff need a rate and their hours a week (up to 80).");
				return;
			}
			Terms t = new Terms(type, type.equals("salary") ? 0 : rate, type.equals("salary") ? salary : 0, type.equals("office") ? hours : 0);
			byte[] sealed = store.seal(JSON.writeValueAsBytes(Map.of("type", t.type(), "rate", t.rate(), "salary", t.salary(), "hours", t.hours())), "pay:" + admin);
			Sql.update(store, "insert into pay_setups (studio_id, admin, terms) values ({studio}, ?, ?) on conflict (studio_id, admin) do update set terms = excluded.terms", admin, sealed);
			ServerMain.LOG.info("Pay set: studio=" + ServerMain.studioKey(ctx) + " for=" + admin + " admin=" + SignedIn.adminID());
			ctx.redirect(BASE);
		});
		site.post(BASE + "/people/{admin}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store != null ) Sql.update(store, "delete from pay_setups where studio_id = {studio} and admin = ?", ctx.pathParam("admin"));
			ctx.redirect(BASE);
		});
		site.post(BASE + "/periods", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			LocalDate[] range = range(settings(store), Core.Utilities.Chronos.today());
			if ( "last".equals(form(ctx, "which")) ) range = range(settings(store), range[0].minusDays(1));
			List<Period> overlap = periods(store, "and starts <> ? and starts <= ? and ends >= ? order by starts", Date.valueOf(range[0]), Date.valueOf(range[1]), Date.valueOf(range[0]));
			if ( !overlap.isEmpty() ) { // after the pay period changed: never pay the same days twice
				refuse(ctx, BASE, "That period (" + range[0].format(StudentPages.DAY) + " – " + range[1].format(StudentPages.DAY) + ") overlaps " + overlap.getFirst().label()
					   + ", which is already worked out. Finish that one; the next period after it starts with the new setting.");
				return;
			}
			Sql.update(store, "insert into pay_periods (studio_id, starts, ends) values ({studio}, ?, ?) on conflict (studio_id, starts) do nothing", Date.valueOf(range[0]), Date.valueOf(range[1]));
			Period p = periods(store, "and starts = ?", Date.valueOf(range[0])).getFirst();
			if ( p.status().equals("open") ) workOut(store, p);
			ctx.redirect(BASE + "/" + p.id());
		});
		site.get(BASE + "/year", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String y = ctx.queryParam("year");
			int year = y != null && y.matches("20\\d\\d") ? Integer.parseInt(y) : Core.Utilities.Chronos.today().getYear();
			if ( store == null ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = new ArrayList<>();
			for ( Object[] r : Sql.rows(store, "select l.admin, sum(l.cents), sum(case when l.kind in ('bonus', 'reimbursement', 'deduction') then l.cents else 0 end) from pay_lines l join pay_periods p on p.id = l.period_id "
				   + "where l.studio_id = {studio} and p.status = 'paid' and extract(year from p.ends) = ? group by l.admin order by l.admin", year) )
				rows.add(new View.Row(List.of(View.Cell.of(name((String) r[0])), View.Cell.of(Ledger.money(((Number) r[1]).longValue() - ((Number) r[2]).longValue())),
					   View.Cell.of(Ledger.money(((Number) r[2]).longValue())), View.Cell.of(Ledger.money(((Number) r[1]).longValue()))), List.of()));
			Web.render(ctx, new View("Pay in " + year, BASE).add(new View.Block(null, "Paid periods ending in the year, for the accountant (1099 or W-2 prep). PointeHQ doesn't make tax forms.",
				   List.of(), List.of(), List.of(new View.Filter("year", "Year", String.valueOf(year), null)), new View.Table(List.of("Person", "Pay", "One-off lines", "Total"), rows, "Nothing paid that year."), null)));
		});

		// ---- a person's own pay ----
		site.get(MINE, ctx -> {
			PostgresStore store = Uploads.store();
			String me = SignedIn.adminID();
			if ( store == null || me == null || !setups(store).containsKey(me) && Sql.one(store, "select count(*) from pay_lines where studio_id = {studio} and admin = ?", me) == 0 ) {
				Web.notFound(ctx);
				return;
			}
			View view = new View("My pay", null).add(View.Block.note(null, setups(store).containsKey(me) ? "Paid " + setups(store).get(me).label() + ". Flag a line that looks wrong before the period is approved."
				   : "Flag a line that looks wrong before the period is approved.", List.of()));
			for ( Period p : periods(store, "order by starts desc limit 6") ) {
				List<Line> lines = lines(store, p.id(), me);
				if ( lines.isEmpty() ) continue;
				List<View.Row> rows = lines.stream().map(l -> new View.Row(cells(l), p.status().equals("open") && l.flag() == null ? List.of(View.Action.link("Flag", MINE + "/" + l.id())) : List.of())).toList();
				view.add(View.Block.table(p.label() + " · " + state(p) + " · " + Ledger.money(lines.stream().mapToLong(Line::cents).sum()), new View.Table(COLUMNS, rows, ""), List.of()));
			}
			Web.render(ctx, view);
		});
		site.get(MINE + "/{line}", ctx -> {
			PostgresStore store = Uploads.store();
			Line l = store == null ? null : mine(store, ctx.pathParam("line"));
			if ( l == null ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Flag a line", MINE).add(View.Block.form(null, KINDS.get(l.kind()) + ": " + l.about() + ", " + Ledger.money(l.cents()) + ". Say what looks wrong; Finances sees it before approving.",
				   new View.Inline(MINE + "/" + l.id(), List.of(View.Filter.textarea("note", "What's wrong", "")), "Flag it"))));
		});
		site.post(MINE + "/{line}", ctx -> {
			PostgresStore store = Uploads.store();
			Line l = store == null ? null : mine(store, ctx.pathParam("line"));
			String note = form(ctx, "note");
			if ( l == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( note.isEmpty() || note.length() > 500 ) {
				refuse(ctx, MINE + "/" + l.id(), "Say what looks wrong, in up to 500 characters.");
				return;
			}
			Sql.update(store, "update pay_lines set flag = ? where studio_id = {studio} and id = ?", note, l.id());
			ctx.redirect(MINE);
		});

		// ---- a period (last: /payroll/{p} would catch /payroll/mine and the rest) ----
		site.get(BASE + "/{p}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Period p = store == null ? null : period(store, ctx.pathParam("p"));
			if ( p == null ) {
				Web.notFound(ctx);
				return;
			}
			Map<String, Terms> setups = setups(store);
			Map<String, List<Line>> byPerson = new LinkedHashMap<>();
			for ( Line l : lines(store, p.id(), null) ) byPerson.computeIfAbsent(l.admin(), k -> new ArrayList<>()).add(l);
			for ( String admin : setups.keySet() ) byPerson.putIfAbsent(admin, new ArrayList<>()); // set up but nothing automatic yet: still reachable, to add a bonus
			List<View.Row> rows = new ArrayList<>();
			long all = 0;
			for ( var e : byPerson.entrySet() ) {
				List<Line> ls = e.getValue();
				Terms t = setups.get(e.getKey());
				long work = sum(ls, "class", "rehearsal", "substitute", "meeting", "salary", "office"), extra = sum(ls, "bonus", "reimbursement", "deduction"), total = ls.stream().mapToLong(Line::cents).sum();
				long flags = ls.stream().filter(l -> l.flag() != null).count();
				all += total;
				rows.add(new View.Row(List.of(View.Cell.link(name(e.getKey()), BASE + "/" + p.id() + "/people/" + e.getKey()), View.Cell.of(t == null ? "" : TYPES.get(t.type())),
					   View.Cell.of(hours(ls, "class", "substitute")), View.Cell.of(hours(ls, "rehearsal")), View.Cell.of(hours(ls, "meeting")), View.Cell.of(hours(ls, "office")),
					   View.Cell.of(t == null || t.type().equals("salary") ? "" : Ledger.money(t.rate())), View.Cell.of(Ledger.money(work)), View.Cell.of(Ledger.money(sum(ls, "masterclass"))),
					   View.Cell.of(Ledger.money(sum(ls, "lesson"))), View.Cell.of(Ledger.money(extra)), new View.Cell(Ledger.money(total), null, flags > 0),
					   View.Cell.of(flags == 0 ? "" : flags + (flags == 1 ? " flag" : " flags"))), List.of()));
			}
			List<View.Action> actions = new ArrayList<>();
			if ( p.status().equals("open") ) {
				actions.add(View.Action.post("Work it out again", BASE + "/" + p.id() + "/work-out"));
				if ( Session.allows(TOP_ROLE) ) {
					LocalDate today = Core.Utilities.Chronos.today();
					actions.add(today.isBefore(p.ends()) // early is fine: what changes on the days left is settled in the next period
						   ? new View.Action("Approve", BASE + "/" + p.id() + "/approve", true, false, "The period runs until " + p.ends().format(StudentPages.DAY)
						   + ". Approve now? Anything added or cancelled from " + today.plusDays(1).format(StudentPages.DAY) + " on is settled in the next period, so nobody is missed or paid twice.")
						   : View.Action.post("Approve", BASE + "/" + p.id() + "/approve"));
				}
			} else if ( p.status().equals("approved") && Session.allows(TOP_ROLE) ) actions.add(View.Action.post("Reopen", BASE + "/" + p.id() + "/reopen"));
			View view = new View("Pay " + p.label(), BASE).add(View.Block.facts(null, List.of(new View.Fact("Status", state(p), null), new View.Fact("Total", Ledger.money(all), null)), actions))
				   .add(View.Block.table("By person", new View.Table(List.of("Person", "Pay", "Class hours", "Rehearsal hours", "Meeting hours", "Office hours", "Rate", "Hours or salary",
					   "Masterclasses", "Private lessons", "One-off lines", "Total", "Flags"), rows, "Nobody's pay is set (Payroll), so there's nothing to work out."), List.of()));
			if ( p.status().equals("open") && !Session.allows(TOP_ROLE) ) view.add(View.Block.note(null, "The director (top role) approves the period.", List.of()));
			if ( p.status().equals("approved") ) view.add(View.Block.form("Mark it paid", "After paying everyone outside PointeHQ. Books gets the total as Payroll, from the bank or the cash drawer.",
				   new View.Inline(BASE + "/" + p.id() + "/paid", List.of(new View.Filter("how", "Paid by", PAID_HOW.getFirst(), PAID_HOW)), "Mark paid")));
			Web.render(ctx, view);
		});
		site.get(BASE + "/{p}/people/{admin}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Period p = store == null ? null : period(store, ctx.pathParam("p"));
			String admin = ctx.pathParam("admin");
			List<Line> ls = p == null ? List.of() : lines(store, p.id(), admin);
			if ( p == null || ls.isEmpty() && !setups(store).containsKey(admin) ) {
				Web.notFound(ctx);
				return;
			}
			boolean open = p.status().equals("open");
			List<View.Row> rows = ls.stream().map(l -> new View.Row(cells(l), !open ? List.<View.Action>of() : l.source() == null
				   ? List.of(View.Action.link("Change", BASE + "/" + p.id() + "/lines/" + l.id()), View.Action.danger("Remove", BASE + "/" + p.id() + "/lines/" + l.id() + "/remove", "Remove this line?"))
				   : List.of(View.Action.link("Change", BASE + "/" + p.id() + "/lines/" + l.id())))).toList();
			View view = new View(name(admin) + ", " + p.label(), BASE + "/" + p.id()).add(View.Block.table("Total " + Ledger.money(ls.stream().mapToLong(Line::cents).sum()),
				   new View.Table(COLUMNS, rows, "No lines."), List.of()));
			if ( open ) view.add(View.Block.form("Add a line", "A bonus, a reimbursement or a deduction (taken off), with the reason.", new View.Inline(BASE + "/" + p.id() + "/people/" + admin,
				   List.of(new View.Filter("kind", "Kind", ONE_OFFS.getFirst(), ONE_OFFS), new View.Filter("amount", "Amount (" + Zones.symbol() + ")", "", null), new View.Filter("reason", "Reason", "", null)), "Add")));
			Web.render(ctx, view);
		});
		site.post(BASE + "/{p}/people/{admin}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Period p = store == null ? null : period(store, ctx.pathParam("p"));
			String admin = ctx.pathParam("admin"), kind = form(ctx, "kind").toLowerCase(java.util.Locale.ROOT), reason = form(ctx, "reason");
			Long amount = cents(form(ctx, "amount"));
			if ( p == null || !p.status().equals("open") || !setups(store).containsKey(admin) && lines(store, p.id(), admin).isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			if ( !ONE_OFFS.contains(form(ctx, "kind")) || amount == null || amount == 0 || reason.isEmpty() || reason.length() > 200 ) {
				refuse(ctx, BASE + "/" + p.id() + "/people/" + admin, "A line needs its kind, an amount in dollars and the reason (up to 200 characters).");
				return;
			}
			Sql.update(store, "insert into pay_lines (studio_id, period_id, admin, kind, about, cents, reason, changed_by) values ({studio}, ?, ?, ?, ?, ?, ?, ?)", p.id(), admin, kind, reason,
				   kind.equals("deduction") ? -amount : amount, reason, SignedIn.adminID());
			ctx.redirect(BASE + "/" + p.id() + "/people/" + admin);
		});
		site.get(BASE + "/{p}/lines/{line}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Period p = store == null ? null : period(store, ctx.pathParam("p"));
			Line l = p == null ? null : line(store, p, ctx.pathParam("line"));
			if ( l == null || !p.status().equals("open") ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Change a line", BASE + "/" + p.id() + "/people/" + l.admin()).add(View.Block.form(null, KINDS.get(l.kind()) + ": " + l.about()
				   + (l.flag() == null ? "" : ". Flagged: " + l.flag()) + ". A changed line stays as it is when the period is worked out again.",
				   new View.Inline(BASE + "/" + p.id() + "/lines/" + l.id(), List.of(new View.Filter("amount", "Amount (" + Zones.symbol() + ")", Payments.dollars(Math.abs(l.cents())), null),
					   new View.Filter("reason", "Reason", l.reason() == null ? "" : l.reason(), null)), "Save"))));
		});
		site.post(BASE + "/{p}/lines/{line}", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Period p = store == null ? null : period(store, ctx.pathParam("p"));
			Line l = p == null ? null : line(store, p, ctx.pathParam("line"));
			Long amount = cents(form(ctx, "amount"));
			String reason = form(ctx, "reason");
			if ( l == null || !p.status().equals("open") ) {
				Web.notFound(ctx);
				return;
			}
			if ( amount == null || reason.isEmpty() || reason.length() > 200 ) {
				refuse(ctx, BASE + "/" + p.id() + "/lines/" + l.id(), "A change needs the amount in dollars and the reason (up to 200 characters).");
				return;
			}
			Sql.update(store, "update pay_lines set cents = ?, reason = ?, changed_by = ?, flag = null where studio_id = {studio} and id = ?", l.kind().equals("deduction") ? -amount : amount, reason, SignedIn.adminID(), l.id());
			ctx.redirect(BASE + "/" + p.id() + "/people/" + l.admin());
		});
		site.post(BASE + "/{p}/lines/{line}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Period p = store == null ? null : period(store, ctx.pathParam("p"));
			Line l = p == null ? null : line(store, p, ctx.pathParam("line"));
			if ( l == null || !p.status().equals("open") || l.source() != null ) {
				Web.notFound(ctx);
				return;
			}
			Sql.update(store, "delete from pay_lines where studio_id = {studio} and id = ?", l.id());
			ctx.redirect(BASE + "/" + p.id() + "/people/" + l.admin());
		});
		site.post(BASE + "/{p}/work-out", ctx -> onPeriod(ctx, PERM_FINANCES, "open", ( store, p ) -> workOut(store, p)));
		site.post(BASE + "/{p}/approve", ctx -> onPeriod(ctx, TOP_ROLE, "open", ( store, p ) ->
			   Sql.update(store, "update pay_periods set status = 'approved', approved_by = ?, approved = now() where studio_id = {studio} and id = ?", SignedIn.adminID(), p.id())));
		site.post(BASE + "/{p}/reopen", ctx -> onPeriod(ctx, TOP_ROLE, "approved", ( store, p ) ->
			   Sql.update(store, "update pay_periods set status = 'open', approved_by = null, approved = null where studio_id = {studio} and id = ?", p.id())));
		site.post(BASE + "/{p}/paid", ctx -> onPeriod(ctx, PERM_FINANCES, "approved", ( store, p ) -> {
			String how = PAID_HOW.contains(form(ctx, "how")) ? form(ctx, "how") : "Other";
			if ( Sql.update(store, "update pay_periods set status = 'paid', paid_how = ?, paid_by = ?, paid = now() where studio_id = {studio} and id = ? and status = 'approved'", how, SignedIn.adminID(), p.id()) == 0 ) return;
			long total = total(store, p.id(), null);
			if ( total > 0 ) Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":payroll:" + p.id()), Core.Utilities.Chronos.today(), "Payroll " + p.label() + " (" + how + ")", SignedIn.adminID(), null,
				   List.of(new Ledger.Line(Ledger.account(store, "payroll"), total, null), new Ledger.Line(Ledger.account(store, how.equals("Cash") ? "cash" : "bank"), -total, null))));
			ServerMain.LOG.info("Payroll paid: studio=" + ServerMain.studioKey(ctx) + " period=" + p.id() + " cents=" + total + " admin=" + SignedIn.adminID());
		}));

	}

	/** True when the signed-in person's pay is worked out here (for the menu's My pay). */
	static boolean paid () {

		PostgresStore store = Uploads.store();
		try {
			if ( store == null || SignedIn.adminID() == null ) return false;
			adopt(store);
			return Sql.one(store, "select count(*) from pay_setups where studio_id = {studio} and admin = ?", SignedIn.adminID()) > 0;
		} catch ( Exception e ) { // only decides whether the menu shows My pay
			ServerMain.LOG.warning("Payroll menu check failed: " + e);
			return false;
		}

	}

	/** Every pay line, for the studio's own download when it leaves. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder csv = new StringBuilder("period_start,period_end,status,person,kind,about,day,minutes,amount,reason\n");
		for ( Object[] r : Sql.rows(store, "select p.starts, p.ends, p.status, l.admin, l.kind, l.about, l.day, l.minutes, l.cents, l.reason from pay_lines l join pay_periods p on p.id = l.period_id "
			   + "where l.studio_id = {studio} order by p.starts, l.admin, l.id") )
			csv.append(String.join(",", java.util.stream.Stream.of(String.valueOf(r[0]), String.valueOf(r[1]), (String) r[2], name((String) r[3]), (String) r[4], (String) r[5], r[6] == null ? "" : String.valueOf(r[6]),
				   r[7] == null ? "" : String.valueOf(r[7]), Payments.dollars(((Number) r[8]).longValue()), r[9] == null ? "" : (String) r[9]).map(Rosters::cell).toList())).append('\n');
		return csv.toString();

	}

	private static final List<String> COLUMNS = List.of("Day", "What", "Hours", "Amount", "Note");

	private static List<View.Cell> cells ( Line l ) {

		String note = String.join(" · ", java.util.stream.Stream.of(l.reason() == null ? null : l.source() == null ? l.reason() : "Changed: " + l.reason(), l.flag() == null ? null : "Flagged: " + l.flag())
			   .filter(java.util.Objects::nonNull).toList());
		return List.of(View.Cell.of(l.day() == null ? "" : l.day().format(StudentPages.DAY)), View.Cell.of(KINDS.get(l.kind()) + ": " + l.about()),
			   View.Cell.of(l.minutes() == null ? "" : hours(l.minutes() / 60.0)), View.Cell.of(Ledger.money(l.cents())), new View.Cell(note, null, l.flag() != null));

	}

	// ---- working out a period ----

	/** The period's automatic lines again from the schedule; lines staff changed or added stay. */
	static void workOut ( PostgresStore store, Period p ) throws Exception {

		Settings settings = settings(store);
		long days = ChronoUnit.DAYS.between(p.starts(), p.ends()) + 1;
		Map<String, Schedule> schedules = new HashMap<>();
		// periods approved before their last day: work on the days after the approval is checked again here (added or cancelled since)
		List<Object[]> early = Sql.rows(store, "select id, starts, ends, approved from pay_periods where studio_id = {studio} and status <> 'open' and approved is not null and ends < ? and ends >= ?",
			   Date.valueOf(p.starts()), Date.valueOf(p.starts().minusDays(400)));
		for ( var e : setups(store).entrySet() ) {
			String admin = e.getKey();
			Terms t = e.getValue();
			// only people still set up: someone removed keeps the lines they earned; changed and flagged lines stay too
			Sql.update(store, "delete from pay_lines where studio_id = {studio} and period_id = ? and admin = ? and source is not null and changed_by is null and flag is null", p.id(), admin);
			List<Object[]> lines = new ArrayList<>(); // kind, source, about, day, minutes, cents
			if ( t.type().equals("office") ) {
				int minutes = (int) Math.round(t.hours() * 60 * days / 7.0);
				lines.add(new Object[]{ "office", "office", hours(t.hours()) + " hours a week", null, minutes, Math.round(minutes * t.rate() / 60.0) });
			} else if ( !t.type().equals("hourly") )
				lines.add(new Object[]{ "salary", "salary", "Yearly salary, one period's share", null, null, Math.round(t.salary() / (double) perYear(settings.period())) });
			lines.addAll(dated(store, admin, t, settings, p.starts(), p.ends(), schedules));
			for ( Object[] q : early ) lines.addAll(late(store, admin, t, settings, p, q, schedules));
			for ( Object[] l : lines )
				Sql.update(store, "insert into pay_lines (studio_id, period_id, admin, kind, source, about, day, minutes, cents) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?) "
					   + "on conflict (period_id, admin, source) do nothing", p.id(), admin, l[0], l[1], l[2], l[3] == null ? null : Date.valueOf((LocalDate) l[3]), l[4], l[5]);
		}

	}

	/** The schedule and the live substitutes for some days, read once per work-out. */
	private record Schedule( List<PdfSchedule.Slot> slots, List<Object[]> subs ) { }

	/** What someone earns from the dated work between from and to: classes, rehearsals, subs, meetings, masterclasses, lessons. */
	private static List<Object[]> dated ( PostgresStore store, String admin, Terms t, Settings settings, LocalDate from, LocalDate to, Map<String, Schedule> schedules ) throws Exception {

		List<Object[]> lines = new ArrayList<>();
		if ( !t.type().equals("office") ) {
			boolean hourly = t.type().equals("hourly");
			String me = teacherOf(admin);
			if ( me != null ) {
				Schedule sc = schedules.computeIfAbsent(from + "|" + to, k -> {
					try {
						return new Schedule(CalendarFeed.slots(from, to),
							   Sql.rows(store, "select class_name, day, teacher from substitutes where studio_id = {studio} and status = 'asked' and day between ? and ?", Date.valueOf(from), Date.valueOf(to)));
					} catch ( Exception ex ) {
						throw new IllegalStateException(ex);
					}
				});
				for ( PdfSchedule.Slot s : sc.slots() ) {
					if ( s.cancelled() || s.start() == null || s.end() == null || !List.of(PdfSchedule.CLASSES, PdfSchedule.ONE_OFF, PdfSchedule.REHEARSALS).contains(s.kind())
						   || SchedulesRegistry.teachers(s.teacher()).stream().noneMatch(me::equalsIgnoreCase) ) continue;
					boolean sub = sc.subs().stream().anyMatch(r -> s.name().equals(r[0]) && s.date().equals(((Date) r[1]).toLocalDate()) && me.equalsIgnoreCase((String) r[2]));
					int minutes = (int) ChronoUnit.MINUTES.between(s.start(), s.end());
					lines.add(new Object[]{ sub ? "substitute" : s.kind().equals(PdfSchedule.REHEARSALS) ? "rehearsal" : "class", s.kind() + "|" + s.name() + "|" + s.date() + "|" + s.start(), s.name(), s.date(),
						   minutes, hourly ? Math.round(minutes * t.rate() / 60.0) : 0L });
				}
			}
			for ( Meetings.Slot m : Meetings.slots(store, " and teacher = ? and account is not null and starts >= ? and starts < ?", admin,
				   java.sql.Timestamp.from(from.atStartOfDay(Core.Utilities.Chronos.zone()).toInstant()), java.sql.Timestamp.from(to.plusDays(1).atStartOfDay(Core.Utilities.Chronos.zone()).toInstant())) )
				lines.add(new Object[]{ "meeting", "meeting|" + m.id(), "Meeting with a family", m.starts().atZone(Core.Utilities.Chronos.zone()).toLocalDate(), m.minutes(),
					   hourly ? Math.round(m.minutes() * t.rate() / 60.0) : 0L });
		}
		for ( Object[] r : Sql.rows(store, "select id, title, day, studio_fee from masterclasses where studio_id = {studio} and studio_teacher = ? and studio_fee > 0 and day between ? and ?",
			   admin, Date.valueOf(from), Date.valueOf(to)) )
			lines.add(new Object[]{ "masterclass", "masterclass|" + r[0], (String) r[1], ((Date) r[2]).toLocalDate(), null, ((Number) r[3]).longValue() });
		for ( Object[] r : Sql.rows(store, "select id, day, starts, ends, cents from lessons where studio_id = {studio} and teacher = ? and status = 'on' and day between ? and ?",
			   admin, Date.valueOf(from), Date.valueOf(to)) ) {
			long cents = ((Number) r[4]).longValue();
			lines.add(new Object[]{ "lesson", "lesson|" + r[0], "Private lesson" + (settings.lessonShare() == 0 ? "" : " (less the studio's " + settings.lessonShare() + "%)"), ((Date) r[1]).toLocalDate(),
				   (int) ChronoUnit.MINUTES.between(((java.sql.Time) r[2]).toLocalTime(), ((java.sql.Time) r[3]).toLocalTime()), cents - Math.round(cents * settings.lessonShare() / 100.0) });
		}
		return lines;

	}

	/**
	 * A period approved before it ended paid its last days from the schedule as it stood then. What changed on those days
	 * since lands in this period: work added since is paid, work cancelled since is taken back. Each difference is settled
	 * once: a later period skips what another period already settled.
	 */
	private static List<Object[]> late ( PostgresStore store, String admin, Terms t, Settings settings, Period p, Object[] q, Map<String, Schedule> schedules ) throws Exception {

		long qid = ((Number) q[0]).longValue();
		LocalDate ends = ((Date) q[2]).toLocalDate(), from = ((java.sql.Timestamp) q[3]).toInstant().atZone(Core.Utilities.Chronos.zone()).toLocalDate().plusDays(1);
		if ( from.isAfter(ends) ) return List.of();
		String label = ((Date) q[1]).toLocalDate().format(StudentPages.DAY) + " – " + ends.format(StudentPages.DAY);
		Map<String, Object[]> had = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select source, kind, about, day, minutes, cents from pay_lines where studio_id = {studio} and period_id = ? and admin = ? and source is not null and day between ? and ? and kind in ('class', 'rehearsal', 'substitute', 'meeting', 'masterclass', 'lesson')",
			   qid, admin, Date.valueOf(from), Date.valueOf(ends)) )
			had.put((String) r[0], r);
		java.util.Set<String> settled = new java.util.HashSet<>();
		for ( Object[] r : Sql.rows(store, "select source from pay_lines where studio_id = {studio} and admin = ? and period_id <> ? and (source like ? or source like ?)",
			   admin, p.id(), "late|" + qid + "|%", "undo|" + qid + "|%") )
			settled.add((String) r[0]);
		List<Object[]> out = new ArrayList<>();
		java.util.Set<String> now = new java.util.HashSet<>();
		for ( Object[] l : dated(store, admin, t, settings, from, ends, schedules) ) {
			now.add((String) l[1]);
			String source = "late|" + qid + "|" + l[1];
			if ( !had.containsKey((String) l[1]) && !settled.contains(source) )
				out.add(new Object[]{ l[0], source, l[2] + " (after " + label + " was approved)", l[3], l[4], l[5] });
		}
		for ( Object[] r : had.values() ) {
			String source = "undo|" + qid + "|" + r[0];
			if ( !now.contains((String) r[0]) && !settled.contains(source) )
				out.add(new Object[]{ r[1], source, "Taken back: " + r[2] + " was cancelled after " + label + " was approved", ((Date) r[3]).toLocalDate(),
					   r[4] == null ? null : -((Number) r[4]).intValue(), -((Number) r[5]).longValue() });
		}
		return out;

	}

	/** The first and last day of the period holding day. */
	static LocalDate[] range ( Settings s, LocalDate day ) {

		return switch ( s.period() ) {
			case "monthly" -> new LocalDate[]{ day.withDayOfMonth(1), day.withDayOfMonth(day.lengthOfMonth()) };
			case "semimonthly" -> day.getDayOfMonth() <= 15 ? new LocalDate[]{ day.withDayOfMonth(1), day.withDayOfMonth(15) } : new LocalDate[]{ day.withDayOfMonth(16), day.withDayOfMonth(day.lengthOfMonth()) };
			default -> {
				int length = s.period().equals("weekly") ? 7 : 14;
				LocalDate starts = s.anchor().plusDays(Math.floorDiv(ChronoUnit.DAYS.between(s.anchor(), day), length) * length);
				yield new LocalDate[]{ starts, starts.plusDays(length - 1) };
			}
		};

	}

	private static int perYear ( String period ) { return switch ( period ) { case "weekly" -> 52; case "biweekly" -> 26; case "semimonthly" -> 24; default -> 12; }; }

	// ---- reading ----

	static Settings settings ( PostgresStore store ) throws Exception {

		List<Object[]> rows = Sql.rows(store, "select period, anchor, lesson_share from pay_settings where studio_id = {studio}");
		if ( rows.isEmpty() ) return new Settings("biweekly", LocalDate.of(2027, 1, 4).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), 0);
		return new Settings((String) rows.getFirst()[0], ((Date) rows.getFirst()[1]).toLocalDate(), ((Number) rows.getFirst()[2]).intValue());

	}

	/** Each person whose pay is set, by admin ID, unsealed. */
	static Map<String, Terms> setups ( PostgresStore store ) throws Exception {

		adopt(store);
		Map<String, Terms> all = new LinkedHashMap<>();
		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		for ( Object[] r : Sql.rows(store, "select admin, terms from pay_setups where studio_id = {studio} order by admin") ) {
			String key = (String) r[0];
			if ( key.startsWith(TEACHER) ? !teachers().getOrderedIDs().contains(key.substring(TEACHER.length())) : !admins.getOrderedIDs().contains(key) ) continue;
			JsonNode t = JSON.readTree(new String(store.open((byte[]) r[1], "pay:" + r[0]), StandardCharsets.UTF_8));
			all.put((String) r[0], new Terms(t.path("type").asText(), t.path("rate").asLong(), t.path("salary").asLong(), t.path("hours").asDouble()));
		}
		return all;

	}

	private static List<Period> periods ( PostgresStore store, String more, Object... values ) throws Exception {

		List<Period> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, starts, ends, status, approved_by, paid_how from pay_periods where studio_id = {studio} " + more, values) )
			list.add(new Period(((Number) r[0]).longValue(), ((Date) r[1]).toLocalDate(), ((Date) r[2]).toLocalDate(), (String) r[3], (String) r[4], (String) r[5]));
		return list;

	}

	private static Period period ( PostgresStore store, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : periods(store, "and id = ?", Long.parseLong(id)).stream().findFirst().orElse(null);

	}

	/** The period's lines, for one person or (admin null) everyone. */
	private static List<Line> lines ( PostgresStore store, long period, String admin ) throws Exception {

		List<Line> list = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, admin, kind, source, about, day, minutes, cents, reason, changed_by, flag from pay_lines where studio_id = {studio} and period_id = ?"
			   + (admin == null ? "" : " and admin = ?") + " order by admin, day nulls first, id", admin == null ? new Object[]{ period } : new Object[]{ period, admin }) )
			list.add(new Line(((Number) r[0]).longValue(), (String) r[1], (String) r[2], (String) r[3], (String) r[4], r[5] == null ? null : ((Date) r[5]).toLocalDate(),
				   r[6] == null ? null : ((Number) r[6]).intValue(), ((Number) r[7]).longValue(), (String) r[8], (String) r[9], (String) r[10]));
		return list;

	}

	private static Line line ( PostgresStore store, Period p, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : lines(store, p.id(), null).stream().filter(l -> l.id() == Long.parseLong(id)).findFirst().orElse(null);

	}

	/** One of the signed-in person's own lines in an open period, unflagged, or null. */
	private static Line mine ( PostgresStore store, String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		List<Object[]> r = Sql.rows(store, "select l.period_id from pay_lines l join pay_periods p on p.id = l.period_id where l.studio_id = {studio} and l.id = ? and l.admin = ? and p.status = 'open' "
			   + "and l.flag is null", Long.parseLong(id), SignedIn.adminID());
		if ( r.isEmpty() ) return null;
		Period p = period(store, String.valueOf(r.getFirst()[0]));
		return line(store, p, id);

	}

	private static long total ( PostgresStore store, long period, String admin ) throws Exception {

		Long t = Sql.one(store, "select coalesce(sum(cents), 0) from pay_lines where studio_id = {studio} and period_id = ?", period);
		return t == null ? 0 : t;

	}

	private static long sum ( List<Line> lines, String... kinds ) { return lines.stream().filter(l -> List.of(kinds).contains(l.kind())).mapToLong(Line::cents).sum(); }

	private static String hours ( List<Line> lines, String... kinds ) {

		int minutes = lines.stream().filter(l -> List.of(kinds).contains(l.kind()) && l.minutes() != null).mapToInt(Line::minutes).sum();
		return minutes == 0 ? "" : hours(minutes / 60.0);

	}

	private static String hours ( double h ) { return new java.math.BigDecimal(h).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }

	private static String state ( Period p ) {

		return switch ( p.status() ) {
			case "approved" -> "Approved, not paid yet";
			case "paid" -> "Paid (" + p.paidHow() + ")";
			default -> "Open";
		};

	}

	// ---- people ----

	/**
	 * Someone paid is either a staff account (its admin ID) or a teacher from the Teachers list with no sign-in
	 * (TEACHER + their teacher ID): many studios pay contract teachers who never sign in. Once that teacher is linked to
	 * an account, their pay setup and lines move to the account (see adopt), so they see them under My pay.
	 */
	static final String TEACHER = "teacher-";

	private static Entities.TopLevelEntities.TeachersRegistry teachers () { return EntityMapper.get(Entities.TopLevelEntities.TeachersRegistry.class); }

	/** The person's name: their teacher entry's name if linked, else their username. */
	static String name ( String key ) {

		if ( !key.startsWith(TEACHER) ) return Meetings.teacherName(key);
		String full = teachers().getFullName(key.substring(TEACHER.length()));
		return full == null || full.isBlank() ? "A teacher" : full;

	}

	private static String teacherOf ( String key ) {

		if ( key.startsWith(TEACHER) ) return teachers().getOrderedIDs().contains(key.substring(TEACHER.length())) ? teachers().getFullName(key.substring(TEACHER.length())) : null;
		String mine = teachers().linkedTo(key);
		return mine == null ? null : teachers().getFullName(mine);

	}

	/** Who can be paid, key to label: active staff accounts, then active teachers with no account ("Name (no sign-in)"). */
	static Map<String, String> people () {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		Map<String, String> all = new LinkedHashMap<>();
		admins.getOrderedIDs().stream().filter(admins::isActive).sorted(java.util.Comparator.comparing(Payroll::name, String.CASE_INSENSITIVE_ORDER)).forEach(id -> all.put(id, name(id)));
		var t = teachers();
		java.util.Set<String> linked = new java.util.HashSet<>();
		for ( String id : admins.getOrderedIDs() ) if ( t.linkedTo(id) != null ) linked.add(t.linkedTo(id));
		t.getOrderedIDs().stream().filter(id -> t.isActive(id) && !linked.contains(id)).sorted(java.util.Comparator.comparing(t::getFullName, String.CASE_INSENSITIVE_ORDER))
			   .forEach(id -> all.put(TEACHER + id, t.getFullName(id) + " (no sign-in)"));
		return all;

	}

	/** Those who teach: teacher and top-role accounts, then teachers with no account (for a masterclass's studio teacher). */
	static Map<String, String> teaching () {

		Map<String, String> all = new LinkedHashMap<>(), accounts = Meetings.teachers();
		people().forEach(( k, v ) -> { if ( k.startsWith(TEACHER) || accounts.containsKey(k) ) all.put(k, v); });
		return all;

	}

	/** The key of the person picked by label, or null. */
	static String personNamed ( String label ) {

		return people().entrySet().stream().filter(e -> e.getValue().equals(label)).map(Map.Entry::getKey).findFirst().orElse(null);

	}

	/**
	 * A teacher paid without a sign-in who has since been linked to an account: their setup and lines move to the
	 * account (a setup the account already has wins), so nothing is worked out twice and My pay shows their history.
	 */
	private static void adopt ( PostgresStore store ) throws Exception {

		java.util.Set<String> keys = new java.util.TreeSet<>();
		for ( Object[] r : Sql.rows(store, "select admin from pay_setups where studio_id = {studio} and admin like ? union select admin from pay_lines where studio_id = {studio} and admin like ? "
			   + "union select studio_teacher from masterclasses where studio_id = {studio} and studio_teacher like ?", TEACHER + "%", TEACHER + "%", TEACHER + "%") )
			keys.add((String) r[0]);
		if ( keys.isEmpty() ) return;
		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		for ( String key : keys ) {
			String teacher = key.substring(TEACHER.length());
			String admin = admins.getOrderedIDs().stream().filter(id -> teacher.equals(teachers().linkedTo(id))).findFirst().orElse(null);
			if ( admin == null ) continue;
			for ( Object[] r : Sql.rows(store, "select terms from pay_setups where studio_id = {studio} and admin = ?", key) )
				Sql.update(store, "insert into pay_setups (studio_id, admin, terms) values ({studio}, ?, ?) on conflict (studio_id, admin) do nothing", admin, store.seal(store.open((byte[]) r[0], "pay:" + key), "pay:" + admin));
			Sql.update(store, "delete from pay_setups where studio_id = {studio} and admin = ?", key);
			Sql.update(store, "update pay_lines l set admin = ? where studio_id = {studio} and admin = ? "
				   + "and not exists (select 1 from pay_lines o where o.period_id = l.period_id and o.admin = ? and o.source is not distinct from l.source)", admin, key, admin);
			Sql.update(store, "update masterclasses set studio_teacher = ? where studio_id = {studio} and studio_teacher = ?", admin, key);
			ServerMain.LOG.info("Payroll: teacher " + teacher + " now signs in as " + admin + "; their pay moved to the account");
		}

	}


	// ---- small helpers ----

	private interface Change { void apply ( PostgresStore store, Period p ) throws Exception; }

	private static void onPeriod ( Context ctx, EntityField permission, String status, Change change ) throws Exception {

		if ( !Web.allowed(ctx, permission) ) return;
		PostgresStore store = Uploads.store();
		Period p = store == null ? null : period(store, ctx.pathParam("p"));
		if ( p == null || !p.status().equals(status) ) {
			Web.notFound(ctx);
			return;
		}
		change.apply(store, p);
		ctx.redirect(BASE + "/" + p.id());

	}

	private static Long cents ( String text ) {

		String t = text.replace("$", "").replace(",", "").strip();
		return t.matches("\\d{1,7}(\\.\\d{1,2})?") ? Ledger.cents(t) : null;

	}

	private static LocalDate iso ( String text ) {

		try {
			return LocalDate.parse(text);
		} catch ( RuntimeException e ) {
			return null;
		}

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
