package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

public class Dialog {

	public static final int DEFAULT_WIDTH = 800;
	public static final int DEFAULT_HEIGHT = 533;

	protected final JDialog dialog;

	private Timer timer;

	public Dialog ( UIComponent<?> parent, String title, UIComponent<?> content ) {

		this(findWindow(parent), title, content, DEFAULT_WIDTH, DEFAULT_HEIGHT);

	}

	public Dialog ( UIComponent<?> parent, String title, UIComponent<?> content, int width, int height ) {

		this(findWindow(parent), title, content, width, height);

	}

	public Dialog ( Window owner, String title, UIComponent<?> content, int width, int height ) {

		this.dialog = new JDialog(owner, title, java.awt.Dialog.ModalityType.APPLICATION_MODAL);

		stylize();

		if ( content instanceof View view && view.getFill() == null ) {

			view.setGradient(Theme::backgroundTop, Theme::backgroundBottom);
			view.setCornerRadius(Theme.PANEL_ARC);

		}

		content.getComponent().setPreferredSize(new Dimension(width, height));

		this.dialog.setContentPane(content.getComponent());
		this.dialog.pack();

		// rounded by its shape, not by see-through corners: a see-through window is redrawn whole on every
		// change, which made scrolling lists flicker
		int arc = (content instanceof View view) ? view.getCornerRadius() : Theme.PANEL_ARC;
		this.dialog.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized ( ComponentEvent e ) {

				dialog.setShape(new RoundRectangle2D.Double(0, 0, dialog.getWidth(), dialog.getHeight(), arc, arc));

			}
		});
		this.dialog.setShape(new RoundRectangle2D.Double(0, 0, dialog.getWidth(), dialog.getHeight(), arc, arc));
		this.dialog.setLocationRelativeTo(owner);

		this.dialog.getRootPane().registerKeyboardAction(e -> close(),
			   KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

		this.dialog.getRootPane().registerKeyboardAction(e -> close(),
			   KeyStroke.getKeyStroke(KeyEvent.VK_PERIOD, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),
			   JComponent.WHEN_IN_FOCUSED_WINDOW);

	}

	public static Window findWindow ( UIComponent<?> parent ) {

		if ( parent != null ) {

			Window window = SwingUtilities.getWindowAncestor(parent.getComponent());

			if ( window != null ) return window;

		}

		return KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();

	}

	public void stylize () {

		dialog.setUndecorated(true);
		dialog.setResizable(false);
		dialog.setBackground(Theme.background());

	}

	public JDialog getDialog () {

		return dialog;

	}

	public void show () {

		dialog.setVisible(true);

	}

	public void close () {

		if ( timer != null ) timer.stop();

		dialog.dispose();

	}

	public void closeAfter ( int milliseconds ) {

		timer = new Timer(milliseconds, e -> close());

		timer.setRepeats(false);
		timer.start();

	}

	public void setDispose () {

		closeAfter(1500);

	}

	public void closeOnClick () {

		MouseAdapter clickOut = new MouseAdapter() {
			@Override
			public void mousePressed ( MouseEvent e ) {

				close();

			}
		};

		dialog.getContentPane().addMouseListener(clickOut);

	}

}
