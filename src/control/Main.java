package control;

import Core.Utilities.AppError;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.AdminRegistry;
import java.awt.CardLayout;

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

	public static final String APP_NAME = "EPBT Data Center";

	private static SettingsWindow settingsWindow;

	public static void main(String[] args) {

		System.setProperty("apple.laf.useScreenMenuBar", "true");
		System.setProperty("apple.awt.application.name", APP_NAME);
		System.setProperty("apple.awt.application.appearance", "system");

		SwingUtilities.invokeLater(Main::start);

	}

	private static void start() {

		Theme.load();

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
		
		AppError.attempt(AttendanceRegistry::autoCheckOut);

		viewFactory.setUp();

		// typed balances from before tuition entries existed become starting entries
		AppError.attempt(() -> EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).migrateTypedBalances());
		// admins from before roles existed get the top role
		AppError.attempt(() -> EntityMapper.get(AdminRegistry.class).giveRoleWhereMissing(EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class).topRoleID()));

		if (!EntityMapper.get(AdminRegistry.class).getAllAdminNames().isEmpty()) {

			Router.showView(ViewConstants.MAIN_MENU);

		} else {
			
			Router.showDynamicView(ViewConstants.ADMIN_CREATION_VIEW);
			
		}

		frame = new Frame();
		frame.setTitle(APP_NAME);
		frame.setContent(deckPanel);
		frame.setJMenuBar(AppMenuBar.build(Main::openSettings));

		frame.setVisible(true);

	}

	public static void openSettings() {

		if (settingsWindow == null) settingsWindow = new SettingsWindow(frame, APP_NAME, new ThemeSettings(null));

		settingsWindow.show();

	}

}
