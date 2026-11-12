package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.Label;
import Core.Swing.ScrollPanel;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static Core.Utilities.SwingConstants.*;

public class RegistryManagerView extends Screen {

	private static final int NAME_WEIGHT = 7;
	private static final int ACTION_WEIGHT = 2;

	private record RowAction( String text, ButtonStyle style, Consumer<String> action ) { }

	private record MoveActions( Consumer<String> up, Consumer<String> down ) { }

	private final List<RowAction> rowActions = new ArrayList<>();

	private MoveActions moveActions;

	private final Supplier<String[]> loader;

	private Function<String, String> displayName = item -> item;

	private final View toolbar;

	private final Label hint;

	private final ScrollPanel scrollPanel;

	private Button addButton;

	public RegistryManagerView ( UIComponent<?> parent, String title, Supplier<String[]> loader ) {

		super(parent, title);

		this.loader = loader;

		View body = createBody(new int[]{ 1 }, new int[]{ 1, 5 });
		body.setPadding(0, 2);

		toolbar = new View(body, new int[]{ 2, 1 }, new int[]{ 1 });
		toolbar.setPadding(0, 2);

		hint = new Label(toolbar, "", TextRole.BODY);
		hint.setAlignment(SwingConstants.LEFT);

		scrollPanel = new ScrollPanel(body);

		try {

			toolbar.add(hint, 1, 1);
			body.add(toolbar, 1, 1);
			body.add(scrollPanel, 1, 2);

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

	}

	public void setHint ( String text ) {

		hint.setText(text);

	}

	public void setDisplayName ( Function<String, String> displayName ) {

		this.displayName = displayName;

	}

	public Button setAddButton ( String text, Runnable action ) {

		if ( addButton == null ) {

			addButton = new Button(toolbar, text, ButtonStyle.ADD);

			try {

				toolbar.add(addButton, 2, 1);

			} catch ( AppWarning e ) {

				e.printStackTrace();

			}

		}

		addButton.setText(text);
		addButton.onClick(action);

		return addButton;

	}

	public void addRowAction ( String text, ButtonStyle style, Consumer<String> action ) {

		rowActions.add(new RowAction(text, style, action));

	}

	public void setMoveActions ( Consumer<String> up, Consumer<String> down ) {

		moveActions = new MoveActions(up, down);

	}

	public void refresh () {

		Point position = scrollPanel.getScrollPosition();

		String[] items = loader.get();

		int[] rowWeights = new int[Math.max(1, items.length)];
		Arrays.fill(rowWeights, 1);

		View list = new View(scrollPanel, new int[]{ 1 }, rowWeights);
		list.setFixedPadding(LIST_ROW_GAP, LIST_ROW_GAP);

		try {

			for ( int i = 0; i < items.length; i++ ) {

				list.add(buildRow(list, items[i]), 1, i + 1);

			}

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

		scrollPanel.setContent(list, items.length * (LIST_ROW_HEIGHT + LIST_ROW_GAP) + LIST_ROW_GAP);
		scrollPanel.setScrollPosition(position);

	}

	private View buildRow ( View list, String item ) throws AppWarning {

		int actionColumns = rowActions.size() + ((moveActions == null) ? 0 : 1);

		int[] X = new int[1 + actionColumns];
		X[0] = NAME_WEIGHT;
		Arrays.fill(X, 1, X.length, ACTION_WEIGHT);

		View row = new View(list, X, new int[]{ 1 });
		row.setPadding(0, 1);

		Button name = new Button(row, displayName.apply(item), ButtonStyle.ADD);
		name.setAlignment(SwingConstants.LEFT);
		name.setTextRole(TextRole.HEADING);
		name.setInteractive(false);

		row.add(name, 1, 1);

		int column = 2;

		if ( moveActions != null ) {

			View stack = new View(row, new int[]{ 1 }, new int[]{ 1, 1 });
			stack.setPadding(8, 8);

			Button up = new Button(stack, "↑", ButtonStyle.SUCCESS);
			up.onClick(() -> runAndRefresh(moveActions.up(), item));

			up.setTextRole(TextRole.HEADING);

			Button down = new Button(stack, "↓", ButtonStyle.DANGER);
			down.setTextRole(TextRole.HEADING);
			down.onClick(() -> runAndRefresh(moveActions.down(), item));

			stack.add(up, 1, 1);
			stack.add(down, 1, 2);

			row.add(stack, column++, 1);

		}

		for ( RowAction rowAction : rowActions ) {

			View holder = new View(row, new int[]{ 1 }, new int[]{ 1 });
			holder.setPadding(8, 0);

			Button actionButton = new Button(holder, rowAction.text(), rowAction.style());
			actionButton.onClick(() -> runAndRefresh(rowAction.action(), item));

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
