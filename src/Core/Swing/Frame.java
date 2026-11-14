package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;

public class Frame extends JFrame {

	private View currentView;

	public Frame () {

		this.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

		this.getContentPane().setPreferredSize(new Dimension(Theme.SCREEN_WIDTH, Theme.SCREEN_HEIGHT));
		this.getContentPane().setBackground(Theme.background());

		this.pack();

		Insets insets = this.getInsets();

		this.setMinimumSize(new Dimension(Theme.MIN_SCREEN_WIDTH + insets.left + insets.right,
			   Theme.MIN_SCREEN_HEIGHT + insets.top + insets.bottom));

		this.setLocationRelativeTo(null);

		this.getRootPane().putClientProperty("apple.awt.fullscreenable", true);

		this.addWindowListener(new java.awt.event.WindowAdapter() {
			@Override
			public void windowActivated ( java.awt.event.WindowEvent e ) {

				Theme.refreshSystemAppearance();

			}
		});

	}

	public View getCurrentView () {

		return currentView;

	}

	public void changeFrameSize ( int width, int height ) {

		this.getContentPane().setPreferredSize(new Dimension(width, height));

		this.pack();

	}

	public void setContent ( JComponent content ) {

		this.currentView = null;

		this.setContentPane(content);

		this.revalidate();
		this.repaint();

	}

	public void changeView ( View newView ) {

		this.currentView = newView;

		this.setContentPane(newView.getComponent());

		this.revalidate();
		this.repaint();

	}

}
