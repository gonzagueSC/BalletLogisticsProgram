package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;

public class Label extends RatioComponent<JLabel> {

	private TextRole textRole = TextRole.LABEL;

	private java.util.function.Supplier<Color> customColor;

	public Label ( UIComponent<?> parent ) {

		super(parent);

	}

	public Label ( UIComponent<?> parent, String text, TextRole textRole ) {

		this(parent);

		this.textRole = textRole;

		setText(text);

	}

	public Label ( UIComponent<?> parent, int width, int height ) {

		super(parent, width, height);

	}

	public Label ( UIComponent<?> parent, int RefX, int RefY, int RefWidth, int RefHeight ) {

		super(parent, RefX, RefY, RefWidth, RefHeight);

	}

	public void setText ( String text ) {

		getComponent().setText(text);

		fitText();

	}

	public String getText () {

		return getComponent().getText();

	}

	public void setTextRole ( TextRole textRole ) {

		this.textRole = textRole;

		fitText();

	}

	public void setColor ( Color color ) {

		setColor((color == null) ? null : () -> color);

	}

	public void setColor ( java.util.function.Supplier<Color> color ) {

		customColor = color;

		applyTheme();

	}

	public void setIcon ( Icons icon ) {

		setIcon(icon, null);

	}

	public void setIcon ( Icons icon, java.util.function.Supplier<Color> color ) {

		component.setIcon((icon == null) ? null : icon.sizedTo(component, color));
		component.setIconTextGap(8);

		fitText();

	}

	@Override
	protected void applyTheme () {

		component.setForeground(customColor != null ? customColor.get() : Theme.onBackground());

	}

	public void setAlignment ( int alignment ) {

		component.setHorizontalAlignment(alignment);

	}

	@Override
	public void stylize () {

		component.setOpaque(false);
		applyTheme();
		component.setHorizontalAlignment(SwingConstants.CENTER);
		component.setVerticalAlignment(SwingConstants.CENTER);

	}

	@Override
	protected void onResize () {

		super.onResize();

		fitText();

	}

	private void fitText () {

		Rectangle interior = getInteriorBounds();

		if ( interior.width <= 0 || interior.height <= 0 ) return;

		int iconSpace = (component.getIcon() == null) ? 0 : (int) (interior.height * 0.6) + component.getIconTextGap();

		component.setFont(Theme.fitFont(component, (textRole == null) ? TextRole.LABEL : textRole,
			   component.getText(), interior.width - iconSpace, interior.height));

	}

	@Override
	protected JLabel createCustomObject () {

		return new JLabel() {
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

}
