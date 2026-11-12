package Core.Swing;

import javax.swing.*;
import java.awt.*;

import static Core.Utilities.Theme.*;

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
			setBackground(CELL_SELECTED_BACKGROUND);
			setForeground(CELL_SELECTED_FOREGROUND);
		} else {
			setForeground(CELL_FOREGROUND);
			setBackground(CELL_BACKGROUND);
		}

		return this;

	}

}
