package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import static Core.Utilities.SwingConstants.*;

public class Screen extends View {

	private static final int CARD_PADDING = 16;

	public static final String BACK_ACTION = "Screen.backAction";

	/** Back first asks this to return to the previous screen (the router's stack); false means there's none behind. */
	public static java.util.function.BooleanSupplier stepBack = () -> false;

	private final View header;

	private final Label titleLabel;

	private Button leftButton;

	private Button rightButton;

	private View body;

	private final View bodyCard;

	public Screen ( UIComponent<?> parent, String title ) {

		super(parent, new int[]{ 1 }, new int[]{ SCREEN_HEADER_HEIGHT, SCREEN_BODY_HEIGHT });

		this.setGradient(Theme::backgroundTop, Theme::backgroundBottom);
		this.setPadding(2, 2);

		header = new View(this, new int[]{ SCREEN_SIDE_WIDTH, SCREEN_TITLE_WIDTH, SCREEN_SIDE_WIDTH },
			   new int[]{ 1 });
		header.setPadding(0, 2);

		bodyCard = new View(this, new int[]{ 1 }, new int[]{ 1 });
		bodyCard.setFill(Theme::card);
		bodyCard.setCornerRadius(Theme.CARD_ARC);
		bodyCard.setFixedPadding(CARD_PADDING, 0);

		titleLabel = new Label(header, title, TextRole.TITLE);

		try {

			header.add(titleLabel, 2, 1);
			this.add(header, 1, 1);
			this.add(bodyCard, 1, 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	public void setTitle ( String title ) {

		titleLabel.setText(title);

	}

	public Label getTitleLabel () {

		return titleLabel;

	}

	public Button setLeftButton ( String text, ButtonStyle style, Runnable action ) {

		if ( leftButton == null ) {

			leftButton = new Button(header, text, style);

			placeInHeader(leftButton, 1);

		}

		leftButton.setText(text);
		leftButton.setStyle(style);
		leftButton.onClick(action);

		return leftButton;

	}

	/** Back to the previous screen; fallback is where it goes when nothing is behind this one (just after launch). */
	public Button setBackButton ( Runnable fallback ) { return setBackButton(() -> { }, fallback); }

	/** As above, running leaving first either way (a form clearing what was typed). */
	public Button setBackButton ( Runnable leaving, Runnable fallback ) {

		Runnable action = () -> {
			leaving.run();
			if ( !stepBack.getAsBoolean() ) fallback.run();
		};
		Button back = setLeftButton("Back", ButtonStyle.NAVIGATION, action);
		back.setIcon(Icons.BACK);

		component.putClientProperty(BACK_ACTION, action);

		return back;

	}

	public Button setMenuButton ( Runnable action ) {

		Button menu = setLeftButton("Menu", ButtonStyle.NAVIGATION, action);
		menu.setIcon(Icons.MENU);

		return menu;

	}

	public Button setRightButton ( String text, ButtonStyle style, Runnable action ) {

		if ( rightButton == null ) {

			rightButton = new Button(header, text, style);

			placeInHeader(rightButton, 3);

		}

		rightButton.setText(text);
		rightButton.setStyle(style);
		rightButton.onClick(action);

		return rightButton;

	}

	private void placeInHeader ( Button button, int column ) {

		View holder = new View(header, new int[]{ 1 }, new int[]{ 1, 3, 1 });
		holder.setPadding(0, 0);

		try {

			holder.add(button, 1, 2);
			header.add(holder, column, 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	public View getHeader () {

		return header;

	}

	public View getBody () {

		return body;

	}

	/** Shows a body, replacing the one shown before. */
	public void setBody ( View body ) {

		if ( this.body != null && this.body != body ) bodyCard.remove(this.body);
		this.body = body;

		try {

			bodyCard.add(body, 1, 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	public View createBody ( int[] X, int[] Y ) {

		View newBody = new View(this, X, Y);

		setBody(newBody);

		return newBody;

	}

}
