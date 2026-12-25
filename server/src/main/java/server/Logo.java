package server;

import Core.Databases.SignedIn;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.SQLException;

import static Core.Utilities.DataConstants.PERM_ADMINS;

/**
 * The studio's logo: uploaded in Settings or during setup, shown in the menu, on the sign-in pages, the kiosk and the
 * parent portal (all through /theme.css), and printed on reports. It's public, as it's on the sign-in page. What's kept
 * is always a PNG drawn here from the upload, never the uploaded file itself.
 */
final class Logo {

	private Logo () { }

	static final String KIND = "logo", BAD = "Choose a JPG or PNG picture of up to 10 MB.";
	private static final int SIDE = 640;
	private static final long MOST_PIXELS = 50_000_000;

	static void register ( Web.Site site ) {

		site.config().routes.get("/logo", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			PostgresStore store = Uploads.store();
			byte[] logo = store == null ? null : store.logo();
			if ( logo == null ) ServerMain.notFound(ctx);
			else ctx.contentType("image/png").header("Cache-Control", "public, max-age=86400").result(logo);
		}));
		site.get("/settings/logo", ctx -> {
			if ( Web.allowed(ctx, PERM_ADMINS) ) Web.render(ctx, form(new View("Studio Logo", "/settings"), "/settings/logo", null));
		});
		site.post("/settings/logo", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			if ( save(Uploads.store(), Uploads.bytes(ctx.uploadedFile("logo"))) ) ctx.redirect("/settings");
			else {
				ctx.status(io.javalin.http.HttpStatus.UNPROCESSABLE_CONTENT);
				Web.render(ctx, form(new View("Studio Logo", "/settings"), "/settings/logo", BAD));
			}
		});
		site.post("/settings/logo/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			if ( Uploads.store() != null ) Sql.update(Uploads.store(), "delete from files where studio_id = {studio} and kind = 'logo'");
			ctx.redirect("/settings");
		});

	}

	private static View form ( View view, String action, String problem ) throws SQLException {

		if ( problem != null ) view.add(View.Block.note(null, problem, java.util.List.of()));
		boolean has = id(Uploads.store()) != null;
		view.add(View.Block.form(null, "Shown in the menu, on your sign-in pages, the kiosk, the parent portal and your printouts. A PNG with a clear background looks best.",
			   new View.Inline(action, java.util.List.of(View.Filter.file("logo", "Logo (JPG or PNG)", ".jpg,.jpeg,.png,image/jpeg,image/png")), has ? "Replace the logo" : "Upload")));
		if ( has ) view.add(View.Block.note("Remove", "Your studio's name shows on its own again.", java.util.List.of(View.Action.danger("Remove the logo", "/settings/logo/remove", "Remove the studio's logo?"))));
		return view;

	}

	/** The logo's file, or null when there's none. */
	static Long id ( PostgresStore store ) throws SQLException {

		return store == null ? null : Sql.one(store, "select max(id) from files where studio_id = {studio} and kind = 'logo'");

	}

	/** Keeps the picture as the studio's logo, in place of the one before. False when it isn't a picture we can read. */
	static boolean save ( PostgresStore store, byte[] upload ) throws SQLException, IOException {

		byte[] png = store == null || upload == null ? null : png(upload);
		if ( png == null ) return false;
		long id = Uploads.save(store, KIND, null, "logo.png", png, "image/png", SignedIn.adminID());
		Sql.update(store, "delete from files where studio_id = {studio} and kind = 'logo' and id <> ?", id);
		return true;

	}

	/** The picture redrawn as a PNG no larger than SIDE, or null when it isn't a JPG or PNG. Its size is read before it's opened, so a small file can't unpack into a huge picture. */
	static byte[] png ( byte[] upload ) throws IOException {

		String type = Uploads.type(upload, true);
		if ( !"image/png".equals(type) && !"image/jpeg".equals(type) ) return null;
		ImageReader reader = ImageIO.getImageReadersByMIMEType(type).next();
		try ( var in = ImageIO.createImageInputStream(new ByteArrayInputStream(upload)) ) {
			reader.setInput(in, true, true);
			int w = reader.getWidth(0), h = reader.getHeight(0);
			if ( w < 1 || h < 1 || (long) w * h > MOST_PIXELS ) return null;
			BufferedImage full = reader.read(0);
			double scale = Math.min(1, (double) SIDE / Math.max(w, h));
			BufferedImage small = new BufferedImage(Math.max(1, (int) Math.round(w * scale)), Math.max(1, (int) Math.round(h * scale)), BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = small.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			g.drawImage(full, 0, 0, small.getWidth(), small.getHeight(), null);
			g.dispose();
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ImageIO.write(small, "png", out);
			return out.toByteArray();
		} catch ( IOException | RuntimeException e ) { // a damaged picture; ImageIO throws several kinds
			return null;
		} finally {
			reader.dispose();
		}

	}

	/** The part of /theme.css that shows the logo, or "" without one. */
	static String css ( PostgresStore store ) throws SQLException {

		Long id = id(store);
		return id == null ? "" : " .side .studio::before, .login h1::before, body.kiosk main::before { content: \"\"; display: block; height: 72px; margin-bottom: 14px; "
			   + "background: url(\"/logo?v=" + id + "\") left center / contain no-repeat; } body.kiosk main::before { height: 96px; background-position: center; }";

	}

}
