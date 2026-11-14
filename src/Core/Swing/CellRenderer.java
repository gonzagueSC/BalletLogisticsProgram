package Core.Swing;

import javax.swing.*;
import java.awt.*;

import Core.Utilities.Theme;

public class CellRenderer extends JLabel implements ListCellRenderer<String> {

	public CellRenderer () {

		setOpaque(true);
		setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

	}

	@Override
	public Component getListCellRendererComponent ( JList<? extends String> list, String value, int index,
	                                                boolean isSelected, boolean cellHasFocus ) {

		setFont(list.getFont());
		setText(value);

		setOpaque(index != -1);

		if ( isSelected && index != -1 ) {
			setBackground(Theme.primary());
			setForeground(Theme.readableOn(Theme.primary()));
		} else {
			setForeground(Theme.onSurface());
			setBackground(Theme.surface());
		}

		return this;

	}

}
