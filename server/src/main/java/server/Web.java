package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.ConfigEntity;
import control.FormDialogs;
import control.Session;
import gg.jte.ContentType;
import gg.jte.TemplateEngine;
import gg.jte.output.StringOutput;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * What every admin page shares: it runs inside its studio with a signed-in admin (others are sent to sign in), forms
 * need the CSRF token, permissions are checked here on the server with the desktop's own rules, and pages are rendered
 * from View descriptions or from the desktop's own forms (FormDialogs.capture), so both apps share one set of rules.
 */
public final class Web {

	private Web () { }

	static final TemplateEngine PAGES = TemplateEngine.createPrecompiled(ContentType.Html); // escapes HTML by default

	/** One place in the menu: its label, where it goes, and other paths that belong to it ("/intensives" under Auditions). */
	public record NavItem( String label, String href, List<String> also, java.util.function.BooleanSupplier shown ) {

		NavItem ( String label, String href, String... also ) { this(label, href, List.of(also), () -> true); }

		/** Shown only to roles with permission (the page checks it again). */
		NavItem ( String label, String href, EntityField permission, String... also ) { this(label, href, List.of(also), () -> Session.allows(permission)); }

		NavItem ( String label, String href, java.util.function.BooleanSupplier shown, String... also ) { this(label, href, List.of(also), shown); }

		/** How closely path falls under this item: the length of the longest prefix it matches, or -1. */
		int match ( String path ) {

			int best = -1;
			for ( String p : concat(href, also) ) if ( path.equals(p) || !p.equals("/") && path.startsWith(p + "/") ) best = Math.max(best, p.length());
			return best;

		}

		private static List<String> concat ( String first, List<String> rest ) {

			List<String> all = new ArrayList<>(rest);
			all.addFirst(first);
			return all;

		}

	}

	/** A group of the menu (Students, Classes…): an icon and its places, the first being where the group opens. */
	public record NavGroup( String label, String icon, List<NavItem> items ) {

		public String href () { return items.getFirst().href(); }

	}

	/**
	 * Around every page: the studio, who's signed in (null: nobody, so no menu), the form token, the menu and the place in
	 * it that's open (its href), where Sign out posts, and a warning to show on every page (null: none). Computers get a
	 * sidebar; phones a bottom bar of the first groups and More (the whole menu) when there are more than five.
	 */
	public record Frame( String studioName, String who, String csrf, String current, List<NavGroup> nav, String signOut, String notice, String workspace, List<String> workspaces ) {

		/** Without workspaces (parents, the operator). */
		public Frame ( String studioName, String who, String csrf, String current, List<NavGroup> nav, String signOut, String notice ) {
			this(studioName, who, csrf, current, nav, signOut, notice, null, List.of());
		}

		/** Every staff page, each with the permission its page checks (a role only sees what it can open); Workspaces cuts it down further. */
		public static final List<NavGroup> STAFF = List.of(
			   new NavGroup("Today", "today", List.of(new NavItem("Today", "/"))),
			   new NavGroup("Messages", "message", List.of(new NavItem("Messages", "/messages", PERM_MESSAGES))),
			   new NavGroup("Students", "students", List.of(new NavItem("Students", "/students"), new NavItem("Families", "/students/families", PERM_FINANCES),
				   new NavItem("Trial classes", "/trials", PERM_STUDENTS), new NavItem("Forms", "/students/forms", PERM_STUDENTS), new NavItem("Season registration", "/students/seasons", PERM_STUDENTS), new NavItem("Kiosk PINs", "/students/pins", PERM_ADMINS))),
			   new NavGroup("Classes", "classes", List.of(new NavItem("Schedule", "/schedules"), new NavItem("Room bookings", "/bookings", PERM_BOOKINGS),
				   new NavItem("Masterclasses", "/masterclasses", PERM_SCHEDULES), new NavItem("Roll call", RollCall.BASE, RollCall::visible), new NavItem("Meetings", "/meetings"), new NavItem("Private lessons", Lessons.BASE), new NavItem("Substitutes", SubstitutePages.BASE, SubstitutePages::visible), new NavItem("Calendar feed", CalendarFeed.STAFF, () -> Uploads.store() != null),
				   new NavItem("Stats", "/stats", () -> Session.allows(PERM_ATTENDANCE) || Session.allows(PERM_STUDENTS) || Session.allows(PERM_FINANCES) || Session.allows(PERM_PRODUCTIONS)))),
			   new NavGroup("Care", "heart", List.of(new NavItem("Absences", "/students/absences", PERM_ATTENDANCE), new NavItem("Injuries", "/students/injuries", Injuries::canSee),
				   new NavItem("Strikes", "/students/strikes", PERM_ADMINS), new NavItem("Report cards", "/report-cards", PERM_STUDENTS))),
			   new NavGroup("Shows", "shows", List.of(new NavItem("Productions", "/productions"), new NavItem("Auditions", "/auditions", PERM_AUDITIONS, "/intensives"),
				   new NavItem("Costumes", "/costumes"), new NavItem("Tickets", "/tickets", PERM_PRODUCTIONS), new NavItem("Volunteers", "/volunteers", PERM_PRODUCTIONS), new NavItem("Volunteer hours", VolunteerHours.BASE, VolunteerHours::visible))),
			   new NavGroup("Money", "money", List.of(new NavItem("Tuition", "/tuition", PERM_FINANCES), new NavItem("Scholarships", Scholarships.BASE, PERM_FINANCES), new NavItem("Books", "/books", PERM_FINANCES), new NavItem("Register", Sales.BASE, PERM_SALES),
				   new NavItem("Items and stock", Sales.BASE + "/items", PERM_SALES, Sales.BASE + "/stock"), new NavItem("Sales report", Sales.BASE + "/report", () -> Session.allows(PERM_SALES) || Session.allows(PERM_FINANCES)),
				   new NavItem("Payroll", Payroll.BASE, PERM_FINANCES), new NavItem("My pay", Payroll.MINE, Payroll::paid), new NavItem("Printing", "/print"))),
			   new NavGroup("Settings", "settings", List.of(new NavItem("Settings", "/settings"))));

		/** The href of the place path falls under (the closest match), or "" when none does. */
		static String place ( List<NavGroup> nav, String path ) {

			String best = "";
			int length = -1;
			for ( NavGroup g : nav )
				for ( NavItem i : g.items() ) {
					int m = i.match(path);
					if ( m > length ) {
						length = m;
						best = i.href();
					}
				}
			return best;

		}

		/** The open group, or null. */
		public NavGroup group () {

			for ( NavGroup g : nav ) for ( NavItem i : g.items() ) if ( i.href().equals(current) ) return g;
			return null;

		}

		public boolean more () { return nav.size() > 5; }

		/** The phone's bottom bar: every group, or the first four and More. */
		public List<NavGroup> tabs () { return more() ? nav.subList(0, 4) : nav; }

		/** Whether the open group is one only More reaches on a phone. */
		public boolean inMore () { return more() && group() != null && !tabs().contains(group()); }

		public String menu () { return signOut.startsWith("/parent") ? "/parent/menu" : "/menu"; }

	}

	/** A form field as the template draws it; name is f0, f1… so labels never become HTML names. */
	public record FormField( String name, String label, String value, String placeholder, boolean required, List<String> options, boolean toggle, boolean password, String error ) { }

	interface Page { void handle ( Context ctx ) throws Exception; }

	/** Where the pages are registered (the router config), how to find studios, whether it's HTTPS, and Stripe (null: not set up). */
	record Site( JavalinConfig config, StudioDirectory studios, String baseDomain, boolean secure, Stripe stripe ) {

		/** This request's own address, for links Stripe or an email sends people back to. */
		String origin ( Context ctx ) { return (secure ? "https://" : "http://") + ctx.host(); }

		/** An admin page: inside its studio, signed in (otherwise sent to sign in). */
		void get ( String path, Page page ) { config.routes.get(path, adminPage(page)); }

		io.javalin.http.Handler adminPage ( Page page ) {

			return ServerMain.inStudio(studios, baseDomain, ctx -> {
				if ( SignedIn.adminID() == null ) ctx.redirect("/login");
				else page.handle(ctx);
			});

		}

		/** An admin action: inside its studio, signed in, and only with this session's form token. */
		void post ( String path, Page page ) {

			config.routes.post(path, ServerMain.inStudio(studios, baseDomain, ctx -> {
				if ( SignedIn.adminID() == null ) {
					ctx.status(HttpStatus.FORBIDDEN).result("Sign in first.");
					return;
				}
				if ( ServerMain.csrfMatches(ctx) ) page.handle(ctx);
			}));

		}

		/** A desktop form at path, for admins whose role has permission (null: any signed-in admin). */
		void form ( String path, EntityField permission, Function<Context, FormDialogs.Spec> spec, Function<Context, String> back, Function<Context, String> after ) {

			get(path, ctx -> {
				if ( allowed(ctx, permission) ) showForm(ctx, spec.apply(ctx), back.apply(ctx));
			});
			post(path, ctx -> {
				if ( allowed(ctx, permission) ) submitForm(ctx, spec.apply(ctx), back.apply(ctx), after);
			});

		}

	}

	/** Shows a form (null: the thing it edits doesn't exist, so a 404). */
	static void showForm ( Context ctx, FormDialogs.Spec form, String back ) {

		if ( form == null ) notFound(ctx);
		else renderForm(ctx, form, back, Map.of(), null, null);

	}

	/** Saves a posted form with its own rules and goes to after; shows it again with what to fix when refused. */
	static void submitForm ( Context ctx, FormDialogs.Spec form, String back, Function<Context, String> after ) {

		if ( form == null ) {
			notFound(ctx);
			return;
		}
		WARNING.remove();
		Map<String, String> values = new HashMap<>();
		List<FormDialogs.WebField> fields = FormDialogs.fields(form);
		for ( int i = 0; i < fields.size(); i++ ) {
			String sent = ctx.formParam("f" + i);
			values.put(fields.get(i).label(), fields.get(i).toggle() ? String.valueOf("true".equals(sent)) : sent == null ? "" : sent.length() > 2000 ? sent.substring(0, 2000) : sent);
		}
		FormDialogs.Outcome outcome = FormDialogs.submit(form, values);
		if ( outcome.saved() ) {
			ServerMain.LOG.info("Saved \"" + FormDialogs.title(form) + "\": studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			if ( WARNING.get() != null ) ctx.req().getSession().setAttribute(WARNED, WARNING.get());
			WARNING.remove();
			ctx.redirect(after.apply(ctx));
			return;
		}
		ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
		renderForm(ctx, form, back, outcome.fieldErrors(), outcome.error(), values);

	}

	/** Registers every admin page. */
	static void register ( Site site ) {

		io.javalin.http.Handler home = site.adminPage(TodayPages::home); // "/" is the public site on the bare domain, the admin home on a studio's
		site.config().routes.get("/", ctx -> {
			if ( PublicSite.isPublicHost(ctx, site.baseDomain()) ) PublicSite.home(site, ctx);
			else home.handle(ctx);
		});
		PublicSite.register(site);
		BillingPages.register(site);
		CardPayments.register(site);
		EmbedPages.register(site); // before StudentPages: /students/trials must not be taken for a student ID
		ParentPages.register(site);
		FormPages.register(site); // these two before StudentPages: /students/forms and /students/seasons must not be taken for a student ID
		Seasons.register(site);
		Setup.register(site);
		FamilyInvites.register(site); // before FamilyPages, whose /students/families/{family} would catch it
		FamilyPages.register(site); // before StudentPages, likewise /students/families
		BooksPages.register(site);
		MedicalPages.register(site);
		StudioDeletion.register(site);
		ReportPages.register(site);
		site.config().routes.get("/theme.css", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			ctx.contentType("text/css");
			java.awt.Color accent = EntityMapper.get(ConfigEntity.class).studioAccent();
			ctx.result(":root { --accent: " + String.format("#%02X%02X%02X", accent.getRed(), accent.getGreen(), accent.getBlue()) + "; }" + Logo.css(Uploads.store()));
		}));
		Logo.register(site);
		KioskApi.register(site);
		KioskPages.register(site); // before StudentPages: /students/pins must not be taken for a student ID
		Absences.register(site); // before StudentPages, likewise /students/absences
		StudentRemoval.register(site);
		Injuries.register(site); // likewise /students/injuries
		Strikes.register(site); // likewise /students/strikes
		PunchCards.register(site); // likewise /students/short-stay
		ReportCards.register(site);
		Meetings.register(site);
		RosterPages.register(site);
		StudentLog.register(site);
		StudentPages.register(site);
		SchedulePages.register(site);
		TuitionPages.register(site);
		BookingPages.register(site);
		site.get("/menu", ctx -> render(ctx, menu(frame(ctx))));
		Entities.TopLevelEntities.TuitionEntriesRegistry.checkInPrice = TuitionPricing::checkInPrice;
		Zones.install(); // each studio's time zone and currency // tuition by classes a week: drop-ins and extras pay per class
		StatsPages.register(site);
		TuitionPricing.register(site);
		AccountPages.register(site);
		CopyPages.register(site);
		MasterclassPages.register(site);
		MessagePages.register(site);
		TrialPages.register(site);
		Archives.register(site); // before the events' own pages
		TicketPages.register(site);
		IntensivePages.register(site);
		ShowAuditionPages.register(site); // before ProductionPages: /auditions/shows isn't an audition ID
		BackstagePages.register(site);
		VolunteerPages.register(site); // before ProductionPages and ParentPages' {id} pages
		ShowPages.register(site); // before ProductionPages: /productions/{name}/show/... are its own pages
		ProductionEdits.register(site); // before ProductionPages: its /productions/{name}/... paths are more specific
		ProductionPages.register(site);
		CostumePages.register(site); // after ProductionPages: /costumes/add and /costumes/new must not be taken for a piece ID
		PrintPages.register(site);
		Terms.register(site);
		Zones.register(site);
		SettingsEdits.register(site);
		SettingsPages.register(site);
		Workspaces.register(site);
		GoalPages.register(site);
		WeeklyEmail.register(site);
		SubstitutePages.register(site);
		Locations.register(site);
		Waitlists.register(site);
		Covers.register(site);
		ProductionCostumes.register(site);
		Fittings.register(site);
		Lessons.register(site);
		Sales.register(site);
		Payroll.register(site);
		RollCall.register(site);
		Words.register(site);
		Reports.PdfSchedule.extra = ( dates, f ) -> { // what the server adds to the schedule
			List<Reports.PdfSchedule.Slot> more = new ArrayList<>(Fittings.slots(dates[0], dates[1], f));
			more.addAll(Lessons.slots(dates[0], dates[1]));
			return more;
		};
		LateFees.register(site);
		Scholarships.register(site);
		VolunteerHours.register(site);
		CalendarFeed.register(site);
		YearStatements.register(site);
		Search.register(site);

	}


	// ---- rendering ----

	/** The whole menu as one page of big links: what More opens on a phone. */
	static View menu ( Frame frame ) {

		View view = new View("Menu", null);
		if ( frame.workspace() != null ) view.add(View.Block.form(null, "Your workspace shows the pages for one kind of work.",
			   new View.Inline("/workspace", List.of(new View.Filter("workspace", "Workspace", frame.workspace(), frame.workspaces())), "Switch")));
		for ( NavGroup g : frame.nav() ) view.add(View.Block.note(g.label(), null, g.items().stream().map(i -> View.Action.link(i.label(), i.href())).toList()));
		return view;

	}

	static Frame frame ( Context ctx ) {

		String who = SignedIn.adminID() == null ? null : Session.adminName();
		if ( who == null ) return new Frame(EntityMapper.get(ConfigEntity.class).studioName(), null, ServerMain.csrf(ctx), "", List.of(), "/logout", null);
		try {
			List<NavGroup> nav = Workspaces.menu(ctx);
			boolean switchable = Uploads.store() != null;
			return new Frame(EntityMapper.get(ConfigEntity.class).studioName(), who, ServerMain.csrf(ctx), Frame.place(Frame.STAFF, ctx.path()), nav, "/logout", ServerMain.notice(ctx),
				   switchable ? Workspaces.current(ctx) : null, switchable ? Workspaces.names() : List.of());
		} catch ( Exception e ) {
			throw new IllegalStateException("Couldn't build the menu", e);
		}

	}

	static void render ( Context ctx, View view ) {

		String asked = ctx.queryParam("csv");
		if ( asked != null && ctx.status() == HttpStatus.OK ) { // ?csv=key: one of the page's tables or charts as a spreadsheet (Csv.key)
			View.Block table = asked.length() > 100 ? null : Csv.find(view, asked);
			if ( table == null ) notFound(ctx);
			else Csv.send(ctx, table.heading() == null ? view.title() : view.title() + " " + table.heading(), Csv.of(table));
			return;
		}
		var session = ctx.req().getSession(false);
		if ( session != null && session.getAttribute(WARNED) instanceof String warned ) { // a warning from the last save, shown once
			session.removeAttribute(WARNED);
			List<View.Block> blocks = new ArrayList<>(view.blocks());
			blocks.addFirst(View.Block.note("Heads up", warned, List.of()));
			view = new View(view.title(), view.back(), blocks, view.side());
		}
		Map<String, Object> values = new HashMap<>();
		values.put("frame", ctx.attribute(FRAME) instanceof Frame f ? f : frame(ctx));
		values.put("view", view);
		String query = ctx.queryString() == null ? "" : ctx.queryString().replaceAll("(^|&)csv=[^&]*", "");
		values.put("csv", ctx.path() + "?" + (query.isEmpty() || query.equals("&") ? "" : query.replaceFirst("^&", "") + "&") + "csv=");
		html(ctx, "view.jte", values);

	}

	// a warning a form's save raises (it's saved anyway), shown on the next page
	private static final ThreadLocal<String> WARNING = new ThreadLocal<>();
	private static final String WARNED = "pointehq.warned";

	/** From inside a form's save: tell the person something after it's saved (null: nothing). */
	static void warnAfterSave ( String text ) { if ( text != null ) WARNING.set(text); }

	/** Where a page's frame comes from when it isn't an admin page (parents' pages set their own). */
	static final String FRAME = "pointehq.frame";
	/** Request attribute: where "Skip for now" under a form posts to (setup). */
	static final String SKIP = "pointehq.skip";

	private static void renderForm ( Context ctx, FormDialogs.Spec form, String back, Map<String, String> errors, String error, Map<String, String> sent ) {

		List<FormField> fields = new ArrayList<>();
		List<FormDialogs.WebField> spec = FormDialogs.fields(form);
		for ( int i = 0; i < spec.size(); i++ ) {
			FormDialogs.WebField f = spec.get(i);
			String value = sent != null && !f.password() ? sent.get(f.label()) : f.value(); // a refused password is never sent back
			fields.add(new FormField("f" + i, f.label(), value == null ? "" : value, f.placeholder() == null ? "" : f.placeholder(), f.required(),
				   f.options(), f.toggle(), f.password(), errors.get(f.label())));
		}
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("frame", ctx.attribute(FRAME) instanceof Frame f ? f : frame(ctx));
		values.put("title", FormDialogs.title(form));
		values.put("back", back);
		values.put("action", ctx.path() + (ctx.queryString() == null ? "" : "?" + ctx.queryString()));
		values.put("fields", fields);
		values.put("error", error);
		values.put("button", FormDialogs.buttonText(form));
		values.put("skip", ctx.attribute(SKIP));
		html(ctx, "form.jte", values);

	}

	static void html ( Context ctx, String template, Map<String, Object> values ) {

		StringOutput out = new StringOutput();
		PAGES.render(template, values, out);
		ctx.html(out.toString());

	}

	/** True when the signed-in admin's role has permission (null: any admin); otherwise answers with a 403 page. */
	static boolean allowed ( Context ctx, EntityField permission ) {

		if ( permission == null || Session.allows(permission) ) return true;
		ctx.status(HttpStatus.FORBIDDEN);
		render(ctx, new View("Not allowed", "/").add(View.Block.note(null, "Your role doesn't include " + Session.label(permission)
			   + ". An admin with the top role can add it.", List.of())));
		return false;

	}

	static void notFound ( Context ctx ) { ServerMain.notFound(ctx); }

	/** A path or query value that must be one of ours ("STUDENT-0001"): letters, digits and hyphens only. */
	static String id ( String value ) { return value != null && value.matches("[A-Za-z0-9-]{1,40}") ? value : null; }

	/** "$45.00", and "−$45.00" for less than nothing: the same minus sign as "−$45.00" written out elsewhere. */
	static String money ( double amount ) {

		String m = Entities.TopLevelEntities.TuitionEntriesRegistry.money(amount);
		return m.startsWith("-") ? "−" + m.substring(1) : m;

	}

}
