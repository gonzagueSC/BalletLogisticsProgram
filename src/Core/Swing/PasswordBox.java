package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;

public class PasswordBox extends RatioComponent<JPasswordField> implements FieldInput {

	private String placeholder = "";

	private boolean error = false;

	public PasswordBox ( UIComponent<?> parent ) {

		super(parent);

		this.getComponent().addFocusListener(new FocusListener() {
			@Override
			public void focusGained ( FocusEvent e ) {

				component.repaint();

			}

			@Override
			public void focusLost ( FocusEvent e ) {

				component.repaint();

			}
		});

	}

	public char[] getPassword () {

		return this.getComponent().getPassword();

	}

	public void clear () {

		this.getComponent().setText("");

	}

	public void setPlaceholder ( String placeholder ) {

		this.placeholder = (placeholder == null) ? "" : placeholder;

		component.repaint();

	}

	public void onEnter ( Runnable action ) {

		component.addActionListener(e -> action.run());

	}

	@Override
	public void stylize () {

		component.setOpaque(false);
		applyTheme();
		component.setHorizontalAlignment(JTextField.CENTER);
		component.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 20));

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

		component.setFont(Theme.font(TextRole.INPUT, (int) Math.min(TextRole.INPUT.maxSize,
			   getInteriorBounds().height * TextRole.INPUT.heightRatio)));

	}

	@Override
	protected JPasswordField createCustomObject () {

		return new JPasswordField() {
			@Override
			public void paintComponent ( Graphics g ) {

				InputPainter.paintBackground(this, g, getInteriorBounds());

				super.paintComponent(g);

				buildComponent(g);

			}

			@Override
			public boolean contains ( int x, int y ) {

				return isWithinBounds(x, y);

			}
		};

	}

	@Override
	public void buildComponent ( Graphics g ) {

		InputPainter.paintPlaceholder(component, placeholder, g, component.getPassword().length == 0);

		if ( error ) InputPainter.paintErrorOutline(g, getInteriorBounds());

	}

	@Override
	public String getValue () {

		return new String(getPassword());

	}

	@Override
	public void setValue ( String value ) {

		component.setText((value == null) ? "" : value);

	}

	@Override
	public void setError ( boolean error ) {

		this.error = error;

		component.repaint();

	}

	@Override
	public void setEditable ( boolean editable ) {

		component.setEditable(editable);

		component.repaint();

	}

	@Override
	public UIComponent<?> asComponent () {

		return this;

	}

}
