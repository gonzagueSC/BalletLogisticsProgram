package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.PERM_MEDICAL;

/**
 * Medical documents (doctors' notes, restrictions): uploaded by parents, by adult students for themselves, or by staff
 * with the Medical documents permission, who are the only staff who see them. PDF or photo, up to 10 MB, encrypted.
 */
final class MedicalPages {

	private MedicalPages () { }

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM/dd/yyyy");

	static void register ( Web.Site site ) {

		// ---- staff with the Medical documents permission ----
		site.get("/students/{id}/medical-documents", ctx -> {
			PostgresStore store = staff(ctx);
			String student = store == null ? null : student(ctx);
			if ( student == null ) return;
			String base = "/students/" + student + "/medical-documents";
			Web.render(ctx, page(store, student, "/students/" + student, base, true));
		});
		site.post("/students/{id}/medical-documents", ctx -> {
			PostgresStore store = staff(ctx);
			String student = store == null ? null : student(ctx);
			if ( student != null ) upload(ctx, store, student, SignedIn.adminID(), "/students/" + student + "/medical-documents");
		});
		site.get("/students/{id}/medical-documents/{file}", ctx -> {
			PostgresStore store = staff(ctx);
			String student = store == null ? null : student(ctx);
			if ( student != null ) send(ctx, store, student);
		});
		site.post("/students/{id}/medical-documents/{file}/remove", ctx -> {
			PostgresStore store = staff(ctx);
			String student = store == null ? null : student(ctx);
			Uploads.File file = student == null ? null : file(ctx, store, student);
			if ( file == null ) return;
			Uploads.removeMedical(store, file.id());
			ServerMain.LOG.info("Medical document removed: studio=" + ServerMain.studioKey(ctx) + " student=" + student + " file=" + file.id() + " admin=" + Session.adminName());
			ctx.redirect("/students/" + student + "/medical-documents");
		});

		// ---- a parent, or an adult student for themself ----
		site.config().routes.get("/parent/children/{id}/medical-documents", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store == null || !ParentPages.actsFor(ctx) ) return;
			Web.render(ctx, page(store, ctx.pathParam("id"), ParentPages.back(ctx), ParentPages.back(ctx) + "/medical-documents", false));
		}));
		site.config().routes.post("/parent/children/{id}/medical-documents", ParentPages.parentPage(site, true, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store != null && ParentPages.actsFor(ctx) ) upload(ctx, store, ctx.pathParam("id"), ParentPages.signedIn(ctx), ParentPages.back(ctx) + "/medical-documents");
		}));
		site.config().routes.get("/parent/children/{id}/medical-documents/{file}", ParentPages.parentPage(site, false, ctx -> {
			PostgresStore store = Uploads.store();
			if ( store != null && ParentPages.actsFor(ctx) ) send(ctx, store, ctx.pathParam("id"));
		}));

	}

	private static View page ( PostgresStore store, String student, String back, String base, boolean staff ) throws Exception {

		List<View.Row> rows = new ArrayList<>();
		for ( Uploads.File f : Uploads.medical(store, student) ) {
			List<View.Action> actions = new ArrayList<>(List.of(View.Action.link("Download", base + "/" + f.id())));
			if ( staff ) actions.add(View.Action.danger("Remove", base + "/" + f.id() + "/remove", "Remove this document for good?"));
			rows.add(new View.Row(List.of(View.Cell.of(f.name()), View.Cell.of(FormPages.uploader(f.by())), View.Cell.of(DAY.format(f.at().atZone(Core.Utilities.Chronos.zone())))), actions));
		}
		return new View("Medical Documents: " + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(student), back)
			   .add(View.Block.table(null, new View.Table(List.of("Document", "Uploaded by", "Date"), rows, "No documents yet."), List.of()))
			   .add(View.Block.form("Upload a document", "A PDF or a photo (JPG, PNG or iPhone HEIC), up to 10 MB. Only staff allowed to see medical documents can open it.",
				   new View.Inline(base, List.of(View.Filter.file("document", "Document", Uploads.MEDICAL_TYPES)), "Upload")));

	}

	private static void upload ( Context ctx, PostgresStore store, String student, String by, String back ) throws Exception {

		byte[] document = Uploads.bytes(ctx.uploadedFile("document"));
		String type = document == null ? null : Uploads.type(document, true);
		if ( type == null ) {
			ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
			Web.render(ctx, new View("Not uploaded", back).add(View.Block.note(null, "Choose a PDF, JPG, PNG or HEIC file of up to 10 MB.", List.of(View.Action.link("Back", back)))));
			return;
		}
		long id = Uploads.save(store, Uploads.MEDICAL, student, ctx.uploadedFile("document").filename(), document, type, by);
		ServerMain.LOG.info("Medical document uploaded: studio=" + ServerMain.studioKey(ctx) + " student=" + student + " file=" + id + " by=" + by);
		ctx.redirect(back);

	}

	private static void send ( Context ctx, PostgresStore store, String student ) throws Exception {

		Uploads.File file = file(ctx, store, student);
		if ( file == null ) return;
		ServerMain.LOG.info("Medical document opened: studio=" + ServerMain.studioKey(ctx) + " student=" + student + " file=" + file.id()
			   + " by=" + (SignedIn.adminID() != null ? SignedIn.adminID() : ParentPages.signedIn(ctx)));
		Uploads.send(ctx, store, file);

	}

	/** {file} when it's one of this student's medical documents; otherwise answers 404. */
	private static Uploads.File file ( Context ctx, PostgresStore store, String student ) throws Exception {

		String id = ctx.pathParam("file");
		Uploads.File file = id.matches("\\d{1,18}") ? Uploads.find(store, Long.parseLong(id)) : null;
		if ( file != null && Uploads.MEDICAL.equals(file.kind()) && student.equals(file.student()) ) return file;
		Web.notFound(ctx);
		return null;

	}

	private static PostgresStore staff ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_MEDICAL) ) return null;
		PostgresStore store = Uploads.store();
		if ( store == null ) Web.render(ctx, new View("Medical Documents", "/students").add(View.Block.note(null, "Medical documents need the PointeHQ service.", List.of())));
		return store;

	}

	private static String student ( Context ctx ) {

		String student = StudentPages.student(ctx);
		if ( student == null ) Web.notFound(ctx);
		return student;

	}

}
