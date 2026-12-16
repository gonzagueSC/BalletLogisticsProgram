package Core.Utilities;

import Core.ComposedObjects.Prompt;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDateTime;

import static Core.Utilities.SwingConstants.ERROR;

public class AppError extends Exception {
	
	public AppError ( Throwable cause ) {
		super(cause);
	}
	
	private static long lastPopup;
	
	/** A failure in something the user did (save, load, log in): log it and show one popup. */
	public static void report ( Throwable cause ) {
		
		log(cause);
		if ( Core.Databases.Studio.onServer() ) return; // the server answers the request itself; no windows to show
		String text = cause instanceof AppWarning ? cause.getMessage()
			   : "Something went wrong. Try again. The details were saved to the log.";
		
		SwingUtilities.invokeLater(() -> {
			
			long now = System.currentTimeMillis();
			if ( now - lastPopup < 1500 ) return; // one popup per action, not one per failed line in a loop
			lastPopup = now;
			Prompt.show(KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow(), text, ERROR);
			
		});
		
	}
	
	public interface Action { void run () throws Exception; }
	
	/** Runs a user action and reports any failure, for lambdas that can't throw checked exceptions. */
	public static void attempt ( Action action ) {
		
		try {
			action.run();
		} catch ( Exception e ) {
			report(e);
		}
		
	}
	
	/** An internal problem the user can't act on: log it only. */
	public static synchronized void log ( Throwable cause ) {
		
		if ( Core.Databases.Studio.onServer() ) { // the server's log, never a file inside a studio's data
			java.util.logging.Logger.getLogger("pointehq").log(java.util.logging.Level.WARNING, String.valueOf(cause), cause);
			return;
		}
		cause.printStackTrace(); // still visible in the IDE console
		File logFile = new File(FilePaths.configFolder(), "app.log");
		logFile.getParentFile().mkdirs();
		
		// shortcut: the log is never rotated, add rotation if it grows past a few MB
		try ( PrintWriter out = new PrintWriter(new FileWriter(logFile, true)) ) {
			
			out.println(Core.Utilities.Chronos.now() + " " + cause);
			cause.printStackTrace(out);
			
		} catch ( IOException ignored ) { } // logging must never crash the app
		
	}
	
}
