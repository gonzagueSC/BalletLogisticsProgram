package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.KioskRegistry;
import Entities.TopLevelEntities.StudentPinsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * The kiosk page students use (/kiosk), and the admin pages to pair kiosks and give students PINs. The kiosk page is
 * plain HTML plus one script; it remembers its device key and keeps check-ins made offline until it can send them.
 */
final class KioskPages {

	private KioskPages () { }

	static void register ( Web.Site site ) {

		site.config().routes.get("/kiosk", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			ctx.header("Cache-Control", "no-cache");
			java.util.Map<String, Object> values = new java.util.HashMap<>(java.util.Map.of("studioName", EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class).studioName(),
				   "notices", MessagePages.closures(Uploads.store())));
			if ( ctx.attribute(Setup.UNPAID) != null ) values.put("demo", String.join("\n", Rosters.classes().values().stream().map(Rosters.SchoolClass::name).toList()));
			Web.html(ctx, "kiosk.jte", values);
		}));
		site.config().routes.get("/kiosk-sw.js", ctx -> { // the offline helper; at the top level so its scope can cover /kiosk
			ctx.contentType("text/javascript").header("Cache-Control", "no-cache");
			ctx.result(new String(KioskPages.class.getResourceAsStream("/static/kiosk-sw.js").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
		});

		site.get("/settings/kiosks", KioskPages::kiosks);
		site.post("/settings/kiosks/{id}/revoke", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			String id = Web.id(ctx.pathParam("id"));
			KioskRegistry kiosks = EntityMapper.get(KioskRegistry.class);
			if ( id == null || !kiosks.getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			kiosks.revoke(id, Session.adminName());
			ServerMain.LOG.info("Kiosk revoked: " + id + " by " + Session.adminName());
			ctx.redirect("/settings/kiosks");
		});
		site.post("/settings/kiosks/pair", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			String name = ctx.formParam("name");
			String code = EntityMapper.get(KioskRegistry.class).startPairing(name == null ? null : name.length() > 60 ? name.substring(0, 60) : name, Session.adminName());
			Web.render(ctx, new View("Pair a Kiosk", "/settings/kiosks").add(View.Block.facts(null, List.of(new View.Fact("Pairing code", code)), List.of())).add(View.Block.note(null,
				   "On the kiosk, open this studio's address followed by /kiosk and type the code. It works once, within 15 minutes.", List.of(View.Action.link("Done", "/settings/kiosks")))));
		});

		site.form("/students/{id}/pin", PERM_STUDENTS, ctx -> {
			String id = StudentPages.student(ctx);
			return id == null ? null : FormDialogs.form("Starting kiosk PIN for " + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(id))
				   .field("PIN", "4 digits; the student chooses their own the first time they use it").save(v -> EntityMapper.get(StudentPinsRegistry.class).setPin(id, v.get("PIN")));
		}, ctx -> "/students/" + ctx.pathParam("id"), ctx -> "/students/" + ctx.pathParam("id"));
		site.get("/students/pins", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			Web.render(ctx, new View("Kiosk PINs", null).add(View.Block.note(null, missing() + " students don't have a kiosk PIN yet. Each gets a starting PIN; the first time they sign in at the kiosk "
				   + "with it, they choose their own (easy ones like 1234 are refused).", List.of(View.Action.post("Give each of them a starting PIN", "/students/pins")))));
		});
		site.post("/students/pins", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			StudentPinsRegistry pins = EntityMapper.get(StudentPinsRegistry.class);
			List<View.Row> rows = new ArrayList<>();
			for ( String id : students.getOrderedIDs() )
				if ( !pins.hasPin(id) ) rows.add(new View.Row(List.of(View.Cell.of(students.getDisplay(id)), View.Cell.of(pins.newPin(id))), List.of()));
			ServerMain.LOG.info("Kiosk PINs given to " + rows.size() + " students by " + Session.adminName());
			Web.render(ctx, new View("New Kiosk PINs", "/students").add(View.Block.table("Print this page now: the starting PINs are shown only once",
				   new View.Table(List.of("Student", "PIN"), rows, "Every student already has a PIN."), List.of())));
		});

	}

	private static long missing () {

		StudentPinsRegistry pins = EntityMapper.get(StudentPinsRegistry.class);
		return EntityMapper.get(StudentsRegistryEntity.class).getOrderedIDs().stream().filter(id -> !pins.hasPin(id)).count();

	}

	private static void kiosks ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
		KioskRegistry kiosks = EntityMapper.get(KioskRegistry.class);
		PostgresStore store = Uploads.store();
		List<Locations.Campus> campuses = store == null ? List.of() : Locations.campuses(store);
		List<View.Row> rows = new ArrayList<>();
		for ( String id : kiosks.devices() ) {
			boolean active = KioskRegistry.ACTIVE.equals(kiosks.status(id));
			Long campus = Locations.kioskCampus(store, id);
			rows.add(new View.Row(List.of(View.Cell.of(kiosks.getFieldValue(id, NAME)), View.Cell.of(kiosks.status(id)), View.Cell.of(String.valueOf((Object) kiosks.getFieldValue(id, LAST_SEEN)).replace('T', ' ')),
				   View.Cell.of(campus == null ? Locations.ALL : Locations.name(campuses, campus))),
				   active ? List.of(View.Action.danger("Revoke", "/settings/kiosks/" + id + "/revoke", "Revoke this kiosk? It stops working at once and has to be paired again.")) : List.of()));
		}
		View view = new View("Kiosks", "/settings");
		if ( campuses.size() > 1 && !kiosks.devices().isEmpty() ) {
			List<String> where = new ArrayList<>(List.of(Locations.ALL));
			campuses.forEach(c -> where.add(c.name()));
			view.aside(View.Block.form("A kiosk's campus", "A kiosk at one campus shows only that campus's classes.", new View.Inline("/settings/kiosks/campus",
				   List.of(new View.Filter("kiosk", "Kiosk", "", kiosks.devices().stream().map(id -> kiosks.getFieldValue(id, NAME) + " · " + id).toList()), new View.Filter("campus", "Campus", "", where)), "Save")));
		}
		Web.render(ctx, view.add(View.Block.table(null, new View.Table(List.of("Kiosk", "Status", "Last seen", "Campus"), rows, "No kiosks paired yet."), List.of()))
			   .add(View.Block.form("Pair a kiosk", "Gives a one-time code to type on the kiosk at this studio's address followed by /kiosk.",
				   new View.Inline("/settings/kiosks/pair", List.of(new View.Filter("name", "Kiosk name", "", null)), "Get a code"))));

	}

}
