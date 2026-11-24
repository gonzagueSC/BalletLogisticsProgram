package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;

/** A multi-line text box styled like TextField; Enter does not add new lines. */
public class TextArea extends RatioComponent<JTextArea> {
	
	public TextArea ( UIComponent<?> parent ) {
		
		super(parent);
		component.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "none");
		
	}
	
	@Override
	public void stylize () {
		
		component.setOpaque(false);
		component.setLineWrap(true);
		component.setWrapStyleWord(true);
		component.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
		applyTheme();
		
	}
	
	@Override
	protected void applyTheme () {
		
		component.setBackground(Theme.surface());
		component.setForeground(Theme.onSurface());
		component.setCaretColor(Theme.onSurface());
		
	}
	
	@Override
	protected void onResize () {
		
		super.onResize();
		component.setFont(Theme.font(TextRole.INPUT, TextRole.INPUT.maxSize * 2 / 3));
		
	}
	
	@Override
	protected JTextArea createCustomObject () {
		
		return new JTextArea() {
			@Override
			public void paintComponent ( Graphics g ) {
				Graphics2D g2 = (Graphics2D) g.create();
				Surface.paintInput(g2, getInteriorBounds(), getBackground(), hasFocus(), 48);
				g2.dispose();
				super.paintComponent(g);
				buildComponent(g);
			}
		};
		
	}
	
	@Override
	public void buildComponent ( Graphics g ) { }
	
	public void setText ( String text ) {
		
		component.setText((text == null) ? "" : text);
		
	}
	
	public String getText () {
		
		return component.getText();
		
	}
	
}
