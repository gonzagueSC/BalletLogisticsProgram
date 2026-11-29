package control;

import java.awt.Desktop;
import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

import javax.swing.Action;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.KeyStroke;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import javax.swing.text.DefaultEditorKit;

import Core.Utilities.SystemAppearance;
import control.ViewConstants;

public class AppMenuBar {

	private static final int MENU_KEY = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();

	public static JMenuBar build(Runnable openSettings) {

		JMenuBar bar = new JMenuBar();

		boolean systemAppMenu = SystemAppearance.isMac() && Desktop.isDesktopSupported()
				&& Desktop.getDesktop().isSupported(Desktop.Action.APP_PREFERENCES);

		Runnable about = () -> javax.swing.JOptionPane.showMessageDialog(null, Main.APP_NAME + "\n" + Main.versionText(),
				"About " + Main.APP_NAME, javax.swing.JOptionPane.INFORMATION_MESSAGE);

		if (systemAppMenu) {

			Desktop.getDesktop().setPreferencesHandler(e -> openSettings.run());
			if (Desktop.getDesktop().isSupported(Desktop.Action.APP_ABOUT)) Desktop.getDesktop().setAboutHandler(e -> about.run());

		} else {

			JMenu file = new JMenu("File");

			file.add(item("About " + Main.APP_NAME, 0, 0, about));

			file.add(item("Settings…", KeyEvent.VK_COMMA, 0, openSettings));
			file.addSeparator();
			file.add(item("Quit", KeyEvent.VK_Q, 0, () -> System.exit(0)));

			bar.add(file);

		}

		bar.add(editMenu());
		bar.add(goMenu());
		bar.add(windowMenu());

		return bar;

	}

	private static JMenu editMenu() {

		JMenu edit = new JMenu("Edit");

		edit.add(textItem(new DefaultEditorKit.CutAction(), "Cut", KeyEvent.VK_X));
		edit.add(textItem(new DefaultEditorKit.CopyAction(), "Copy", KeyEvent.VK_C));
		edit.add(textItem(new DefaultEditorKit.PasteAction(), "Paste", KeyEvent.VK_V));
		edit.addSeparator();
		edit.add(item("Select All", KeyEvent.VK_A, 0, () -> {

			if (java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
					.getFocusOwner() instanceof javax.swing.text.JTextComponent text) {

				text.selectAll();

			}

		}));

		return edit;

	}

	private static JMenu goMenu() {

		JMenu go = new JMenu("Go");

		JMenuItem back = item("Back", KeyEvent.VK_OPEN_BRACKET, 0, () -> {

			Runnable action = Main.Router.currentBackAction();

			if (action != null) action.run();

		});

		go.add(back);
		go.add(item("Home", KeyEvent.VK_H, InputEvent.SHIFT_DOWN_MASK,
				() -> Main.Router.showView(ViewConstants.MAIN_MENU)));

		go.addMenuListener(new MenuListener() {

			@Override
			public void menuSelected(MenuEvent e) {

				back.setEnabled(Main.Router.currentBackAction() != null);

			}

			@Override
			public void menuDeselected(MenuEvent e) { }

			@Override
			public void menuCanceled(MenuEvent e) { }

		});

		return go;

	}

	private static JMenu windowMenu() {

		JMenu window = new JMenu("Window");

		window.add(item("Minimize", KeyEvent.VK_M, 0, () -> Main.frame.setExtendedState(Frame.ICONIFIED)));
		window.add(item("Zoom", 0, 0, () -> Main.frame.setExtendedState(
				Main.frame.getExtendedState() == Frame.MAXIMIZED_BOTH ? Frame.NORMAL : Frame.MAXIMIZED_BOTH)));

		return window;

	}

	private static JMenuItem item(String title, int key, int extraModifiers, Runnable action) {

		JMenuItem item = new JMenuItem(title);

		if (key != 0) item.setAccelerator(KeyStroke.getKeyStroke(key, MENU_KEY | extraModifiers));

		item.addActionListener(e -> action.run());

		return item;

	}

	private static JMenuItem textItem(Action action, String title, int key) {

		JMenuItem item = new JMenuItem(action);

		item.setText(title);
		item.setAccelerator(KeyStroke.getKeyStroke(key, MENU_KEY));

		return item;

	}

}
