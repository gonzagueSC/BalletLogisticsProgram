package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.ComposedObjects.Alert.Kind;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

public final class Toast {

	public static final int HEIGHT = 64;
	public static final int SIDE_PADDING = 110;
	public static final int TOP_OFFSET = 24;
	public static final int VISIBLE_MS = 2500;

	private Toast () { }

	public static void show ( Window owner, Kind kind, String text ) {

		JWindow window = new JWindow(owner);

		window.setFocusableWindowState(false);
		window.setBackground(Theme.TRANSPARENT);

		View content = new View(null, new int[]{ 1 }, new int[]{ 1 });

		content.setFill(Theme::surface);
		content.setCornerRadius(HEIGHT);
		content.setPadding(0, 0);

		Label message = new Label(content, text, TextRole.BODY);
		message.setColor(Theme::onSurface);
		message.setIcon(kind.icon, kind::iconColor);

		try {

			content.add(message, 1, 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		int width = new JLabel().getFontMetrics(Theme.font(TextRole.BODY, 20)).stringWidth(text) + SIDE_PADDING;

		content.getComponent().setPreferredSize(new Dimension(width, HEIGHT));

		window.setContentPane(content.getComponent());
		window.pack();

		boolean anchored = owner != null && owner.isShowing();

		Point origin = anchored ? owner.getLocationOnScreen() : new Point(0, 0);
		int ownerWidth = anchored ? owner.getWidth() : Toolkit.getDefaultToolkit().getScreenSize().width;
		int top = anchored ? owner.getInsets().top + TOP_OFFSET : TOP_OFFSET;

		window.setLocation(origin.x + (ownerWidth - width) / 2, origin.y + top);

		Timer timer = new Timer(VISIBLE_MS, e -> window.dispose());
		timer.setRepeats(false);

		content.getComponent().addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed ( MouseEvent e ) {

				timer.stop();
				window.dispose();

			}
		});

		window.setVisible(true);
		timer.start();

	}

}
