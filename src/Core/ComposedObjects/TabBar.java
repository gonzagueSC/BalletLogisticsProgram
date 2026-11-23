package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Button;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;

import java.util.Arrays;
import java.util.function.IntConsumer;

public class TabBar extends View {

	private final Button[] tabs;

	private int selected = 0;

	public TabBar ( UIComponent<?> parent, String[] names, IntConsumer onSelect ) {

		int[] X = new int[names.length];
		Arrays.fill(X, 1);

		super(parent, X, new int[]{ 1 });

		this.setPadding(0, 2);

		tabs = new Button[names.length];

		for ( int i = 0; i < names.length; i++ ) {

			int index = i;

			tabs[i] = new Button(this, names[i], ButtonStyle.ADD);

			tabs[i].onClick(() -> {

				setSelected(index);

				onSelect.accept(index);

			});

			try {

				add(tabs[i], i + 1, 1);

			} catch ( AppWarning e ) {

				AppError.log(e);

			}

		}

		setSelected(0);

	}

	public void setSelected ( int index ) {

		selected = index;

		for ( int i = 0; i < tabs.length; i++ ) {

			if ( i == index ) {
				tabs[i].setStyle(ButtonStyle.FEATURED);
			} else {
				tabs[i].setStyle(ButtonStyle.ADD);
			}

		}

	}

	public int getSelected () {

		return selected;

	}

}
