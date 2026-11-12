package Core.Swing;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;

import static util.SwingConstants.TransparentBackground;

public class Dialog {
	
	protected final JDialog dialog;
	
	Timer timer;
	
	public Dialog(UIComponent<?> parent, String title, UIComponent<?> content) {
		
		Window parentWindow = SwingUtilities.getWindowAncestor(parent.getComponent());
		
		this.dialog = new JDialog(parentWindow, title, java.awt.Dialog.ModalityType.APPLICATION_MODAL);
		
		this.dialog.setContentPane((Container) content.getComponent());
		this.dialog.pack();
		this.dialog.setLocationRelativeTo(parentWindow);
		
		stylize();
	
	}

	public void stylize () {
		
		dialog.setUndecorated(true);
		dialog.setBackground(TransparentBackground);
		dialog.getRootPane().setBackground(TransparentBackground);
	
	}
	
	public void show() {
		
		dialog.setVisible(true);
		
	}
	
	public void setDispose () {
		
		ActionListener removePrompt = new ActionListener() {
			@Override
			public void actionPerformed( ActionEvent e) {
				
				dialog.dispose();
				
			}
		};
		
		timer = new Timer(1500, removePrompt);
		
		timer.setRepeats(false);
		timer.start();
	
	}

}
