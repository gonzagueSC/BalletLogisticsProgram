package server;

import Core.Databases.SignedIn;
import Core.Databases.Studio;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.HttpStatus;

import java.io.File;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The PointeHQ web server. Every studio page runs inside its studio (found from the subdomain) and the request's
 * signed-in admin, so the shared rules only ever see that studio's data.
 *
 * Settings come from environment variables:
 * PORT (default 7070), BASE_DOMAIN (default pointehq.com; "localhost" for development),
 * DATA_DIR (the folder holding one data folder per studio).
 */
public final class ServerMain {

	private ServerMain () { }

	static final Logger LOG = Logger.getLogger("pointehq");

	public static void main ( String[] args ) {

		System.setProperty("pointehq.server", "true"); // before any studio data is touched: no desktop default on the server
		System.setProperty("java.awt.headless", "true");
		int port = Integer.parseInt(env("PORT", "7070"));
		create(new StudioDirectory(new File(env("DATA_DIR", "server-data"))), env("BASE_DOMAIN", "pointehq.com")).start(port);

	}

	private static String env ( String name, String fallback ) {

		String value = System.getenv(name);
		return value == null || value.isBlank() ? fallback : value;

	}

	/** The server's routes; studios are found in directory, by subdomain of baseDomain. */
	static Javalin create ( StudioDirectory directory, String baseDomain ) {

		return Javalin.create(config -> {
			config.http.maxRequestSize = 1_000_000; // forms are small; larger uploads get their own limits later
			config.routes.get("/health", ctx -> ctx.result("ok"));
			config.routes.get("/", inStudio(directory, baseDomain, ctx -> ctx.result("PointeHQ: " + Studio.current().folder().getName())));
			config.routes.exception(Exception.class, ( e, ctx ) -> {
				LOG.log(Level.SEVERE, "Request failed: " + ctx.method() + " " + ctx.path(), e); // details stay in the server log
				ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).result("Something went wrong. Please try again.");
			});
		});

	}

	/**
	 * Runs handler inside the request's studio and signed-in admin. A host that isn't one of our studios gets a plain
	 * 404, the same as a page that doesn't exist, so it doesn't reveal which studios exist.
	 */
	static Handler inStudio ( StudioDirectory directory, String baseDomain, Handler handler ) {

		return ctx -> {
			Studio studio = directory.find(StudioDirectory.keyFromHost(ctx.host(), baseDomain));
			if ( studio == null ) {
				notFound(ctx);
				return;
			}
			studio.run(() -> SignedIn.run(null, () -> {
				handler.handle(ctx);
				return null;
			}));
		};

	}

	static void notFound ( Context ctx ) { ctx.status(HttpStatus.NOT_FOUND).result("Not found."); }

}
