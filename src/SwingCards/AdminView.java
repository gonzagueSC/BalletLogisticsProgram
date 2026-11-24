package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import control.ViewConstants;
import Core.Utilities.Globals;

public class AdminView extends Screen {
	
	public AdminView () {
		
		super(null, "Admin");
		
		setMenuButton(() -> Main.Router.showView(ViewConstants.MAIN_MENU));
		
		MenuGrid menu = new MenuGrid(this, 2, 3);
		
		try {
			
			menu.addButton("Schedules", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.SCHEDULES_VIEW)).setIcon(Icons.CALENDAR);
			
			menu.addButton("Add Students", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.STUDENT_CREATION_VIEW)).setIcon(Icons.PLUS);
			
			menu.addButton("Student Directory", ButtonStyle.MENU,
				   () -> Main.Router.showStudentDirectoryView(0, new String[Globals.filters.length])).setIcon(Icons.SEARCH);
			
			menu.addButton("Show Center", ButtonStyle.MENU,
				   () -> Main.Router.showDynamicView(ViewConstants.SHOW_DIRECTORY_VIEW, "false", "false"));
			
			menu.addButton("System Settings", ButtonStyle.FEATURED,
				   () -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		setBody(menu);
		
	}
	
}
