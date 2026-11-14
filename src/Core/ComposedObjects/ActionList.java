package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class ActionList extends ItemList {

	private static final int NAME_WEIGHT = 7;
	private static final int ACTION_WEIGHT = 3;

	private record RowAction( String text, ButtonStyle style, Icons icon, Consumer<String> action ) { }

	private record MoveActions( Consumer<String> up, Consumer<String> down ) { }

	private final List<RowAction> rowActions = new ArrayList<>();

	private final Supplier<String[]> loader;

	private MoveActions moveActions;

	private Consumer<String> onItemClick;

	private Function<String, String> displayName = item -> item;

	private TextRole nameRole = TextRole.HEADING;

	public ActionList ( UIComponent<?> parent, Supplier<String[]> loader ) {

		super(parent);

		this.loader = loader;

	}

	public void setDisplayName ( Function<String, String> displayName ) {

		this.displayName = displayName;

	}

	public void setNameRole ( TextRole nameRole ) {

		this.nameRole = nameRole;

	}

	public void onItemClick ( Consumer<String> onItemClick ) {

		this.onItemClick = onItemClick;

	}

	public void addRowAction ( String text, ButtonStyle style, Consumer<String> action ) {

		addRowAction(text, style, null, action);

	}

	public void addRowAction ( String text, ButtonStyle style, Icons icon, Consumer<String> action ) {

		rowActions.add(new RowAction(text, style, icon, action));

	}

	public void setMoveActions ( Consumer<String> up, Consumer<String> down ) {

		moveActions = new MoveActions(up, down);

	}

	public void refresh () {

		String[] items = loader.get();

		setRows(items.length, ( list, index ) -> {

			try {

				return buildRow(list, items[index], index == 0, index == items.length - 1);

			} catch ( AppWarning e ) {

				throw new IllegalStateException(e);

			}

		});

	}

	private View buildRow ( View list, String item, boolean first, boolean last ) throws AppWarning {

		int actionColumns = rowActions.size() + ((moveActions == null) ? 0 : 1);

		int[] X = new int[1 + actionColumns];
		X[0] = NAME_WEIGHT;
		Arrays.fill(X, 1, X.length, ACTION_WEIGHT);

		View row = new View(list, X, new int[]{ 1 });
		row.setPadding(0, 1);

		Button name = new Button(row, displayName.apply(item), ButtonStyle.ADD);
		name.setAlignment(SwingConstants.LEFT);
		name.setTextRole(nameRole);

		if ( onItemClick == null ) {
			name.setInteractive(false);
		} else {
			name.onClick(() -> onItemClick.accept(item));
		}

		row.add(name, 1, 1);

		int column = 2;

		if ( moveActions != null ) {

			View stack = new View(row, new int[]{ 1, 1 }, new int[]{ 1 });
			stack.setPadding(8, 4);

			String itemName = displayName.apply(item);

			Button up = new Button(stack, "", ButtonStyle.NAVIGATION);
			up.setIconOnly(Icons.UP, "Move " + itemName + " Up");
			up.onClick(() -> runAndRefresh(moveActions.up(), item));

			Button down = new Button(stack, "", ButtonStyle.NAVIGATION);
			down.setIconOnly(Icons.DOWN, "Move " + itemName + " Down");
			down.onClick(() -> runAndRefresh(moveActions.down(), item));

			up.setVisible(!first);
			down.setVisible(!last);

			stack.add(up, 1, 1);
			stack.add(down, 2, 1);

			row.add(stack, column++, 1);

		}

		for ( RowAction rowAction : rowActions ) {

			View holder = new View(row, new int[]{ 1 }, new int[]{ 1 });
			holder.setPadding(8, 0);

			Button actionButton = new Button(holder, rowAction.text(), rowAction.style());

			if ( rowAction.icon() != null ) actionButton.setIcon(rowAction.icon());

			if ( rowAction.style() == ButtonStyle.DANGER ) {

				actionButton.onClick(() -> Alert.confirm(this, rowAction.text() + " \u201C" + displayName.apply(item) + "\u201D?",
					   "This can\u2019t be undone.", rowAction.text(), true,
					   () -> runAndRefresh(rowAction.action(), item)).show());

			} else {

				actionButton.onClick(() -> runAndRefresh(rowAction.action(), item));

			}

			holder.add(actionButton, 1, 1);

			row.add(holder, column++, 1);

		}

		return row;

	}

	private void runAndRefresh ( Consumer<String> action, String item ) {

		action.accept(item);

		refresh();

	}

}
