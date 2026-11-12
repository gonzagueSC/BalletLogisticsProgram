package Core.Playground;

import Core.ComposedObjects.*;
import Core.Swing.*;
import Core.Swing.Button;
import Core.Swing.Checkbox;
import Core.Swing.Frame;
import Core.Swing.Label;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

public class ComponentPlayground {

	private static final Map<String, Function<View, View>> PAGES = new LinkedHashMap<>();

	static {

		PAGES.put("Components", ComponentPlayground::componentsPage);
		PAGES.put("Form", ComponentPlayground::formPage);
		PAGES.put("Dialogs", ComponentPlayground::dialogsPage);
		PAGES.put("Scrolling", ComponentPlayground::scrollPage);
		PAGES.put("Menu Screen", ComponentPlayground::menuScreenPage);
		PAGES.put("Manager", ComponentPlayground::managerPage);

	}

	public static void main ( String[] args ) {

		SwingUtilities.invokeLater(() -> {

			try {

				Frame frame = new Frame();

				frame.setTitle("Component Playground");
				frame.changeView(buildRoot());
				frame.setVisible(true);

			} catch ( AppWarning e ) {

				e.printStackTrace();

			}

		});

	}

	public static void addPage ( String name, Function<View, View> page ) {

		PAGES.put(name, page);

	}

	public static Map<String, Function<View, View>> getPages () {

		return PAGES;

	}

	public static View buildRoot () throws AppWarning {

		View root = new View(null, new int[]{ 1 }, new int[]{ 1, 8 });

		root.setGradient(Theme.BACKGROUND_TOP, Theme.BACKGROUND_BOTTOM);
		root.setPadding(1, 1);

		int[] tabWeights = new int[PAGES.size() + 1];
		java.util.Arrays.fill(tabWeights, 1);
		tabWeights[PAGES.size()] = 2;

		View tabs = new View(root, tabWeights, new int[]{ 1 });
		tabs.setPadding(1, 1);

		int index = 1;

		for ( Map.Entry<String, Function<View, View>> page : PAGES.entrySet() ) {

			Button tab = new Button(tabs, page.getKey(), ButtonStyle.MENU);

			tab.onClick(() -> showPage(root, page.getValue()));

			tabs.add(tab, index++, 1);

		}

		Theme.Look[] looks = Theme.Look.values();

		DropdownMenu lookPicker = new DropdownMenu(tabs, java.util.Arrays.stream(looks)
			   .map(look -> look.displayName).toArray(String[]::new));

		lookPicker.setSelected(Theme.getLook().displayName);
		lookPicker.onChange(() -> {

			for ( Theme.Look look : looks ) {

				if ( look.displayName.equals(lookPicker.getSelected()) ) Theme.setLook(look);

			}

		});

		tabs.add(lookPicker, index, 1);

		root.add(tabs, 1, 1);

		showPage(root, PAGES.values().iterator().next());

		return root;

	}

	private static void showPage ( View root, Function<View, View> page ) {

		try {

			root.add(page.apply(root), 1, 2);

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

	}

	public static View componentsPage ( View parent ) {

		View page = new View(parent, new int[]{ 1, 1, 1 }, new int[]{ 1, 1, 1, 1, 1 });

		try {

			page.add(new Label(page, "Every base component", TextRole.TITLE), 1, 1, 3, 1);

			Button confirm = new Button(page, "Confirm", ButtonStyle.CONFIRM);
			confirm.setIcon(Icons.CHECK);
			page.add(confirm, 1, 2);

			Button danger = new Button(page, "Delete", ButtonStyle.DANGER);
			danger.setIcon(Icons.TRASH);
			page.add(danger, 2, 2);

			Button disabled = new Button(page, "Disabled", ButtonStyle.ADD);
			disabled.setEnabled(false);
			page.add(disabled, 3, 2);

			TextField name = new TextField(page);
			name.setPlaceholder("Full name");
			page.add(name, 1, 3);

			TextField invalid = new TextField(page);
			invalid.setText("Not a number");
			invalid.setError(true);
			page.add(invalid, 2, 3);

			PasswordBox password = new PasswordBox(page);
			password.setPlaceholder("Password");
			page.add(password, 3, 3);

			page.add(new DropdownMenu(page, new String[]{ "Level 1", "Level 2", "Level 3" }), 1, 4);

			Toggle toggle = new Toggle(page);
			toggle.setOn(true);
			page.add(toggle, 2, 4);

			page.add(new Checkbox(page, "Money Owed"), 3, 4);

			View icons = new View(page, new int[]{ 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, new int[]{ 1 });
			icons.setPadding(0, 1);

			int column = 1;

			for ( Icons icon : Icons.values() ) {

				Button iconButton = new Button(icons, "", ButtonStyle.ADD);
				iconButton.setIconOnly(icon);

				icons.add(iconButton, column++, 1);

			}

			page.add(icons, 1, 5, 3, 1);

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

		return page;

	}

	public static View formPage ( View parent ) {

		try {

			Form form = new Form(parent, "Sample Student Form", new EntityField[]{ FIRST_NAME, LAST_NAME, LEVEL,
				   EMAIL, DATE_OF_BIRTH, IS_ACTIVE, BALANCE, PHONE_NUMBER });

			form.setOptions(LEVEL, new String[]{ "Level 1", "Level 2" });
			form.addCancelButton("Clear", form::clearValues);
			form.onSubmit(values -> Prompt.success(form, "Valid: " + values.size() + " fields"));

			return form;

		} catch ( AppWarning e ) {

			e.printStackTrace();

			return new View(parent, new int[]{ 1 }, new int[]{ 1 });

		}

	}

	public static View dialogsPage ( View parent ) {

		View page = new View(parent, new int[]{ 1, 1 }, new int[]{ 1, 1, 1 });

		try {

			Button error = new Button(page, "Error Prompt", ButtonStyle.DANGER);
			error.onClick(() -> Prompt.error(page, "Something went wrong"));
			page.add(error, 1, 1);

			Button success = new Button(page, "Success Prompt", ButtonStyle.SUCCESS);
			success.onClick(() -> Prompt.success(page, "Saved!"));
			page.add(success, 2, 1);

			Button info = new Button(page, "Info Prompt (click to close)", ButtonStyle.MENU);
			info.onClick(() -> Prompt.info(page, "Hours: 42"));
			page.add(info, 1, 2);

			Button warning = new Button(page, "Warning Prompt", ButtonStyle.CONFIRM);
			warning.onClick(() -> Prompt.warning(page, "Careful"));
			page.add(warning, 2, 2);

			Button filter = new Button(page, "Filter Dialog", ButtonStyle.FEATURED);

			filter.onClick(() -> {

				try {

					new Filter(page, "Filters", new EntityField[]{ FIRST_NAME, LAST_NAME, GENDER, LEVEL },
						   values -> Prompt.info(page, "Applied " + values.size() + " filters")).show();

				} catch ( AppWarning e ) {

					e.printStackTrace();

				}

			});

			page.add(filter, 1, 3, 2, 1);

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

		return page;

	}

	public static View scrollPage ( View parent ) {

		View page = new View(parent, new int[]{ 1 }, new int[]{ 1 });

		try {

			ScrollPanel scroll = new ScrollPanel(page);
			scroll.setCard(true);

			int rows = 20;
			int rowHeight = 70;

			int[] weights = new int[rows];
			java.util.Arrays.fill(weights, 1);

			View list = new View(scroll, new int[]{ 1 }, weights);
			list.setFixedPadding(10, 10);

			for ( int i = 1; i <= rows; i++ ) {

				Button row = new Button(list, "Row " + i, ButtonStyle.ADD);
				row.setAlignment(SwingConstants.LEFT);
				list.add(row, 1, i);

			}

			scroll.setContent(list, rows * (rowHeight + 10) + 10);

			page.add(scroll, 1, 1);

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

		return page;

	}

	public static View menuScreenPage ( View parent ) {
		
		Screen screen = new Screen(parent, "Admin");
		
		screen.setLeftButton("Menu", ButtonStyle.NAVIGATION, () -> Prompt.info(screen, "Menu pressed"))
			   .setIcon(Icons.MENU);
		
		MenuGrid grid = new MenuGrid(screen, 2, 3);
		
		try {
			
			grid.addButton("Schedules", ButtonStyle.MENU, () -> { }).setIcon(Icons.CALENDAR);
			grid.addButton("Add Students", ButtonStyle.MENU, () -> { }).setIcon(Icons.PLUS);
			grid.addButton("Student Directory", ButtonStyle.MENU, () -> { }).setIcon(Icons.SEARCH);
			grid.addButton("Show Center", ButtonStyle.MENU, () -> { }).setIcon(Icons.USER);
			grid.addButton("System Settings", ButtonStyle.FEATURED, () -> { }).setIcon(Icons.FILTER);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		screen.setBody(grid);
		
		return screen;
		
	}
	
	public static View managerPage ( View parent ) {
		
		List<String> levels = new ArrayList<>(List.of("Level 1", "Level 2", "Level 3", "Pre-Professional", "Level 5"));
		
		RegistryManagerView manager = new RegistryManagerView(parent, "All Levels",
			   () -> levels.toArray(String[]::new));
		
		manager.setLeftButton("Back", ButtonStyle.NAVIGATION, () -> { }).setIcon(Icons.BACK);
		manager.setHint("Up means higher level");
		manager.setAddButton("ADD NEW LEVEL", () -> {
			
			levels.add("Level " + (levels.size() + 1));
			
			manager.refresh();
			
		}).setIcon(Icons.PLUS);
		
		manager.setMoveActions(item -> move(levels, item, -1), item -> move(levels, item, 1));
		manager.addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, levels::remove);
		
		manager.refresh();
		
		return manager;
		
	}
	
	private static void move ( List<String> items, String item, int direction ) {
		
		int index = items.indexOf(item);
		int target = index + direction;
		
		if ( index < 0 || target < 0 || target >= items.size() ) return;
		
		items.set(index, items.get(target));
		items.set(target, item);
		
	}
	
}
