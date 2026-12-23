package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Show auditions on the web. The studio sets one up (rubric, judges, the show's roles with their spots and weights),
 * dancers sign up for roles (students from the parent portal, outside dancers on a public link, paying the fee by card),
 * numbers print for the door, judges mark each dancer from a phone during the class or after, and the roles page
 * ranks the dancers per role, marks the recommended ones, runs the optional callbacks and casts, after a review, into
 * the show. The callback list and the cast list are each published to the portal. Running it needs Auditions.
 */
final class ShowAuditionPages {

	private ShowAuditionPages () { }

	private static final String BASE = "/auditions/shows";

	static void register ( Web.Site site ) {

		LoginLimiter signups = new LoginLimiter();
		site.get(BASE, ShowAuditionPages::list);
		site.post(BASE, ctx -> run(ctx, null, ( store, a ) -> {
			String name = form(ctx, "name"), production = form(ctx, "production"), date = form(ctx, "date");
			LocalDate held = date(date);
			if ( name.isEmpty() || name.length() > 100 || !productions().productionExists(production) || !date.isEmpty() && held == null )
				return refuse(ctx, BASE, "An audition needs a name, its show, and a date as MM/DD/YYYY (or none yet).");
			return BASE + "/" + ShowAuditions.create(store, name, production, held, form(ctx, "details"));
		}));
		site.get(BASE + "/{a}", ShowAuditionPages::overview);
		site.post(BASE + "/{a}/settings", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			long fee;
			try {
				fee = form(ctx, "fee").isEmpty() ? 0 : Ledger.cents(form(ctx, "fee").replace("$", ""));
			} catch ( RuntimeException e ) {
				fee = -1;
			}
			if ( fee < 0 || fee > 100_000 || form(ctx, "judges").length() > 300 || form(ctx, "details").length() > 300 ) return refuse(ctx, page(a), "The fee is $0 to $1,000; keep judges and details short.");
			Sql.update(store, "update show_auditions set outside = ?, fee = ?, open = ?, judges = ?, details = ? where studio_id = {studio} and id = ?", "Yes".equals(ctx.formParam("outside")), fee,
				   !"Closed".equals(ctx.formParam("open")), form(ctx, "judges"), form(ctx, "details"), a.id());
			return page(a);
		}));
		site.post(BASE + "/{a}/rubric", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			List<ShowAuditions.Category> rubric = new ArrayList<>(a.rubric());
			if ( ctx.queryParam("remove") != null ) rubric.removeIf(c -> c.name().equals(ctx.queryParam("remove")));
			else {
				String name = form(ctx, "category"), max = form(ctx, "max");
				if ( name.isEmpty() || name.length() > 40 || name.contains(",") || name.contains("=") || !max.matches("[1-9]\\d?") || rubric.stream().anyMatch(c -> c.name().equals(name)) )
					return refuse(ctx, page(a), "A category needs a new name (no commas) and a top mark from 1 to 99.");
				rubric.add(new ShowAuditions.Category(name, Integer.parseInt(max)));
			}
			Sql.update(store, "update show_auditions set rubric = ? where studio_id = {studio} and id = ?", ShowAuditions.json(rubric), a.id());
			return page(a);
		}));
		site.post(BASE + "/{a}/roles", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			if ( ctx.queryParam("remove") != null ) {
				Sql.update(store, "delete from audition_roles where studio_id = {studio} and audition_id = ? and role = ?", a.id(), ctx.queryParam("remove"));
				return page(a);
			}
			String role = form(ctx, "role"), spots = form(ctx, "spots");
			var weights = ShowAuditions.weights(form(ctx, "weights"), a.rubric());
			if ( a.production() == null || !production(a.production()).roleExists(role) || !spots.matches("[1-9]\\d?") || weights == null )
				return refuse(ctx, page(a), "Choose one of the show's roles, how many dancers it needs, and weights like \"Performance=2\" (categories not listed count once).");
			ShowAuditions.role(store, a.id(), role, Integer.parseInt(spots), weights);
			return page(a);
		}));
		site.post(BASE + "/{a}/dancers", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			String student = students().getOrderedIDs().stream().filter(s -> (students().getDisplay(s) + " · " + s).equals(ctx.formParam("student"))).findFirst().orElse(null);
			List<String> roles = chosen(ctx, store, a);
			if ( student == null || roles.isEmpty() ) return refuse(ctx, page(a), "Choose a student and at least one role.");
			ShowAuditions.signUp(store, a.id(), student, null, students().getDisplay(student), null, null, null, roles, true);
			return page(a);
		}));
		site.post(BASE + "/{a}/dancers/{d}/withdraw", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			ShowAuditions.Auditioner d = dancer(store, a, ctx.pathParam("d"));
			if ( d == null ) return null;
			Sql.update(store, "update auditioners set withdrawn = true where studio_id = {studio} and id = ?", d.id());
			return page(a);
		}));
		site.get(BASE + "/{a}/numbers", ctx -> show(ctx, ( store, a ) -> {
			List<View.Row> rows = new ArrayList<>();
			for ( ShowAuditions.Auditioner d : ShowAuditions.auditioners(store, a.id()) )
				if ( d.number() != null && !d.withdrawn() ) rows.add(new View.Row(List.of(View.Cell.of("#" + d.number()), View.Cell.of(d.name()), View.Cell.of(d.student() == null ? "Outside" : "Student"),
					   View.Cell.of(String.join(", ", d.roles()))), List.of()));
			return new View(a.name() + ": numbers", page(a)).add(View.Block.table(a.details().isEmpty() ? null : a.details(), new View.Table(List.of("Number", "Dancer", "", "Trying out for"), rows, "No one signed up yet."), List.of()));
		}));
		site.get(BASE + "/{a}/judge", ctx -> show(ctx, ( store, a ) -> judging(ctx, store, a)));
		site.get(BASE + "/{a}/judge/{d}", ctx -> show(ctx, ( store, a ) -> markPage(ctx, store, a, null)));
		site.post(BASE + "/{a}/judge/{d}", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			ShowAuditions.Auditioner d = dancer(store, a, ctx.pathParam("d"));
			String judge = ctx.queryParam("judge");
			int round = "2".equals(ctx.queryParam("round")) ? 2 : 1;
			if ( d == null || judge == null || !a.judges().contains(judge) ) return null;
			Map<String, Double> scores = new LinkedHashMap<>();
			for ( ShowAuditions.Category c : a.rubric() ) {
				String typed = form(ctx, "c" + a.rubric().indexOf(c));
				if ( typed.isEmpty() ) continue;
				try {
					double v = Double.parseDouble(typed);
					if ( v < 0 || v > c.max() ) throw new NumberFormatException();
					scores.put(c.name(), v);
				} catch ( NumberFormatException e ) {
					ctx.status(400);
					Web.render(ctx, markPage(ctx, store, a, c.name() + " is a mark from 0 to " + c.max() + "."));
					return "";
				}
			}
			ShowAuditions.mark(store, d.id(), round, judge, scores, form(ctx, "notes"));
			return page(a) + "/judge?judge=" + StudentPages.enc(judge) + "&round=" + round;
		}));
		site.get(BASE + "/{a}/roles", ctx -> show(ctx, ( store, a ) -> rolesPage(store, a)));
		site.post(BASE + "/{a}/callbacks", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			if ( ctx.queryParam("remove") != null ) {
				Sql.update(store, "delete from callbacks where studio_id = {studio} and audition_id = ? and role = ? and auditioner_id = ?", a.id(), ctx.queryParam("role"), number(ctx.queryParam("remove")));
				return page(a) + "/roles";
			}
			String role = form(ctx, "role");
			ShowAuditions.Auditioner d = byLabel(store, a, form(ctx, "dancer"));
			if ( d == null || !d.roles().contains(role) || form(ctx, "slot").length() > 60 ) return refuse(ctx, page(a) + "/roles", "Choose a dancer who tried out for the role, and a time of up to 60 characters.");
			Sql.update(store, "insert into callbacks (studio_id, audition_id, role, auditioner_id, slot) values ({studio}, ?, ?, ?, ?) on conflict (audition_id, role, auditioner_id) do update set slot = excluded.slot",
				   a.id(), role, d.id(), form(ctx, "slot"));
			return page(a) + "/roles";
		}));
		site.post(BASE + "/{a}/callbacks/publish", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			if ( a.callbacksPublished() ) return page(a) + "/roles";
			Sql.update(store, "update show_auditions set callbacks_published = now() where studio_id = {studio} and id = ?", a.id());
			String studioName = EntityMapper.get(ConfigEntity.class).studioName(), reply = Payments.studioEmail(store, ServerMain.studioKey(ctx));
			for ( var role : ShowAuditions.callbacks(store, a.id()).entrySet() )
				for ( Object[] c : role.getValue() ) {
					ShowAuditions.Auditioner d = ShowAuditions.auditioner(store, a.id(), (long) c[0]);
					if ( d != null && Mail.isAddress(d.email()) ) Mail.queue(store, studioName, new Mail.Message(d.email(), reply, "Callback: " + role.getKey() + " (" + a.name() + ")",
						   "Hello,\n\n" + d.name() + " has a callback for " + role.getKey() + (((String) c[1]).isEmpty() ? "" : " at " + c[1]) + ". See you then!"), "callback:" + a.id() + ":" + d.id() + ":" + role.getKey());
				}
			ServerMain.LOG.info("Callbacks published: studio=" + ServerMain.studioKey(ctx) + " audition=" + a.id());
			return page(a) + "/roles";
		}));
		site.post(BASE + "/{a}/cast", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			String role = ctx.formParam("role") != null ? form(ctx, "role") : ctx.queryParam("role");
			ShowAuditions.Auditioner d = ctx.queryParam("dancer") != null ? dancer(store, a, ctx.queryParam("dancer")) : byLabel(store, a, form(ctx, "dancer"));
			ProductionEntity p = production(a.production());
			List<String> casts = ctx.queryParam("casts") != null ? List.of(ctx.queryParam("casts").split(",")) : ctx.formParams("casts");
			if ( d == null || role == null || !p.roleExists(role) || casts.isEmpty() || !casts.stream().allMatch(p::castExists) )
				return refuse(ctx, page(a) + "/roles", "Choose the dancer, the role and at least one of the show's casts (add casts on the show's page).");
			if ( d.student() == null ) return refuse(ctx, page(a) + "/roles", d.name() + " is an outside dancer: add them as a student first, then cast them on the show's page.");
			if ( ctx.queryParam("confirm") == null ) { // the review step: casting stays the director's decision
				ctx.status(200);
				Web.render(ctx, new View("Cast " + d.name() + "?", page(a) + "/roles").add(View.Block.note(null, "Cast " + d.name() + " as " + role + " in " + String.join(", ", casts) + " for " + a.production() + "?",
					   List.of(View.Action.post("Cast them", page(a) + "/cast?role=" + StudentPages.enc(role) + "&dancer=" + d.id() + "&casts=" + StudentPages.enc(String.join(",", casts)) + "&confirm=1"),
						   View.Action.link("Cancel", page(a) + "/roles")))));
				return "";
			}
			p.addStudentToRole(d.student(), role, casts.toArray(String[]::new));
			ProductionCostumes.charge(a.production(), d.student());
			ServerMain.LOG.info("Cast from an audition: studio=" + ServerMain.studioKey(ctx) + " audition=" + a.id() + " admin=" + SignedIn.adminID());
			return page(a) + "/roles";
		}));
		site.post(BASE + "/{a}/publish", ctx -> run(ctx, ctx.pathParam("a"), ( store, a ) -> {
			Sql.update(store, "update show_auditions set cast_published = coalesce(cast_published, now()) where studio_id = {studio} and id = ?", a.id());
			return page(a) + "/roles";
		}));

		// ---- outside dancers: the public sign-up, paying the fee on Stripe ----
		site.config().routes.get(BASE + "/{a}/join", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> joinPage(ctx, null)));
		site.config().routes.post(BASE + "/{a}/join", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			PostgresStore store = Uploads.store();
			ShowAuditions.Audition a = store == null ? null : open(store, ctx.pathParam("a"));
			if ( a == null || !a.outside() ) {
				Web.notFound(ctx);
				return;
			}
			String address = "audition@" + ServerMain.studioKey(ctx) + "@" + ServerMain.clientIp(ctx), name = form(ctx, "name"), email = form(ctx, "email"), phone = form(ctx, "phone");
			List<String> roles = chosen(ctx, store, a);
			boolean pay = a.fee() > 0;
			String problem = signups.waitSeconds(address) > 0 ? "Too many sign-ups from this address. Try again later." : name.isEmpty() || name.length() > 80 ? "Enter the dancer's name."
				   : !Mail.isAddress(email) ? "Enter an email address for the dancer (or their parent)." : phone.length() > 40 ? "Enter a phone number of up to 40 characters."
				   : roles.isEmpty() ? "Choose at least one role to try out for." : pay && !CardPayments.available(site, ctx) ? "Online payment isn't set up for this audition yet; ask the studio." : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				joinPage(ctx, problem);
				return;
			}
			signups.failed(address);
			long id = ShowAuditions.signUp(store, a.id(), null, null, name, email, phone, null, roles, !pay);
			if ( !pay ) {
				confirm(store, ctx, a, id);
				Web.render(ctx, ParentPages.outside(ctx, new View("You're signed up", null).add(View.Block.note(null, name + " is number " + ShowAuditions.number(store, a.id(), id)
					   + ". We've emailed the details to " + email + ".", List.of()))));
				return;
			}
			String account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx)).connected(), back = site.origin(ctx) + BASE + "/" + a.id() + "/join";
			BillingPages.redirectTo(ctx, () -> {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("mode", "payment");
				params.put("payment_method_types[0]", "card");
				params.put("line_items[0][price_data][currency]", Zones.currency());
				params.put("line_items[0][price_data][unit_amount]", String.valueOf(a.fee()));
				params.put("line_items[0][price_data][product_data][name]", "Audition fee: " + a.name());
				params.put("line_items[0][quantity]", "1");
				params.put("metadata[studio]", ServerMain.studioKey(ctx));
				params.put("metadata[kind]", "audition");
				params.put("metadata[audition]", String.valueOf(a.id()));
				params.put("metadata[dancer]", String.valueOf(id));
				params.put("success_url", back + "?paid=1");
				params.put("cancel_url", back);
				return site.stripe().post("v1/checkout/sessions", params, account).path("url").asText();
			});
		}));

		// ---- the parent portal ----
		site.config().routes.get("/parent/auditions", ParentPages.parentPage(site, false, ctx -> portal(ctx, null)));
		site.config().routes.post("/parent/auditions/{a}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			ShowAuditions.Audition a = store == null ? null : open(store, ctx.pathParam("a"));
			String child = children(ctx).stream().filter(c -> students().getDisplay(c).equals(ctx.formParam("child"))).findFirst().orElse(null);
			if ( a == null || child == null ) {
				Web.notFound(ctx);
				return;
			}
			List<String> roles = chosen(ctx, store, a);
			boolean already = ShowAuditions.auditioners(store, a.id()).stream().anyMatch(d -> child.equals(d.student()) && !d.withdrawn());
			if ( roles.isEmpty() || already ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				portal(ctx, already ? students().getDisplay(child) + " is already signed up." : "Choose at least one role.");
				return;
			}
			ShowAuditions.signUp(store, a.id(), child, ParentPages.signedIn(ctx), students().getDisplay(child), null, null, null, roles, true);
			ctx.redirect("/parent/auditions");
		}));

	}

	/** A paid audition fee (a signed event from the studio's own Stripe account): the dancer gets their number and an email. */
	static void paid ( Web.Site site, String key, long audition, long dancer ) throws Exception {

		Core.Databases.Studio studio = site.studios().find(key);
		if ( studio == null ) throw new IllegalStateException("An audition fee arrived for studio " + key + ", which isn't being served; Stripe will send it again.");
		synchronized ( studio ) {
			studio.run(() -> SignedIn.run(null, () -> {
				PostgresStore store = (PostgresStore) studio.store();
				ShowAuditions.Audition a = ShowAuditions.audition(store, audition);
				ShowAuditions.Auditioner d = a == null ? null : ShowAuditions.auditioner(store, audition, dancer);
				if ( d == null || d.number() != null ) return null; // not ours, or already numbered
				ShowAuditions.number(store, audition, dancer);
				confirm(store, null, a, dancer);
				return null;
			}));
		}

	}

	/** Emails an outside dancer their number (once). */
	private static void confirm ( PostgresStore store, Context ctx, ShowAuditions.Audition a, long id ) throws Exception {

		ShowAuditions.Auditioner d = ShowAuditions.auditioner(store, a.id(), id);
		if ( d == null || !Mail.isAddress(d.email()) ) return;
		Mail.queue(store, EntityMapper.get(ConfigEntity.class).studioName(), new Mail.Message(d.email(), null, "Audition number " + ShowAuditions.number(store, a.id(), id) + ": " + a.name(),
			   "Hello,\n\n" + d.name() + " is signed up for " + a.name() + " with number " + ShowAuditions.number(store, a.id(), id) + ", trying out for " + String.join(", ", d.roles()) + "."
			   + (a.details().isEmpty() ? "" : "\n\n" + a.details())), "audition-number:" + a.id() + ":" + id);

	}

	// ---- helpers ----

	interface Work { String run ( PostgresStore store, ShowAuditions.Audition audition ) throws Exception; }

	interface Page { View run ( PostgresStore store, ShowAuditions.Audition audition ) throws Exception; }

	/** A change: Auditions permission, the service, the audition (when id is given); the work says where to go next (null: not found, "": answered). */
	private static void run ( Context ctx, String id, Work work ) throws Exception {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		PostgresStore store = Uploads.store();
		ShowAuditions.Audition a = store == null || id == null ? null : audition(store, id);
		if ( store == null || id != null && a == null ) {
			Web.notFound(ctx);
			return;
		}
		String next = work.run(store, a);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static void show ( Context ctx, Page page ) throws Exception {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		PostgresStore store = Uploads.store();
		ShowAuditions.Audition a = store == null ? null : audition(store, ctx.pathParam("a"));
		if ( a == null ) {
			Web.notFound(ctx);
			return;
		}
		View view = page.run(store, a);
		if ( view == null ) Web.notFound(ctx);
		else Web.render(ctx, view);

	}

	private static ShowAuditions.Audition audition ( PostgresStore store, String id ) throws Exception {

		return id != null && id.matches("\\d{1,18}") ? ShowAuditions.audition(store, Long.parseLong(id)) : null;

	}

	/** A show audition taking sign-ups (with a show to cast), or null. */
	private static ShowAuditions.Audition open ( PostgresStore store, String id ) throws Exception {

		ShowAuditions.Audition a = audition(store, id);
		return a != null && a.open() && a.production() != null && productions().productionExists(a.production()) ? a : null;

	}

	private static ShowAuditions.Auditioner dancer ( PostgresStore store, ShowAuditions.Audition a, String id ) throws Exception {

		return id != null && id.matches("\\d{1,18}") ? ShowAuditions.auditioner(store, a.id(), Long.parseLong(id)) : null;

	}

	private static ShowAuditions.Auditioner byLabel ( PostgresStore store, ShowAuditions.Audition a, String label ) throws Exception {

		return ShowAuditions.auditioners(store, a.id()).stream().filter(d -> label(d).equals(label)).findFirst().orElse(null);

	}

	private static String label ( ShowAuditions.Auditioner d ) { return d.label() + " · " + d.id(); }

	private static Long number ( String text ) { return text != null && text.matches("\\d{1,18}") ? Long.parseLong(text) : -1L; }

	/** The roles ticked, only ones the audition has. */
	private static List<String> chosen ( Context ctx, PostgresStore store, ShowAuditions.Audition a ) throws Exception {

		List<String> roles = ShowAuditions.roles(store, a.id()).stream().map(ShowAuditions.Role::role).toList();
		return ctx.formParams("roles").stream().filter(roles::contains).distinct().toList();

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static LocalDate date ( String text ) {

		try {
			return text == null || text.isBlank() ? null : LocalDate.parse(text.strip(), StudentPages.DAY);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static String refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));
		return "";

	}

	private static String page ( ShowAuditions.Audition a ) { return BASE + "/" + a.id(); }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static ProductionEntity production ( String name ) throws Exception { return productions().getProduction(name); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	private static List<String> children ( Context ctx ) {

		List<String> students = students().getOrderedIDs();
		return ParentPages.parents().children(ParentPages.signedIn(ctx)).stream().filter(students::contains).toList();

	}

	// ---- the studio's pages ----

	private static void list ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.render(ctx, new View("Show auditions", "/auditions").add(View.Block.note(null, "Show auditions need the PointeHQ service.", List.of())));
			return;
		}
		List<View.Row> rows = new ArrayList<>();
		java.util.Set<Long> archivedIds = new java.util.HashSet<>();
		for ( Object[] r : Sql.rows(store, "select id from show_auditions where studio_id = {studio} and archived") ) archivedIds.add(((Number) r[0]).longValue());
		boolean archived = Archives.archived(ctx);
		for ( ShowAuditions.Audition a : ShowAuditions.all(store) )
			if ( a.production() != null && archivedIds.contains(a.id()) == archived ) rows.add(new View.Row(List.of(View.Cell.link(a.name(), page(a)), View.Cell.of(a.production()), View.Cell.of(a.heldOn() == null ? "" : a.heldOn().format(StudentPages.DAY)),
				   View.Cell.of(a.castPublished() ? "Cast published" : a.open() ? "Taking sign-ups" : "Sign-ups closed")), List.of()));
		List<String> shows = productions().getAllProductions();
		View view = new View("Show auditions", "/auditions").add(View.Block.table(archived ? "Archived" : null, new View.Table(List.of("Audition", "Show", "Date", ""), rows, archived ? "None archived." : "No show auditions yet."),
			   List.of(Archives.toggle(ctx, BASE))));
		if ( !shows.isEmpty() ) view.add(View.Block.form("New show audition", "One audition class where each dancer tries out for the show's roles they choose.", new View.Inline(BASE,
			   List.of(new View.Filter("name", "Name", "", null), new View.Filter("production", "Show", shows.getFirst(), shows), new View.Filter("date", "Date (MM/DD/YYYY)", "", null),
				   new View.Filter("details", "When and where", "", null)), "Create")));
		Web.render(ctx, view);

	}

	private static void overview ( Context ctx ) throws Exception {

		show(ctx, ( store, a ) -> {
			View view = new View(a.name(), BASE).add(View.Block.facts(null, List.of(new View.Fact("Show", a.production() == null ? "" : a.production()),
				   new View.Fact("Date", a.heldOn() == null ? "Not set" : a.heldOn().format(StudentPages.DAY)), new View.Fact("When and where", a.details().isEmpty() ? "Not set" : a.details()),
				   new View.Fact("Judges", a.judges().isEmpty() ? "None yet" : String.join(", ", a.judges())), new View.Fact("Sign-ups", (a.open() ? "Open" : "Closed")
					   + (a.outside() ? "; outside dancers too, on " + page(a) + "/join" + (a.fee() > 0 ? " (fee " + Ledger.money(a.fee()) + ")" : "") : "; students only"))),
				   a.production() == null ? List.of(View.Action.link("Numbers for the door", page(a) + "/numbers"), View.Action.link("Judge", page(a) + "/judge"))
				   : List.of(View.Action.link("Numbers for the door", page(a) + "/numbers"), View.Action.link("Judge", page(a) + "/judge"), View.Action.link("Roles, callbacks and casting", page(a) + "/roles"),
					   View.Action.link("Copy for a show", page(a) + "/copy"))));
			List<View.Row> dancers = new ArrayList<>();
			var marks = ShowAuditions.marks(store, a.id());
			for ( ShowAuditions.Auditioner d : ShowAuditions.auditioners(store, a.id()) ) {
				Double s = ShowAuditions.score(marks.getOrDefault(d.id(), Map.of()).get(1), Map.of());
				dancers.add(new View.Row(List.of(View.Cell.of(d.number() == null ? (d.paid() ? "" : "Unpaid") : "#" + d.number()), View.Cell.of(d.name()), View.Cell.of(d.student() == null ? "Outside" : "Student"),
					   View.Cell.of(String.join(", ", d.roles())), View.Cell.of(s == null ? "" : String.format(java.util.Locale.US, "%.1f", s)), View.Cell.of(d.withdrawn() ? "Withdrawn" : "")),
					   d.withdrawn() ? List.of() : List.of(View.Action.danger("Withdraw", page(a) + "/dancers/" + d.id() + "/withdraw", "Withdraw " + d.name() + "? Their number isn't reused."))));
			}
			view.add(View.Block.table("Dancers", new View.Table(List.of("Number", "Dancer", "", "Trying out for", "Average", ""), dancers, "No one signed up yet."), List.of()));
			List<String> rolesHere = ShowAuditions.roles(store, a.id()).stream().map(ShowAuditions.Role::role).toList();
			if ( !rolesHere.isEmpty() ) {
				List<String> studentsList = students().getOrderedIDs().stream().map(s -> students().getDisplay(s) + " · " + s).sorted().toList();
				view.add(View.Block.form("Add a student (a walk-in)", null, new View.Inline(page(a) + "/dancers", List.of(new View.Filter("student", "Student", studentsList.getFirst(), studentsList),
					   new View.Filter("roles", "Trying out for", "", rolesHere, "checks")), "Add")));
			}
			List<View.Row> roles = new ArrayList<>();
			for ( ShowAuditions.Role r : ShowAuditions.roles(store, a.id()) )
				roles.add(new View.Row(List.of(View.Cell.of(r.role()), View.Cell.of(String.valueOf(r.spots())), View.Cell.of(r.weights().isEmpty() ? "Even" : r.weights().entrySet().stream()
					   .map(e -> e.getKey() + " ×" + Volunteers.hours(e.getValue())).reduce((x, y) -> x + ", " + y).orElse(""))), List.of(View.Action.danger("Remove", page(a) + "/roles?remove="
					   + StudentPages.enc(r.role()), "Stop auditioning for " + r.role() + "?"))));
			view.add(View.Block.table("Roles to audition for", new View.Table(List.of("Role", "Dancers needed", "Weights"), roles, "No roles yet: add the show's roles dancers can try out for."), List.of()));
			List<String> showRoles = a.production() == null ? List.of() : production(a.production()).getAllRoles();
			if ( !showRoles.isEmpty() ) view.add(View.Block.form("Add a role", "Weights make a category count more for this role, like \"Performance=2\"; categories not listed count once.",
				   new View.Inline(page(a) + "/roles", List.of(new View.Filter("role", "Role", showRoles.getFirst(), showRoles), new View.Filter("spots", "Dancers needed", "1", null),
					   new View.Filter("weights", "Weights", "", null)), "Save")));
			List<View.Row> rubric = new ArrayList<>();
			for ( ShowAuditions.Category c : a.rubric() )
				rubric.add(new View.Row(List.of(View.Cell.of(c.name()), View.Cell.of(String.valueOf(c.max()))), List.of(View.Action.danger("Remove", page(a) + "/rubric?remove=" + StudentPages.enc(c.name()), "Remove " + c.name() + "?"))));
			view.add(View.Block.table("Rubric", new View.Table(List.of("Category", "Top mark"), rubric, "No categories yet."), List.of()));
			view.add(View.Block.form("Add a category", null, new View.Inline(page(a) + "/rubric", List.of(new View.Filter("category", "Category", "", null), new View.Filter("max", "Top mark", "10", null)), "Add")));
			view.add(View.Block.form("Settings", "Outside dancers sign up on the public link and pay the fee by card (card payments must be on).", new View.Inline(page(a) + "/settings", List.of(
				   new View.Filter("open", "Sign-ups", a.open() ? "Open" : "Closed", List.of("Open", "Closed")), new View.Filter("outside", "Outside dancers", a.outside() ? "Yes" : "No", List.of("No", "Yes")),
				   new View.Filter("fee", "Fee for outside dancers (" + Zones.symbol() + ")", Payments.dollars(a.fee()), null), new View.Filter("judges", "Judges (comma-separated)", String.join(", ", a.judges()), null),
				   new View.Filter("details", "When and where", a.details(), null)), "Save")));
			if ( a.production() != null ) view.add(Archives.card(store, Archives.AUDITIONS, a.id(), "audition"));
			return view;
		});

	}

	/** The judge chooses who they are and the round; then each dancer, by number, opens their marks. */
	private static View judging ( Context ctx, PostgresStore store, ShowAuditions.Audition a ) throws Exception {

		String judge = a.judges().contains(ctx.queryParam("judge")) ? ctx.queryParam("judge") : null;
		int round = "2".equals(ctx.queryParam("round")) ? 2 : 1;
		View view = new View(a.name() + ": judging", page(a));
		if ( a.judges().isEmpty() ) return view.add(View.Block.note(null, "Add the judges' names in the audition's settings first.", List.of(View.Action.link("Settings", page(a)))));
		view.add(View.Block.filtered(null, List.of(new View.Filter("judge", "I'm", judge == null ? a.judges().getFirst() : judge, a.judges()),
			   new View.Filter("round", "Round", String.valueOf(round), List.of("1", "2"))), null, List.of()));
		if ( judge == null ) return view.add(View.Block.note(null, "Choose who you are, then tap Show.", List.of()));
		var marks = ShowAuditions.marks(store, a.id());
		java.util.Set<Long> called = new java.util.HashSet<>();
		ShowAuditions.callbacks(store, a.id()).values().forEach(list -> list.forEach(c -> called.add((long) c[0])));
		List<View.Row> rows = new ArrayList<>();
		for ( ShowAuditions.Auditioner d : ShowAuditions.auditioners(store, a.id()) ) {
			if ( d.withdrawn() || d.number() == null || round == 2 && !called.contains(d.id()) ) continue;
			boolean done = marks.getOrDefault(d.id(), Map.of()).getOrDefault(round, Map.of()).containsKey(judge);
			rows.add(new View.Row(List.of(View.Cell.of("#" + d.number()), View.Cell.of(d.name()), View.Cell.of(String.join(", ", d.roles())), View.Cell.of(done ? "Marked" : "")),
				   List.of(View.Action.link(done ? "Change" : "Mark", page(a) + "/judge/" + d.id() + "?judge=" + StudentPages.enc(judge) + "&round=" + round))));
		}
		return view.add(View.Block.table("Round " + round + (round == 2 ? " (callbacks)" : ""), new View.Table(List.of("Number", "Dancer", "Trying out for", ""), rows, "No dancers in this round."), List.of()));

	}

	private static View markPage ( Context ctx, PostgresStore store, ShowAuditions.Audition a, String problem ) throws Exception {

		ShowAuditions.Auditioner d = dancer(store, a, ctx.pathParam("d"));
		String judge = ctx.queryParam("judge");
		int round = "2".equals(ctx.queryParam("round")) ? 2 : 1;
		if ( d == null || judge == null || !a.judges().contains(judge) ) return null;
		Map<String, Double> mine = ShowAuditions.marks(store, a.id()).getOrDefault(d.id(), Map.of()).getOrDefault(round, Map.of()).getOrDefault(judge, Map.of());
		List<View.Filter> fields = new ArrayList<>();
		for ( ShowAuditions.Category c : a.rubric() )
			fields.add(new View.Filter("c" + a.rubric().indexOf(c), c.name() + " (0 to " + c.max() + ")", mine.containsKey(c.name()) ? Volunteers.hours(mine.get(c.name())) : "", null));
		fields.add(new View.Filter("notes", "Notes", "", null));
		View view = new View(d.label(), page(a) + "/judge?judge=" + StudentPages.enc(judge) + "&round=" + round);
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		return view.add(View.Block.form(judge + ", round " + round, "Trying out for " + String.join(", ", d.roles()) + ".",
			   new View.Inline(page(a) + "/judge/" + d.id() + "?judge=" + StudentPages.enc(judge) + "&round=" + round, fields, "Save")));

	}

	/** Each role: its dancers ranked with the recommended marked, its callbacks, and casting (after a review). */
	private static View rolesPage ( PostgresStore store, ShowAuditions.Audition a ) throws Exception {

		View view = new View(a.name() + ": roles", page(a));
		var callbacks = ShowAuditions.callbacks(store, a.id());
		List<String> casts = a.production() == null ? List.of() : production(a.production()).getAllCasts();
		for ( ShowAuditions.Role role : ShowAuditions.roles(store, a.id()) ) {
			List<ShowAuditions.Ranked> ranked = ShowAuditions.ranked(store, a.id(), role);
			List<Long> called = callbacks.getOrDefault(role.role(), List.of()).stream().map(c -> (long) c[0]).toList();
			List<View.Row> rows = new ArrayList<>();
			List<String> suggested = new ArrayList<>(), everyone = new ArrayList<>();
			int place = 0;
			for ( ShowAuditions.Ranked r : ranked ) {
				place++;
				boolean scored = r.score() >= 0, recommended = scored && place <= role.spots();
				if ( scored && place <= role.spots() * 2 ) suggested.add(label(r.who()));
				everyone.add(label(r.who()));
				String slot = callbacks.getOrDefault(role.role(), List.of()).stream().filter(c -> (long) c[0] == r.who().id()).map(c -> (String) c[1]).findFirst().orElse(null);
				rows.add(new View.Row(List.of(View.Cell.of(scored ? String.valueOf(place) : ""), View.Cell.of(r.who().label()), View.Cell.of(scored ? String.format(java.util.Locale.US, "%.1f", r.score())
					   + (r.callback() ? " (callback)" : "") : "Not marked"), new View.Cell(recommended ? "Recommended (auditions)" : "", null, false), View.Cell.of(slot == null ? "" : "Callback " + slot)),
					   slot == null ? List.of() : List.of(View.Action.danger("Cancel callback", page(a) + "/callbacks?role=" + StudentPages.enc(role.role()) + "&remove=" + r.who().id(), "Cancel this callback?"))));
			}
			view.add(View.Block.table(role.role() + " (" + role.spots() + " needed)", new View.Table(List.of("#", "Dancer", "Score", "", "Callback"), rows, "No one tried out for this role."), List.of()));
			List<String> options = new ArrayList<>(suggested);
			everyone.stream().filter(e -> !suggested.contains(e)).forEach(options::add);
			if ( !options.isEmpty() ) {
				if ( !a.callbacksPublished() ) view.add(View.Block.form("Call back for " + role.role(), "The top scorers come first in the list.", new View.Inline(page(a) + "/callbacks",
					   List.of(new View.Filter("role", "Role", role.role(), List.of(role.role())), new View.Filter("dancer", "Dancer", options.getFirst(), options), new View.Filter("slot", "Time", "", null)), "Call back")));
				if ( !casts.isEmpty() ) view.add(View.Block.form("Cast " + role.role(), "Recommended dancers come first; you can cast anyone. You'll confirm before it's saved.", new View.Inline(page(a) + "/cast",
					   List.of(new View.Filter("role", "Role", role.role(), List.of(role.role())), new View.Filter("dancer", "Dancer", options.getFirst(), options),
						   new View.Filter("casts", "In casts", casts.getFirst(), casts, "checks")), "Review")));
			}
		}
		List<View.Action> publish = new ArrayList<>();
		if ( !callbacks.isEmpty() && !a.callbacksPublished() ) publish.add(View.Action.danger("Publish the callback list", page(a) + "/callbacks/publish", "Publish the callbacks? Families see them in the portal and outside dancers are emailed."));
		if ( !a.castPublished() ) publish.add(View.Action.danger("Publish the cast list", page(a) + "/publish", "Publish the cast list? Families see their dancers' roles in the portal."));
		view.add(View.Block.note(null, (a.callbacksPublished() ? "The callback list is published. " : "") + (a.castPublished() ? "The cast list is published." : "Callbacks are optional."), publish));
		if ( casts.isEmpty() ) view.add(View.Block.note(null, "Add the show's casts on its page before casting here.", List.of(View.Action.link("The show", "/productions/" + ProductionPages.seg(a.production())))));
		return view;

	}

	// ---- public and portal pages ----

	private static void joinPage ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		ShowAuditions.Audition a = store == null ? null : open(store, ctx.pathParam("a"));
		if ( a == null || !a.outside() ) {
			Web.notFound(ctx);
			return;
		}
		View view = new View(a.name(), null);
		if ( "1".equals(ctx.queryParam("paid")) ) view.add(View.Block.note(null, "Thank you! Your audition number is on its way by email.", List.of()));
		view.add(View.Block.note(null, (a.details().isEmpty() ? "" : a.details() + ". ") + (a.fee() > 0 ? "The audition fee is " + Ledger.money(a.fee()) + ", paid by card on the next page. " : "")
			   + "Numbers are given in sign-up order.", List.of()));
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		List<String> roles = ShowAuditions.roles(store, a.id()).stream().map(ShowAuditions.Role::role).toList();
		view.add(View.Block.form("Sign up", null, new View.Inline(BASE + "/" + a.id() + "/join", List.of(new View.Filter("name", "Dancer's name", "", null),
			   new View.Filter("email", "Email (the dancer's, or a parent's)", "", null), new View.Filter("phone", "Phone", "", null), new View.Filter("roles", "Trying out for", "", roles, "checks")),
			   a.fee() > 0 ? "Continue to payment" : "Sign up")));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	private static void portal ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		List<String> kids = children(ctx);
		View view = new View("Auditions", null);
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		boolean any = false;
		for ( ShowAuditions.Audition a : ShowAuditions.all(store) ) {
			if ( a.production() == null ) continue;
			List<ShowAuditions.Auditioner> mine = ShowAuditions.auditioners(store, a.id()).stream().filter(d -> kids.contains(d.student()) && !d.withdrawn()).toList();
			if ( mine.isEmpty() && open(store, String.valueOf(a.id())) == null ) continue;
			any = true;
			List<View.Row> rows = new ArrayList<>();
			var callbacks = ShowAuditions.callbacks(store, a.id());
			ProductionEntity p = production(a.production());
			for ( ShowAuditions.Auditioner d : mine ) {
				List<String> called = new ArrayList<>(), cast = new ArrayList<>();
				if ( a.callbacksPublished() ) for ( var c : callbacks.entrySet() ) for ( Object[] x : c.getValue() ) if ( (long) x[0] == d.id() ) called.add(c.getKey() + (((String) x[1]).isEmpty() ? "" : " at " + x[1]));
				if ( a.castPublished() ) for ( String role : p.getAllRoles() ) if ( java.util.Arrays.asList(p.getStudentsByRole(role)).contains(d.student()) ) cast.add(role);
				rows.add(new View.Row(List.of(View.Cell.of(d.name()), View.Cell.of(d.number() == null ? "" : "#" + d.number()), View.Cell.of(String.join(", ", d.roles())),
					   View.Cell.of(a.callbacksPublished() ? (called.isEmpty() ? "No callback" : "Callback: " + String.join("; ", called)) : ""),
					   View.Cell.of(a.castPublished() ? (cast.isEmpty() ? "Not cast this time" : "Cast: " + String.join(", ", cast)) : "")), List.of()));
			}
			view.add(View.Block.table(a.name() + (a.details().isEmpty() ? "" : " · " + a.details()), new View.Table(List.of("Dancer", "Number", "Trying out for", "Callbacks", "Cast"), rows, "No one signed up yet."), List.of()));
			List<String> free = kids.stream().filter(k -> mine.stream().noneMatch(d -> k.equals(d.student()))).map(k -> students().getDisplay(k)).toList();
			List<String> roles = ShowAuditions.roles(store, a.id()).stream().map(ShowAuditions.Role::role).toList();
			if ( open(store, String.valueOf(a.id())) != null && !free.isEmpty() && !roles.isEmpty() )
				view.add(View.Block.form("Sign up for " + a.name(), "Numbers are given in sign-up order.", new View.Inline("/parent/auditions/" + a.id(),
					   List.of(new View.Filter("child", "Dancer", free.getFirst(), free), new View.Filter("roles", "Trying out for", "", roles, "checks")), "Sign up")));
		}
		if ( !any ) view.add(View.Block.note(null, "No auditions are open right now.", List.of()));
		Web.render(ctx, view);

	}

}
