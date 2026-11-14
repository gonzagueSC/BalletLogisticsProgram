package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;

public class Checkbox extends RatioComponent<JCheckBox> implements FieldInput {

	private boolean error = false;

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
		component.setRequestFocusEnabled(false);
		component.setBorderPainted(false);
		applyTheme();
		component.setHorizontalAlignment(SwingConstants.CENTER);
		component.setVerticalAlignment(SwingConstants.CENTER);
		component.setIcon(new CheckIcon(component, false));
		component.setSelectedIcon(new CheckIcon(component, true));
		component.setIconTextGap(14);

	}

	@Override
	protected void applyTheme () {

		component.setForeground(error ? Theme.errorText() : Theme.onBackground());
		component.putClientProperty("error", error);

	}

	@Override
	protected void onResize () {

		super.onResize();

		Rectangle interior = getInteriorBounds();

		if ( interior.height <= 0 ) return;

		int size = Math.min(TextRole.INPUT.maxSize, (int) (interior.height * TextRole.INPUT.heightRatio));

		while ( size > Theme.MIN_FONT_SIZE ) {

			FontMetrics metrics = component.getFontMetrics(Theme.font(TextRole.INPUT, size));

			int iconWidth = (int) (size * 1.2);

			if ( iconWidth + component.getIconTextGap() + metrics.stringWidth(component.getText()) <= interior.width ) break;

			size--;

		}

		component.setFont(Theme.font(TextRole.INPUT, size));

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

		this.error = error;

		applyTheme();

	}

	@Override
	public void setEditable ( boolean editable ) {

		component.setEnabled(editable);

	}

	@Override
	public UIComponent<?> asComponent () {

		return this;

	}

	private record CheckIcon( JCheckBox box, boolean checked ) implements Icon {

		@Override
		public int getIconWidth () {

			return (int) (box.getFont().getSize() * 1.2);

		}

		@Override
		public int getIconHeight () {

			return getIconWidth();

		}

		@Override
		public void paintIcon ( Component c, Graphics g, int x, int y ) {

			Graphics2D g2 = (Graphics2D) g.create();

			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

			int size = getIconWidth();
			int arc = (int) (size * 0.8);

			g2.setColor(checked ? Theme.primary() : Theme.surface());
			g2.fillRoundRect(x, y, size, size, arc, arc);

			boolean focused = box.isFocusOwner();
			boolean error = Boolean.TRUE.equals(box.getClientProperty("error"));

			g2.setColor(error ? Theme.errorOutline() : focused ? Theme.focusRing() : Theme.INPUT_OUTLINE);
			g2.setStroke(new BasicStroke(error || focused ? 3f : 1.5f));
			g2.drawRoundRect(x, y, size - 1, size - 1, arc, arc);

			if ( checked ) {

				g2.setColor(Theme.readableOn(Theme.primary()));
				g2.setStroke(new BasicStroke(Math.max(2f, size / 8f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g2.drawPolyline(new int[]{ x + size / 4, x + size * 5 / 12, x + size * 3 / 4 },
					   new int[]{ y + size / 2, y + size * 2 / 3, y + size / 3 }, 3);

			}

			g2.dispose();

		}

	}

}
