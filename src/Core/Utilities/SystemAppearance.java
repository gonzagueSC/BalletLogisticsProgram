package Core.Utilities;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public final class SystemAppearance {

	private SystemAppearance () { }

	private static final String OS = System.getProperty("os.name", "").toLowerCase();

	public static boolean isMac () {

		return OS.contains("mac");

	}

	public static boolean isDark () {

		try {

			if ( isMac() ) {

				return run("defaults", "read", "-g", "AppleInterfaceStyle").contains("Dark");

			}

			if ( OS.contains("win") ) {

				return run("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
					   "/v", "AppsUseLightTheme").contains("0x0");

			}

			return run("gsettings", "get", "org.gnome.desktop.interface", "color-scheme").contains("dark");

		} catch ( Exception e ) {

			return true;

		}

	}

	private static String run ( String... command ) throws IOException, InterruptedException {

		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();

		if ( !process.waitFor(2, TimeUnit.SECONDS) ) {

			process.destroyForcibly();

			return "";

		}

		return new String(process.getInputStream().readAllBytes());

	}

}
