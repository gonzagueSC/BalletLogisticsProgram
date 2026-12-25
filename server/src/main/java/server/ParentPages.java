package server;

import Core.Databases.EntityMapper;
import Core.Utilities.Chronos;
import Core.Utilities.FieldWarning;
import Core.Utilities.Passwords;
import Entities.ObjectEntities.StudentEntity;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.InboxRegistry;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.HttpStatus;
import jakarta.servlet.http.HttpSession;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Parents: the studio invites a parent from a student's page (a one-time link it emails itself); the parent sets a name
 * and password, then sees their own children only: this week's classes and changes, messages, balance and payments.
 * They may change contact details and medical notes (each change logged with who and when) and pay by card.
 * Every parent page checks the child is theirs; anything else is a plain 404, the same as a page that doesn't exist.
 */
final class ParentPages {

	private ParentPages () { }

	private static final String WRONG = "The email or password is incorrect.";
	/** The parent's menu: their home, and (with the PointeHQ service) the studio's events. */
	static final List<Web.NavGroup> NAV = List.of(new Web.NavGroup("Home", "today", List.of(new Web.NavItem("Home", "/parent", "/parent/children"))),
		   new Web.NavGroup("Messages", "message", List.of(new Web.NavItem("Messages", "/parent/messages"))),
		   new Web.NavGroup("Calendar", "classes", List.of(new Web.NavItem("Meetings", "/parent/meetings"), new Web.NavItem("Private lessons", Lessons.PORTAL), new Web.NavItem("Calendar feed", CalendarFeed.PARENT))),
		   new Web.NavGroup("Tickets", "shows", List.of(new Web.NavItem("Tickets", "/parent/tickets"))),
		   new Web.NavGroup("Masterclasses", "star", List.of(new Web.NavItem("Masterclasses", "/parent/masterclasses"))),
		   new Web.NavGroup("Auditions", "clipboard", List.of(new Web.NavItem("Auditions", "/parent/auditions"))),
		   new Web.NavGroup("Volunteer", "heart", List.of(new Web.NavItem("Volunteer", "/parent/volunteer"), new Web.NavItem("Volunteer hours", VolunteerHours.PORTAL))),
		   new Web.NavGroup("Summer intensives", "sun", List.of(new Web.NavItem("Summer intensives", "/parent/intensives"))));

	static ParentsRegistry parents () { return EntityMapper.get(ParentsRegistry.class); }

	static void register ( Web.Site site ) {

		LoginLimiter limiter = new LoginLimiter();
		String unknown = Passwords.hash(ServerMain.randomToken()); // checked when the email has no account, so timing doesn't tell

		// ---- the studio's side, from a student's page ----
		site.get("/students/{id}/parents", ctx -> {
			if ( !inviter(ctx) ) return;
			String student = StudentPages.student(ctx);
			if ( student == null ) {
				Web.notFound(ctx);
				return;
			}
			List<View.Row> rows = new ArrayList<>();
			for ( String parent : parents().loginsOf(student) )
				rows.add(new View.Row(List.of(View.Cell.of(parents().name(parent)), View.Cell.of(parents().getFieldValue(parent, EMAIL)),
					   View.Cell.of((parents().isStudentLogin(parent) ? "The student's login, made by a parent · " : parents().selfOf(parent).isEmpty() ? "" : "The student's own account · ")
						   + (parents().isActive(parent) ? "Signed up" : "Invited"))),
					   List.of(View.Action.post("New sign-in link", "/students/" + student + "/parents/" + parent + "/link"),
						   View.Action.danger("Remove", "/students/" + student + "/parents/" + parent + "/remove", "Remove this parent's access to this student?"))));
			String email = StudentPages.blank(StudentPages.info(student)[3]);
			View view = new View("Parents of " + students().getDisplay(student), "/students/" + student)
				   .add(View.Block.table(null, new View.Table(List.of("Name", "Email", "Status"), rows, "No parents yet."), List.of()))
				   .add(View.Block.form("Invite a parent", "Makes a one-time link (good for " + ParentsRegistry.INVITE_DAYS + " days) for you to email them. A parent with several children uses one account; invite them from each child's page.",
					   new View.Inline("/students/" + student + "/parents/invite", List.of(new View.Filter("email", "Parent's email", email.contains("@") ? email : "", null)), "Make a link")));
			if ( adult(student) ) view.add(View.Block.form("Invite the student", "Students " + EntityMapper.get(ConfigEntity.class).adultAge()
				   + " and older can have their own account: they sign their own forms and upload their own medical documents. Use the student's own email.",
				   new View.Inline("/students/" + student + "/parents/invite-student", List.of(new View.Filter("email", "Student's email", email.contains("@") ? email : "", null)), "Make a link")));
			Web.render(ctx, view);
		});
		for ( boolean self : new boolean[]{ false, true } ) site.post("/students/{id}/parents/" + (self ? "invite-student" : "invite"), ctx -> {
			if ( !inviter(ctx) ) return;
			String student = StudentPages.student(ctx);
			if ( student == null || self && !adult(student) ) {
				Web.notFound(ctx);
				return;
			}
			String token;
			try {
				token = parents().invite(ctx.formParam("email"), student, self);
			} catch ( FieldWarning e ) {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				Web.render(ctx, new View("Invite a Parent", "/students/" + student + "/parents").add(View.Block.note(null, e.getMessage(), List.of())));
				return;
			}
			ServerMain.LOG.info((self ? "Adult student invited: " : "Parent invited: ") + "studio=" + ServerMain.studioKey(ctx) + " student=" + student + " admin=" + Session.adminName());
			showLink(site, ctx, student, ctx.formParam("email"), token);
		});
		site.post("/students/{id}/parents/{parent}/link", ctx -> {
			if ( !inviter(ctx) ) return;
			String student = StudentPages.student(ctx), parent = linkedParent(ctx, student);
			if ( parent == null ) return;
			String email = parents().getFieldValue(parent, EMAIL);
			String token = parents().invite(email, student, !parents().selfOf(parent).isEmpty());
			ServerMain.LOG.info("Parent sign-in link made: studio=" + ServerMain.studioKey(ctx) + " student=" + student + " parent=" + parent + " admin=" + Session.adminName());
			showLink(site, ctx, student, email, token);
		});
		site.post("/students/{id}/parents/{parent}/remove", ctx -> {
			if ( !inviter(ctx) ) return;
			String student = StudentPages.student(ctx), parent = linkedParent(ctx, student);
			if ( parent == null ) return;
			parents().unlink(parent, student);
			ServerMain.LOG.info("Parent removed: studio=" + ServerMain.studioKey(ctx) + " student=" + student + " parent=" + parent + " admin=" + Session.adminName());
			ctx.redirect("/students/" + student + "/parents");
		});

		// ---- signing in, and following an invitation ----
		site.config().routes.get("/parent/login", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> login(ctx, null)));
		site.config().routes.post("/parent/login", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			String email = ctx.formParam("email"), password = ctx.formParam("password");
			if ( email == null || password == null || email.isBlank() || email.length() > 200 || password.length() > 200 ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				login(ctx, WRONG);
				return;
			}
			String account = ServerMain.studioKey(ctx) + "|parent|" + email.strip().toLowerCase(), address = ServerMain.studioKey(ctx) + "@" + ServerMain.clientIp(ctx);
			long wait = limiter.waitSeconds(account, address);
			if ( wait > 0 ) {
				ctx.status(HttpStatus.TOO_MANY_REQUESTS);
				login(ctx, "Too many wrong attempts. Try again in " + (wait + 1) + " seconds.");
				return;
			}
			String found = parents().find(email);
			if ( found == null || !parents().isActive(found) ) Passwords.verify(password, unknown); // the same work as a real check, so timing doesn't tell
			String parent = parents().signIn(email, password);
			if ( parent == null ) {
				limiter.failed(account, address);
				ServerMain.LOG.warning("Parent sign-in refused: studio=" + ServerMain.studioKey(ctx) + " ip=" + ServerMain.clientIp(ctx));
				ctx.status(HttpStatus.UNAUTHORIZED);
				login(ctx, WRONG);
				return;
			}
			limiter.succeeded(account);
			signIn(ctx, parent);
			ctx.redirect("/parent");
		}));
		site.config().routes.post("/parent/logout", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			HttpSession session = ctx.req().getSession(false);
			if ( session != null ) session.invalidate();
			ctx.redirect("/parent/login");
		}));
		Handler invite = ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			String parent = parents().byInvite(ctx.pathParam("token"));
			if ( parent == null ) {
				ctx.status(HttpStatus.NOT_FOUND);
				Web.render(ctx, outside(ctx, new View("This link has expired", null).add(View.Block.note(null,
					   "Sign-in links work once, for " + ParentsRegistry.INVITE_DAYS + " days. Ask the studio for a new one.", List.of(View.Action.link("Sign in", "/parent/login"))))));
				return;
			}
			ctx.attribute(Web.FRAME, frame(ctx, null));
			FormDialogs.Spec form = FormDialogs.form("Welcome to " + EntityMapper.get(ConfigEntity.class).studioName())
				   .field("Your name").value("Your name", parents().getFieldValue(parent, NAME))
				   .field("Password", "At least 10 characters")
				   .save(v -> parents().accept(parent, v.get("Your name"), v.get("Password")));
			if ( "GET".equals(ctx.req().getMethod()) ) Web.showForm(ctx, form, null);
			else if ( ServerMain.csrfMatches(ctx) ) Web.submitForm(ctx, form, null, c -> {
				signIn(c, parent);
				return "/parent";
			});
		});
		site.config().routes.get("/parent/invite/{token}", invite);
		site.config().routes.post("/parent/invite/{token}", invite);

		// ---- the parent's own pages ----
		site.config().routes.get("/parent/menu", parentPage(site, false, ctx -> Web.render(ctx, Web.menu(frame(ctx, signedIn(ctx))).add(View.Block.form("Language",
			   "The portal, the check-in kiosk and the studio's emails. What the studio writes itself stays as written.", new View.Inline("/parent/language",
			   List.of(new View.Filter("language", "Language", "es".equals(Words.lang()) ? "Español" : "English", List.of("English", "Español"))), "Save"))))));
		site.config().routes.get("/parent", parentPage(site, false, ctx -> {
			if ( parents().isStudentLogin(signedIn(ctx)) ) {
				ctx.redirect("/parent/children/" + parents().selfOf(signedIn(ctx)));
				return;
			}
			View view = new View("Your family", null);
			List<String> kids = children(ctx);
			PostgresStore unreadStore = Uploads.store();
			long unread = unreadStore == null ? 0 : MessagePages.unreadFor(unreadStore, signedIn(ctx));
			for ( String closure : MessagePages.closures(unreadStore) ) view.add(View.Block.note("Notice", closure, List.of()));
			if ( unread > 0 ) view.add(View.Block.note(null, unread == 1 ? "You have a new message from the studio." : "You have " + unread + " new messages from the studio.",
				   List.of(View.Action.link("Read messages", "/parent/messages").asMain())));
			if ( kids.isEmpty() ) view.add(View.Block.note(null, "No children are linked to this account yet. Please ask the studio.", List.of()));
			for ( String child : kids ) { // one card per dancer, with one clear way in (tickets, masterclasses and the rest are in the menu)
				String[] info = StudentPages.info(child);
				view.add(View.Block.facts(info[0] + " " + info[1], List.of(new View.Fact("Level", StudentPages.blank(info[2]).isEmpty() ? "Not set yet" : info[2])),
					   List.of(View.Action.link("Classes, balance and forms", "/parent/children/" + child))));
			}
			PostgresStore store = Uploads.store();
			if ( store != null ) { // one balance per family, as the studio bills it
				List<View.Row> balances = new ArrayList<>();
				Payments.Settings pay = Payments.settings(store.database(), store.studio());
				boolean autopay = pay.autopay() && CardPayments.available(site, ctx);
				int last = Core.Utilities.Chronos.today().getYear() - 1;
				var paid = YearStatements.paid(last); // once for the page, whatever the number of families
				for ( long family : families(ctx, store) ) {
					List<View.Cell> cells = new ArrayList<>(List.of(View.Cell.of(FamilyPages.name(Families.find(store, family))), FamilyPages.owes(Families.owes(store, family))));
					List<View.Action> actions = List.of();
					if ( autopay ) {
						Autopay.Running on = Autopay.running(store, family);
						cells.add(View.Cell.of(on == null ? "Off" : "On: " + on.label() + ", the " + Autopay.ordinal(pay.autopayDay()) + " of each month"));
						actions = on == null ? List.of(View.Action.link("Set up auto-pay", "/parent/families/" + family + "/autopay"))
							   : List.of(View.Action.danger("Turn off auto-pay", "/parent/families/" + family + "/autopay/off", "Turn off auto-pay? You can set it up again any time."));
					}
					if ( !YearStatements.payments(Families.find(store, family), paid).isEmpty() ) {
						actions = new ArrayList<>(actions);
						actions.add(View.Action.link(last + " payment statement", YearStatements.link(family, last, true)));
					}
					balances.add(new View.Row(cells, actions));
				}
				if ( !balances.isEmpty() ) view.add(View.Block.table("Family balance", new View.Table(autopay ? List.of("Family", "Balance", "Auto-pay") : List.of("Family", "Balance"), balances, ""), List.of()));
			}
			Web.render(ctx, view);
		}));
		site.config().routes.get("/parent/children/{id}", parentPage(site, false, ctx -> child(site, ctx)));
		// a parent makes, changes or removes their teen's own login
		site.config().routes.post("/parent/children/{id}/login", parentPage(site, true, ctx -> teenLoginChange(ctx, id -> {
			String[] info = StudentPages.info(id);
			parents().createStudentLogin(id, ctx.formParam("login"), info[0] + " " + info[1], ctx.formParam("password"));
			return "Login made";
		})));
		site.config().routes.post("/parent/children/{id}/login/password", parentPage(site, true, ctx -> teenLoginChange(ctx, id -> {
			String login = parents().studentLoginOf(id);
			if ( login == null ) return null;
			parents().setPassword(login, ctx.formParam("password"));
			return "Password changed";
		})));
		site.config().routes.post("/parent/children/{id}/login/remove", parentPage(site, true, ctx -> teenLoginChange(ctx, id -> {
			String login = parents().studentLoginOf(id);
			if ( login == null ) return null;
			parents().removeStudentLogin(login);
			return "Login removed";
		})));
		childForm(site, "/parent/children/{id}/contact", ( ctx, id, info ) -> FormDialogs.form("Contact details for " + info[0])
			   .optional("Email", null).value("Email", StudentPages.blank(info[3]))
			   .optional("Phone", null).value("Phone", StudentPages.blank(info[4]))
			   .optional("Address", null).value("Address", StudentPages.blank(info[9]))
			   .save(v -> change(ctx, id, Map.of(3, check("Email", v.get("Email")), 4, check("Phone", v.get("Phone")), 9, v.get("Address")), "Contact details changed")));
		childForm(site, "/parent/children/{id}/medical", ( ctx, id, info ) -> FormDialogs.form("Medical notes for " + info[0])
			   .optional("Medical notes", "Allergies, injuries, anything the teachers should know").value("Medical notes", StudentPages.blank(info[5]))
			   .save(v -> change(ctx, id, Map.of(5, v.get("Medical notes")), "Medical notes changed")));
		site.config().routes.post("/parent/children/{id}/pay", parentPage(site, true, ctx -> {
			if ( !ownChild(ctx) ) return;
			String id = ctx.pathParam("id");
			double owed = -EntityMapper.get(TuitionEntriesRegistry.class).balance(id);
			if ( owed < 0.5 || !CardPayments.available(site, ctx) ) { // Stripe's smallest card charge is $0.50
				ctx.redirect(back(ctx));
				return;
			}
			CardPayments.pay(site, ctx, id, owed, back(ctx), "bank".equals(ctx.queryParam("by")) ? Payments.BANK : Payments.CARD);
		}));

		// ---- auto-pay: the agreement, Stripe's page to save the card or bank account, and turning it off ----
		site.config().routes.get("/parent/families/{family}/autopay", parentPage(site, false, ctx -> autopayPage(site, ctx, null)));
		site.config().routes.post("/parent/families/{family}/autopay", parentPage(site, true, ctx -> {
			Long family = ownFamily(ctx);
			if ( family == null || !autopayOpen(site, ctx) ) return;
			PostgresStore store = Uploads.store();
			Payments.Settings pay = Payments.settings(store.database(), store.studio());
			String method = "Card".equals(ctx.formParam("method")) && pay.cardAutopay() ? Payments.CARD : Payments.BANK;
			String name = ctx.formParam("name") == null ? "" : ctx.formParam("name").strip();
			if ( name.length() < 2 || name.length() > 100 || !"on".equals(ctx.formParam("agree")) ) {
				ctx.status(422);
				autopayPage(site, ctx, "Type your full name and tick the box to agree.");
				return;
			}
			String studioName = EntityMapper.get(ConfigEntity.class).studioName(), key = ServerMain.studioKey(ctx), parent = signedIn(ctx);
			long agreement = Autopay.agree(store, family, parent, method, name, Autopay.wording(studioName, method, pay.autopayDay()), ServerMain.clientIp(ctx));
			ServerMain.LOG.info("Auto-pay agreed: studio=" + key + " family=" + family + " method=" + method);
			String account = Accounts.account(site.studios().database(), key).connected(), back = site.origin(ctx) + "/parent";
			BillingPages.redirectTo(ctx, () -> Autopay.checkout(site.stripe(), account, key, family, parent, method, agreement, back));
		}));
		site.config().routes.post("/parent/families/{family}/autopay/off", parentPage(site, true, ctx -> {
			Long family = ownFamily(ctx);
			if ( family == null ) return;
			PostgresStore store = Uploads.store();
			if ( Autopay.end(store, family, "parent:" + signedIn(ctx)) ) {
				ServerMain.LOG.info("Auto-pay turned off by a parent: studio=" + ServerMain.studioKey(ctx) + " family=" + family);
				Payments.toStudio(store, ServerMain.studioKey(ctx), "Auto-pay turned off", parents().name(signedIn(ctx)) + " turned off auto-pay for "
					   + FamilyPages.name(Families.find(store, family)) + ". Their balance won't be charged automatically any more.", null);
			}
			ctx.redirect("/parent");
		}));

	}

	/** True when the student is at least the studio's adult age (from their date of birth). */
	static boolean adult ( String student ) {

		try {
			Object born = students().getFieldValue(student, DATE_OF_BIRTH);
			LocalDate birthday = Chronos.getStandardizedDate(String.valueOf(born));
			return !birthday.plusYears(EntityMapper.get(ConfigEntity.class).adultAge()).isAfter(Core.Utilities.Chronos.today());
		} catch ( Exception unknown ) {
			return false;
		}

	}

	/**
	 * True when the signed-in account may sign forms and upload medical documents for {id}: one of its parents, or the
	 * student themself once they're an adult. Otherwise answers 404.
	 */
	static boolean actsFor ( Context ctx ) {

		if ( !ownChild(ctx) ) return false;
		String self = parents().selfOf(signedIn(ctx));
		if ( self.isEmpty() || adult(self) ) return true;
		Web.notFound(ctx);
		return false;

	}

	/** "parent" or "student": who the signed-in account is to the student it acts for. */
	static String signerKind ( Context ctx ) { return parents().selfOf(signedIn(ctx)).isEmpty() ? Signatures.PARENT : Signatures.STUDENT; }

	/** Parents see tuition, and a new link replaces a parent's password, so inviting takes both Students and Finances. */
	static boolean inviter ( Context ctx ) { return Web.allowed(ctx, PERM_STUDENTS) && Web.allowed(ctx, PERM_FINANCES); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	interface ChildForm { FormDialogs.Spec of ( Context ctx, String id, String[] info ); }

	/** A form about one of the signed-in parent's children; back to the child's page after saving. */
	private static void childForm ( Web.Site site, String path, ChildForm form ) {

		site.config().routes.get(path, parentPage(site, false, ctx -> {
			if ( ownChild(ctx) ) Web.showForm(ctx, form.of(ctx, ctx.pathParam("id"), StudentPages.info(ctx.pathParam("id"))), back(ctx));
		}));
		site.config().routes.post(path, parentPage(site, true, ctx -> {
			if ( ownChild(ctx) ) Web.submitForm(ctx, form.of(ctx, ctx.pathParam("id"), StudentPages.info(ctx.pathParam("id"))), back(ctx), ParentPages::back);
		}));

	}

	/** The parent signed in at this studio (active, and the session belongs here), or null. */
	static String signedIn ( Context ctx ) {

		if ( !ServerMain.studioKey(ctx).equals(ServerMain.sessionValue(ctx, ServerMain.STUDIO, null)) ) return null;
		String parent = ServerMain.sessionValue(ctx, ServerMain.PARENT, null);
		return parent != null && parents().getOrderedIDs().contains(parent) && parents().isActive(parent) ? parent : null;

	}

	private static void signIn ( Context ctx, String parent ) {

		ctx.req().changeSessionId(); // a session ID planted before sign-in is worthless after it
		HttpSession session = ctx.req().getSession();
		session.removeAttribute(ServerMain.ADMIN); // one person per session
		session.setAttribute(ServerMain.STUDIO, ServerMain.studioKey(ctx));
		session.setAttribute(ServerMain.PARENT, parent);
		session.setAttribute(ServerMain.CSRF, ServerMain.randomToken());
		ServerMain.LOG.info("Parent signed in: studio=" + ServerMain.studioKey(ctx) + " parent=" + parent);
		try {
			Words.signedIn(ctx, parents().getFieldValue(parent, EMAIL));
		} catch ( Exception e ) {
			ServerMain.LOG.warning("Couldn't read a parent's language: " + e.getMessage()); // the page stays in the browser's language
		}

	}

	/** A parent page: inside its studio, with a signed-in parent (pages send others to sign in; actions refuse them and need the form token). */
	static Handler parentPage ( Web.Site site, boolean post, Web.Page page ) {

		return ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			String parent = signedIn(ctx);
			if ( parent == null ) {
				if ( post ) ctx.status(HttpStatus.FORBIDDEN).result("Sign in first.");
				else ctx.redirect("/parent/login");
				return;
			}
			if ( post && !ServerMain.csrfMatches(ctx) ) return;
			if ( parents().isStudentLogin(parent) && !teenMay(ctx.path(), parents().selfOf(parent)) ) { // the whole fence for teens' logins
				Web.notFound(ctx);
				return;
			}
			ctx.attribute(Web.FRAME, frame(ctx, parent));
			page.handle(ctx);
		});

	}

	/**
	 * What a teen's own login may open: their page, report cards, forms waiting for their signature (and their receipts),
	 * and their calendar feed. No money, medical documents, messages or anything else.
	 */
	static boolean teenMay ( String path, String self ) {

		String me = "/parent/children/" + java.util.regex.Pattern.quote(self);
		return path.matches("/parent(/menu|/calendar|/calendar/reset|/hours)?") || path.matches(me + "(/report-cards/[^/]+|/(forms|signatures|form-files)/[^/]+)?");

	}

	/** A teen's login: the student is 13 or older (by birth date) and not yet the studio's adult age. */
	static boolean teen ( String student ) {

		try {
			LocalDate birthday = Chronos.getStandardizedDate(String.valueOf((Object) students().getFieldValue(student, DATE_OF_BIRTH)));
			return !birthday.plusYears(13).isAfter(Core.Utilities.Chronos.today()) && !adult(student);
		} catch ( Exception unknown ) {
			return false; // no birth date: can't tell they're 13
		}

	}

	private static final List<Web.NavGroup> TEEN_NAV = List.of(new Web.NavGroup("Home", "today", List.of(new Web.NavItem("Home", "/parent", "/parent/children"))),
		   new Web.NavGroup("Calendar", "classes", List.of(new Web.NavItem("Calendar feed", CalendarFeed.PARENT))),
		   new Web.NavGroup("Volunteer hours", "heart", List.of(new Web.NavItem("Volunteer hours", VolunteerHours.PORTAL))));

	private static Web.Frame frame ( Context ctx, String parent ) {

		List<Web.NavGroup> nav = parent != null && parents().isStudentLogin(parent) ? TEEN_NAV : Uploads.store() == null ? NAV.subList(0, 1) : NAV;
		return new Web.Frame(EntityMapper.get(ConfigEntity.class).studioName(), parent == null ? null : parents().name(parent), ServerMain.csrf(ctx), Web.Frame.place(nav, ctx.path()), nav, "/parent/logout", null);

	}

	static View outside ( Context ctx, View view ) {

		ctx.attribute(Web.FRAME, frame(ctx, null));
		return view;

	}

	/** The signed-in parent's children that are still students here. */
	static List<String> children ( Context ctx ) {

		List<String> students = students().getOrderedIDs();
		return parents().children(signedIn(ctx)).stream().filter(students::contains).toList();

	}

	/** True when {id} is one of the signed-in parent's children; otherwise answers 404. */
	static boolean ownChild ( Context ctx ) {

		String id = Web.id(ctx.pathParam("id"));
		if ( id != null && children(ctx).contains(id) ) return true;
		Web.notFound(ctx);
		return false;

	}

	static String back ( Context ctx ) { return "/parent/children/" + ctx.pathParam("id"); }

	private static String fee ( long cents ) { return cents > 0 ? " (+" + Ledger.money(cents) + " fee)" : ""; }

	/** The families of the signed-in parent's children. */
	static List<Long> families ( Context ctx, PostgresStore store ) throws java.sql.SQLException {

		List<Long> families = new ArrayList<>();
		for ( String child : children(ctx) ) {
			long family = Families.of(store, child);
			if ( !families.contains(family) ) families.add(family);
		}
		return families;

	}

	/** The family in the path when it's one of the parent's; otherwise answers 404 and null. */
	static Long ownFamily ( Context ctx ) throws java.sql.SQLException {

		String id = ctx.pathParam("family");
		PostgresStore store = Uploads.store();
		if ( store != null && id.matches("\\d{1,18}") && families(ctx, store).contains(Long.parseLong(id)) ) return Long.parseLong(id);
		Web.notFound(ctx);
		return null;

	}

	/** True when the studio offers auto-pay; otherwise answers 404. */
	private static boolean autopayOpen ( Web.Site site, Context ctx ) throws java.sql.SQLException {

		PostgresStore store = Uploads.store();
		if ( store != null && CardPayments.available(site, ctx) && Payments.settings(store.database(), store.studio()).autopay() ) return true;
		Web.notFound(ctx);
		return false;

	}

	/** The agreement page: what auto-pay does, the exact wording signed, card or bank, typed name and "I agree". */
	private static void autopayPage ( Web.Site site, Context ctx, String error ) throws Exception {

		Long family = ownFamily(ctx);
		if ( family == null || !autopayOpen(site, ctx) ) return;
		PostgresStore store = Uploads.store();
		Payments.Settings pay = Payments.settings(store.database(), store.studio());
		String studioName = EntityMapper.get(ConfigEntity.class).studioName();
		View view = new View("Set up auto-pay", "/parent").add(View.Block.note(null, "Your family's whole balance is charged on the " + Autopay.ordinal(pay.autopayDay())
			   + " of each month, after an email 3 days before. Next, Stripe's page asks for the bank account or card (it never reaches PointeHQ).", List.of()));
		view.add(View.Block.note(pay.cardAutopay() ? "What you agree to (bank account)" : "What you agree to", Autopay.wording(studioName, Payments.BANK, pay.autopayDay()), List.of()));
		if ( pay.cardAutopay() ) view.add(View.Block.note("What you agree to (card)", Autopay.wording(studioName, Payments.CARD, pay.autopayDay()), List.of()));
		if ( error != null ) view.add(View.Block.note(null, error, List.of()));
		List<String> methods = pay.cardAutopay() ? List.of("Bank account", "Card") : List.of("Bank account");
		view.add(View.Block.form("Agree", "Typing your full name and ticking the box is your signature.", new View.Inline("/parent/families/" + family + "/autopay",
			   List.of(new View.Filter("method", "Pay with", methods.getFirst(), methods), new View.Filter("name", "Your full name", "", null),
				   View.Filter.checkbox("agree", "I have read this and agree to it")), "Continue to Stripe")));
		Web.render(ctx, view);

	}

	private static void child ( Web.Site site, Context ctx ) throws Exception {

		if ( !ownChild(ctx) ) return;
		String id = ctx.pathParam("id");
		String[] info = StudentPages.info(id);
		if ( parents().isStudentLogin(signedIn(ctx)) ) {
			teenPage(ctx, id, info);
			return;
		}
		View view = new View(info[0] + " " + info[1], "/parent");
		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		double balance = entries.balance(id);
		List<View.Row> rows = new ArrayList<>();
		java.util.Set<String> pending = Payments.pending(Uploads.store());
		for ( String e : entries.forStudent(id) ) {
			double amount = entries.amount(e);
			rows.add(new View.Row(List.of(View.Cell.of(entries.date(e).format(StudentPages.DAY)), View.Cell.of(entries.kind(e) + (pending.contains(e) ? " (pending)" : "")),
				   View.Cell.of((amount > 0 ? "+" : "−") + Web.money(Math.abs(amount)))), List.of()));
		}
		Collections.reverse(rows);
		List<View.Action> pay = new ArrayList<>();
		if ( balance <= -0.5 && CardPayments.available(site, ctx) ) {
			Payments.Settings settings = Payments.settings(Uploads.store().database(), Uploads.store().studio());
			long cents = Math.round(-balance * 100);
			pay.add(View.Action.post("Pay " + Web.money(-balance) + " by card" + fee(settings.fee(Payments.CARD, cents)), back(ctx) + "/pay").asMain());
			if ( settings.bank() ) pay.add(View.Action.post("Pay " + Web.money(-balance) + " by bank account" + fee(settings.fee(Payments.BANK, cents)), back(ctx) + "/pay?by=bank"));
		}
		View.Block tuition = View.Block.table("Tuition: " + TuitionEntriesRegistry.balanceText(balance), new View.Table(List.of("Date", "Item", "Amount"), rows.stream().limit(15).toList(), "No tuition entries yet."), pay);
		View.Block forms = FormPages.forChild(ctx, id);
		if ( balance <= -0.5 ) view.add(tuition); // something to pay comes first
		if ( forms != null ) view.add(forms);
		View.Block scholarship = Uploads.store() == null ? null : Scholarships.forPortal(Uploads.store(), id);
		if ( scholarship != null ) view.add(scholarship);

		view.add(View.Block.calendar(List.of(), childCalendar(ctx, id, info[2]), List.of()));

		InboxRegistry inbox = EntityMapper.get(InboxRegistry.class);
		List<View.Row> messages = new ArrayList<>();
		for ( String m : inbox.forStudent(id).stream().limit(20).toList() ) {
			LocalDate on = Core.Utilities.Chronos.birthDate(inbox.getFieldValue(m, DATE)); // any saved date, read the same way
			messages.add(new View.Row(List.of(View.Cell.of(on == null ? String.valueOf((Object) inbox.getFieldValue(m, DATE)) : on.format(StudentPages.DAY)), View.Cell.of(inbox.getFieldValue(m, INBOX_KIND)),
				   View.Cell.of(inbox.getFieldValue(m, MESSAGE))), List.of()));
		}
		view.add(View.Block.table("Messages from the studio", new View.Table(List.of("Date", "About", "Message"), messages, "No messages."), List.of()));
		if ( balance > -0.5 ) view.add(tuition);

		View.Block lessons = Lessons.forStudent(id);
		view.add(lessons != null ? lessons : View.Block.note("Private lessons", "Ask a teacher for a private lesson.", List.of(View.Action.link("Private lessons", Lessons.PORTAL))));
		View.Block seasons = Seasons.forPortal(ctx, Uploads.store(), id);
		if ( seasons != null ) view.add(seasons);
		View.Block waitlists = Waitlists.forPortal(Uploads.store(), id);
		if ( waitlists != null ) view.add(waitlists);
		View.Block reports = ReportCards.forPortal(id);
		if ( reports != null ) view.add(reports);
		ReportCards.charts(id).forEach(view::add);
		View.Block cards = PunchCards.forPortal(site, ctx, id);
		if ( cards != null ) view.add(cards);
		View.Block strikes = Strikes.forPortal(id);
		if ( strikes != null ) view.add(strikes);
		view.add(View.Block.note("Absences", "Ask the studio to excuse a planned absence, so it doesn't count against attendance.", List.of(View.Action.link("Absences", back(ctx) + "/absences"))));
		view.add(View.Block.facts("Contact and medical details", List.of(new View.Fact("Level", StudentPages.blank(info[2])), new View.Fact("Email", StudentPages.blank(info[3])),
			   new View.Fact("Phone", StudentPages.blank(info[4])), new View.Fact("Address", StudentPages.blank(info[9])),
			   new View.Fact("Medical notes", StudentPages.blank(info[5]).isEmpty() ? "None noted" : StudentPages.blank(info[5]))),
			   List.of(View.Action.link("Edit contact details", back(ctx) + "/contact"), View.Action.link("Edit medical notes", back(ctx) + "/medical"))));
		if ( teen(id) && parents().selfOf(signedIn(ctx)).isEmpty() ) view.add(teenLogin(ctx, id, info));
		if ( forms != null && (parents().selfOf(signedIn(ctx)).isEmpty() || adult(id)) )
			view.add(View.Block.note("Medical documents", "Doctors' notes and restrictions for the studio, seen only by staff allowed to.", List.of(View.Action.link("Medical documents", back(ctx) + "/medical-documents"))));
		Web.render(ctx, view);

	}

	interface TeenChange { String run ( String student ) throws Exception; }

	/** Only a parent (not the teen, not an adult student) of a child aged 13 to adult age; null from change means 404. */
	private static void teenLoginChange ( Context ctx, TeenChange change ) throws Exception {

		if ( !ownChild(ctx) ) return;
		String id = ctx.pathParam("id");
		if ( !parents().selfOf(signedIn(ctx)).isEmpty() || !teen(id) ) {
			Web.notFound(ctx);
			return;
		}
		try {
			String done = change.run(id);
			if ( done == null ) {
				Web.notFound(ctx);
				return;
			}
			ServerMain.LOG.info("Student login: " + done + ": studio=" + ServerMain.studioKey(ctx) + " student=" + id + " parent=" + signedIn(ctx));
			ctx.redirect(back(ctx));
		} catch ( FieldWarning e ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			Web.render(ctx, new View("Not saved", back(ctx)).add(View.Block.note(null, e.getMessage(), List.of(View.Action.link("Back", back(ctx))))));
		}

	}

	/** A teen's own page: schedule, attendance, report cards and forms waiting for them. */
	private static void teenPage ( Context ctx, String id, String[] info ) throws Exception {

		View view = new View(info[0] + " " + info[1], null);
		View.Block forms = FormPages.forChild(ctx, id);
		if ( forms != null ) view.add(forms);
		view.add(View.Block.calendar(List.of(), childCalendar(ctx, id, info[2]), List.of()));
		LocalDate today = Core.Utilities.Chronos.today();
		List<View.Row> rows = new ArrayList<>();
		List<Entities.TopLevelEntities.AttendanceRegistry.Visit> visits = new ArrayList<>(Entities.TopLevelEntities.AttendanceRegistry.visits(today.minusDays(90), today, id));
		visits.sort(java.util.Comparator.comparing(Entities.TopLevelEntities.AttendanceRegistry.Visit::date).reversed());
		for ( var v : visits ) rows.add(new View.Row(List.of(View.Cell.of(v.date().format(StudentPages.DAY)), View.Cell.of(v.className())), List.of()));
		view.add(View.Block.table("Attendance, last 90 days", new View.Table(List.of("Date", "Class"), rows, "No check-ins yet."), List.of()));
		View.Block reports = ReportCards.forPortal(id);
		if ( reports != null ) view.add(reports);
		ReportCards.charts(id).forEach(view::add);
		Web.render(ctx, view);

	}

	/** On a parent's page for a child of 13 or older: make, change or remove the child's own login. */
	private static View.Block teenLogin ( Context ctx, String id, String[] info ) {

		String login = parents().studentLoginOf(id), base = back(ctx) + "/login";
		if ( login == null )
			return View.Block.form(info[0] + "'s own login", info[0] + " can sign in to see their schedule, attendance and report cards, and sign forms that need their signature. No money, medical details or messages.",
				   new View.Inline(base, List.of(new View.Filter("login", "Username or their email", "", null), new View.Filter("password", "Password (10 or more characters)", "", null, "password")), "Make the login"));
		return new View.Block(info[0] + "'s own login", "Signs in as " + parents().getFieldValue(login, EMAIL) + ". Set a new password here if they forget it.", List.of(),
			   List.of(View.Action.danger("Remove the login", base + "/remove", "Remove " + info[0] + "'s login? They're signed out and can't sign in again.")), List.of(), null,
			   new View.Inline(base + "/password", List.of(new View.Filter("password", "New password", "", null, "password")), "Change the password"));

	}

	/**
	 * The child's calendar (month, week or day, from the address): the classes of their level, including one-offs, and
	 * the rehearsals and performances of productions they're cast in. View only.
	 * shortcut: shows every rehearsal of those productions, not only the ones for the child's roles.
	 */
	private static View.Calendar childCalendar ( Context ctx, String student, String level ) {

		Map<String, String> f = ScheduleCalendar.choices(ctx);
		for ( String key : List.of("campus", "room", "level", "teacher", "show") ) f.remove(key); // a parent sees their child's schedule only
		return ScheduleCalendar.build(back(ctx), f, childSlots(student, level, Reports.PdfSchedule.slots(f)), s -> null);

	}

	/** Of these slots, a dancer's own: classes at their level, and rehearsals and shows of productions they're cast in. */
	static List<Reports.PdfSchedule.Slot> childSlots ( String student, String level, List<Reports.PdfSchedule.Slot> all ) {

		java.util.Set<String> cast = new java.util.HashSet<>();
		var productions = EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class);
		for ( String production : productions.getAllProductions() )
			productions.read(production, p -> {
				for ( String role : p.getAllRoles() ) if ( List.of(p.getStudentsByRole(role)).contains(student) ) cast.add(production);
				return null;
			}, null);
		return all.stream().filter(s -> switch ( s.kind() ) {
			case Reports.PdfSchedule.CLASSES, Reports.PdfSchedule.ONE_OFF -> s.levels().contains(level);
			case Reports.PdfSchedule.REHEARSALS, Reports.PdfSchedule.PERFORMANCES -> cast.contains(s.ref());
			case Reports.PdfSchedule.LESSONS -> Lessons.isFor(s, student);
			default -> false;
		}).toList();

	}

	/** Saves the changed student fields (indexes into the student's info) and logs that this parent changed them. */
	private static void change ( Context ctx, String id, Map<Integer, String> fields, String what ) throws Exception {

		StudentEntity student = students().getStudent(id);
		String[] info = student.getInfo();
		fields.forEach(( i, value ) -> info[i] = value == null ? "" : value.strip());
		student.saveInfo(info);
		student.logDecision(StudentEntity.PROFILEDATA, "parent " + parents().name(signedIn(ctx)), what, null);
		ServerMain.LOG.info(what + " by a parent: studio=" + ServerMain.studioKey(ctx) + " student=" + id + " parent=" + signedIn(ctx));

	}

	/** The value when blank or valid for its field (the desktop's own email and phone rules); a field error otherwise. */
	private static String check ( String label, String value ) throws FieldWarning {

		if ( value == null || value.isBlank() ) return "";
		try {
			if ( label.equals("Email") ) Core.Utilities.InputValidator.isValidEmail(value.strip());
			else Core.Utilities.InputValidator.isValidPhoneNumber(value.strip());
		} catch ( Exception e ) {
			throw new FieldWarning(label, "Enter a valid " + label.toLowerCase() + ", or leave it empty.");
		}
		return value.strip();

	}

	/** The parent at {parent} if they're linked to this student; otherwise answers 404. */
	private static String linkedParent ( Context ctx, String student ) {

		String parent = Web.id(ctx.pathParam("parent"));
		if ( student != null && parent != null && parents().loginsOf(student).contains(parent) ) return parent;
		Web.notFound(ctx);
		return null;

	}

	/**
	 * Emails the sign-in link from the studio (through Resend) and shows it once, so staff can pass it on another way if
	 * the email doesn't arrive. Without the database (files only) there's no mail queue, so the admin's own mail opens.
	 */
	private static void showLink ( Web.Site site, Context ctx, String student, String email, String token ) throws Exception {

		String link = site.origin(ctx) + "/parent/invite/" + token, studio = EntityMapper.get(ConfigEntity.class).studioName(), to = email.strip();
		Mail.Message mail = invitation(to, null, studio, link);
		PostgresStore store = Uploads.store();
		boolean sent = store != null && Mail.isAddress(to);
		if ( sent ) Mail.queue(store, studio, invitation(to, Payments.studioEmail(store, ServerMain.studioKey(ctx)), studio, link), null);
		List<View.Action> actions = sent ? List.of(View.Action.link("Done", "/students/" + student + "/parents").asMain())
			   : List.of(View.Action.link("Email it", "mailto:" + URLEncoder.encode(to, StandardCharsets.UTF_8).replace("%40", "@") + "?subject=" + enc(mail.subject()) + "&body=" + enc(mail.text())),
				   View.Action.link("Done", "/students/" + student + "/parents"));
		Web.render(ctx, new View(sent ? "Sign-in link emailed" : "Parent Sign-in Link", "/students/" + student + "/parents")
			   .add(View.Block.facts(null, List.of(new View.Fact(sent ? "Emailed to" : "For", to), new View.Fact("Link", link)), actions))
			   .add(View.Block.note(null, (sent ? "If the email doesn't arrive, copy the link now and send it another way: it's shown only once. " : "Copy the link now: it's shown only once. ")
				   + "Following it, they set their name and a password (a new link also replaces a forgotten password).", List.of())));

	}

	/** The email with a parent's (or adult student's) sign-in link. */
	static Mail.Message invitation ( String to, String replyTo, String studio, String link ) {

		return new Mail.Message(to, replyTo, "Your " + studio + " account", "Hello,\n\nFollow this link to set up your " + studio + " account on PointeHQ: you choose your name and a password. "
			   + "It works once, within " + ParentsRegistry.INVITE_DAYS + " days:\n\n" + link + "\n");

	}

	private static String enc ( String s ) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

	private static void login ( Context ctx, String error ) {

		Map<String, Object> values = new java.util.HashMap<>();
		values.put("studioName", EntityMapper.get(ConfigEntity.class).studioName());
		values.put("csrf", ServerMain.csrf(ctx));
		values.put("error", error);
		values.put("parent", true);
		values.put("note", null);
		Web.html(ctx, "login.jte", values);

	}

}
