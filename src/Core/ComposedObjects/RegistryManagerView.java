package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class RegistryManagerView extends Screen {

	private final View toolbar;

	private final Label hint;

	private final ActionList actionList;

	private Button addButton;

	public RegistryManagerView ( UIComponent<?> parent, String title, Supplier<String[]> loader ) {

		super(parent, title);

		View body = createBody(new int[]{ 1 }, new int[]{ 1, 5 });
		body.setPadding(0, 2);

		toolbar = new View(body, new int[]{ 2, 1 }, new int[]{ 1 });
		toolbar.setPadding(0, 2);

		hint = new Label(toolbar, "", TextRole.BODY);
		hint.setAlignment(SwingConstants.LEFT);

		actionList = new ActionList(body, loader);

		try {

			toolbar.add(hint, 1, 1);
			body.add(toolbar, 1, 1);
			body.add(actionList, 1, 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	public void setHint ( String text ) {

		hint.setText(text);

	}

	public void setDisplayName ( Function<String, String> displayName ) {

		actionList.setDisplayName(displayName);

	}

	public Button setAddButton ( String text, Runnable action ) {

		if ( addButton == null ) {

			addButton = new Button(toolbar, text, ButtonStyle.ADD);

			try {

				toolbar.add(addButton, 2, 1);

			} catch ( AppWarning e ) {

				AppError.log(e);

			}

		}

		addButton.setText(text);
		addButton.setIcon(Icons.PLUS);
		addButton.onClick(action);

		return addButton;

	}

	public void addRowAction ( String text, ButtonStyle style, Consumer<String> action ) {

		actionList.addRowAction(text, style, action);

	}

	public void addRowAction ( String text, ButtonStyle style, Icons icon, Consumer<String> action ) {

		actionList.addRowAction(text, style, icon, action);

	}

	public void setMoveActions ( Consumer<String> up, Consumer<String> down ) {

		actionList.setMoveActions(up, down);

	}

	public ActionList getActionList () {

		return actionList;

	}

	public void refresh () {

		actionList.refresh();

	}

}
