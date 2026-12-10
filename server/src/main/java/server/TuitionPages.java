package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.FormDialogs;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/** A student's tuition: balance, every entry with the balance after it, and the desktop's tuition forms. */
final class TuitionPages {

	private TuitionPages () { }

	private static TuitionEntriesRegistry entries () { return EntityMapper.get(TuitionEntriesRegistry.class); }

	static void register ( Web.Site site ) {

		site.get("/students/{id}/tuition", TuitionPages::tuition);
		site.form("/students/{id}/payment", PERM_FINANCES, ctx -> capture(ctx, id -> FormDialogs.recordPayment(id, () -> { })), TuitionPages::back, TuitionPages::back);
		site.form("/students/{id}/adjust", PERM_FINANCES, ctx -> capture(ctx, id -> FormDialogs.adjustBalance(id, () -> { })), TuitionPages::back, TuitionPages::back);
		site.form("/students/{id}/plan", PERM_FINANCES, ctx -> capture(ctx, id -> {
			try {
				FormDialogs.planAndDiscount(id, () -> { });
			} catch ( Exception e ) {
				throw new IllegalStateException(e);
			}
		}), TuitionPages::back, TuitionPages::back);
		site.form("/students/{id}/void/{entry}", PERM_FINANCES, ctx -> {
			String student = StudentPages.student(ctx), entry = Web.id(ctx.pathParam("entry"));
			if ( student == null || entry == null || !entries().getOrderedIDs().contains(entry) || !student.equals(entries().getFieldValue(entry, STUDENT))
				   || !PAYMENT.equals(entries().kind(entry)) || entries().voidOf(entry) != null ) return null; // only this student's payments, once
			return FormDialogs.capture(() -> FormDialogs.voidPayment(entry, () -> { }));
		}, TuitionPages::back, TuitionPages::back);

	}

	private static String back ( Context ctx ) { return "/students/" + ctx.pathParam("id") + "/tuition"; }

	private static FormDialogs.Spec capture ( Context ctx, java.util.function.Consumer<String> opener ) {

		String id = StudentPages.student(ctx);
		return id == null ? null : FormDialogs.capture(() -> opener.accept(id));

	}

	private static void tuition ( Context ctx ) throws Exception {

		if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
		String id = StudentPages.student(ctx);
		if ( id == null ) {
			Web.notFound(ctx);
			return;
		}
		List<String> ordered = entries().forStudent(id);
		List<View.Row> rows = new ArrayList<>();
		java.util.Set<String> pending = Payments.pending(Uploads.store());
		double running = 0;
		for ( String entry : ordered ) {
			running += entries().amount(entry);
			String kind = entries().kind(entry), method = entries().getFieldValue(entry, METHOD), note = entries().getFieldValue(entry, NOTES);
			boolean voided = PAYMENT.equals(kind) && entries().voidOf(entry) != null;
			String item = kind + (method == null ? "" : " (" + method.toLowerCase() + ")") + (note == null || note.isBlank() ? "" : ": " + note) + (voided ? " (voided)" : pending.contains(entry) ? " (pending)" : "");
			double amount = entries().amount(entry);
			List<View.Action> actions = PAYMENT.equals(kind) && !voided ? List.of(View.Action.link("Void…", "/students/" + id + "/void/" + entry)) : List.of();
			rows.add(new View.Row(List.of(View.Cell.of(entries().date(entry).format(StudentPages.DAY)), View.Cell.of(item),
				   View.Cell.of((amount > 0 ? "+" : "−") + Web.money(Math.abs(amount))), new View.Cell(TuitionEntriesRegistry.balanceText(running), null, running < -0.005)), actions));
		}
		Collections.reverse(rows); // newest first, as on the desktop
		String[] info = StudentPages.info(id);
		View view = new View(info[0] + " " + info[1] + ": " + TuitionEntriesRegistry.balanceText(running), "/students/" + id)
			   .add(View.Block.table("Entries", new View.Table(List.of("Date", "Item", "Amount", "Balance after"), rows, "No tuition entries yet."),
				   List.of(View.Action.link("Record payment", "/students/" + id + "/payment"), View.Action.link("Adjust balance", "/students/" + id + "/adjust"),
					   View.Action.link("Plan and discount", "/students/" + id + "/plan"))));
		PunchCards.forTuition(id).forEach(view::add);
		Web.render(ctx, view);

	}

}
