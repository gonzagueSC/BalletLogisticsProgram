package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.ScrollPanel;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;

import java.awt.*;
import java.util.Arrays;
import java.util.function.BiFunction;

import static Core.Utilities.SwingConstants.*;

public class ItemList extends ScrollPanel {

	private int rowHeight = LIST_ROW_HEIGHT;

	private int rowGap = LIST_ROW_GAP;

	public ItemList ( UIComponent<?> parent ) {

		super(parent);

	}

	public void setRowHeight ( int rowHeight, int rowGap ) {

		this.rowHeight = rowHeight;
		this.rowGap = rowGap;

	}

	public void setRows ( int count, BiFunction<View, Integer, UIComponent<?>> rowBuilder ) {

		Point position = getScrollPosition();

		int[] rowWeights = new int[Math.max(1, count)];
		Arrays.fill(rowWeights, 1);

		View list = new View(this, new int[]{ 1 }, rowWeights);
		list.setFixedPadding(rowGap, rowGap);

		try {

			for ( int i = 0; i < count; i++ ) {

				list.add(rowBuilder.apply(list, i), 1, i + 1);

			}

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

		setContent(list, count * (rowHeight + rowGap) + rowGap);
		setScrollPosition(position);

	}

	public static Button selectableButton ( View parent, String text, boolean selected, Runnable action ) {

		Button button = new Button(parent, text, ButtonStyle.ADD);

		if ( selected ) button.setColor(ButtonStyle.ADD.background.darker());

		button.onClick(action);

		return button;

	}

}
