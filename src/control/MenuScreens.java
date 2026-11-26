package control;

import java.util.List;

import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.Theme.TextRole;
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

		private String title;
		private final List<Item> buttons;
		private int columns = 2, rows = 3;
		private Payload back, menu;
		private Item corner, left;
		private String heading;

		private Spec ( String title, Item[] buttons ) {

			this.title = title;
			this.buttons = List.of(buttons);

		}

		public Spec title ( String title ) { this.title = title; return this; }

		public Spec grid ( int columns, int rows ) { this.columns = columns; this.rows = rows; return this; }

		public Spec back ( Payload back ) { this.back = back; return this; }

		public Spec menu ( Payload menu ) { this.menu = menu; return this; }

		public Spec corner ( Item corner ) { this.corner = corner; return this; }

		/** A button at the header's left, in place of back or menu. */
		public Spec left ( Item left ) { this.left = left; return this; }

		/** A line above the grid (the student's name). */
		public Spec heading ( String heading ) { this.heading = heading; return this; }

	}

	public static Spec menu ( String title, Item... buttons ) {

		return new Spec(title, buttons);

	}

	public static Screen build ( Spec spec ) {

		Screen screen = new Screen(null, spec.title);
		fill(screen, spec);
		return screen;

	}

	/** A button screen about something (a student): refresh(params) rebuilds it from a fresh spec. */
	public static final class Page extends Screen {

		private final java.util.function.Function<String[], Spec> spec;

		private Page ( java.util.function.Function<String[], Spec> spec ) {

			super(null, "");
			this.spec = spec;
			refresh();

		}

		public void refresh ( String... params ) { fill(this, spec.apply(params)); }

	}

	public static Page page ( java.util.function.Function<String[], Spec> spec ) { return new Page(spec); }

	private static void fill ( Screen screen, Spec spec ) {

		screen.setTitle(spec.title);
		if ( spec.back != null ) screen.setBackButton(Router.to(spec.back));
		if ( spec.menu != null ) screen.setMenuButton(Router.to(spec.menu));
		if ( spec.left != null ) screen.setLeftButton(spec.left.text(), spec.left.style(), Router.to(spec.left.payload())).setIcon(spec.left.icon());
		if ( spec.corner != null )
			screen.setRightButton(spec.corner.text(), spec.corner.style(), Router.to(spec.corner.payload()))
				   .setIcon(spec.corner.icon());

		View body = spec.heading == null ? null : new View(screen, new int[]{ 1 }, new int[]{ 1, 6 });
		MenuGrid grid = new MenuGrid(body == null ? screen : body, spec.columns, spec.rows);

		try {

			for ( Item item : spec.buttons )
				grid.addButton(item.text(), item.style(), Router.to(item.payload())).setIcon(item.icon());

			if ( body != null ) {
				body.setPadding(0, 1);
				body.add(new Label(body, spec.heading, TextRole.HEADING), 1, 1);
				body.add(grid, 1, 2);
			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		screen.setBody(body == null ? grid : body);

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

	/** One student's page: their name and the six things to open for them. */
	public static Page student () {

		return page(p -> {
			String key = p.length > 0 ? p[0] : "";
			String[] parts = key.split(" ");
			return menu("Student",
				   button("Student Profile", ButtonStyle.MENU, load(STUDENT_PROFILE_VIEW, key)),
				   button("Enrollment Details", ButtonStyle.MENU, load(ENROLLMENT_DETAILS_VIEW, key)),
				   button("Medical Information", ButtonStyle.MENU, load(MEDICAL_CONDITIONS_VIEW, key)),
				   button("Costume Measurements", ButtonStyle.MENU, load(COSTUME_MEASUREMENTS_VIEW, key)),
				   button("Teacher Panel", ButtonStyle.FEATURED, load(TEACHER_VIEW, key)),
				   button("Attendance", ButtonStyle.FEATURED, load(ADMIN_ATTENDANCE_VIEW, parts[parts.length - 1])))
				   .heading(p.length > 0 ? Core.Utilities.FieldRules.fullName(key) : "")
				   .back(show(STUDENT_DIRECTORY_VIEW));
		});

	}

	/** The kiosk after a student logs in: check in or out. */
	public static Page welcome () {

		return page(p -> {
			Spec spec = menu("Welcome!",
				   p.length == 0 ? button("Check In/Out", ButtonStyle.SUCCESS, Icons.CHECK, run(() -> { })) : checkInOrOut(p[0]),
				   button("Reservations", ButtonStyle.MENU, run(() -> { })))
				   .grid(1, 3)
				   .left(button("Log Out", ButtonStyle.NAVIGATION, Icons.LOG_OUT, load(ATTENDANCE_VIEW)));
			if ( p.length == 0 ) return spec;
			String first = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getDisplay(p[0]).split(" ")[0];
			return spec.title("Welcome, " + first + "!");
		});

	}

	private static Item checkInOrOut ( String studentID ) {

		boolean in;
		try {
			in = Entities.TopLevelEntities.AttendanceRegistry.isStudentIn(studentID);
		} catch ( Exception e ) {
			AppError.report(e);
			in = false;
		}

		Runnable reopen = () -> Main.Router.showDynamicView(STUDENT_VIEW, studentID);
		return in
			   ? button("Check Out", ButtonStyle.SUCCESS, Icons.CHECK, run(() -> {
				   AppError.attempt(() -> Entities.TopLevelEntities.AttendanceRegistry.checkOut(studentID));
				   reopen.run();
				   PromptsService.SuccessPrompt("Checked out.");
			   }))
			   : button("Check In", ButtonStyle.SUCCESS, Icons.CHECK, run(() -> PickerDialogs.checkIn(studentID, reopen)));

	}

}
