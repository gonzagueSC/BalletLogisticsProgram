package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;

public class Toggle extends RatioComponent<JToggleButton> implements FieldInput {

	private boolean error = false;

	public Toggle ( UIComponent<?> parent ) {

		super(parent);

	}

	public Toggle ( UIComponent<?> parent, int RefX, int RefY, int RefWidth, int RefHeight ) {

		super(parent, RefX, RefY, RefWidth, RefHeight);

	}

	public boolean isOn () {

		return component.isSelected();

	}

	public void setOn ( boolean on ) {

		component.setSelected(on);

	}

	public void onChange ( Runnable action ) {

		component.addItemListener(e -> action.run());

	}

	@Override
	public void stylize () {

		component.setOpaque(false);
		component.setContentAreaFilled(false);
		component.setFocusPainted(false);
		component.setRequestFocusEnabled(false);
		component.setBorderPainted(false);
		component.setText("");

	}

	@Override
	protected JToggleButton createCustomObject () {

		JToggleButton toggle = new JToggleButton() {
			@Override
			public void paintComponent ( Graphics g ) {

				buildComponent(g);

			}

			@Override
			public boolean contains ( int x, int y ) {

				return getTrackBounds().contains(x, y);

			}
		};

		toggle.addItemListener(e -> toggle.repaint());

		return toggle;

	}

	private Rectangle getTrackBounds () {

		Rectangle interior = getInteriorBounds();

		int height = Math.min(interior.height, interior.width / 2);
		int width = height * 2;

		int x = interior.x + (interior.width - width) / 2;
		int y = interior.y + (interior.height - height) / 2;

		return new Rectangle(x, y, width, height);

	}

	@Override
	public void buildComponent ( Graphics g ) {

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		Rectangle track = getTrackBounds();

		Color trackColor = isOn() ? Theme.success() : Theme.secondary().darker();

		if ( !component.isEnabled() ) trackColor = trackColor.darker();

		g2.setColor(trackColor);
		g2.fillRoundRect(track.x, track.y, track.width, track.height, track.height, track.height);

		if ( error ) {

			g2.setColor(Theme.errorOutline());
			g2.setStroke(new BasicStroke(3f));
			g2.drawRoundRect(track.x + 1, track.y + 1, track.width - 3, track.height - 3, track.height, track.height);

		}

		int knobPadding = Math.max(2, track.height / 8);
		int knobSize = track.height - 2 * knobPadding;
		int knobX = isOn() ? track.x + track.width - knobPadding - knobSize : track.x + knobPadding;

		g2.setColor(Theme.surface());
		g2.fillOval(knobX, track.y + knobPadding, knobSize, knobSize);

		if ( component.isFocusOwner() ) Surface.paintFocusRing(g2, track);

		g2.dispose();

	}

	@Override
	public String getValue () {

		return String.valueOf(isOn());

	}

	@Override
	public void setValue ( String value ) {

		setOn(Boolean.parseBoolean(value));

	}

	@Override
	public void setError ( boolean error ) {

		this.error = error;

		component.repaint();

	}

	@Override
	public void setEditable ( boolean editable ) {

		component.setEnabled(editable);

		component.repaint();

	}

	@Override
	public UIComponent<?> asComponent () {

		return this;

	}

}
