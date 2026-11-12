package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;

public class TextField extends RatioComponent<JTextField> implements FieldInput {

	private String placeholder = "";

	private boolean error = false;

	public TextField ( UIComponent<?> parent ) {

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
	protected JTextField createCustomObject () {

		return new JTextField() {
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

		InputPainter.paintPlaceholder(component, placeholder, g, component.getText().isEmpty());

		if ( error ) InputPainter.paintErrorOutline(g, getInteriorBounds());

	}

	public void setPlaceholder ( String placeholder ) {

		this.placeholder = (placeholder == null) ? "" : placeholder;

		component.repaint();

	}

	public void setText ( String text ) {

		this.getComponent().setText((text == null) ? "" : text);

	}

	public String getText () {

		return this.getComponent().getText();

	}

	public void setAlignment ( int alignment ) {

		component.setHorizontalAlignment(alignment);

	}

	public void onEnter ( Runnable action ) {

		component.addActionListener(e -> action.run());

	}

	@Override
	public String getValue () {

		return getText();

	}

	@Override
	public void setValue ( String value ) {

		setText(value);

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
