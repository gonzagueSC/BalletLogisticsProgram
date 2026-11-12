package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;

public class Checkbox extends RatioComponent<JCheckBox> implements FieldInput {

	public Checkbox ( UIComponent<?> parent ) {

		super(parent);

	}

	public Checkbox ( UIComponent<?> parent, String text ) {

		this(parent);

		setText(text);

	}

	public Checkbox ( UIComponent<?> parent, int RefX, int RefY, int RefWidth, int RefHeight ) {

		super(parent, RefX, RefY, RefWidth, RefHeight);

	}

	public void setText ( String text ) {

		this.getComponent().setText(text);

	}

	@Override
	public void stylize () {

		component.setOpaque(false);
		component.setContentAreaFilled(false);
		component.setFocusPainted(false);
		component.setBorderPainted(false);
		component.setForeground(Theme.TEXT);
		component.setHorizontalAlignment(SwingConstants.CENTER);
		component.setVerticalAlignment(SwingConstants.CENTER);

	}

	@Override
	protected void onResize () {

		super.onResize();

		Rectangle interior = getInteriorBounds();

		if ( interior.height > 0 ) component.setFont(Theme.fitFont(component, TextRole.BODY,
			   component.getText() + "    ", interior.width, interior.height));

	}

	@Override
	protected JCheckBox createCustomObject () {

		return new JCheckBox() {
			@Override
			public void paintComponent ( Graphics g ) {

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
	public void buildComponent ( Graphics g ) { }

	public String getText () {

		return this.getComponent().getText();

	}

	public boolean isSelected () {

		return this.getComponent().isSelected();

	}

	public void setSelected ( boolean selected ) {

		this.getComponent().setSelected(selected);

	}

	@Override
	public String getValue () {

		return String.valueOf(isSelected());

	}

	@Override
	public void setValue ( String value ) {

		setSelected(Boolean.parseBoolean(value));

	}

	@Override
	public void setError ( boolean error ) {

		component.setForeground(error ? Theme.DANGER : Theme.TEXT);

	}

	@Override
	public void setEditable ( boolean editable ) {

		component.setEnabled(editable);

	}

	@Override
	public UIComponent<?> asComponent () {

		return this;

	}

}
