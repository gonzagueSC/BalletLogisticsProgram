package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.FormsRegistry;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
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
 * Volunteers on the web: the public sign-up page (an emailed link sets the password, so it only reaches the email's
 * owner), the volunteer's own page (status, trainings, shifts, their family's hours), and the studio's pages (approving,
 * linking a family, background checks, trainings, and each show's venue, jobs, shifts, check-in and required hours).
 * Managing volunteers needs Productions; checking someone in needs only to be signed in; background checks need the top
 * role or a role the studio allowed.
 */
final class VolunteerPages {

	private VolunteerPages () { }

	static void register ( Web.Site site ) {

		LoginLimiter signups = new LoginLimiter();

		// ---- the public sign-up ----
		site.config().routes.get("/volunteer", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> signUpPage(ctx, null)));
		site.config().routes.post("/volunteer", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !ServerMain.csrfMatches(ctx) ) return;
			PostgresStore store = Uploads.store();
			String address = "volunteer@" + ServerMain.studioKey(ctx) + "@" + ctx.ip();
			String name = form(ctx, "name"), email = form(ctx, "email"), phone = form(ctx, "phone"), forText = form(ctx, "for");
			String problem = store == null ? "Volunteering needs the PointeHQ service." : signups.waitSeconds(address) > 0 ? "Too many sign-ups from this address. Try again later."
				   : name.isEmpty() || name.length() > 80 ? "Enter your name." : !Mail.isAddress(email) ? "Enter your email address."
				   : phone.length() > 40 ? "Enter a phone number of up to 40 characters." : forText.length() > 100 ? "Keep \"volunteering for\" under 100 characters." : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				signUpPage(ctx, problem);
				return;
			}
			signups.failed(address); // every sign-up counts toward the address's limit
			ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
			String token = parents.inviteVolunteer(email), studioName = EntityMapper.get(ConfigEntity.class).studioName(), origin = site.origin(ctx);
			String account = parents.find(email);
			if ( token != null ) {
				Volunteers.join(store, account, phone, forText, null);
				Mail.queue(store, studioName, new Mail.Message(email, Payments.studioEmail(store, ServerMain.studioKey(ctx)), "Finish signing up to volunteer", "Hello " + name
					   + ",\n\nThanks for signing up to volunteer with " + studioName + ". Choose a password here to finish (the link works for " + ParentsRegistry.INVITE_DAYS + " days):\n\n"
					   + origin + "/parent/invite/" + token + "\n\nThe studio will confirm you, and then you can sign up for shifts."), null);
			} else Mail.queue(store, studioName, new Mail.Message(email, Payments.studioEmail(store, ServerMain.studioKey(ctx)), "Volunteering with " + studioName,
				   "Hello,\n\nYou already have an account with " + studioName + ". Sign in at " + origin + "/parent/login and choose Volunteer to sign up."), null);
			ServerMain.LOG.info("Volunteer sign-up: studio=" + ServerMain.studioKey(ctx));
			Web.render(ctx, ParentPages.outside(ctx, new View("Check your email", null).add(View.Block.note(null, "We've emailed " + email + " a link to finish signing up. "
				   + "If it doesn't arrive in a few minutes, check your spam folder.", List.of()))));
		}));

		// ---- the volunteer's own page ----
		site.config().routes.get("/parent/volunteer", ParentPages.parentPage(site, false, VolunteerPages::mine));
		site.config().routes.post("/parent/volunteer", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store == null ) return;
			String phone = form(ctx, "phone");
			Long family = null;
			for ( long f : ParentPages.families(ctx, store) ) if ( FamilyPages.name(Families.find(store, f)).equals(ctx.formParam("family")) ) family = f;
			if ( phone.length() > 40 ) {
				ctx.status(HttpStatus.BAD_REQUEST);
				ctx.result("Enter a phone number of up to 40 characters.");
				return;
			}
			Volunteers.join(store, ParentPages.signedIn(ctx), phone, null, family);
			ctx.redirect("/parent/volunteer");
		}));
		site.config().routes.post("/parent/volunteer/trainings/{training}/{how}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			String account = ParentPages.signedIn(ctx), how = ctx.pathParam("how");
			Volunteers.Training t = store == null || Volunteers.volunteer(store, account) == null ? null : training(store, ctx.pathParam("training"));
			if ( t == null || !List.of("sign", "confirm", "proof").contains(how) ) {
				Web.notFound(ctx);
				return;
			}
			if ( how.equals("sign") && t.kind().equals("sign") ) {
				String typed = form(ctx, "name");
				if ( typed.length() < 2 || typed.length() > 100 || !"on".equals(ctx.formParam("agree")) ) {
					ctx.status(422);
					mine(ctx, "Type your full name and tick the box to sign " + t.name() + ".");
					return;
				}
				Volunteers.finish(store, t.id(), account, "signed", typed, null, null);
			} else if ( how.equals("confirm") && t.kind().equals("read") ) Volunteers.finish(store, t.id(), account, "confirmed", null, null, null);
			else if ( how.equals("proof") && t.kind().equals("course") ) {
				byte[] file = Uploads.bytes(ctx.uploadedFile("proof"));
				String type = file == null ? null : Uploads.type(file, true);
				if ( type == null ) {
					ctx.status(422);
					mine(ctx, "Upload the proof as a PDF or a photo (JPEG, PNG or HEIC), up to 10 MB.");
					return;
				}
				long id = Uploads.save(store, "proof", null, Uploads.cleanName(ctx.uploadedFile("proof").filename()), file, type, "volunteer:" + account);
				Volunteers.finish(store, t.id(), account, "proof", null, id, null);
			} else {
				Web.notFound(ctx);
				return;
			}
			ctx.redirect("/parent/volunteer");
		}));
		site.config().routes.get("/parent/volunteer/trainings/{training}/form", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			Volunteers.Training t = store == null || Volunteers.volunteer(store, ParentPages.signedIn(ctx)) == null ? null : training(store, ctx.pathParam("training"));
			FormsRegistry forms = EntityMapper.get(FormsRegistry.class);
			if ( t == null || !t.kind().equals("sign") || t.formId() == null || !forms.getOrderedIDs().contains(t.formId()) ) {
				Web.notFound(ctx);
				return;
			}
			Uploads.send(ctx, store, Uploads.find(store, Long.parseLong(forms.file(t.formId()))));
		}));
		site.config().routes.post("/parent/volunteer/shifts", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			String account = ParentPages.signedIn(ctx), performance = ctx.queryParam("performance");
			Volunteers.Job job = store == null ? null : job(store, ctx.queryParam("job"));
			if ( job == null || performance == null || !production(job.production()).getAllPerformances().contains(performance) ) {
				Web.notFound(ctx);
				return;
			}
			if ( "cancel".equals(ctx.queryParam("do")) ) Volunteers.update(store, "delete from volunteer_shifts where studio_id = {studio} and job_id = ? and performance = ? and account = ? and checked_in is null",
				   job.id(), performance, account);
			else if ( !Volunteers.notYet(store, account, job.production()).isEmpty() || !Volunteers.signUp(store, job, performance, account) ) {
				ctx.status(409);
				mine(ctx, "That shift isn't open to you: either its spots are taken, or there's something to finish first (listed under the show).");
				return;
			}
			ctx.redirect("/parent/volunteer");
		}));

		// ---- the studio's pages ----
		site.get("/volunteers", VolunteerPages::list);
		site.get("/volunteers/people/{account}", VolunteerPages::person);
		site.post("/volunteers/people/{account}/{what}", ctx -> {
			PostgresStore store = manage(ctx);
			String account = store == null ? null : account(ctx);
			if ( account == null ) return;
			String what = ctx.pathParam("what"), back = "/volunteers/people/" + account;
			switch ( what ) {
				case "approve", "decline", "pending" -> Volunteers.decide(store, account, what.equals("approve") ? "approved" : what.equals("decline") ? "declined" : "pending", SignedIn.adminID());
				case "family" -> {
					Long family = null;
					for ( Families.Family f : Families.all(store) ) if ( FamilyPages.name(f).equals(ctx.formParam("family")) ) family = f.id();
					Volunteers.family(store, account, family);
				}
				case "check", "uncheck" -> {
					if ( !Volunteers.mayCheck(store) ) {
						ctx.status(HttpStatus.FORBIDDEN);
						Web.render(ctx, new View("Not allowed", back).add(View.Block.note(null, "Your role can't mark background checks. The top role chooses who can.", List.of())));
						return;
					}
					if ( what.equals("uncheck") ) Volunteers.backgroundCheck(store, account, null, null, SignedIn.adminID());
					else {
						LocalDate on = date(ctx.formParam("on")), until = date(ctx.formParam("until"));
						if ( on == null || on.isAfter(LocalDate.now()) || until != null && !until.isAfter(on) ) {
							refuse(ctx, back, "Enter the check's date (today or before) as MM/DD/YYYY, and an expiry after it (or leave the expiry empty).");
							return;
						}
						Volunteers.backgroundCheck(store, account, on, until, SignedIn.adminID());
						ServerMain.LOG.info("Background check recorded: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
					}
				}
				default -> {
					if ( !what.matches("training-\\d{1,18}") || training(store, what.substring(9)) == null ) {
						Web.notFound(ctx);
						return;
					}
					Volunteers.finish(store, Long.parseLong(what.substring(9)), account, "staff", null, null, SignedIn.adminID());
				}
			}
			ctx.redirect(back);
		});
		site.get("/volunteers/people/{account}/proof/{training}", ctx -> {
			PostgresStore store = manage(ctx);
			String account = store == null ? null : account(ctx);
			Volunteers.Training t = account == null ? null : training(store, ctx.pathParam("training"));
			Long file = t == null ? null : Volunteers.proof(store, t.id(), account);
			if ( file == null ) {
				if ( account != null ) Web.notFound(ctx);
				return;
			}
			Uploads.send(ctx, store, Uploads.find(store, file));
		});
		site.post("/volunteers/trainings", ctx -> {
			PostgresStore store = manage(ctx);
			if ( store == null ) return;
			String name = form(ctx, "name"), kind = Map.of("Sign a form", "sign", "Read or watch", "read", "Outside course", "course").get(form(ctx, "kind"));
			String scope = form(ctx, "for"), link = form(ctx, "link"), formTitle = form(ctx, "form"), scopeName = "", formId = null;
			if ( scope.startsWith("Show: ") && productions().productionExists(scope.substring(6)) ) scopeName = scope.substring(6);
			else if ( scope.startsWith("Venue: ") ) for ( var v : Volunteers.venues(store).entrySet() ) if ( v.getValue().equals(scope.substring(7)) ) scopeName = String.valueOf(v.getKey());
			FormsRegistry forms = EntityMapper.get(FormsRegistry.class);
			for ( String f : forms.active() ) if ( forms.title(f).equals(formTitle) ) formId = f;
			String problem = name.isEmpty() || name.length() > 100 ? "A training needs a name." : kind == null ? "Choose what kind of training it is."
				   : !scope.equals("Every show") && scopeName.isEmpty() ? "Choose which shows it's for." : kind.equals("sign") && formId == null ? "Choose the form to sign (upload it under Students > Forms first)."
				   : kind.equals("read") && !link.matches("https://\\S{4,500}") ? "A read-or-watch training needs a link starting with https://." : null;
			if ( problem != null ) {
				refuse(ctx, "/volunteers", problem);
				return;
			}
			Volunteers.addTraining(store, name, kind, scope.equals("Every show") ? "all" : scope.startsWith("Show: ") ? "show" : "venue", scopeName, kind.equals("sign") ? formId : null,
				   kind.equals("read") ? link : null, form(ctx, "instructions"));
			ctx.redirect("/volunteers");
		});
		site.post("/volunteers/trainings/{training}/retire", ctx -> {
			PostgresStore store = manage(ctx);
			Volunteers.Training t = store == null ? null : training(store, ctx.pathParam("training"));
			if ( t != null ) Volunteers.update(store, "update trainings set retired = true where studio_id = {studio} and id = ?", t.id());
			ctx.redirect("/volunteers");
		});
		site.post("/volunteers/check-roles", ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) || Uploads.store() == null ) return;
			AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
			String role = null;
			for ( String id : roles.getOrderedIDs() ) if ( roles.getFieldValue(id, NAME).equals(ctx.formParam("role")) ) role = id;
			if ( role != null ) Volunteers.checkRole(Uploads.store(), role, "Can mark them".equals(ctx.formParam("allowed")));
			ctx.redirect("/volunteers");
		});

		// ---- each show's volunteering ----
		site.get("/productions/{name}/volunteers", VolunteerPages::show);
		site.post("/productions/{name}/volunteers/{what}", ctx -> {
			String name = showName(ctx);
			PostgresStore store = Uploads.store();
			if ( !"checkin".equals(ctx.pathParam("what")) && !Web.allowed(ctx, PERM_PRODUCTIONS) ) return; // checking in needs only to be signed in
			if ( name == null || store == null ) {
				Web.notFound(ctx);
				return;
			}
			String back = "/productions/" + ProductionPages.seg(name) + "/volunteers";
			switch ( ctx.pathParam("what") ) {
				case "venue" -> {
					Long venue = null;
					for ( var v : Volunteers.venues(store).entrySet() ) if ( v.getValue().equals(ctx.formParam("venue")) ) venue = v.getKey();
					String added = form(ctx, "new");
					if ( added.length() > 100 ) {
						refuse(ctx, back, "Keep the venue's name under 100 characters.");
						return;
					}
					Volunteers.venue(store, name, venue, added);
				}
				case "jobs" -> {
					String job = form(ctx, "job"), needed = form(ctx, "needed"), hours = form(ctx, "hours");
					if ( job.isEmpty() || job.length() > 80 || !needed.matches("|\\d{1,3}") || "0".equals(needed) || !hours.matches("\\d{1,2}(\\.\\d{1,2})?") || Double.parseDouble(hours) <= 0 ) {
						refuse(ctx, back, "A job needs a name, how many people each performance needs (or empty), and the hours a shift counts for (like 3 or 2.5).");
						return;
					}
					Volunteers.update(store, "insert into volunteer_jobs (studio_id, production, name, needed, hours) values ({studio}, ?, ?, ?, ?)", name, job,
						   needed.isEmpty() ? null : Integer.parseInt(needed), new java.math.BigDecimal(hours));
				}
				case "usual" -> {
					for ( String job : Volunteers.USUAL_JOBS )
						if ( Volunteers.jobs(store, name).stream().noneMatch(j -> j.name().equals(job)) )
							Volunteers.update(store, "insert into volunteer_jobs (studio_id, production, name) values ({studio}, ?, ?)", name, job);
				}
				case "remove" -> {
					Volunteers.Job job = job(store, ctx.queryParam("job"));
					if ( job != null && job.production().equals(name) ) Volunteers.update(store, "delete from volunteer_jobs where studio_id = {studio} and id = ?", job.id());
				}
				case "checkin" -> {
					Volunteers.Job job = job(store, ctx.queryParam("job"));
					if ( job == null || !job.production().equals(name) || ctx.queryParam("account") == null ) {
						Web.notFound(ctx);
						return;
					}
					Volunteers.checkIn(store, job.id(), ctx.queryParam("performance"), ctx.queryParam("account"), SignedIn.adminID(), !"undo".equals(ctx.queryParam("do")));
				}
				case "requirement" -> {
					String hours = form(ctx, "hours"), fee = form(ctx, "fee").replace("$", "");
					long cents;
					try {
						cents = fee.isEmpty() ? 0 : Ledger.cents(fee);
					} catch ( RuntimeException e ) {
						cents = -1;
					}
					if ( !hours.matches("\\d{1,3}(\\.\\d{1,2})?") || cents < 0 || cents > 100_000 ) {
						refuse(ctx, back, "Enter the hours each family owes (like 4) and the fee per missing hour (like 10, or 0 for none).");
						return;
					}
					Volunteers.update(store, "insert into volunteer_requirements (studio_id, production, hours, fee_per_hour) values ({studio}, ?, ?, ?) "
						   + "on conflict (studio_id, production) do update set hours = excluded.hours, fee_per_hour = excluded.fee_per_hour", name, new java.math.BigDecimal(hours), cents);
				}
				case "charge" -> {
					int families = Volunteers.charge(store, name, production(name), SignedIn.adminID());
					ServerMain.LOG.info("Volunteer hours charged: studio=" + ServerMain.studioKey(ctx) + " families=" + families + " admin=" + SignedIn.adminID());
				}
				default -> {
					Web.notFound(ctx);
					return;
				}
			}
			ctx.redirect(back);
		});

	}

	// ---- helpers ----

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static ProductionEntity production ( String name ) throws Exception { return productions().getProduction(name); }

	private static ParentsRegistry parents () { return EntityMapper.get(ParentsRegistry.class); }

	private static Volunteers.Training training ( PostgresStore store, String id ) throws Exception {

		return id != null && id.matches("\\d{1,18}") ? Volunteers.training(store, Long.parseLong(id)) : null;

	}

	private static Volunteers.Job job ( PostgresStore store, String id ) throws Exception {

		return id != null && id.matches("\\d{1,18}") ? Volunteers.job(store, Long.parseLong(id)) : null;

	}

	private static LocalDate date ( String text ) {

		try {
			return text == null || text.isBlank() ? null : LocalDate.parse(text.strip(), StudentPages.DAY);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	/** The studio's store for managing volunteers (Productions permission and the service), or answers and null. */
	private static PostgresStore manage ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Volunteers", "/productions").add(View.Block.note(null, "Volunteers need the PointeHQ service.", List.of())));
		return store;

	}

	/** A volunteer's account from the path, or answers 404 and null. */
	private static String account ( Context ctx ) throws Exception {

		String id = Web.id(ctx.pathParam("account"));
		if ( id != null && Volunteers.volunteer(Uploads.store(), id) != null ) return id;
		Web.notFound(ctx);
		return null;

	}

	private static String showName ( Context ctx ) {

		String name = ctx.pathParam("name");
		return name != null && name.length() <= 200 && productions().productionExists(name) ? name : null;

	}

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

	private static String status ( Volunteers.Volunteer v ) { return v.status().equals("approved") ? "Approved" : v.status().equals("declined") ? "Declined" : "Waiting for approval"; }

	// ---- pages ----

	private static void signUpPage ( Context ctx, String problem ) {

		String studioName = EntityMapper.get(ConfigEntity.class).studioName();
		View view = new View("Volunteer with " + studioName, null).add(View.Block.note(null, "Help backstage, with costumes, as a chaperone and more. Sign up here; we'll email a link to "
			   + "choose your password, the studio confirms you, and then you pick your shifts. Already have an account? Sign in and choose Volunteer.", List.of(View.Action.link("Sign in", "/parent/login"))));
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(View.Block.form("Sign up", null, new View.Inline("/volunteer", List.of(new View.Filter("name", "Your name", "", null), new View.Filter("email", "Email", "", null),
			   new View.Filter("phone", "Phone", "", null), new View.Filter("for", "Volunteering for (a dancer's name, if any)", "", null)), "Sign up")));
		Web.render(ctx, ParentPages.outside(ctx, view));

	}

	/** The volunteer's own page: their status, trainings, the shows' shifts and their family's hours. */
	private static void mine ( Context ctx ) throws Exception { mine(ctx, null); }

	private static void mine ( Context ctx, String problem ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String account = ParentPages.signedIn(ctx);
		Volunteers.Volunteer me = Volunteers.volunteer(store, account);
		View view = new View("Volunteering", "/parent");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		List<String> families = new ArrayList<>(List.of("None"));
		for ( long f : ParentPages.families(ctx, store) ) families.add(FamilyPages.name(Families.find(store, f)));
		if ( me == null ) {
			Web.render(ctx, view.add(View.Block.form("Volunteer with the studio", "Sign up and the studio will confirm you; then you can pick shifts for its shows. Your hours count for the family you choose.",
				   new View.Inline("/parent/volunteer", List.of(new View.Filter("phone", "Phone", "", null), new View.Filter("family", "Hours count for", families.getLast(), families)), "Sign up"))));
			return;
		}
		view.add(View.Block.facts(null, List.of(new View.Fact("Status", status(me)), new View.Fact("Background check", me.check()), new View.Fact("Phone", me.phone().isEmpty() ? "Not given" : me.phone())), List.of()));
		Map<Long, String> done = Volunteers.done(store, account);
		List<View.Block> todo = new ArrayList<>();
		List<View.Row> rows = new ArrayList<>();
		for ( Volunteers.Training t : Volunteers.trainings(store) ) {
			String path = "/parent/volunteer/trainings/" + t.id();
			rows.add(new View.Row(List.of(View.Cell.of(t.name()), View.Cell.of(t.what()), View.Cell.of(t.scope().equals("all") ? "Every show" : t.scope().equals("show") ? t.scopeName() : "A venue"),
				   new View.Cell(done.containsKey(t.id()) ? "Done" : "To do", null, !done.containsKey(t.id()))),
				   done.containsKey(t.id()) ? List.of() : t.kind().equals("read") ? List.of(View.Action.link("Open it", t.link()), View.Action.post("I've read or watched it", path + "/confirm"))
					   : t.kind().equals("sign") ? List.of(View.Action.link("Download the form", path + "/form")) : List.of()));
			if ( done.containsKey(t.id()) ) continue;
			if ( t.kind().equals("sign") ) todo.add(View.Block.form("Sign: " + t.name(), "Read the form first. Typing your full name and ticking the box is your signature.",
				   new View.Inline(path + "/sign", List.of(new View.Filter("name", "Your full name", "", null), View.Filter.checkbox("agree", "I have read this form and agree to it")), "Sign")));
			if ( t.kind().equals("course") ) todo.add(View.Block.form("Proof: " + t.name(), t.instructions().isEmpty() ? "Upload your certificate (PDF or photo); staff can also mark it done." : t.instructions(),
				   new View.Inline(path + "/proof", List.of(View.Filter.file("proof", "Certificate", "application/pdf,image/jpeg,image/png,image/heic")), "Upload")));
		}
		view.add(View.Block.table("Trainings", new View.Table(List.of("Training", "Kind", "For", "Status"), rows, "No trainings needed."), List.of()));
		todo.forEach(view::add);

		for ( String production : productions().getAllProductions() ) {
			List<Volunteers.Job> jobs = Volunteers.jobs(store, production);
			if ( jobs.isEmpty() ) continue;
			ProductionEntity p = production(production);
			List<String> notYet = Volunteers.notYet(store, account, production);
			List<Volunteers.Shift> shifts = Volunteers.shifts(store, production);
			List<View.Row> grid = new ArrayList<>();
			for ( String performance : p.getAllPerformances() )
				for ( Volunteers.Job j : jobs ) {
					List<Volunteers.Shift> here = shifts.stream().filter(s -> s.job() == j.id() && s.performance().equals(performance)).toList();
					boolean mine = here.stream().anyMatch(s -> s.account().equals(account)), full = j.needed() != null && here.size() >= j.needed();
					String query = "?job=" + j.id() + "&performance=" + StudentPages.enc(performance);
					grid.add(new View.Row(List.of(View.Cell.of(performance), View.Cell.of(j.name()), View.Cell.of(here.size() + (j.needed() == null ? "" : " of " + j.needed())), View.Cell.of(mine ? "You're on it" : "")),
						   mine ? List.of(View.Action.link("Backstage", "/parent/volunteer/backstage?production=" + StudentPages.enc(production) + "&performance=" + StudentPages.enc(performance)),
							   View.Action.danger("Cancel", "/parent/volunteer/shifts" + query + "&do=cancel", "Cancel this shift?"))
							   : notYet.isEmpty() && !full ? List.of(View.Action.post("Sign up", "/parent/volunteer/shifts" + query)) : List.of()));
				}
			view.add(View.Block.table(production, new View.Table(List.of("Performance", "Job", "Signed up", ""), grid, "No performances yet."), List.of()));
			if ( !notYet.isEmpty() ) view.add(View.Block.note(null, "Before signing up for " + production + ": " + String.join("; ", notYet) + ".", List.of()));
			Object[] req = Volunteers.requirement(store, production);
			if ( me.family() != null && (double) req[0] > 0 )
				view.add(View.Block.facts("Your family's hours for " + production, List.of(new View.Fact("Worked", Volunteers.hours(Volunteers.familyHours(store, production).getOrDefault(me.family(), 0.0))
					   + " of " + Volunteers.hours((double) req[0]) + " hours")), List.of()));
		}
		view.add(View.Block.form("Your details", null, new View.Inline("/parent/volunteer", List.of(new View.Filter("phone", "Phone", me.phone(), null),
			   new View.Filter("family", "Hours count for", families.getLast(), families)), "Save")));
		Web.render(ctx, view);

	}

	private static void list ( Context ctx ) throws Exception {

		PostgresStore store = manage(ctx);
		if ( store == null ) return;
		ParentsRegistry parents = parents();
		List<View.Row> people = new ArrayList<>();
		List<Volunteers.Training> everyShow = Volunteers.trainings(store).stream().filter(t -> t.scope().equals("all")).toList();
		for ( Volunteers.Volunteer v : Volunteers.all(store) ) {
			Map<Long, String> finished = Volunteers.done(store, v.account());
			int need = everyShow.size();
			long done = everyShow.stream().filter(t -> finished.containsKey(t.id())).count();
			people.add(new View.Row(List.of(View.Cell.link(parents.getOrderedIDs().contains(v.account()) ? parents.name(v.account()) : v.account(), "/volunteers/people/" + v.account()),
				   View.Cell.of(v.phone()), View.Cell.of(v.family() == null ? (v.forText().isEmpty() ? "" : "Said: " + v.forText()) : FamilyPages.name(Families.find(store, v.family()))),
				   new View.Cell(status(v), null, !v.approved()), View.Cell.of(done + " of " + need), View.Cell.of(v.check())), List.of()));
		}
		List<View.Row> trainings = new ArrayList<>();
		Map<Long, String> venues = Volunteers.venues(store);
		for ( Volunteers.Training t : Volunteers.trainings(store) )
			trainings.add(new View.Row(List.of(View.Cell.of(t.name()), View.Cell.of(t.what()), View.Cell.of(t.scope().equals("all") ? "Every show" : t.scope().equals("show") ? t.scopeName()
				   : "Venue: " + venues.getOrDefault(Long.parseLong(t.scopeName()), "?"))), List.of(View.Action.danger("Retire", "/volunteers/trainings/" + t.id() + "/retire", "Stop asking for " + t.name() + "?"))));
		List<String> scopes = new ArrayList<>(List.of("Every show"));
		productions().getAllProductions().forEach(p -> scopes.add("Show: " + p));
		venues.values().forEach(v -> scopes.add("Venue: " + v));
		FormsRegistry forms = EntityMapper.get(FormsRegistry.class);
		List<String> formTitles = new ArrayList<>(List.of(""));
		forms.active().forEach(f -> formTitles.add(forms.title(f)));
		View view = new View("Volunteers", "/productions")
			   .add(View.Block.table("People", new View.Table(List.of("Name", "Phone", "For", "Status", "Trainings (every show)", "Background check"), people,
				   "No volunteers yet. Share the sign-up page (the button below) with families; it's your studio's address followed by /volunteer."), List.of(View.Action.link("The sign-up page", "/volunteer"))))
			   .add(View.Block.table("Trainings", new View.Table(List.of("Training", "Kind", "For"), trainings, "No trainings yet."), List.of()))
			   .add(View.Block.form("Add a training", "Sign a form (one of the studio's forms), read or watch something (a link), or an outside course (they upload proof, or staff mark it done).",
				   new View.Inline("/volunteers/trainings", List.of(new View.Filter("name", "Name", "", null), new View.Filter("kind", "Kind", "Sign a form", List.of("Sign a form", "Read or watch", "Outside course")),
					   new View.Filter("for", "For", "Every show", scopes), new View.Filter("form", "Form to sign", "", formTitles), new View.Filter("link", "Link (read or watch)", "", null),
					   new View.Filter("instructions", "Instructions", "", null)), "Add")));
		if ( Session.allows(TOP_ROLE) ) {
			AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
			List<String> names = roles.getOrderedIDs().stream().filter(r -> !roles.isTopRole(r)).map(r -> (String) roles.getFieldValue(r, NAME)).toList();
			java.util.Set<String> allowed = Volunteers.checkRoles(store);
			String who = roles.getOrderedIDs().stream().filter(allowed::contains).map(r -> (String) roles.getFieldValue(r, NAME)).reduce((a, b) -> a + ", " + b).orElse("only the top role");
			if ( !names.isEmpty() ) view.add(View.Block.form("Who can mark background checks", "Now: " + who + ".", new View.Inline("/volunteers/check-roles",
				   List.of(new View.Filter("role", "Role", names.getFirst(), names), new View.Filter("allowed", "Background checks", "Can mark them", List.of("Can mark them", "Can't"))), "Save")));
		}
		Web.render(ctx, view);

	}

	private static void person ( Context ctx ) throws Exception {

		PostgresStore store = manage(ctx);
		String account = store == null ? null : account(ctx);
		if ( account == null ) return;
		Volunteers.Volunteer v = Volunteers.volunteer(store, account);
		ParentsRegistry parents = parents();
		String base = "/volunteers/people/" + account;
		List<View.Action> decide = new ArrayList<>();
		if ( !v.approved() ) decide.add(View.Action.post("Approve", base + "/approve"));
		if ( !v.status().equals("declined") ) decide.add(View.Action.danger("Decline", base + "/decline", "Decline this volunteer? They won't be able to sign up for shifts."));
		View view = new View(parents.getOrderedIDs().contains(account) ? parents.name(account) : account, "/volunteers").add(View.Block.facts(null, List.of(
			   new View.Fact("Email", parents.getOrderedIDs().contains(account) ? String.valueOf((Object) parents.getFieldValue(account, EMAIL)) : ""), new View.Fact("Phone", v.phone()),
			   new View.Fact("Said they volunteer for", v.forText().isEmpty() ? "—" : v.forText()), new View.Fact("Status", status(v)), new View.Fact("Background check", v.check())), decide));
		List<String> families = new ArrayList<>(List.of("None"));
		for ( Families.Family f : Families.all(store) ) families.add(FamilyPages.name(f));
		view.add(View.Block.form("Family", "Their checked-in hours count toward this family's required hours.", new View.Inline(base + "/family",
			   List.of(new View.Filter("family", "Family", v.family() == null ? "None" : FamilyPages.name(Families.find(store, v.family())), families)), "Save")));
		Map<Long, String> done = Volunteers.done(store, account);
		List<View.Row> rows = new ArrayList<>();
		for ( Volunteers.Training t : Volunteers.trainings(store) ) {
			String how = done.get(t.id());
			List<View.Action> actions = new ArrayList<>();
			if ( "proof".equals(how) ) actions.add(View.Action.link("See the proof", base + "/proof/" + t.id()));
			if ( how == null ) actions.add(View.Action.post("Mark done", base + "/training-" + t.id()));
			rows.add(new View.Row(List.of(View.Cell.of(t.name()), View.Cell.of(t.what()), new View.Cell(how == null ? "To do" : "Done (" + how + ")", null, how == null)), actions));
		}
		view.add(View.Block.table("Trainings", new View.Table(List.of("Training", "Kind", "Status"), rows, "No trainings."), List.of()));
		if ( Volunteers.mayCheck(store) ) view.add(View.Block.form("Background check", "Run the check with your provider, then record it here.", new View.Inline(base + "/check",
			   List.of(new View.Filter("on", "Checked on (MM/DD/YYYY)", "", null), new View.Filter("until", "Good until (MM/DD/YYYY, optional)", "", null)), "Record")));
		Web.render(ctx, view);

	}

	private static void show ( Context ctx ) throws Exception {

		String name = showName(ctx);
		PostgresStore store = Uploads.store();
		if ( name == null || store == null ) {
			Web.notFound(ctx);
			return;
		}
		boolean manage = Session.allows(PERM_PRODUCTIONS);
		ProductionEntity p = production(name);
		ParentsRegistry parents = parents();
		String base = "/productions/" + ProductionPages.seg(name) + "/volunteers";
		Map<Long, String> venues = Volunteers.venues(store);
		Long venue = Volunteers.venue(store, name);
		View view = new View(name + ": volunteers", "/productions/" + ProductionPages.seg(name));
		List<Volunteers.Job> jobs = Volunteers.jobs(store, name);
		List<View.Row> jobRows = new ArrayList<>();
		for ( Volunteers.Job j : jobs )
			jobRows.add(new View.Row(List.of(View.Cell.of(j.name()), View.Cell.of(j.needed() == null ? "Any number" : String.valueOf(j.needed())), View.Cell.of(Volunteers.hours(j.hours()))),
				   manage ? List.of(View.Action.danger("Remove", base + "/remove?job=" + j.id(), "Remove " + j.name() + " and its shifts?")) : List.of()));
		view.add(View.Block.facts(null, List.of(new View.Fact("Venue", venue == null ? "Not set" : venues.get(venue))), List.of()));
		view.add(View.Block.table("Jobs", new View.Table(List.of("Job", "People per performance", "Hours per shift"), jobRows, "No jobs yet."),
			   manage ? List.of(View.Action.post("Add the usual jobs", base + "/usual")) : List.of()));
		List<Volunteers.Shift> shifts = Volunteers.shifts(store, name);
		for ( String performance : p.getAllPerformances() ) {
			List<View.Row> rows = new ArrayList<>();
			for ( Volunteers.Job j : jobs ) {
				List<Volunteers.Shift> here = shifts.stream().filter(s -> s.job() == j.id() && s.performance().equals(performance)).toList();
				for ( Volunteers.Shift s : here ) {
					String query = "?job=" + j.id() + "&performance=" + StudentPages.enc(performance) + "&account=" + s.account();
					Volunteers.Volunteer v = Volunteers.volunteer(store, s.account());
					rows.add(new View.Row(List.of(View.Cell.of(j.name()), View.Cell.of(parents.getOrderedIDs().contains(s.account()) ? parents.name(s.account()) : s.account()),
						   View.Cell.of(manage && v != null ? v.phone() : ""), View.Cell.of(s.checkedIn() ? "Checked in" : "")),
						   List.of(s.checkedIn() ? View.Action.post("Undo check-in", base + "/checkin" + query + "&do=undo") : View.Action.post("Check in", base + "/checkin" + query))));
				}
				if ( j.needed() != null && here.size() < j.needed() ) rows.add(new View.Row(List.of(View.Cell.of(j.name()), new View.Cell((j.needed() - here.size()) + " more needed", null, true),
					   View.Cell.of(""), View.Cell.of("")), List.of()));
			}
			view.add(View.Block.table(performance, new View.Table(List.of("Job", "Volunteer", "Phone", ""), rows, "No shifts yet."), List.of()));
		}
		Object[] req = Volunteers.requirement(store, name);
		if ( (double) req[0] > 0 ) {
			Map<Long, Double> worked = Volunteers.familyHours(store, name);
			List<View.Row> families = new ArrayList<>();
			for ( long f : Volunteers.showFamilies(store, p) ) {
				double h = worked.getOrDefault(f, 0.0);
				families.add(new View.Row(List.of(View.Cell.of(FamilyPages.name(Families.find(store, f))), new View.Cell(Volunteers.hours(h) + " of " + Volunteers.hours((double) req[0]), null, h < (double) req[0])), List.of()));
			}
			view.add(View.Block.table("Hours per family", new View.Table(List.of("Family", "Hours worked"), families, "No dancers cast yet."), manage && !(boolean) req[2] && (long) req[1] > 0
				   ? List.of(View.Action.danger("Add the fee for missing hours", base + "/charge", "Add " + Ledger.money((long) req[1]) + " per missing hour to each family short of "
					   + Volunteers.hours((double) req[0]) + " hours? This is done once.")) : List.of()));
		}
		if ( manage ) {
			List<String> venueNames = new ArrayList<>(List.of(""));
			venueNames.addAll(venues.values());
			view.add(View.Block.form("Venue", "Pick a saved venue, or type a new one. Venue trainings and dressing rooms come with it.", new View.Inline(base + "/venue",
				   List.of(new View.Filter("venue", "Saved venue", venue == null ? "" : venues.get(venue), venueNames), new View.Filter("new", "Or a new venue", "", null)), "Save")));
			view.add(View.Block.form("Add a job", null, new View.Inline(base + "/jobs", List.of(new View.Filter("job", "Job", "", null), new View.Filter("needed", "People per performance (optional)", "", null),
				   new View.Filter("hours", "Hours per shift", "3", null)), "Add")));
			view.add(View.Block.form("Hours each family owes", "Checked-in shifts count toward the volunteer's family. The fee is added only when you choose, after the show.", new View.Inline(base + "/requirement",
				   List.of(new View.Filter("hours", "Hours per family", Volunteers.hours((double) req[0]), null), new View.Filter("fee", "Fee per missing hour ($)", Payments.dollars((long) req[1]), null)), "Save")));
		}
		Web.render(ctx, view);

	}

}
