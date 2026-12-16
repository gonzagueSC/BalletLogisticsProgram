package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.BookingsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.FormDialogs;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/** Studio booking requests: approve, deny (with a reason) and cancel, using the desktop's rules and forms. */
final class BookingPages {

	private BookingPages () { }

	private static BookingsRegistry bookings () { return EntityMapper.get(BookingsRegistry.class); }

	static void register ( Web.Site site ) {

		site.get("/bookings", BookingPages::bookings);
		site.form("/bookings/new", PERM_BOOKINGS, ctx -> { // a booking staff make for a student, approved at once
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			String[] choices = Rosters.activeLevels().keySet().stream().map(s -> students.getDisplay(s) + " · " + s).sorted().toArray(String[]::new);
			return FormDialogs.form("Book a studio for a student")
				   .choice("Student", choices).choice("Studio", EntityMapper.get(Entities.TopLevelEntities.StudiosRegistry.class).getAllStudioNames().toArray(String[]::new))
				   .field("Date", "MM/DD/YYYY").field("Time", "e.g. 4:30 - 6 PM")
				   .save(v -> {
					   String picked = v.get("Student"), student = picked.contains(" · ") ? picked.substring(picked.lastIndexOf(" · ") + 3) : picked;
					   String id = bookings().request(student, v.get("Studio"), v.get("Date"), v.get("Time"));
					   bookings().approve(id, Session.adminName());
				   });
		}, ctx -> "/bookings", ctx -> "/bookings");
		site.post("/bookings/{id}/approve", ctx -> {
			if ( !Web.allowed(ctx, PERM_BOOKINGS) ) return;
			String id = booking(ctx, PENDING);
			if ( id == null ) {
				Web.notFound(ctx);
				return;
			}
			bookings().approve(id, Session.adminName());
			ctx.redirect("/bookings");
		});
		site.form("/bookings/{id}/deny", PERM_BOOKINGS, ctx -> {
			String id = booking(ctx, PENDING);
			return id == null ? null : FormDialogs.capture(() -> FormDialogs.denyBooking(id, () -> { }));
		}, ctx -> "/bookings", ctx -> "/bookings");
		site.form("/bookings/{id}/cancel", PERM_BOOKINGS, ctx -> {
			String id = booking(ctx, APPROVED);
			return id == null ? null : FormDialogs.capture(() -> FormDialogs.cancelBooking(id, () -> { }));
		}, ctx -> "/bookings", ctx -> "/bookings");

	}

	/** The booking from the path, if it's this studio's and in that status. */
	private static String booking ( Context ctx, String status ) {

		String id = Web.id(ctx.pathParam("id"));
		return id != null && bookings().withStatus(status).contains(id) ? id : null;

	}

	private static void bookings ( Context ctx ) {

		if ( !Web.allowed(ctx, PERM_BOOKINGS) ) return;
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<View.Row> pending = new ArrayList<>(), approved = new ArrayList<>();
		for ( String id : bookings().withStatus(PENDING) )
			pending.add(new View.Row(List.of(View.Cell.of(students.getDisplay(bookings().getFieldValue(id, STUDENT))), View.Cell.of(bookings().describe(id))),
				   List.of(View.Action.post("Approve", "/bookings/" + id + "/approve"), View.Action.link("Deny…", "/bookings/" + id + "/deny"))));
		for ( String id : bookings().withStatus(APPROVED) ) {
			if ( bookings().date(id).isBefore(Core.Utilities.Chronos.today()) ) continue;
			approved.add(new View.Row(List.of(View.Cell.of(students.getDisplay(bookings().getFieldValue(id, STUDENT))), View.Cell.of(bookings().describe(id))),
				   List.of(View.Action.link("Cancel…", "/bookings/" + id + "/cancel"))));
		}
		Web.render(ctx, new View("Room bookings", null)
			   .add(View.Block.table("Waiting for a decision", new View.Table(List.of("Student", "Booking"), pending, "No requests waiting."), List.of(View.Action.link("Book a studio for a student", "/bookings/new"))))
			   .add(View.Block.table("Coming up", new View.Table(List.of("Student", "Booking"), approved, "No approved bookings coming up."), List.of())));

	}

}
