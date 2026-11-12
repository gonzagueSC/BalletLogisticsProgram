package control;

import java.awt.CardLayout;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import Core.Databases.EntityMapper;
import Core.Swing.Frame;
import Core.Utilities.Theme;
import databaseAccess.*;
import swingConstants.*;

public class Main {

	// CONTROL VARIABLES
	public static Frame frame;
	public static CardLayout cardLayout;
	public static JPanel deckPanel;
	public static ViewFactory viewFactory;
	public static Router Router;

	public static void main(String[] args) {

		SwingUtilities.invokeLater(Main::start);

	}

	private static void start() {

		Theme.load();

		cardLayout = new CardLayout();
		deckPanel = new JPanel(cardLayout);
		deckPanel.setBackground(Theme.background());

		viewFactory = new ViewFactory();
		Router = new Router(cardLayout, deckPanel, viewFactory);

		DatabaseCore.Update();
		
		EntityMapper.getInstance();

		viewFactory.setUp();

		if (SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.ADMINS).length > 0) {

			Router.showView(ViewConstants.MAIN_MENU);

		} else {
			
			Router.showDynamicView(ViewConstants.ADMIN_CREATION_VIEW);
			
		}

		frame = new Frame();
		frame.setTitle("EPBT Data Center");
		frame.setContent(deckPanel);

		frame.setVisible(true);

	}

}
