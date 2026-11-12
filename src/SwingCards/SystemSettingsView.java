package SwingCards;

import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;

public class SystemSettingsView extends Screen {
	
	public SystemSettingsView () {
		
		super(null, "System Settings");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.ADMIN_VIEW));
		
		MenuGrid menu = new MenuGrid(this, 2, 3);
		
		try {
			
			menu.addButton("Manage Levels", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.LEVEL_MANAGER_VIEW));
			
			menu.addButton("Manage Studios", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.STUDIO_MANAGER_VIEW));
			
			menu.addButton("Admin Directory", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.ADMIN_MANAGER_VIEW));
			
			menu.addButton("Manage Teachers", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.TEACHER_MANAGER_VIEW));
			
			menu.addButton("Appearance", ButtonStyle.MENU,
				   () -> Main.Router.showView(ViewConstants.APPEARANCE_VIEW));
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		setBody(menu);
		
	}
	
}
