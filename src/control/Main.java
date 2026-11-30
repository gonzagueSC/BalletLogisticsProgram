package control;

import Core.Utilities.AppError;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.AdminRegistry;
import java.awt.CardLayout;

import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import Core.Databases.EntityMapper;
import Core.ComposedObjects.SettingsWindow;
import Core.ComposedObjects.ThemeSettings;
import Core.Swing.Frame;
import Core.Utilities.Theme;
import control.ViewConstants;

public class Main {

	// CONTROL VARIABLES
	public static Frame frame;
	public static CardLayout cardLayout;
	public static JPanel deckPanel;
	public static ViewFactory viewFactory;
	public static Router Router;

	public static final String APP_NAME = "PointeHQ"; // display name only: the data folder keeps its own name

	private static SettingsWindow settingsWindow;

	/** The installed version ("1.0.0"), set by the packaged app's launcher from the release tag; null when run from the IDE. */
	public static String version () { return System.getProperty("jpackage.app-version"); }

	/** "Version 1.0.0", or "Development build" when not run from an installed copy. */
	public static String versionText () { return version() == null ? "Development build" : "Version " + version(); }

	public static void main(String[] args) {

		System.setProperty("apple.laf.useScreenMenuBar", "true");
		System.setProperty("apple.awt.application.name", APP_NAME);
		System.setProperty("apple.awt.application.appearance", "system");

		SwingUtilities.invokeLater(Main::start);

	}

	private static void start() {

		Theme.load();

		String moved = movedTo();
		if ( moved != null ) { // checked before anything reads or saves the studio's data
			showMoved(moved);
			System.exit(0);
		}

		cardLayout = new CardLayout();
		deckPanel = new JPanel(cardLayout) {
			// screens overlap while one replaces another, so paint them in order
			@Override
			public boolean isOptimizedDrawingEnabled () { return false; }
		};
		deckPanel.setBackground(Theme.background());

		viewFactory = new ViewFactory();
		Router = new Router(cardLayout, deckPanel, viewFactory);

		EntityMapper.getInstance();

		boolean[] understood = { true };
		AppError.attempt(() -> understood[0] = Core.Databases.Migrations.run());
		if ( !understood[0] ) {
			JOptionPane.showMessageDialog(null, "This studio's data was saved by a newer version of " + APP_NAME + " (data version "
				   + Core.Databases.Migrations.savedVersion() + "). Install the latest version to open it; this copy won't touch it.",
				   APP_NAME, JOptionPane.WARNING_MESSAGE);
			System.exit(0);
		}
		
		AppError.attempt(AttendanceRegistry::autoCheckOut);

		viewFactory.setUp();


		if (!EntityMapper.get(AdminRegistry.class).getAllAdminNames().isEmpty()) {

			Router.showView(ViewConstants.MAIN_MENU);

		} else {
			
			Router.showDynamicView(ViewConstants.ADMIN_CREATION_VIEW);
			
		}

		frame = new Frame();
		frame.setTitle(APP_NAME);
		frame.setContent(deckPanel);
		frame.setJMenuBar(AppMenuBar.build(Main::openSettings));
		Updates.checkInBackground();

		frame.setVisible(true);

	}

	/**
	 * Where the studio moved on the web ("elite.pointehq.com"), from a "movedTo" file in the data folder, or null when
	 * this computer still keeps the data. Deleting the file turns the desktop back on (the way back after switching).
	 */
	static String movedTo () {

		java.io.File marker = new java.io.File(Core.Utilities.FilePaths.localDataFolder(), "movedTo");
		if ( !marker.isFile() ) return null;
		try {
			String address = java.nio.file.Files.readString(marker.toPath()).trim().toLowerCase();
			return address.matches("[a-z0-9.-]{1,253}") ? address : "";
		} catch ( java.io.IOException e ) {
			return ""; // unreadable: still moved, just without the address
		}

	}

	private static void showMoved ( String address ) {

		String where = address.isEmpty() ? "the web" : address;
		Object[] choices = address.isEmpty() ? new Object[] { "Close" } : new Object[] { "Open " + APP_NAME, "Close" };
		int picked = JOptionPane.showOptionDialog(null, APP_NAME + " has moved to " + where + ".\nYour studio's data is kept there now, so this app no longer opens or saves it.",
			   APP_NAME, JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, choices, choices[0]);
		if ( picked == 0 && !address.isEmpty() ) AppError.attempt(() -> java.awt.Desktop.getDesktop().browse(java.net.URI.create("https://" + address)));

	}

	public static void openSettings() {

		if (settingsWindow == null) settingsWindow = new SettingsWindow(frame, APP_NAME, new ThemeSettings(null), APP_NAME + " \u00B7 " + versionText());

		settingsWindow.show();

	}

}
