package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import javax.swing.plaf.basic.BasicComboBoxUI;
import java.awt.*;

public class DropdownMenu extends RatioComponent<JComboBox<String>> implements FieldInput {

	private boolean error = false;

	public DropdownMenu ( UIComponent<?> parent ) {

		super(parent);

	}

	public DropdownMenu ( UIComponent<?> parent, String[] items ) {

		this(parent);

		setItems(items);

	}

	public DropdownMenu ( UIComponent<?> parent, int RefX, int RefY, int RefWidth, int RefHeight ) {

		super(parent, RefX, RefY, RefWidth, RefHeight);

	}

	public void addList ( String[] items ) {

		for ( String string : items ) {
			this.getComponent().addItem(string);
		}

	}

	public void setItems ( String[] items ) {

		this.getComponent().removeAllItems();

		addList(items);

	}

	public String getSelected () {

		Object selected = component.getSelectedItem();

		return (selected == null) ? "" : selected.toString();

	}

	public void setSelected ( String item ) {

		component.setSelectedItem(item);

	}

	public void onChange ( Runnable action ) {

		component.addActionListener(e -> action.run());

	}

	@Override
	public void stylize () {

		component.setOpaque(false);
		component.setEditable(false);
		component.setBackground(Theme.TEXT);
		component.setForeground(Theme.TEXT_DARK);
		component.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 0));
		component.setMaximumRowCount(30);

	}

	@Override
	protected void onResize () {

		super.onResize();

		component.setFont(Theme.font(TextRole.INPUT, (int) Math.min(TextRole.INPUT.maxSize,
			   getInteriorBounds().height * TextRole.INPUT.heightRatio)));

	}

	@Override
	protected JComboBox<String> createCustomObject () {

		JComboBox<String> dropdownMenu = new JComboBox<>() {
			@Override
			public void paintComponent ( Graphics g ) {

				buildComponent(g);

				super.paintComponent(g);

			}
		};

		dropdownMenu.setRenderer(new CellRenderer());

		dropdownMenu.setUI(new BasicComboBoxUI() {
			@Override
			protected JButton createArrowButton () {

				return new ArrowButton();

			}

			@Override
			public void paintCurrentValueBackground ( Graphics g, Rectangle bounds, boolean hasFocus ) { }
		});

		return dropdownMenu;

	}

	@Override
	public void buildComponent ( Graphics g ) {

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setColor(component.isEnabled() ? component.getBackground() : component.getBackground().darker());

		Rectangle interior = getInteriorBounds();

		int arc = Theme.arc(Math.min(interior.height, 120), InputPainter.INPUT_ARC_RATIO);

		g2.fillRoundRect(interior.x, interior.y, interior.width, interior.height, arc, arc);

		InputPainter.paintOutline(g2, interior, arc, component.isPopupVisible());

		g2.dispose();

		if ( error ) InputPainter.paintErrorOutline(g, interior);

	}

	@Override
	public String getValue () {

		return getSelected();

	}

	@Override
	public void setValue ( String value ) {

		setSelected(value);

	}

	@Override
	public void setError ( boolean error ) {

		this.error = error;

		component.repaint();

	}

	@Override
	public void setEditable ( boolean editable ) {

		component.setEnabled(editable);

	}

	@Override
	public UIComponent<?> asComponent () {

		return this;

	}

	private static class ArrowButton extends JButton {

		ArrowButton () {

			setOpaque(false);
			setContentAreaFilled(false);
			setBorderPainted(false);
			setFocusPainted(false);

		}

		@Override
		public void paintComponent ( Graphics g ) {

			Graphics2D g2 = (Graphics2D) g.create();

			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(Theme.TEXT_DARK);

			int size = Math.min(getWidth(), getHeight()) / 3;
			int x = (getWidth() - size) / 2;
			int y = (getHeight() - size / 2) / 2;

			g2.fillPolygon(new int[]{ x, x + size, x + size / 2 }, new int[]{ y, y, y + size / 2 }, 3);

			g2.dispose();

		}

	}

}
