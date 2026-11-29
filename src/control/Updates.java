package control;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.swing.SwingUtilities;
import java.awt.Desktop;
import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/**
 * When the installed app starts, it asks GitHub for the newest release. If there's a newer one, the admin can update:
 * the installer for this computer is downloaded and checked, the app closes, the new version is installed, and the app
 * opens again. The studio's data isn't part of the app, so it stays as it is (and Migrations upgrades it if needed).
 * Only the repository's public release list is read; nothing about the studio is sent. Offline, or on any error, it
 * says nothing. Copies run from the IDE (no version) never check.
 */
public final class Updates {

	private Updates () { }

	private static final String LATEST = "https://api.github.com/repos/gonzagueSC/BalletLogisticsProgram/releases/latest";
	/** Downloads are only taken from this repository's releases. */
	static final String DOWNLOADS = "https://github.com/gonzagueSC/BalletLogisticsProgram/releases/download/";

	/** A newer release's version, the installer for this computer, and its SHA-256 when GitHub lists one. */
	public record Release( String version, String url, String sha256 ) {

		public String fileName () { return url.substring(url.lastIndexOf('/') + 1); }

	}

	private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build();

	/** Checks in the background and offers the update when there is one. */
	public static void checkInBackground () {

		if ( Main.version() == null ) return;
		Thread check = new Thread(() -> {
			try {
				HttpResponse<String> answer = HTTP.send(request(LATEST).header("Accept", "application/vnd.github+json").build(), HttpResponse.BodyHandlers.ofString());
				Release release = answer.statusCode() == 200 ? pick(answer.body(), System.getProperty("os.name"), System.getProperty("os.arch")) : null;
				if ( release != null && newer(release.version(), Main.version()) ) SwingUtilities.invokeLater(() -> offer(release));
			} catch ( Exception offline ) {
				// no connection or GitHub unreachable: try again next launch
			}
		}, "update check");
		check.setDaemon(true);
		check.start();

	}

	private static HttpRequest.Builder request ( String url ) {

		return HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "PointeHQ").timeout(Duration.ofMinutes(5));

	}

	/** The release's installer for this system (an .exe on Windows, the right chip's .dmg on a Mac), or null. */
	public static Release pick ( String json, String os, String arch ) throws Exception {

		JsonNode release = new ObjectMapper().readTree(json);
		String version = release.path("tag_name").asText("").replaceFirst("^v", "");
		String os_ = os.toLowerCase();
		String ending = os_.contains("win") ? ".exe"
			   : os_.contains("mac") ? (arch.contains("aarch64") || arch.contains("arm") ? "-mac-apple-silicon.dmg" : "-mac-intel.dmg") : null;
		if ( ending == null || version.isEmpty() ) return null;
		for ( JsonNode asset : release.path("assets") ) {
			String url = asset.path("browser_download_url").asText("");
			if ( !asset.path("name").asText("").endsWith(ending) || !url.startsWith(DOWNLOADS) ) continue;
			String digest = asset.path("digest").asText("");
			return new Release(version, url, digest.startsWith("sha256:") ? digest.substring(7) : null);
		}
		return null;

	}

	/** True when latest ("1.2.0") is a higher version than current ("1.1.9"); anything unreadable counts as not newer. */
	public static boolean newer ( String latest, String current ) {

		try {
			String[] a = latest.split("\\."), b = current.split("\\.");
			for ( int i = 0; i < Math.max(a.length, b.length); i++ ) {
				int x = i < a.length ? Integer.parseInt(a[i]) : 0, y = i < b.length ? Integer.parseInt(b[i]) : 0;
				if ( x != y ) return x > y;
			}
			return false;
		} catch ( NumberFormatException e ) {
			return false;
		}

	}

	private static void offer ( Release release ) {

		Core.ComposedObjects.Alert.confirm(Main.frame, "Update Available", "Version " + release.version() + " is ready (this is " + Main.version()
			   + "). Update now? The app will close, install it and open again. Your studio's data stays as it is.", "Update Now", false,
			   () -> download(release)).show();

	}

	private static void download ( Release release ) {

		PromptsService.SuccessPrompt("Downloading version " + release.version() + "…");
		Thread download = new Thread(() -> {
			try {
				Path file = Files.createTempDirectory("ballet-update").resolve(release.fileName());
				HttpResponse<Path> answer = HTTP.send(request(release.url()).build(), HttpResponse.BodyHandlers.ofFile(file));
				if ( answer.statusCode() != 200 ) throw new IllegalStateException("the download answered " + answer.statusCode());
				if ( release.sha256() != null && !release.sha256().equalsIgnoreCase(sha256(file)) )
					throw new IllegalStateException("the download didn't match the release, so it wasn't installed");
				SwingUtilities.invokeLater(() -> Core.Utilities.AppError.attempt(() -> install(file)));
			} catch ( Exception e ) {
				SwingUtilities.invokeLater(() -> PromptsService.FailurePrompt("The update couldn't be downloaded: " + e.getMessage() + ". Try again next time the app opens."));
			}
		}, "update download");
		download.setDaemon(true);
		download.start();

	}

	private static String sha256 ( Path file ) throws Exception {

		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));

	}

	/** Hands the installer to a small script that waits for the app to close, installs, and reopens it; then closes the app. */
	private static void install ( Path installer ) throws Exception {

		String app = ProcessHandle.current().info().command().orElse(null); // the installed launcher this copy runs from
		if ( System.getProperty("os.name").toLowerCase().contains("win") ) {
			// the installer is named "<app name>-<version>.exe"; a per-user install puts the app in %LOCALAPPDATA%\<app name>,
			// so after a rename the new copy is in a new folder: open it there, or the old path if that's where it still is
			String file = installer.getFileName().toString(), name = file.substring(0, Math.max(1, file.lastIndexOf('-')));
			String fresh = "%LOCALAPPDATA%\\" + name + "\\" + name + ".exe";
			Path script = installer.resolveSibling("update.cmd");
			Files.writeString(script, "@echo off\r\nstart \"\" /wait \"" + installer + "\"\r\n"
				   + "if exist \"" + fresh + "\" (start \"\" \"" + fresh + "\") else if exist \"" + app + "\" (start \"\" \"" + app + "\")\r\n");
			new ProcessBuilder("cmd", "/c", "start", "Updating", "/min", script.toString()).start(); // start's first quoted argument is a window title
			System.exit(0);
		}
		Path bundle = app == null || !app.contains(".app/") ? null : Path.of(app.substring(0, app.indexOf(".app/") + 4));
		if ( bundle == null || bundle.startsWith("/Volumes") || !Files.isWritable(bundle.getParent()) ) {
			// running from the disk image, or from a folder this user can't change: let them drag the new app in
			Desktop.getDesktop().open(installer.toFile());
			Core.ComposedObjects.Alert.message(Main.frame, Core.ComposedObjects.Alert.Kind.INFO, "Almost There",
				   "Drag the new " + Main.APP_NAME + " into Applications to replace this one, then open it again.").show();
			return;
		}
		startMacSwap(installer, bundle, ProcessHandle.current().pid(), true);
		System.exit(0);

	}

	/** Starts the script that swaps in the app from the .dmg once process pid has closed. open false skips reopening it (for testing). */
	public static Process startMacSwap ( Path dmg, Path bundle, long pid, boolean open ) throws Exception {

		Path script = dmg.resolveSibling("update.sh");
		Files.writeString(script, MAC_SWAP, StandardCharsets.UTF_8);
		return new ProcessBuilder("/bin/sh", script.toString(), String.valueOf(pid), dmg.toString(), bundle.toString(), open ? "open" : "")
			   .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();

	}

	/**
	 * Waits for the old app to quit, puts the new one beside where it was under the new app's own name (so a renamed
	 * app arrives as PointeHQ.app), removes the old one, then opens the new one. If anything fails the old app is put
	 * back. It refuses to touch anything unless both paths are real .app bundles, since it deletes folders.
	 */
	private static final String MAC_SWAP = """
		   #!/bin/sh
		   while kill -0 "$1" 2>/dev/null; do sleep 0.5; done
		   DMG="$2"; APP="$3"; MNT=$(mktemp -d)
		   hdiutil attach -nobrowse -readonly -mountpoint "$MNT" "$DMG" || { open "$DMG"; exit 1; }
		   NEW=$(ls -d "$MNT"/*.app 2>/dev/null | head -1)
		   TARGET="$(dirname "$APP")/$(basename "$NEW")"
		   case "$APP" in *.app) ;; *) NEW="";; esac
		   case "$NEW" in *.app) ;; *) hdiutil detach "$MNT" -quiet; open "$DMG"; exit 1;; esac
		   rm -rf "$APP.old"
		   if mv "$APP" "$APP.old"; then
		     [ "$TARGET" != "$APP" ] && rm -rf "$TARGET"
		     if cp -R "$NEW" "$TARGET"; then rm -rf "$APP.old"; else rm -rf "$TARGET"; mv "$APP.old" "$APP"; TARGET="$APP"; fi
		   else
		     TARGET="$APP"
		   fi
		   hdiutil detach "$MNT" -quiet
		   xattr -dr com.apple.quarantine "$TARGET" 2>/dev/null
		   [ "$4" = open ] && open "$TARGET"
		   exit 0
		   """;

}
