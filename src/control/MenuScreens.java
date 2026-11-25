package control;

import java.util.List;

import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Swing.Icons;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Globals;
import Core.Utilities.Theme.ButtonStyle;

import static control.Payload.*;
import static control.ViewConstants.*;

/** Button screens: a title, a header button or two, and a grid of buttons that each carry a payload. */
public final class MenuScreens {

	public record Item( String text, ButtonStyle style, Icons icon, Payload payload ) { }

	public static Item button ( String text, ButtonStyle style, Icons icon, Payload payload ) {

		return new Item(text, style, icon, payload);

	}

	public static Item button ( String text, ButtonStyle style, Payload payload ) {

		return new Item(text, style, null, payload);

	}

	/** Everything a button screen can vary; unset parts are left out of the screen. */
	public static final class Spec {

		private final String title;
		private final List<Item> buttons;
		private int columns = 2, rows = 3;
		private Payload back, menu;
		private Item corner;

		private Spec ( String title, Item[] buttons ) {

			this.title = title;
			this.buttons = List.of(buttons);

		}

		public Spec grid ( int columns, int rows ) { this.columns = columns; this.rows = rows; return this; }

		public Spec back ( Payload back ) { this.back = back; return this; }

		public Spec menu ( Payload menu ) { this.menu = menu; return this; }

		public Spec corner ( Item corner ) { this.corner = corner; return this; }

	}

	public static Spec menu ( String title, Item... buttons ) {

		return new Spec(title, buttons);

	}

	public static Screen build ( Spec spec ) {

		Screen screen = new Screen(null, spec.title);

		if ( spec.back != null ) screen.setBackButton(Router.to(spec.back));
		if ( spec.menu != null ) screen.setMenuButton(Router.to(spec.menu));
		if ( spec.corner != null )
			screen.setRightButton(spec.corner.text(), spec.corner.style(), Router.to(spec.corner.payload()))
				   .setIcon(spec.corner.icon());

		MenuGrid grid = new MenuGrid(screen, spec.columns, spec.rows);

		try {

			for ( Item item : spec.buttons )
				grid.addButton(item.text(), item.style(), Router.to(item.payload())).setIcon(item.icon());

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		screen.setBody(grid);

		return screen;

	}

	// The menus. A new one is a spec here plus a line in ViewFactory.

	public static Screen mainMenu () {

		return build(menu(Main.APP_NAME,
			   button("Student", ButtonStyle.SUCCESS, Icons.USER, load(ATTENDANCE_VIEW)),
			   button("Admin", ButtonStyle.DANGER, load(LOGIN_VIEW)))
			   .grid(1, 3)
			   .corner(button("Settings…", ButtonStyle.NAVIGATION, Icons.SETTINGS, run(Main::openSettings))));

	}

	public static Screen adminMenu () {

		return build(menu("Admin",
			   button("Schedules", ButtonStyle.MENU, Icons.CALENDAR, load(SCHEDULES_VIEW)),
			   button("Add Students", ButtonStyle.MENU, Icons.PLUS, load(STUDENT_CREATION_VIEW)),
			   button("Student Directory", ButtonStyle.MENU, Icons.SEARCH,
				   run(() -> Main.Router.showStudentDirectoryView(0, new String[Globals.filters.length]))),
			   button("Show Center", ButtonStyle.MENU, load(SHOW_DIRECTORY_VIEW, "false", "false")),
			   button("Costumes", ButtonStyle.MENU, load(COSTUMES_VIEW)),
			   button("System Settings", ButtonStyle.FEATURED, show(SYSTEM_SETTINGS_VIEW)))
			   .menu(show(MAIN_MENU)));

	}

	public static Screen settingsMenu () {

		return build(menu("System Settings",
			   button("Manage Levels", ButtonStyle.MENU, load(LEVEL_MANAGER_VIEW)),
			   button("Manage Studios", ButtonStyle.MENU, load(STUDIO_MANAGER_VIEW)),
			   button("Admin Directory", ButtonStyle.MENU, load(ADMIN_MANAGER_VIEW)),
			   button("Manage Teachers", ButtonStyle.MENU, load(TEACHER_MANAGER_VIEW)),
			   button("Appearance…", ButtonStyle.MENU, run(Main::openSettings)))
			   .back(show(ADMIN_VIEW)));

	}

}
