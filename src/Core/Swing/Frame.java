package Core.Swing;

import Core.Utilities.AppWarning;
import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;

public class Frame extends JFrame {
	
	View currentView;

	public Frame() {
		
		Insets insets = this.getInsets();
		
		this.setSize(Theme.SCREEN_WIDTH + insets.left + insets.right, Theme.SCREEN_HEIGHT + insets.top + insets.bottom);
		this.setLocationRelativeTo(null);
		this.setResizable(false);
	
	}
	
	public View getCurrentView() {
		
		return currentView;
		
	}
	
	public void changeFrameSize(int width, int height) throws AppWarning {
	
		this.setSize(width, height);
		this.getCurrentView().setSize(width, height);
		this.getCurrentView().Update();
	
	}
	
	public void changeView (View newView) {
	
		this.removeAll();
		
		this.currentView = newView;
		this.add(newView.getComponent());
		
	}

}
