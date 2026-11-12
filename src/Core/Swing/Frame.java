package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;

public class Frame extends JFrame {

	private View currentView;

	public Frame () {

		this.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

		this.getContentPane().setPreferredSize(new Dimension(Theme.SCREEN_WIDTH, Theme.SCREEN_HEIGHT));
		this.getContentPane().setBackground(Theme.BACKGROUND);

		this.pack();

		this.setLocationRelativeTo(null);

	}

	public View getCurrentView () {

		return currentView;

	}

	public void changeFrameSize ( int width, int height ) {

		this.getContentPane().setPreferredSize(new Dimension(width, height));

		this.pack();

	}

	public void changeView ( View newView ) {

		this.currentView = newView;

		this.setContentPane(newView.getComponent());

		this.revalidate();
		this.repaint();

	}

}
