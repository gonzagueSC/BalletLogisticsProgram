package Core.ComposedObjects;

import Core.Swing.Dialog;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;

import static Core.Utilities.SwingConstants.*;

public class Prompt extends Dialog {

	public static final int PROMPT_HEIGHT = 150;
	public static final int PROMPT_PADDING = 80;
	public static final int AUTO_CLOSE_MS = 1500;

	private final String type;

	public Prompt ( UIComponent<?> parent, String title, String text, String type ) {

		View prompt = generatePromptView(text, type);

		super(parent, title, prompt, promptWidth(text), PROMPT_HEIGHT);

		this.type = type;

	}

	public Prompt ( Window owner, String text, String type ) {

		View prompt = generatePromptView(text, type);

		super(owner, "", prompt, promptWidth(text), PROMPT_HEIGHT);

		this.type = type;

	}

	public static void show ( Window owner, String text, String type ) {

		new Prompt(owner, text, type).show();

	}

	public static View generatePromptView ( String text, String type ) {

		Color textColor = switch ( type ) {
			case WARNING -> Theme.warning();
			case ERROR -> Theme.danger();
			case INFO -> Theme.onBackground();
			case SUCCESS -> Theme.success();
			default -> Theme.onSurface();
		};

		View prompt = new View(null, new int[]{ 1 }, new int[]{ 1 });

		prompt.setFill(Theme::promptBackground);
		prompt.setCornerRadius(Theme.PANEL_ARC);
		prompt.setPadding(4, 0);

		Label promptText = new Label(prompt, text, TextRole.PROMPT);
		promptText.setColor(textColor);

		try {

			prompt.add(promptText, 1, 1);

		} catch ( AppWarning e ) {

			e.printStackTrace();

		}

		return prompt;

	}

	private static int promptWidth ( String text ) {

		FontMetrics metrics = new JLabel().getFontMetrics(Theme.font(TextRole.PROMPT, TextRole.PROMPT.maxSize));

		return Math.min(Theme.SCREEN_WIDTH, metrics.stringWidth(text) + 2 * PROMPT_PADDING);

	}

	@Override
	public void show () {

		if ( INFO.equals(type) ) {

			closeOnClick();

		} else {

			closeAfter(AUTO_CLOSE_MS);

		}

		super.show();

	}

	public static void show ( UIComponent<?> parent, String text, String type ) {

		new Prompt(parent, "", text, type).show();

	}

	public static void error ( UIComponent<?> parent, String text ) {

		show(parent, text, ERROR);

	}

	public static void success ( UIComponent<?> parent, String text ) {

		show(parent, text, SUCCESS);

	}

	public static void warning ( UIComponent<?> parent, String text ) {

		show(parent, text, WARNING);

	}

	public static void info ( UIComponent<?> parent, String text ) {

		show(parent, text, INFO);

	}

}
