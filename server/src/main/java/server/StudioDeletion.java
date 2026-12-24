package server;

import Core.Databases.SignedIn;
import io.javalin.http.HttpStatus;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static Core.Utilities.DataConstants.TOP_ROLE;

/**
 * Deleting a studio, asked for by an admin with the top role: the subscription is cancelled at once, the studio is
 * read-only for 30 days (the request can be cancelled), then its key is destroyed and its data deleted. Backups keep
 * only sealed copies, unreadable without the key. The studio's data can be downloaded first, as a desktop data folder.
 */
final class StudioDeletion {

	private StudioDeletion () { }

	static final Duration WAIT = Duration.ofDays(30);
	private static final String PAGE = "/settings/delete";
	static final String UNDO = PAGE + "/undo";

	static void register ( Web.Site site ) {

		site.get(PAGE, ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			View view = new View("Delete Studio", "/settings");
			View.Action download = View.Action.link("Download the studio's data", PAGE + "/export");
			if ( account == null ) view.add(View.Block.note(null, "Studios can only be deleted on the PointeHQ service.", List.of()));
			else if ( account.deleteAfter() != null ) view.add(View.Block.note("Deletion scheduled", "This studio and all its data will be deleted on "
				   + Accounts.day(account.deleteAfter()) + ". Until then it's read-only, and the deletion can be cancelled. After cancelling, subscribe again "
				   + "under Billing to keep making changes.", List.of(download, View.Action.post("Cancel the deletion", UNDO))));
			else view.add(View.Block.note("Delete this studio", "Download the studio's data first: the .zip opens in the PointeHQ desktop app. Deleting "
				   + "cancels the PointeHQ subscription now and makes the studio read-only. After 30 days all its data is destroyed, backups included, and "
				   + "can't be brought back. Until then, an admin with the top role can cancel the deletion.", List.of(download,
				   View.Action.danger("Delete the studio", PAGE, "Delete this studio and all its data in 30 days? The subscription is cancelled now."))));
			Web.render(ctx, view);
		});

		site.post(PAGE, ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) ) return;
			DataSource database = site.studios().database();
			String key = ServerMain.studioKey(ctx);
			Accounts.Account account = Accounts.account(database, key);
			if ( account == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( account.deleteAfter() == null ) {
				Instant after = Instant.now().plus(WAIT);
				Accounts.update(database, "update studios set delete_after = ? where id = ?", Timestamp.from(after), account.id());
				if ( !cancelSubscription(site.stripe(), account) ) {
					Accounts.update(database, "update studios set delete_after = null where id = ?", account.id());
					ctx.status(HttpStatus.BAD_GATEWAY);
					Web.render(ctx, new View("Delete Studio", PAGE).add(View.Block.note(null, "The subscription couldn't be cancelled just now, so nothing "
						   + "was changed. Please try again in a minute.", List.of(View.Action.link("Back", PAGE)))));
					return;
				}
				ServerMain.LOG.info("Studio deletion requested: studio=" + key + " admin=" + SignedIn.adminID() + " deletes after " + after);
			}
			ctx.redirect(PAGE);
		});

		site.post(UNDO, ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) ) return;
			Accounts.Account account = Accounts.account(site.studios().database(), ServerMain.studioKey(ctx));
			if ( account != null && account.deleteAfter() != null ) {
				Accounts.update(site.studios().database(), "update studios set delete_after = null where id = ?", account.id());
				ServerMain.LOG.info("Studio deletion cancelled: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			}
			ctx.redirect(PAGE);
		});

		site.get(PAGE + "/export", ctx -> {
			if ( !Web.allowed(ctx, TOP_ROLE) ) return;
			String key = ServerMain.studioKey(ctx);
			if ( site.studios().database() == null ) {
				Web.notFound(ctx);
				return;
			}
			ServerMain.LOG.info("Studio data downloaded: studio=" + key + " admin=" + SignedIn.adminID());
			ctx.contentType("application/zip").header("Content-Disposition", "attachment; filename=\"" + key + "-pointehq.zip\"");
			try ( ZipOutputStream zip = new ZipOutputStream(ctx.outputStream()) ) {
				Exporter.documents(site.studios().database(), site.studios().keys(), key, ( path, text ) -> {
					zip.putNextEntry(new ZipEntry(key + "/" + path));
					zip.write(text.getBytes(StandardCharsets.UTF_8));
					zip.closeEntry();
				});
				PostgresStore store = Uploads.store(); // uploaded files and signatures, next to the desktop data (the desktop app leaves them alone)
				Uploads.export(store, zip, key + "/" + Importer.UPLOADS);
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "signatures.csv"));
				zip.write(Signatures.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "rosters.csv"));
				zip.write(Rosters.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "payments.csv"));
				zip.write(Payments.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "show-order.csv"));
				zip.write(ShowOrder.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "volunteers.csv"));
				zip.write(Volunteers.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "volunteer-hours.csv"));
				zip.write(VolunteerHours.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "scholarships.csv"));
				zip.write(Scholarships.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "show-auditions.csv"));
				zip.write(ShowAuditions.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "intensives.csv"));
				zip.write(IntensivePages.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "tickets.csv"));
				zip.write(TicketPages.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "trials.csv"));
				zip.write(TrialPages.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "masterclasses.csv"));
				zip.write(MasterclassPages.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "meetings.csv"));
				zip.write(Meetings.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "report-cards.csv"));
				zip.write(ReportCards.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "punch-cards.csv"));
				zip.write(PunchCards.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "strikes.csv"));
				zip.write(Strikes.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "injuries.csv"));
				zip.write(Injuries.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "absences.csv"));
				zip.write(Absences.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "payroll.csv"));
				zip.write(Payroll.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "sales.csv"));
				zip.write(Sales.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
				zip.putNextEntry(new ZipEntry(key + "/" + Importer.UPLOADS + "messages.csv"));
				zip.write(MessagePages.csv(store).getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		});

	}

	/** Cancels the studio's subscription now; true when there's none left running. */
	private static boolean cancelSubscription ( Stripe stripe, Accounts.Account account ) {

		if ( account.subscription() == null ) return true;
		if ( stripe == null ) return false;
		try {
			stripe.delete("v1/subscriptions/" + account.subscription());
			return true;
		} catch ( Exception e ) {
			try { // already cancelled (Stripe refuses to cancel twice)?
				return "canceled".equals(stripe.get("v1/subscriptions/" + account.subscription(), null).path("status").asText());
			} catch ( Exception again ) {
				ServerMain.LOG.warning("Subscription couldn't be cancelled for a deletion: studio id=" + account.id() + " (" + e.getMessage() + ")");
				return false;
			}
		}

	}

	/**
	 * Deletes the studios whose 30 days have passed: no longer served, its Stripe customer removed, then its key
	 * destroyed before its data. Run every hour; one that fails part-way is finished on the next run.
	 */
	static int finishDue ( StudioDirectory studios, Stripe stripe, Instant now ) throws Exception {

		DataSource database = studios.database();
		record Due( long id, String key, String customer ) { }
		List<Due> due = new ArrayList<>();
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select id, subdomain, stripe_customer from studios where delete_after <= ?") ) {
			q.setTimestamp(1, Timestamp.from(now));
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) due.add(new Due(r.getLong(1), r.getString(2), r.getString(3)));
			}
		}
		for ( Due studio : due ) {
			Accounts.update(database, "update studios set status = 'suspended' where id = ?", studio.id()); // not opened again
			studios.forget(studio.key());
			if ( stripe != null && studio.customer() != null ) {
				try {
					stripe.delete("v1/customers/" + studio.customer());
				} catch ( IOException e ) {
					ServerMain.LOG.warning("Deleted studio's Stripe customer " + studio.customer() + " couldn't be removed; remove it in Stripe by hand (" + e.getMessage() + ")");
				}
			}
			Importer.discard(database, studios.keys(), studio.id());
			ServerMain.LOG.info("Studio deleted: studio=" + studio.key() + " id=" + studio.id());
		}
		return due.size();

	}

}
