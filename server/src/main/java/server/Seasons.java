package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.FormsRegistry;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static Core.Utilities.DataConstants.*;

/**
 * Season registration. Staff with Students set up a season: its dates, the levels it's open to, the forms to sign, an
 * optional fee per dancer with a family cap, and when registration opens and closes. Families register each dancer from
 * their page once the forms are signed; the fee goes on the account (paid like any balance). Staff see who hasn't
 * registered and email their parents a reminder.
 */
final class Seasons {

	private Seasons () { }

	private static final String BASE = "/students/seasons";

	record Season( long id, String name, LocalDate starts, LocalDate ends, LocalDate opens, LocalDate closes, List<String> levels, List<String> forms, long fee, Long cap ) {

		boolean openNow ( LocalDate today ) { return !today.isBefore(opens) && !today.isAfter(closes); }

		boolean takes ( String level ) { return levels.isEmpty() || levels.contains(level); }

		String dates () { return starts.format(StudentPages.DAY) + " to " + ends.format(StudentPages.DAY); }

	}

	static void register ( Web.Site site ) {

		site.get(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			List<View.Row> rows = new ArrayList<>();
			for ( Season s : seasons(store, "") )
				rows.add(new View.Row(List.of(View.Cell.link(s.name(), BASE + "/" + s.id()), View.Cell.of(s.dates()),
					   View.Cell.of(s.opens().format(StudentPages.DAY) + " to " + s.closes().format(StudentPages.DAY)), View.Cell.of(String.valueOf(registered(store, s.id()).size()))), List.of()));
			List<String> forms = signable();
			List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("name", "Season", "", null), new View.Filter("starts", "Starts", "", null, "date"),
				   new View.Filter("ends", "Ends", "", null, "date"), new View.Filter("opens", "Registration opens", "", null, "date"),
				   new View.Filter("closes", "Registration closes", "", null, "date"),
				   new View.Filter("levels", "Open to these levels (none ticked: every level)", "", Rosters.levelOrder(), "checks"),
				   new View.Filter("fee", "Fee per dancer (optional)", "", null), new View.Filter("cap", "Most a family pays (optional)", "", null)));
			if ( !forms.isEmpty() ) fields.add(new View.Filter("forms", "Forms to sign first", "", forms.stream().map(f -> forms().title(f)).toList(), "checks"));
			Web.render(ctx, new View("Season Registration", null).add(View.Block.table(null, new View.Table(List.of("Season", "Dates", "Registration", "Registered"), rows, "No seasons yet."), List.of()))
				   .add(View.Block.form("New season", "Families register each dancer from their page between the opening and closing dates, once the forms are signed. The fee goes on their account.",
					   new View.Inline(BASE, fields, "Add the season"))));
		});
		site.post(BASE, ctx -> {
			PostgresStore store = store(ctx);
			if ( store == null ) return;
			String name = ctx.formParam("name");
			LocalDate starts = day(ctx, "starts"), ends = day(ctx, "ends"), opens = day(ctx, "opens"), closes = day(ctx, "closes");
			Long fee = MasterclassPages.cents(blank(ctx.formParam("fee"))), cap = MasterclassPages.cents(blank(ctx.formParam("cap")));
			if ( name == null || name.isBlank() || name.strip().length() > 100 || starts == null || ends == null || opens == null || closes == null || ends.isBefore(starts)
				   || closes.isBefore(opens) || fee == null || cap == null ) {
				refuse(ctx, BASE, "Enter the season's name, its dates and the registration dates (each end on or after its start), and amounts like 25 or 25.50.");
				return;
			}
			List<String> levels = ctx.formParams("levels").stream().filter(Rosters.levelOrder()::contains).distinct().toList();
			Map<String, String> byTitle = signable().stream().collect(Collectors.toMap(f -> forms().title(f), f -> f, ( a, b ) -> a));
			List<String> forms = ctx.formParams("forms").stream().map(byTitle::get).filter(java.util.Objects::nonNull).distinct().toList();
			Long id = Sql.one(store, "insert into seasons (studio_id, name, starts, ends, opens, closes, levels, forms, fee_cents, family_cap_cents) values ({studio}, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
				   name.strip(), starts, ends, opens, closes, String.join("\n", levels), String.join("\n", forms), fee, cap == 0 ? null : cap);
			ServerMain.LOG.info("Season added: studio=" + ServerMain.studioKey(ctx) + " season=" + id + " admin=" + control.Session.adminName());
			ctx.redirect(BASE + "/" + id);
		});
		site.get(BASE + "/{season}", ctx -> {
			PostgresStore store = store(ctx);
			Season s = store == null ? null : season(ctx, store);
			if ( s == null ) return;
			Map<String, Long> done = registered(store, s.id());
			List<View.Row> in = new ArrayList<>(), out = new ArrayList<>();
			for ( String student : done.keySet() )
				in.add(new View.Row(List.of(View.Cell.link(name(student), "/students/" + student), View.Cell.of(Ledger.money(done.get(student)))), List.of()));
			for ( String student : missing(store, s) ) out.add(new View.Row(List.of(View.Cell.link(name(student), "/students/" + student)), List.of()));
			Web.render(ctx, new View(s.name(), BASE).add(View.Block.facts(null, List.of(new View.Fact("Season", s.dates()),
					   new View.Fact("Registration", s.opens().format(StudentPages.DAY) + " to " + s.closes().format(StudentPages.DAY)),
					   new View.Fact("Levels", s.levels().isEmpty() ? "Every level" : String.join(", ", s.levels())),
					   new View.Fact("Forms", s.forms().isEmpty() ? "None" : s.forms().stream().filter(forms().getOrderedIDs()::contains).map(f -> forms().title(f)).collect(Collectors.joining(", "))),
					   new View.Fact("Fee", s.fee() == 0 ? "None" : Ledger.money(s.fee()) + " per dancer" + (s.cap() == null ? "" : ", at most " + Ledger.money(s.cap()) + " per family"))),
				   out.isEmpty() ? List.of() : List.of(View.Action.post("Email a reminder to families not registered", BASE + "/" + s.id() + "/remind"))))
				   .add(View.Block.table("Not registered", new View.Table(List.of("Dancer"), out, "Everyone has registered."), List.of()))
				   .add(View.Block.table("Registered", new View.Table(List.of("Dancer", "Fee"), in, "Nobody yet."), List.of())));
		});
		site.post(BASE + "/{season}/remind", ctx -> {
			PostgresStore store = store(ctx);
			Season s = store == null ? null : season(ctx, store);
			if ( s == null ) return;
			String studio = EntityMapper.get(ConfigEntity.class).studioName(), today = Core.Utilities.Chronos.today().toString();
			int sent = 0;
			for ( String student : missing(store, s) )
				for ( String parent : ParentPages.parents().parentsOf(student) ) {
					String email = ParentPages.parents().getFieldValue(parent, EMAIL);
					if ( !ParentPages.parents().isActive(parent) || !Mail.isAddress(email) ) continue;
					Mail.queue(store, studio, new Mail.Message(email, null, "Register " + name(student) + " for " + s.name(), "Hello,\n\n" + name(student) + " isn't registered for "
						   + s.name() + " (" + s.dates() + ") yet. Registration closes on " + s.closes().format(StudentPages.DAY) + ". Register on their page: " + site.origin(ctx)
						   + "/parent/children/" + student + "\n"), "season-remind:" + s.id() + ":" + student + ":" + parent + ":" + today);
					sent++;
				}
			ServerMain.LOG.info("Season reminders: studio=" + ServerMain.studioKey(ctx) + " season=" + s.id() + " emails=" + sent);
			ctx.redirect(BASE + "/" + s.id());
		});

		site.config().routes.post("/parent/children/{id}/seasons/{season}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store == null || !ParentPages.ownChild(ctx) ) return;
			String student = ctx.pathParam("id"), back = ParentPages.back(ctx);
			String season = ctx.pathParam("season");
			List<Season> found = season.matches("\\d{1,18}") ? seasons(store, " and id = " + Long.parseLong(season)) : List.of();
			Season s = found.isEmpty() ? null : found.getFirst();
			if ( s == null || !s.openNow(Core.Utilities.Chronos.today()) || !s.takes(Rosters.activeLevels().getOrDefault(student, null)) ) {
				Web.notFound(ctx);
				return;
			}
			if ( registered(store, s.id()).containsKey(student) ) {
				ctx.redirect(back);
				return;
			}
			if ( !unsigned(store, s, student).isEmpty() ) {
				refuse(ctx, back, "Sign the season's forms first.");
				return;
			}
			long family = Families.of(store, student);
			long paid = Sql.one(store, "select coalesce(sum(cents), 0) from season_registrations where studio_id = {studio} and season = ? and family_id = ?", s.id(), family);
			long fee = s.cap() == null ? s.fee() : Math.max(0, Math.min(s.fee(), s.cap() - paid));
			String entry = fee == 0 ? null : EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, java.math.BigDecimal.valueOf(fee, 2).toPlainString(), "Registration: " + s.name(), "season registration");
			Sql.update(store, "insert into season_registrations (studio_id, season, student_id, family_id, cents, entry, registered_by) values ({studio}, ?, ?, ?, ?, ?, ?)",
				   s.id(), student, family, fee, entry, ParentPages.signedIn(ctx));
			ServerMain.LOG.info("Season registered: studio=" + ServerMain.studioKey(ctx) + " season=" + s.id() + " student=" + student + " cents=" + fee);
			ctx.redirect(back);
		}));

	}

	/** On a child's page: the seasons open for them now, registered or what's left to do. Null when there are none. */
	static View.Block forPortal ( Context ctx, PostgresStore store, String student ) throws Exception {

		if ( store == null ) return null;
		LocalDate today = Core.Utilities.Chronos.today();
		String level = Rosters.activeLevels().get(student), back = ParentPages.back(ctx);
		List<View.Row> rows = new ArrayList<>();
		for ( Season s : seasons(store, "") ) {
			if ( level == null || !s.openNow(today) || !s.takes(level) ) continue;
			List<String> left = unsigned(store, s, student);
			Long paid = registered(store, s.id()).get(student);
			String status = paid != null ? "Registered" + (paid > 0 ? " (" + Ledger.money(paid) + " on the account)" : "")
				   : !left.isEmpty() ? "Sign first: " + left.stream().map(f -> forms().title(f)).collect(Collectors.joining(", "))
				   : "Open until " + s.closes().format(StudentPages.DAY) + (s.fee() > 0 ? " · " + Ledger.money(s.fee()) + " fee" + (s.cap() == null ? "" : ", at most " + Ledger.money(s.cap()) + " per family") : "");
			List<View.Action> actions = paid != null ? List.of() : !left.isEmpty() ? List.of(View.Action.link("Read and sign", back + "/forms/" + left.getFirst()))
				   : List.of(View.Action.post("Register", back + "/seasons/" + s.id()));
			rows.add(new View.Row(List.of(View.Cell.of(s.name() + " (" + s.dates() + ")"), paid == null && left.isEmpty() ? new View.Cell(status, null, true) : View.Cell.of(status)), actions));
		}
		return rows.isEmpty() ? null : View.Block.table("Season registration", new View.Table(List.of("Season", "Status"), rows, ""), List.of());

	}

	// ---- data ----

	private static List<Season> seasons ( PostgresStore store, String where ) throws Exception {

		List<Season> found = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, name, starts, ends, opens, closes, levels, forms, fee_cents, family_cap_cents from seasons where studio_id = {studio}" + where + " order by opens desc, id desc") )
			found.add(new Season(((Number) r[0]).longValue(), (String) r[1], date(r[2]), date(r[3]), date(r[4]), date(r[5]), lines(r[6]), lines(r[7]), ((Number) r[8]).longValue(),
				   r[9] == null ? null : ((Number) r[9]).longValue()));
		return found;

	}

	/** Who registered for the season, with the fee they were charged. */
	private static Map<String, Long> registered ( PostgresStore store, long season ) throws Exception {

		Map<String, Long> found = new java.util.LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select student_id, cents from season_registrations where studio_id = {studio} and season = ? order by at", season) )
			found.put((String) r[0], ((Number) r[1]).longValue());
		return found;

	}

	/** Active dancers at the season's levels who haven't registered. */
	private static List<String> missing ( PostgresStore store, Season s ) throws Exception {

		Set<String> done = registered(store, s.id()).keySet();
		return Rosters.activeLevels().entrySet().stream().filter(e -> s.takes(e.getValue()) && !done.contains(e.getKey())).map(Map.Entry::getKey).toList();

	}

	/** The season's forms (still in use) the dancer hasn't finished signing. */
	private static List<String> unsigned ( PostgresStore store, Season s, String student ) throws Exception {

		List<String> left = new ArrayList<>();
		for ( String form : s.forms() )
			if ( forms().getOrderedIDs().contains(form) && forms().isActive(form)
				   && !FormPages.missing(form, student, FormPages.signedNow(store, form).getOrDefault(student, List.of())).isEmpty() ) left.add(form);
		return left;

	}

	/** Forms in use that every student can sign (for everyone, or optional). */
	private static List<String> signable () {

		return forms().active().stream().filter(f -> FormsRegistry.EVERYONE.equals(forms().neededBy(f)) || FormsRegistry.OPTIONAL.equals(forms().neededBy(f))).toList();

	}

	// ---- helpers ----

	private static FormsRegistry forms () { return EntityMapper.get(FormsRegistry.class); }

	private static PostgresStore store ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.notFound(ctx);
		return store;

	}

	private static Season season ( Context ctx, PostgresStore store ) throws Exception {

		String id = ctx.pathParam("season");
		List<Season> found = id.matches("\\d{1,18}") ? seasons(store, " and id = " + Long.parseLong(id)) : List.of();
		if ( found.isEmpty() ) Web.notFound(ctx);
		return found.isEmpty() ? null : found.getFirst();

	}

	private static LocalDate day ( Context ctx, String field ) { return StudentPages.date(ctx.formParam(field), null); }

	private static LocalDate date ( Object value ) { return ((java.sql.Date) value).toLocalDate(); }

	private static List<String> lines ( Object value ) { return Arrays.stream(String.valueOf(value).split("\n")).filter(v -> !v.isBlank()).toList(); }

	private static String blank ( String value ) { return value == null ? "" : value.strip(); }

	private static String name ( String student ) {

		var s = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getMapForID(student);
		return s.get(FIRST_NAME) + " " + s.get(LAST_NAME);

	}

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(HttpStatus.BAD_REQUEST);
		Web.render(ctx, new View("Not done", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

}
