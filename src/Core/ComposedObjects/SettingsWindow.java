package Core.ComposedObjects;

import Core.Swing.UIComponent;
import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;

public class SettingsWindow {

	public static final int WIDTH = 640;
	public static final int HEIGHT = 440;

	private final JDialog window;

	/** footer is a small line at the bottom, such as the app's version. */
	public SettingsWindow ( Window owner, String appName, UIComponent<?> content, String footer ) {

		window = new JDialog(owner, appName + " Settings", Dialog.ModalityType.MODELESS);

		window.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
		window.setResizable(false);

		JComponent body = content.getComponent();
		body.setPreferredSize(new Dimension(WIDTH, HEIGHT));

		JPanel background = new JPanel(new BorderLayout()) {
			@Override
			protected void paintComponent ( Graphics g ) {

				Graphics2D g2 = (Graphics2D) g.create();

				g2.setPaint(new GradientPaint(0, 0, Theme.backgroundTop(), 0, getHeight(), Theme.backgroundBottom()));
				g2.fillRect(0, 0, getWidth(), getHeight());

				g2.dispose();

			}
		};

		background.add(body, BorderLayout.CENTER);
		JLabel version = new JLabel(footer, SwingConstants.CENTER);
		version.setForeground(Theme.onBackground());
		version.setFont(Theme.font(Theme.TextRole.BODY, 13));
		version.setBorder(BorderFactory.createEmptyBorder(0, 0, 10, 0));
		background.add(version, BorderLayout.SOUTH);

		window.setContentPane(background);
		window.pack();
		window.setLocationRelativeTo(owner);

		int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();

		for ( KeyStroke close : new KeyStroke[]{ KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
			   KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey) } ) {

			window.getRootPane().registerKeyboardAction(e -> window.setVisible(false), close,
				   JComponent.WHEN_IN_FOCUSED_WINDOW);

		}

	}

	public void show () {

		window.setVisible(true);
		window.toFront();

	}

}
