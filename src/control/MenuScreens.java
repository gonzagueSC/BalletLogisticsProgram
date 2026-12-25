package control;

import java.util.List;

import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Swing.Button;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.Theme.TextRole;
import Core.Swing.Icons;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Globals;
import Core.Utilities.Theme.ButtonStyle;

import static Core.Utilities.DataConstants.*;
import static control.Payload.*;
import static control.ViewConstants.*;

/** Button screens: a title, a header button or two, and a grid of buttons that each carry a payload. */
public final class MenuScreens {

	public record Item( String text, ButtonStyle style, Icons icon, Payload payload ) { }

	private record Section( String label, List<Item> buttons ) { }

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
		private String[] items;
		private java.util.function.Function<String, Item> itemButton;
		private int page = -1;
		private Payload previous, next;
		private Item tool;
		private String toolLabel;
		private Item[] toggles = new Item[0];
		private final java.util.LinkedHashMap<String, Section> sections = new java.util.LinkedHashMap<>();
		private boolean live;
		private String footnote;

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

		/**
		 * A long list shown a page at a time: one button per item, made by button. With paging, the grid
		 * shows page (from 0) of them and previous/next buttons underneath.
		 */
		public Spec items ( String[] items, java.util.function.Function<String, Item> button ) { this.items = items; this.itemButton = button; return this; }

		public Spec paging ( int page, Payload previous, Payload next ) { this.page = page; this.previous = previous; this.next = next; return this; }

		/** A row above the grid: an action button, a label, then toggle buttons (their style shows which is on). */
		public Spec toolbar ( Item tool, String label, Item... toggles ) { this.tool = tool; this.toolLabel = label; this.toggles = toggles; return this; }

		/**
		 * A sidebar section: picking it in the sidebar shows its buttons on the right. key is what links pass to open
		 * the page on that section; label is what the sidebar shows (it can carry a count).
		 */
		public Spec section ( String key, String label, Item... buttons ) { sections.put(key, new Section(label, List.of(buttons))); return this; }

		/** Rebuilds the page every time it's shown, so counts on it (unread messages, pending requests) are always current. */
		public Spec live () { this.live = true; return this; }

		/** A line above the grid (the student's name). */
		public Spec heading ( String heading ) { this.heading = heading; return this; }

		/** A small line under the buttons (the app's version on the main menu). */
		public Spec footnote ( String footnote ) { this.footnote = footnote; return this; }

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

		private String[] params = new String[0];
		private boolean live;
		private String section;

		private Page ( java.util.function.Function<String[], Spec> spec ) {

			super(null, "");
			this.spec = spec;
			refresh();
			// one hook here instead of a refresh on every button that leads back to this page
			getComponent().addComponentListener(new java.awt.event.ComponentAdapter() {
				@Override
				public void componentShown ( java.awt.event.ComponentEvent e ) { if ( live ) refresh(params); }
			});

		}

		public void refresh ( String... params ) {

			this.params = params;
			Spec built = spec.apply(params);
			live = built.live;
			if ( params.length > 0 && built.sections.containsKey(params[0]) ) section = params[0];
			if ( !built.sections.isEmpty() && !built.sections.containsKey(section) ) section = built.sections.keySet().iterator().next();
			fill(this, built);

		}

		/** Shows another sidebar section, and remembers it for when the page is shown again. */
		private void select ( String key ) {

			params = new String[]{ key };
			refresh(params);
			Main.Router.rememberParams(params); // so Back to this page lands on the same section

		}

	}

	public static Page page ( java.util.function.Function<String[], Spec> spec ) { return new Page(spec); }

	private static void fill ( Screen screen, Spec spec ) {

		if ( !spec.sections.isEmpty() && screen instanceof Page page ) {
			fillSections(page, spec);
			return;
		}
		if ( spec.items != null ) {
			fillPaged(screen, spec);
			return;
		}

		screen.setTitle(spec.title);
		if ( spec.back != null ) screen.setBackButton(Router.to(spec.back));
		if ( spec.menu != null ) screen.setMenuButton(Router.to(spec.menu));
		if ( spec.left != null ) screen.setLeftButton(spec.left.text(), spec.left.style(), Router.to(spec.left.payload())).setIcon(spec.left.icon());
		if ( spec.corner != null )
			screen.setRightButton(spec.corner.text(), spec.corner.style(), Router.to(spec.corner.payload()))
				   .setIcon(spec.corner.icon());

		View body = spec.heading == null && spec.footnote == null ? null
			   : new View(screen, new int[]{ 1 }, spec.heading != null ? new int[]{ 1, 6 } : new int[]{ 12, 1 });
		MenuGrid grid = new MenuGrid(body == null ? screen : body, spec.columns, spec.rows);

		try {

			for ( Item item : spec.buttons )
				grid.addButton(item.text(), item.style(), Router.to(item.payload())).setIcon(item.icon());

			if ( body != null ) {
				body.setPadding(0, 1);
				if ( spec.heading != null ) {
					body.add(new Label(body, spec.heading, TextRole.HEADING), 1, 1);
					body.add(grid, 1, 2);
				} else {
					body.add(grid, 1, 1);
					body.add(new Label(body, spec.footnote, TextRole.BODY), 1, 2);
				}
			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		screen.setBody(body == null ? grid : body);

	}

	/** The sidebar layout: every section down the left (the open one highlighted), its buttons on the right. */
	private static void fillSections ( Page page, Spec spec ) {

		page.setTitle(spec.title);
		if ( spec.back != null ) page.setBackButton(Router.to(spec.back));
		if ( spec.menu != null ) page.setMenuButton(Router.to(spec.menu));

		View body = new View(page, new int[]{ 1, 3 }, new int[]{ 1 });
		body.setPadding(0, 1);
		int[] rows = new int[Math.max(5, spec.sections.size())];
		java.util.Arrays.fill(rows, 1);
		View sidebar = new View(body, new int[]{ 1 }, rows);
		sidebar.setPadding(4, 4);
		sidebar.setFill(Core.Utilities.Theme::cardBackground);
		sidebar.setCornerRadius(Core.Utilities.Theme.CARD_ARC);

		Section open = spec.sections.get(page.section);
		MenuGrid grid = new MenuGrid(body, 2, Math.max(3, (open.buttons().size() + 1) / 2));

		try {

			int row = 1;
			for ( var entry : spec.sections.entrySet() ) {
				boolean selected = entry.getKey().equals(page.section);
				Button tab = new Button(sidebar, entry.getValue().label(), selected ? ButtonStyle.FEATURED : ButtonStyle.MENU);
				tab.onClick(() -> page.select(entry.getKey()));
				sidebar.add(tab, 1, row++);
			}
			for ( Item item : open.buttons() )
				grid.addButton(item.text(), item.style(), Router.to(item.payload())).setIcon(item.icon());

			body.add(sidebar, 1, 1);
			body.add(grid, 2, 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		page.setBody(body);

	}

	/** The paged layout: toolbar, a page of item buttons, previous/next. */
	private static void fillPaged ( Screen screen, Spec spec ) {

		screen.setTitle(spec.title);
		if ( spec.back != null ) screen.setBackButton(Router.to(spec.back));

		int perPage = spec.columns * spec.rows, page = Math.max(0, spec.page);
		View body = new View(screen, new int[]{ 1 }, new int[]{ 3, 16, 2 });
		body.setPadding(0, 2);

		// [tool][gap][label][toggles...]; with only buttons, they share the row equally
		boolean buttonsOnly = spec.tool == null && spec.toolLabel == null;
		int[] toolWeights = buttonsOnly ? ones(Math.max(1, spec.toggles.length)) : new int[3 + spec.toggles.length];
		if ( !buttonsOnly ) {
			java.util.Arrays.fill(toolWeights, 3);
			toolWeights[0] = 2;
			toolWeights[2] = 2;
		}
		View toolbar = new View(body, toolWeights, new int[]{ 1 });
		toolbar.setPadding(0, 1);

		View grid = new View(body, ones(spec.columns), ones(spec.rows));
		grid.setPadding(0, 2);

		View navigation = new View(body, new int[]{ 1, 6, 1 }, new int[]{ 1 });
		navigation.setPadding(0, 0);

		try {

			if ( spec.tool != null ) toolbar.add(itemButton(toolbar, spec.tool), 1, 1);
			if ( spec.toolLabel != null ) toolbar.add(new Label(toolbar, spec.toolLabel, TextRole.BODY), 3, 1);
			for ( int i = 0; i < spec.toggles.length; i++ ) toolbar.add(itemButton(toolbar, spec.toggles[i]), (buttonsOnly ? 1 : 4) + i, 1);

			Button previous = new Button(navigation, "", ButtonStyle.CONFIRM);
			previous.setIconOnly(Icons.BACK, "Previous Page");
			previous.setVisible(page > 0);
			if ( spec.previous != null ) previous.onClick(Router.to(spec.previous));
			Button next = new Button(navigation, "", ButtonStyle.CONFIRM);
			next.setIconOnly(Icons.NEXT, "Next Page");
			next.setVisible(spec.items.length > perPage * (page + 1));
			if ( spec.next != null ) next.onClick(Router.to(spec.next));
			navigation.add(previous, 1, 1);
			navigation.add(next, 3, 1);

			for ( int i = perPage * page; i < perPage * (page + 1) && i < spec.items.length; i++ ) {
				int slot = i - perPage * page;
				grid.add(itemButton(grid, spec.itemButton.apply(spec.items[i])), slot % spec.columns + 1, slot / spec.columns + 1);
			}

			body.add(toolbar, 1, 1);
			body.add(grid, 1, 2);
			body.add(navigation, 1, 3);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		screen.setBody(body);

	}

	private static Button itemButton ( View parent, Item item ) {

		Button button = new Button(parent, item.text(), item.style());
		if ( item.icon() != null ) button.setIcon(item.icon());
		button.onClick(Router.to(item.payload()));
		return button;

	}

	private static int[] ones ( int length ) {

		int[] weights = new int[length];
		java.util.Arrays.fill(weights, 1);
		return weights;

	}

	// The menus. A new one is a spec here plus a line in ViewFactory.

	public static Screen mainMenu () {

		return build(menu(Main.APP_NAME,
			   button("Student", ButtonStyle.SUCCESS, Icons.USER, load(ATTENDANCE_VIEW)),
			   button("Admin", ButtonStyle.DANGER, load(LOGIN_VIEW)))
			   .grid(1, 3)
			   .footnote(Main.versionText())
			   .corner(button("Settings…", ButtonStyle.NAVIGATION, Icons.SETTINGS, run(Main::openSettings))));

	}

	/**
	 * The Admin page: five sections in a sidebar (Students, Schedules & Bookings, Productions, Print, System
	 * Settings). It's live, so the pending-requests count on "Schedules & Bookings" is current whenever it's shown.
	 */
	public static Page adminMenu () {

		return page(p -> {

			long pending = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class).pendingCount();
			java.util.List<Item> reports = new java.util.ArrayList<>();
			for ( var r : Reports.ReportCatalog.REPORTS.values() ) reports.add(button(r.english, ButtonStyle.MENU, needs(r.permission, load(PRINT_VIEW, r.key))));

			return menu("Admin")
				   .section("Students", "Students",
						  button("Add Students", ButtonStyle.MENU, Icons.PLUS, needs(PERM_STUDENTS, load(STUDENT_CREATION_VIEW))),
						  button("Student Directory", ButtonStyle.MENU, Icons.SEARCH, run(() -> Main.Router.showStudentDirectoryView(0, new String[Globals.filters.length]))))
				   .section("Schedules", pending == 0 ? "Schedules & Bookings" : "Schedules & Bookings (" + pending + ")",
						  button("Schedules", ButtonStyle.MENU, Icons.CALENDAR, needs(PERM_SCHEDULES, load(SCHEDULES_VIEW))),
						  bookingRequests())
				   .section("Productions", "Productions",
						  button("Show Center", ButtonStyle.MENU, needs(PERM_PRODUCTIONS, load(SHOW_DIRECTORY_VIEW))),
						  button("Costumes", ButtonStyle.MENU, needs(PERM_PRODUCTIONS, load(COSTUMES_VIEW))),
						  button("Auditions", ButtonStyle.MENU, needs(PERM_AUDITIONS, load(AUDITIONS_VIEW))))
				   .section("Print", "Print", reports.toArray(Item[]::new))
				   .section("Settings", "System Settings",
						  button("Manage Levels", ButtonStyle.MENU, needs(PERM_SCHEDULES, load(LEVEL_MANAGER_VIEW))),
						  button("Manage Studios", ButtonStyle.MENU, needs(PERM_SCHEDULES, load(STUDIO_MANAGER_VIEW))),
						  button("Admin Directory", ButtonStyle.MENU, needs(PERM_ADMINS, load(ADMIN_MANAGER_VIEW))),
						  button("Admin Roles", ButtonStyle.MENU, needs(TOP_ROLE, load(ADMIN_ROLES_VIEW))),
						  button("Manage Teachers", ButtonStyle.MENU, needs(PERM_SCHEDULES, load(TEACHER_MANAGER_VIEW))),
						  button("Pricing\u2026", ButtonStyle.MENU, needs(PERM_FINANCES, run(FormDialogs::pricing))),
						  button("Studio Info\u2026", ButtonStyle.MENU, needs(PERM_ADMINS, run(FormDialogs::studioInfo))),
						  button("Appearance\u2026", ButtonStyle.MENU, run(Main::openSettings)))
				   .menu(run(() -> { Session.logOut(); Main.Router.showView(MAIN_MENU); }))
				   .live();

		});

	}

	/** One student's page: their name and the six things to open for them. */
	public static Page student () {

		return page(p -> {
			String key = p.length > 0 ? p[0] : "";
			String[] parts = key.split(" ");
			return menu("Student",
				   button("Student Profile", ButtonStyle.MENU, needs(PERM_STUDENTS, load(STUDENT_PROFILE_VIEW, key))),
				   button("Enrollment Details", ButtonStyle.MENU, needs(PERM_STUDENTS, load(ENROLLMENT_DETAILS_VIEW, key))),
				   button("Medical Information", ButtonStyle.MENU, needs(PERM_STUDENTS, load(MEDICAL_CONDITIONS_VIEW, key))),
				   button("Costume Measurements", ButtonStyle.MENU, needs(PERM_STUDENTS, load(COSTUME_MEASUREMENTS_VIEW, key))),
				   button("Teacher Panel", ButtonStyle.FEATURED, needs(PERM_STUDENTS, load(TEACHER_VIEW, key))),
				   button("Attendance", ButtonStyle.FEATURED, needs(PERM_ATTENDANCE, load(ADMIN_ATTENDANCE_VIEW, parts[parts.length - 1]))),
				   button("Tuition", ButtonStyle.FEATURED, needs(PERM_FINANCES, load(TUITION_VIEW, key))))
				   .grid(2, 4)
				   .heading(p.length > 0 ? Core.Utilities.FieldRules.fullName(key) + owesFlag(parts[parts.length - 1]) : "")
				   .back(show(STUDENT_DIRECTORY_VIEW));
		});

	}

	/** The kiosk after a student logs in: check in or out. */
	public static Page welcome () {

		return page(p -> {
			Spec spec = menu("Welcome!",
				   p.length == 0 ? button("Check In/Out", ButtonStyle.SUCCESS, Icons.CHECK, run(() -> { })) : checkInOrOut(p[0]),
				   p.length == 0 ? button("Reservations", ButtonStyle.MENU, run(() -> { })) : button("Reservations", ButtonStyle.MENU, load(RESERVATIONS_VIEW, p[0], "0")),
				   p.length == 0 ? button("Inbox", ButtonStyle.MENU, run(() -> { })) : inboxButton(p[0]),
				   button("Schedule", ButtonStyle.MENU, Icons.CALENDAR, p.length == 0 ? run(() -> { }) : load(STUDENT_SCHEDULE_VIEW, p[0])),
				   button("Past Auditions", ButtonStyle.MENU, p.length == 0 ? run(() -> { }) : load(PAST_AUDITIONS_VIEW, p[0], "0")))
				   .grid(2, 3)
				   .left(button("Log Out", ButtonStyle.NAVIGATION, Icons.LOG_OUT, load(ATTENDANCE_VIEW)));
			if ( p.length == 0 ) return spec;
			String first = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getFieldValue(p[0], Core.Utilities.DataConstants.FIRST_NAME);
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

	/** Slots in the directory's filters array that hold sort choices, and their button names. */
	private static final int[] SORTS = { 2, 3, 7, 5 };
	private static final String[] SORT_NAMES = { "First Name", "Last Name", "Age", "Date Joined" };

	/** Every student as a button, 15 to a page, with Filter… and the sort choices on top. Params: page, then the filters. */
	public static Page studentDirectory () {

		return page(p -> {

			String[] filters = p.length > 1 ? java.util.Arrays.copyOfRange(p, 1, p.length) : new String[Globals.filters.length];
			String[] students = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getRows(filters);
			int lastPage = Math.max(0, (students.length - 1) / 15);
			int page = Math.min(p.length > 0 ? Integer.parseInt(p[0]) : 0, lastPage);

			Item[] sorts = new Item[SORTS.length];
			for ( int i = 0; i < SORTS.length; i++ ) {
				int slot = SORTS[i];
				sorts[i] = button(SORT_NAMES[i], filters[slot] == null ? ButtonStyle.CONFIRM : ButtonStyle.FEATURED, run(() -> {
					for ( int other : SORTS ) if ( other != slot ) filters[other] = null;
					filters[slot] = "Yes".equals(filters[slot]) ? null : "Yes";
					Main.Router.showStudentDirectoryView(page, filters);
				}));
			}

			return menu("Student Directory")
				   .back(show(ADMIN_VIEW))
				   .grid(3, 5)
				   .toolbar(button("Filter\u2026", ButtonStyle.CONFIRM, Icons.FILTER, run(() -> FormDialogs.filters(filters))), "Sort By:", sorts)
				   .items(students, student -> button(Core.Utilities.FieldRules.fullName(student), ButtonStyle.MENU, load(INDIVIDUAL_STUDENT_VIEW, student)))
				   .paging(page, run(() -> Main.Router.showStudentDirectoryView(page - 1, filters)),
						  run(() -> Main.Router.showStudentDirectoryView(page + 1, filters)));

		});

	}

	/** "Inbox (2)" when there are unread messages; counted each time the welcome screen opens. */
	private static Item inboxButton ( String studentID ) {

		long unread = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.InboxRegistry.class).unreadCount(studentID);
		return button(unread == 0 ? "Inbox" : "Inbox (" + unread + ")", unread == 0 ? ButtonStyle.MENU : ButtonStyle.FEATURED,
			   load(INBOX_VIEW, studentID, "0"));

	}

	/** A student's messages, newest first, six to a page; unread ones are highlighted. Opening one marks it read. */
	public static Page inbox () {

		var inbox = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.InboxRegistry.class);

		return page(p -> {

			if ( p.length == 0 ) return menu("Inbox");
			String studentID = p[0];
			java.util.List<String> messages = inbox.forStudent(studentID);
			int page = Math.min(p.length > 1 ? Integer.parseInt(p[1]) : 0, Math.max(0, (messages.size() - 1) / 6));
			Runnable reopen = () -> Main.Router.showDynamicView(INBOX_VIEW, studentID, String.valueOf(page));

			return menu("Inbox")
				   .back(load(STUDENT_VIEW, studentID))
				   .grid(1, 6)
				   .toolbar(button("Mark All Read", ButtonStyle.CONFIRM, Icons.CHECK, run(() -> {
					   AppError.attempt(() -> inbox.markAllSeen(studentID));
					   reopen.run();
				   })), messages.isEmpty() ? "No messages yet." : null)
				   .items(messages.toArray(String[]::new), id -> {
					   String kind = inbox.getFieldValue(id, INBOX_KIND), text = inbox.getFieldValue(id, MESSAGE);
					   String date = String.valueOf(inbox.<Object>getFieldValue(id, DATE));
					   String preview = text.length() > 60 ? text.substring(0, 57) + "\u2026" : text;
					   boolean unread = !inbox.isSeen(id);
					   return button((unread ? "\u25CF " : "") + date + " \u00B7 " + kind + ": " + preview,
							  unread ? ButtonStyle.FEATURED : ButtonStyle.MENU, run(() -> {
								  AppError.attempt(() -> inbox.markSeen(id));
								  Core.ComposedObjects.Alert.message(Main.frame, Core.ComposedObjects.Alert.Kind.INFO, kind, text).show();
								  reopen.run();
							  }));
				   })
				   .paging(page, run(() -> Main.Router.showDynamicView(INBOX_VIEW, studentID, String.valueOf(page - 1))),
						  run(() -> Main.Router.showDynamicView(INBOX_VIEW, studentID, String.valueOf(page + 1))));

		});

	}

	/** The pending count is counted when the Admin menu is shown (it's a live page), never stored. */
	private static Item bookingRequests () {

		long pending = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class).pendingCount();
		return button(pending == 0 ? "Booking Requests" : "Booking Requests (" + pending + ")", pending == 0 ? ButtonStyle.MENU : ButtonStyle.FEATURED,
			   needs(PERM_BOOKINGS, load(BOOKINGS_VIEW)));

	}

	/** A student's booking requests, newest first; a row shows its details and lets them cancel when they still can. */
	public static Page reservations () {

		var bookings = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class);

		return page(p -> {

			if ( p.length == 0 ) return menu("Reservations");
			String studentID = p[0];
			java.util.List<String> mine = bookings.forStudent(studentID);
			int page = Math.min(p.length > 1 ? Integer.parseInt(p[1]) : 0, Math.max(0, (mine.size() - 1) / 6));
			Runnable reopen = () -> Main.Router.showDynamicView(RESERVATIONS_VIEW, studentID, String.valueOf(page));

			return menu("Reservations")
				   .back(load(STUDENT_VIEW, studentID))
				   .grid(1, 6)
				   .toolbar(button("Request a Studio\u2026", ButtonStyle.CONFIRM, Icons.PLUS, run(() -> FormDialogs.newBooking(studentID, reopen))),
						  mine.isEmpty() ? "No requests yet." : null)
				   .items(mine.toArray(String[]::new), id -> {
					   String status = bookings.status(id);
					   ButtonStyle style = switch ( status ) {
						   case APPROVED -> ButtonStyle.SUCCESS;
						   case PENDING -> ButtonStyle.CONFIRM;
						   default -> ButtonStyle.MENU;
					   };
					   return button(bookings.describe(id) + " \u00B7 " + status, style, run(() -> openBooking(bookings, id, reopen)));
				   })
				   .paging(page, run(() -> Main.Router.showDynamicView(RESERVATIONS_VIEW, studentID, String.valueOf(page - 1))),
						  run(() -> Main.Router.showDynamicView(RESERVATIONS_VIEW, studentID, String.valueOf(page + 1))));

		});

	}

	private static void openBooking ( Entities.TopLevelEntities.BookingsRegistry bookings, String id, Runnable reopen ) {

		String details = TabScreens.bookingDetails(bookings, id);
		if ( bookings.canStudentCancel(id) ) {
			Core.ComposedObjects.Alert.confirm(Main.frame, bookings.describe(id), details, "Cancel Booking", true, () -> {
				AppError.attempt(() -> bookings.cancelByStudent(id));
				reopen.run();
			}).show();
			return;
		}
		boolean tooLate = APPROVED.equals(bookings.status(id));
		Core.ComposedObjects.Alert.message(Main.frame, Core.ComposedObjects.Alert.Kind.INFO, bookings.describe(id),
			   details + (tooLate ? " It starts within 48 hours, so ask the front desk to cancel it." : "")).show();

	}

	/** " · owes $20.00" after a student's name when their computed balance is negative, else "". */
	private static String owesFlag ( String studentID ) {

		double balance = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class).balance(studentID);
		return balance < -0.005 ? " \u00B7 " + Entities.TopLevelEntities.TuitionEntriesRegistry.balanceText(balance) : "";

	}

	/**
	 * A student's tuition: the balance (in the title), plan and discount, and every entry newest first with the
	 * balance after it. A payment can be voided from its row; nothing can be edited or deleted.
	 */
	public static Page tuition () {

		var entries = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class);
		var students = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class);

		return page(p -> {

			if ( p.length == 0 ) return menu("Tuition");
			String key = p[0], studentID = key.split(" ")[key.split(" ").length - 1];
			java.util.List<String> ordered = entries.forStudent(studentID);
			java.util.Map<String, Double> after = new java.util.HashMap<>();
			double running = 0;
			for ( String id : ordered ) after.put(id, running += entries.amount(id));
			java.util.List<String> newestFirst = new java.util.ArrayList<>(ordered);
			java.util.Collections.reverse(newestFirst);
			int shown = Math.min(p.length > 1 ? Integer.parseInt(p[1]) : 0, Math.max(0, (newestFirst.size() - 1) / 6));
			Runnable reopen = () -> Main.Router.showDynamicView(TUITION_VIEW, key, String.valueOf(shown));

			String plan, discount;
			try {
				var student = students.getStudent(studentID);
				Object planValue = student.getFieldValue(TUITION_PLAN);
				plan = planValue == null || "-1".equals(String.valueOf(planValue)) ? "No plan" : String.valueOf(planValue);
				discount = student.discount() == 0 ? "no discount" : (student.discount() == Math.rint(student.discount()) ? String.valueOf((long) student.discount()) : String.valueOf(student.discount())) + "% off";
			} catch ( Exception e ) {
				AppError.report(e);
				plan = discount = "";
			}

			return menu(Core.Utilities.FieldRules.fullName(key) + ": " + Entities.TopLevelEntities.TuitionEntriesRegistry.balanceText(running))
				   .back(load(INDIVIDUAL_STUDENT_VIEW, key))
				   .grid(1, 6)
				   .toolbar(null, null,
						  button("Record Payment\u2026", ButtonStyle.SUCCESS, Icons.PLUS, run(() -> FormDialogs.recordPayment(studentID, reopen))),
						  button("Adjust Balance\u2026", ButtonStyle.CONFIRM, run(() -> FormDialogs.adjustBalance(studentID, reopen))),
						  button(plan + ", " + discount + "\u2026", ButtonStyle.CONFIRM, run(() -> AppError.attempt(() -> FormDialogs.planAndDiscount(studentID, reopen)))),
						  button("Suggestion\u2026", ButtonStyle.CONFIRM, run(() -> AppError.attempt(() -> FormDialogs.suggestion(studentID)))),
						  button("Statement\u2026", ButtonStyle.CONFIRM, run(() -> Printing.printFor("statements", "student", students.getDisplay(studentID) + " \u00B7 " + studentID))))
				   .items(newestFirst.toArray(String[]::new), id -> entryButton(entries, id, after.get(id), reopen))
				   .paging(shown, run(() -> Main.Router.showDynamicView(TUITION_VIEW, key, String.valueOf(shown - 1))),
						  run(() -> Main.Router.showDynamicView(TUITION_VIEW, key, String.valueOf(shown + 1))));

		});

	}

	private static Item entryButton ( Entities.TopLevelEntities.TuitionEntriesRegistry entries, String id, double balanceAfter, Runnable reopen ) {

		String kind = entries.kind(id), method = entries.getFieldValue(id, METHOD), note = entries.getFieldValue(id, NOTES);
		double amount = entries.amount(id);
		boolean voided = PAYMENT.equals(kind) && entries.voidOf(id) != null;
		String text = entries.date(id).format(DateFormat) + " \u00B7 " + kind + (method == null ? "" : " (" + method.toLowerCase() + ")")
			   + (CLASS_CHARGE.equals(kind) && note != null ? ": " + note : "") + " \u00B7 " + (amount > 0 ? "+" : "\u2212")
			   + Entities.TopLevelEntities.TuitionEntriesRegistry.money(Math.abs(amount)) + (voided ? " (voided)" : "")
			   + " \u2192 " + Entities.TopLevelEntities.TuitionEntriesRegistry.balanceText(balanceAfter);
		String details = kind + " of " + Entities.TopLevelEntities.TuitionEntriesRegistry.money(Math.abs(amount)) + " on " + entries.date(id).format(DateFormat)
			   + ", entered by " + entries.getFieldValue(id, DECIDED_BY) + "." + (note == null ? "" : " " + note + ".");

		if ( PAYMENT.equals(kind) && !voided )
			return button(text, ButtonStyle.SUCCESS, run(() -> Core.ComposedObjects.Alert.confirm(Main.frame, "Void this payment?",
				   details + " Voiding adds a reversing entry; the payment stays in the history.", "Void\u2026", true,
				   () -> FormDialogs.voidPayment(id, reopen)).show()));
		return button(text, voided ? ButtonStyle.NEUTRAL : ButtonStyle.MENU,
			   run(() -> Core.ComposedObjects.Alert.message(Main.frame, Core.ComposedObjects.Alert.Kind.INFO, kind, details).show()));

	}

	/** The kiosk's Past Auditions: only this student's published results, newest first. */
	public static Page pastAuditions () {

		var auditions = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class);
		var scores = Core.Databases.EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class);

		return page(p -> {

			if ( p.length == 0 ) return menu("Past Auditions");
			String studentID = p[0];
			java.util.List<String> mine = scores.forStudent(studentID).stream()
				   .filter(row -> auditions.isPublished(scores.getFieldValue(row, AUDITION)))
				   .sorted(java.util.Comparator.comparing((String row) -> auditions.date(scores.getFieldValue(row, AUDITION))).reversed()).toList();
			int page = Math.min(p.length > 1 ? Integer.parseInt(p[1]) : 0, Math.max(0, (mine.size() - 1) / 6));

			return menu("Past Auditions")
				   .back(load(STUDENT_VIEW, studentID))
				   .grid(1, 6)
				   .toolbar(null, mine.isEmpty() ? "No published results yet." : null)
				   .items(mine.toArray(String[]::new), row -> {
					   String audition = scores.getFieldValue(row, AUDITION);
					   return button(auditions.label(audition) + " \u00B7 " + TabScreens.trim(scores.total(row)) + " / " + auditions.maxTotal(audition),
							  ButtonStyle.MENU, run(() -> SplitScreens.showResult(row, false)));
				   })
				   .paging(page, run(() -> Main.Router.showDynamicView(PAST_AUDITIONS_VIEW, studentID, String.valueOf(page - 1))),
						  run(() -> Main.Router.showDynamicView(PAST_AUDITIONS_VIEW, studentID, String.valueOf(page + 1))));

		});

	}


}
