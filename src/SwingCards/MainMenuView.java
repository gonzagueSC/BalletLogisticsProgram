package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;

public class MainMenuView extends Screen {
	
	public MainMenuView () {
		
		super(null, "EPBT Data Center");
		
		setRightButton("Settings\u2026", ButtonStyle.NAVIGATION, Main::openSettings).setIcon(Icons.SETTINGS);
		
		MenuGrid menu = new MenuGrid(this, 1, 3);
		
		try {
			
			menu.addButton("Student", ButtonStyle.SUCCESS,
				   () -> Main.Router.showDynamicView(ViewConstants.ATTENDANCE_VIEW)).setIcon(Icons.USER);
			
			menu.addButton("Admin", ButtonStyle.DANGER,
				   () -> Main.Router.showDynamicView(ViewConstants.LOGIN_VIEW));
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		setBody(menu);
		
	}
	
}
