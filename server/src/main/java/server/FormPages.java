package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.FormsRegistry;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Forms families sign: the studio uploads a PDF and says who must sign it (every student, nobody in particular, or the
 * cast of a production), then sees who has signed and who hasn't. A parent, or an adult student for themself, signs
 * with their typed full name and "I agree", and gets a receipt with the PDF and its fingerprint.
 */
final class FormPages {

	private FormPages () { }

	private static final String BASE = "/students/forms", EVERY = "Every student", OPTIONAL = "Optional", CAST = "Cast of ", SCHOLARSHIP = "Scholarship families (a fund's contract)";
	private static final Map<String, String> SIGNED_BY = new java.util.LinkedHashMap<>(Map.of()); // label -> FormsRegistry value
	static {
		SIGNED_BY.put("A parent or guardian", FormsRegistry.BY_PARENT);
		SIGNED_BY.put("A parent and the student", FormsRegistry.BY_BOTH);
		SIGNED_BY.put("The student", FormsRegistry.BY_STUDENT);
	}
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MM/dd/yyyy h:mm a");

	private static FormsRegistry forms () { return EntityMapper.get(FormsRegistry.class); }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	/** A signature is a full name: two or more words of letters (any language), with hyphens, apostrophes and periods inside. */
	static final java.util.regex.Pattern FULL_NAME = java.util.regex.Pattern.compile("\\p{L}[\\p{L}\\p{M}'’.-]*( \\p{L}[\\p{L}\\p{M}'’.-]*)+");

	static void register ( Web.Site site ) {

		// ---- the studio's side (Students permission) ----
		site.get(BASE, ctx -> {
			PostgresStore store = studioStore(ctx);
			if ( store == null ) return;
			List<View.Row> rows = new ArrayList<>();
			for ( String form : forms().getOrderedIDs() ) {
				Set<String> needed = needing(form);
				var now = signedNow(store, form);
				long signed = needed.stream().filter(s -> now.containsKey(s) && missing(form, s, now.get(s)).isEmpty()).count();
				rows.add(new View.Row(List.of(View.Cell.link(forms().title(form), BASE + "/" + form), View.Cell.of(neededLabel(form)),
					   View.Cell.of(forms().isActive(form) ? needed.isEmpty() ? "—" : signed + " of " + needed.size() : "Retired")), List.of()));
			}
			Web.render(ctx, new View("Forms", null).add(View.Block.table(null, new View.Table(List.of("Form", "Who it's for", "Signed"), rows, "No forms yet."),
				   List.of(View.Action.link("Add a form", BASE + "/new")))));
		});
		site.get(BASE + "/new", ctx -> {
			if ( studioStore(ctx) == null ) return;
			Web.render(ctx, new View("Add a Form", BASE).add(View.Block.form(null, "Upload the form as a PDF (up to 10 MB). Families read the PDF, then sign with "
				   + "their typed full name. To change the wording later, upload a new PDF: everyone who must sign it signs the new version.",
				   new View.Inline(BASE + "/new", List.of(new View.Filter("title", "Title", "", null), new View.Filter("needed", "Who it's for", EVERY, choices()),
					   new View.Filter("signers", "Signed by", "A parent or guardian", List.copyOf(SIGNED_BY.keySet())), View.Filter.file("pdf", "PDF", Uploads.PDF)), "Add the form"))));
		});
		site.post(BASE + "/new", ctx -> {
			PostgresStore store = studioStore(ctx);
			if ( store == null ) return;
			String needed = neededValue(ctx.formParam("needed")), title = ctx.formParam("title");
			byte[] pdf = Uploads.bytes(ctx.uploadedFile("pdf"));
			if ( needed == null || title == null || title.isBlank() || title.strip().length() > 100 || pdf == null || Uploads.type(pdf, false) == null ) {
				refused(ctx, BASE + "/new", "Enter a title and choose a PDF file of up to 10 MB.");
				return;
			}
			long file = Uploads.save(store, Uploads.FORM, null, ctx.uploadedFile("pdf").filename(), pdf, "application/pdf", SignedIn.adminID());
			String form = forms().add(title, String.valueOf(file), needed);
			forms().setSigners(form, SIGNED_BY.getOrDefault(ctx.formParam("signers"), FormsRegistry.BY_PARENT));
			ServerMain.LOG.info("Form added: studio=" + ServerMain.studioKey(ctx) + " form=" + form + " admin=" + Session.adminName());
			ctx.redirect(BASE + "/" + form);
		});
		site.get(BASE + "/{form}", ctx -> {
			PostgresStore store = studioStore(ctx);
			String form = form(ctx);
			if ( store == null || form == null ) return;
			Uploads.File pdf = Uploads.find(store, Long.parseLong(forms().file(form)));
			View view = new View(forms().title(form), BASE);
			List<View.Action> actions = new ArrayList<>(List.of(View.Action.link("Download the PDF", BASE + "/" + form + "/files/" + pdf.id()),
				   View.Action.link("Check the signature records", BASE + "/" + form + "/check")));
			actions.add(forms().isActive(form) ? View.Action.danger("Retire", BASE + "/" + form + "/retire", "Retire this form? Families stop seeing it; signatures are kept.")
				   : View.Action.post("Use again", BASE + "/" + form + "/restore"));
			view.add(View.Block.facts(null, List.of(new View.Fact("Who it's for", neededLabel(form)), new View.Fact("Version", String.valueOf(forms().version(form))),
				   new View.Fact("PDF fingerprint", pdf.sha256()), new View.Fact("Status", forms().isActive(form) ? "In use" : "Retired")), actions));

			Map<String, List<Signatures.Signature>> now = signedNow(store, form);
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			List<View.Row> status = new ArrayList<>();
			for ( String student : needing(form) ) {
				List<Signatures.Signature> have = now.getOrDefault(student, List.of());
				List<String> left = missing(form, student, have);
				Signatures.Signature s = have.isEmpty() ? null : have.getLast();
				status.add(new View.Row(List.of(View.Cell.link(students.getDisplay(student), "/students/" + student),
					   s == null ? new View.Cell("Not signed", null, true) : !left.isEmpty() ? new View.Cell("Waiting for " + who(left, student), BASE + "/" + form + "/signatures/" + s.id(), true)
					   : View.Cell.link("Signed by " + have.stream().map(Signatures.Signature::typedName).distinct().collect(java.util.stream.Collectors.joining(" and ")) + " on " + day(s), BASE + "/" + form + "/signatures/" + s.id())), List.of()));
			}
			if ( !needing(form).isEmpty() ) view.add(View.Block.table("Who has signed version " + forms().version(form), new View.Table(List.of("Student", "Status"), status, ""), List.of()));
			List<View.Row> all = new ArrayList<>();
			for ( Signatures.Signature s : Signatures.forForm(store, form).reversed() )
				all.add(new View.Row(List.of(View.Cell.link(day(s), BASE + "/" + form + "/signatures/" + s.id()), View.Cell.of(students.getDisplay(s.student())),
					   View.Cell.of(s.typedName() + " (" + s.signerKind() + ")"), View.Cell.of(String.valueOf(s.version()))), List.of()));
			view.add(View.Block.table("Every signature", new View.Table(List.of("Signed", "Student", "By", "Version"), all, "No signatures yet."), List.of()));
			view.add(View.Block.form("Who it's for", null, new View.Inline(BASE + "/" + form + "/needed", List.of(new View.Filter("needed", "Who it's for", neededLabel(form), choices())), "Save")));
			view.add(View.Block.form("Signed by", "A student signs only while under the studio's adult age; adults sign for themselves.", new View.Inline(BASE + "/" + form + "/signers",
				   List.of(new View.Filter("signers", "Signed by", signedByLabel(form), List.copyOf(SIGNED_BY.keySet()))), "Save")));
			view.add(View.Block.form("New version", "A new PDF replaces this one for new signatures; everyone who must sign signs again. Earlier signatures keep the PDF they signed.",
				   new View.Inline(BASE + "/" + form + "/replace", List.of(View.Filter.file("pdf", "PDF", Uploads.PDF)), "Upload the new version")));
			Web.render(ctx, view);
		});
		site.get(BASE + "/{form}/check", ctx -> { // reads every signature of the studio, so only when asked
			PostgresStore store = studioStore(ctx);
			String form = store == null ? null : form(ctx);
			if ( form == null ) return;
			int[] chain = Signatures.verify(store);
			Web.render(ctx, new View("Signature Records", BASE + "/" + form).add(View.Block.note(null, chain[0] == 0 ? "All " + chain[1] + " signature records are intact."
				   : chain[0] + " of " + chain[1] + " signature records don't match their fingerprints. Contact PointeHQ.", List.of(View.Action.link("Back", BASE + "/" + form)))));
		});
		site.post(BASE + "/{form}/signers", ctx -> {
			String form = studioStore(ctx) == null ? null : form(ctx), by = SIGNED_BY.get(ctx.formParam("signers"));
			if ( form == null ) return;
			if ( by != null ) forms().setSigners(form, by);
			ctx.redirect(BASE + "/" + form);
		});
		site.post(BASE + "/{form}/needed", ctx -> {
			String form = studioStore(ctx) == null ? null : form(ctx), needed = neededValue(ctx.formParam("needed"));
			if ( form == null ) return;
			if ( needed != null ) forms().setNeededBy(form, needed);
			ctx.redirect(BASE + "/" + form);
		});
		site.post(BASE + "/{form}/replace", ctx -> {
			PostgresStore store = studioStore(ctx);
			String form = store == null ? null : form(ctx);
			if ( form == null ) return;
			byte[] pdf = Uploads.bytes(ctx.uploadedFile("pdf"));
			if ( pdf == null || Uploads.type(pdf, false) == null ) {
				refused(ctx, BASE + "/" + form, "Choose a PDF file of up to 10 MB.");
				return;
			}
			forms().replace(form, String.valueOf(Uploads.save(store, Uploads.FORM, null, ctx.uploadedFile("pdf").filename(), pdf, "application/pdf", SignedIn.adminID())));
			ServerMain.LOG.info("Form replaced: studio=" + ServerMain.studioKey(ctx) + " form=" + form + " version=" + forms().version(form) + " admin=" + Session.adminName());
			ctx.redirect(BASE + "/" + form);
		});
		for ( boolean active : new boolean[]{ false, true } )
			site.post(BASE + "/{form}/" + (active ? "restore" : "retire"), ctx -> {
				String form = studioStore(ctx) == null ? null : form(ctx);
				if ( form == null ) return;
				forms().setActive(form, active);
				ctx.redirect(BASE + "/" + form);
			});
		site.get(BASE + "/{form}/files/{file}", ctx -> {
			PostgresStore store = studioStore(ctx);
			if ( store != null && form(ctx) != null ) sendFormFile(ctx, store);
		});
		site.get(BASE + "/{form}/signatures/{signature}", ctx -> {
			PostgresStore store = studioStore(ctx);
			String form = store == null ? null : form(ctx);
			Signatures.Signature s = form == null ? null : signature(ctx, store);
			if ( s == null || !s.form().equals(form) ) {
				if ( form != null ) Web.notFound(ctx);
				return;
			}
			Web.render(ctx, receipt(store, s, BASE + "/" + form, BASE + "/" + form + "/files/" + s.file()));
		});

		// ---- a parent, or an adult student, signing ----
		site.config().routes.get("/parent/children/{id}/forms/{form}", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			String form = store != null && ParentPages.ownChild(ctx) ? signable(ctx) : null;
			if ( form == null ) return;
			String student = ctx.pathParam("id"), back = ParentPages.back(ctx);
			Uploads.File pdf = Uploads.find(store, Long.parseLong(forms().file(form)));
			List<Signatures.Signature> have = signedNow(store, form).getOrDefault(student, List.of());
			List<String> left = missing(form, student, have);
			String as = signsAs(ctx, form, student, left), child = EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student);
			View view = new View(forms().title(form), back).add(View.Block.facts(null, List.of(new View.Fact("For", EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student)),
				   new View.Fact("Version", String.valueOf(forms().version(form))), new View.Fact("PDF fingerprint", pdf.sha256())),
				   List.of(View.Action.link("Download the form (PDF)", back + "/form-files/" + pdf.id()))));
			for ( Signatures.Signature done : have )
				view.add(View.Block.note("Signed", "Signed by " + done.typedName() + " (" + done.signerKind() + ") on " + day(done) + ".", List.of(View.Action.link("See the receipt", back + "/signatures/" + done.id()))));
			boolean handOver = Signatures.STUDENT.equals(as) && !ParentPages.parents().isStudentLogin(ParentPages.signedIn(ctx)) && ParentPages.parents().selfOf(ParentPages.signedIn(ctx)).isEmpty();
			if ( as == null ) {
				if ( !left.isEmpty() ) view.add(View.Block.note(null, "Waiting for " + who(left, student) + " to sign.", List.of()));
			} else view.add(View.Block.form(handOver ? "Now " + child + " signs" : "Sign", handOver ? "Hand " + child + " the device: they read the PDF, then type their own full name."
				   : "Read the PDF first. Typing your full name and ticking the box is your signature.", new View.Inline(back + "/forms/" + form,
				   List.of(new View.Filter("name", handOver ? child + "'s full name" : "Your full name", "", null), View.Filter.checkbox("agree", handOver ? "I am " + child + "; I have read this form and agree to it"
					   : "I have read this form and agree to it" + (Signatures.STUDENT.equals(as) ? "" : ", signing as this student's parent or guardian"))), "Sign")));
			Web.render(ctx, view);
		}));
		site.config().routes.post("/parent/children/{id}/forms/{form}", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			String form = store != null && ParentPages.ownChild(ctx) ? signable(ctx) : null;
			if ( form == null ) return;
			String student = ctx.pathParam("id"), back = ParentPages.back(ctx), name = ctx.formParam("name");
			List<Signatures.Signature> have = signedNow(store, form).getOrDefault(student, List.of());
			String as = signsAs(ctx, form, student, missing(form, student, have));
			if ( as == null ) {
				if ( have.isEmpty() ) Web.notFound(ctx);
				else ctx.redirect(back + "/signatures/" + have.getLast().id());
				return;
			}
			String typed = name == null ? "" : name.strip().replaceAll("\\s+", " ");
			if ( !FULL_NAME.matcher(typed).matches() || typed.length() > 100 || !"on".equals(ctx.formParam("agree")) ) {
				refused(ctx, back + "/forms/" + form, "Type your first and last name (letters only) and tick the box to sign.");
				return;
			}
			name = typed;
			Signatures.Signature done = Signatures.sign(store, form, forms().version(form), Uploads.find(store, Long.parseLong(forms().file(form))), student, as,
				   ParentPages.signedIn(ctx), name.strip(), ServerMain.clientIp(ctx), ctx.userAgent());
			ServerMain.LOG.info("Form signed: studio=" + ServerMain.studioKey(ctx) + " form=" + form + " student=" + student + " signer=" + ParentPages.signedIn(ctx) + " as=" + as);
			List<Signatures.Signature> now = new ArrayList<>(have);
			now.add(done);
			ctx.redirect(missing(form, student, now).isEmpty() || signsAs(ctx, form, student, missing(form, student, now)) == null ? back + "/signatures/" + done.id() : back + "/forms/" + form);
		}));
		site.config().routes.get("/parent/children/{id}/signatures/{signature}", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store == null || !ParentPages.ownChild(ctx) ) return;
			Signatures.Signature s = signature(ctx, store);
			if ( s == null || !s.student().equals(ctx.pathParam("id")) ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, receipt(store, s, ParentPages.back(ctx), ParentPages.back(ctx) + "/form-files/" + s.file()));
		}));
		site.config().routes.get("/parent/children/{id}/form-files/{file}", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store != null && ParentPages.ownChild(ctx) ) sendFormFile(ctx, store);
		}));

	}

	/** The forms block on a parent's page for one child: what to sign, and what's signed. */
	static View.Block forChild ( Context ctx, String student ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) return null;
		boolean teen = ParentPages.parents().isStudentLogin(ParentPages.signedIn(ctx));
		List<View.Row> rows = new ArrayList<>();
		for ( String form : forms().active() ) {
			boolean needed = needing(form).contains(student);
			if ( !needed && !FormsRegistry.OPTIONAL.equals(forms().neededBy(form)) || teen && FormsRegistry.BY_PARENT.equals(forms().signers(form)) ) continue;
			List<Signatures.Signature> have = signedNow(store, form).getOrDefault(student, List.of());
			List<String> left = missing(form, student, have);
			String back = ParentPages.back(ctx), as = signsAs(ctx, form, student, left);
			View.Cell status = left.isEmpty() ? View.Cell.of("Signed " + day(have.getLast())) : !have.isEmpty() ? new View.Cell("Waiting for " + who(left, student), null, true)
				   : needed ? new View.Cell("To sign", null, true) : View.Cell.of("Optional");
			List<View.Action> actions = new ArrayList<>();
			if ( as != null ) actions.add(View.Action.link("Read and sign", back + "/forms/" + form));
			if ( !have.isEmpty() ) actions.add(View.Action.link("Receipt", back + "/signatures/" + have.getLast().id()));
			rows.add(new View.Row(List.of(View.Cell.of(forms().title(form)), status), actions));
		}
		return View.Block.table("Forms", new View.Table(List.of("Form", "Status"), rows, "No forms to sign."), List.of());

	}

	/** The studio's store for a form page, after checking the Students permission; null (answered) otherwise. */
	private static PostgresStore studioStore ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_STUDENTS) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Forms", null).add(View.Block.note(null, "Forms need the PointeHQ service (uploads aren't kept on this computer).", List.of())));
		return store;

	}

	/** {form} when it's one of this studio's forms; otherwise answers 404. */
	private static String form ( Context ctx ) {

		String form = Web.id(ctx.pathParam("form"));
		if ( form != null && forms().getOrderedIDs().contains(form) ) return form;
		Web.notFound(ctx);
		return null;

	}

	/** {form} when the child may sign it now (in use, and theirs to sign or optional); otherwise answers 404. */
	private static String signable ( Context ctx ) {

		String form = Web.id(ctx.pathParam("form"));
		if ( form != null && forms().getOrderedIDs().contains(form) && forms().isActive(form)
			   && (FormsRegistry.OPTIONAL.equals(forms().neededBy(form)) || needing(form).contains(ctx.pathParam("id"))) ) return form;
		Web.notFound(ctx);
		return null;

	}

	private static Signatures.Signature signature ( Context ctx, PostgresStore store ) throws Exception {

		String id = ctx.pathParam("signature");
		return id.matches("\\d{1,18}") ? Signatures.find(store, Long.parseLong(id)) : null;

	}

	/** Sends {file} when it's one of the studio's form PDFs (forms aren't private: anyone asked to sign may read them). */
	private static void sendFormFile ( Context ctx, PostgresStore store ) throws Exception {

		String id = ctx.pathParam("file");
		Uploads.File file = id.matches("\\d{1,18}") ? Uploads.find(store, Long.parseLong(id)) : null;
		if ( file == null || !Uploads.FORM.equals(file.kind()) ) Web.notFound(ctx);
		else Uploads.send(ctx, store, file);

	}

	/** The students who must sign the form: every student still active, the cast of its production, or none (optional). */
	static Set<String> needing ( String form ) {

		String needed = forms().neededBy(form);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		if ( Scholarships.AUDIENCE.equals(needed) ) {
			PostgresStore store = Uploads.store();
			try {
				return store == null ? Set.of() : Scholarships.mustSign(store, form);
			} catch ( java.sql.SQLException e ) {
				throw new IllegalStateException(e);
			}
		}
		if ( FormsRegistry.EVERYONE.equals(needed) )
			return new LinkedHashSet<>(students.getOrderedIDs().stream().filter(id -> !"INACTIVE".equalsIgnoreCase(String.valueOf((Object) students.getFieldValue(id, ACTIVITY_STATUS)))).toList());
		if ( needed == null || !productions().getOrderedIDs().contains(needed) ) return Set.of();
		Set<String> cast = new LinkedHashSet<>();
		productions().read(productions().getFieldValue(needed, NAME), p -> {
			for ( String role : p.getAllRoles() ) cast.addAll(List.of(p.getStudentsByRole(role)));
			return null;
		}, null);
		cast.retainAll(students.getOrderedIDs());
		return cast;

	}

	/** Each student's signatures of the form's current version, oldest first. */
	static Map<String, List<Signatures.Signature>> signedNow ( PostgresStore store, String form ) throws Exception {

		Map<String, List<Signatures.Signature>> signed = new HashMap<>();
		int version = forms().version(form);
		for ( Signatures.Signature s : Signatures.forForm(store, form) ) if ( s.version() == version ) signed.computeIfAbsent(s.student(), k -> new ArrayList<>()).add(s);
		return signed;

	}

	/**
	 * The signatures the student's form still needs: "parent" and/or "student", none when complete. An adult student's
	 * form needs one signature, theirs or a parent's; a younger student's what the form asks for.
	 */
	static List<String> missing ( String form, String student, List<Signatures.Signature> have ) {

		if ( ParentPages.adult(student) ) return have.isEmpty() ? List.of(Signatures.PARENT) : List.of();
		List<String> kinds = have.stream().map(Signatures.Signature::signerKind).toList();
		List<String> need = switch ( forms().signers(form) ) {
			case FormsRegistry.BY_BOTH -> List.of(Signatures.PARENT, Signatures.STUDENT);
			case FormsRegistry.BY_STUDENT -> List.of(Signatures.STUDENT);
			default -> List.of(Signatures.PARENT);
		};
		return need.stream().filter(k -> !kinds.contains(k)).toList();

	}

	/**
	 * Who the signed-in account signs as now, or null when it has nothing to sign: a teen's login and an adult student
	 * sign as the student; a parent signs as the parent, then hands the device to a younger student for their part.
	 */
	private static String signsAs ( Context ctx, String form, String student, List<String> left ) {

		String account = ParentPages.signedIn(ctx);
		if ( left.isEmpty() ) return null;
		if ( ParentPages.parents().isStudentLogin(account) ) return left.contains(Signatures.STUDENT) ? Signatures.STUDENT : null;
		if ( !ParentPages.parents().selfOf(account).isEmpty() ) return ParentPages.adult(student) ? Signatures.STUDENT : null;
		return left.contains(Signatures.PARENT) ? Signatures.PARENT : Signatures.STUDENT;

	}

	/** "a parent", "the student" or both, for what's still missing. */
	private static String who ( List<String> left, String student ) {

		String child = EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student);
		return left.size() > 1 ? "a parent and " + child : left.contains(Signatures.STUDENT) ? child : "a parent";

	}

	private static String signedByLabel ( String form ) {

		String by = forms().signers(form);
		return SIGNED_BY.entrySet().stream().filter(e -> e.getValue().equals(by)).map(Map.Entry::getKey).findFirst().orElse("A parent or guardian");

	}

	private static List<String> choices () {

		List<String> choices = new ArrayList<>(List.of(EVERY, OPTIONAL, SCHOLARSHIP));
		for ( String production : productions().getOrderedIDs() ) choices.add(CAST + productions().getFieldValue(production, NAME));
		return choices;

	}

	private static String neededLabel ( String form ) {

		String needed = forms().neededBy(form);
		if ( FormsRegistry.EVERYONE.equals(needed) ) return EVERY;
		if ( FormsRegistry.OPTIONAL.equals(needed) ) return OPTIONAL;
		if ( Scholarships.AUDIENCE.equals(needed) ) return SCHOLARSHIP;
		return productions().getOrderedIDs().contains(needed) ? CAST + productions().getFieldValue(needed, NAME) : "Nobody (its production was removed)";

	}

	/** The stored value for a "Who it's for" choice, or null when it isn't one. */
	private static String neededValue ( String choice ) {

		if ( EVERY.equals(choice) ) return FormsRegistry.EVERYONE;
		if ( OPTIONAL.equals(choice) ) return FormsRegistry.OPTIONAL;
		if ( SCHOLARSHIP.equals(choice) ) return Scholarships.AUDIENCE;
		if ( choice == null || !choice.startsWith(CAST) ) return null;
		String name = choice.substring(CAST.length());
		return productions().getOrderedIDs().stream().filter(id -> name.equals(productions().getFieldValue(id, NAME))).findFirst().orElse(null);

	}

	private static View receipt ( PostgresStore store, Signatures.Signature s, String back, String pdf ) {

		String by = Signatures.STUDENT.equals(s.signerKind()) ? "the student" : "a parent or guardian";
		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		String account = parents.getOrderedIDs().contains(s.signer()) ? parents.getFieldValue(s.signer(), EMAIL) : s.signer();
		return new View("Signature Receipt", back).add(View.Block.facts(null, List.of(
			   new View.Fact("Form", forms().getOrderedIDs().contains(s.form()) ? forms().title(s.form()) : s.form()), new View.Fact("Version", String.valueOf(s.version())),
			   new View.Fact("PDF fingerprint (SHA-256)", s.formSha256()), new View.Fact("For", EntityMapper.get(StudentsRegistryEntity.class).getDisplay(s.student())),
			   new View.Fact("Signed by", s.typedName() + ", as " + by), new View.Fact("Account", account), new View.Fact("Signed at", day(s)),
			   new View.Fact("IP address", s.ip()), new View.Fact("Device", s.device()), new View.Fact("Record fingerprint", s.hash()),
			   new View.Fact("Previous record", s.previous())), List.of(View.Action.link("Download the signed PDF", pdf))))
			   .add(View.Block.note(null, "The PDF's fingerprint changes completely if a single character of it changes. Keep this receipt and the PDF: "
				   + "together they show exactly what was signed. Each record's fingerprint also covers the one before it, so no record can be changed unnoticed.", List.of()));

	}

	private static String day ( Signatures.Signature s ) { return WHEN.format(s.at().atZone(Core.Utilities.Chronos.zone())); }

	private static void refused ( Context ctx, String back, String message ) {

		ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
		Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, message, List.of(View.Action.link("Back", back)))));

	}

	static String uploader ( String by ) {

		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		if ( parents.getOrderedIDs().contains(by) ) return parents.name(by) + (parents.selfOf(by).isEmpty() ? " (parent)" : " (the student)");
		if ( admins.getOrderedIDs().contains(by) ) return admins.getFieldValue(by, USERNAME) + " (studio)";
		return by;

	}

}
