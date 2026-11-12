package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MenuGrid extends View {

	private record Entry( String text, ButtonStyle style, Runnable action ) { }

	private final List<Entry> entries = new ArrayList<>();

	private final List<Button> buttons = new ArrayList<>();

	private final int columns;

	private final int rows;

	public MenuGrid ( UIComponent<?> parent, int columns, int rows ) {

		int[] X = new int[columns * 2 + 2];
		int[] Y = new int[rows];

		Arrays.fill(X, 1);
		Arrays.fill(Y, 1);

		super(parent, X, Y);

		this.columns = columns;
		this.rows = rows;

		this.setPadding(2, 6);

	}

	public Button addButton ( String text, ButtonStyle style, Runnable action ) throws AppWarning {

		if ( entries.size() >= columns * rows ) throw new AppWarning("Menu grid is full");

		entries.add(new Entry(text, style, action));

		Button button = new Button(this, text, style);
		button.onClick(action);

		buttons.add(button);

		placeButtons();

		return button;

	}

	public List<Button> getButtons () {

		return buttons;

	}

	private void placeButtons () throws AppWarning {

		for ( Button button : buttons ) remove(button);

		int lastRowCount = entries.size() % columns;
		int fullRows = entries.size() / columns;

		for ( int index = 0; index < buttons.size(); index++ ) {

			int row = index / columns;
			int column = index % columns;

			int offset = 2;

			if ( row == fullRows && lastRowCount != 0 ) offset += (columns - lastRowCount);

			add(buttons.get(index), offset + column * 2, row + 1, 2, 1);

		}

	}

}
