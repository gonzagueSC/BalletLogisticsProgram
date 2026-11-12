package Core.Utilities;

import javax.swing.*;
import java.awt.*;

public final class Theme {

	private Theme () { }

	public static final int SCREEN_WIDTH = 1200;
	public static final int SCREEN_HEIGHT = 800;

	public static final Color BACKGROUND = Color.decode("#7A4F69");
	public static final Color BACKGROUND_LIGHT = BACKGROUND.brighter();
	public static final Color PRIMARY = Color.decode("#8884FF");
	public static final Color SECONDARY = Color.decode("#D7BCE8");
	public static final Color CONFIRM = Color.decode("#E8CEE4");
	public static final Color DANGER = Color.decode("#FF331F");
	public static final Color SUCCESS = Color.decode("#0CCA4A");
	public static final Color WARNING = Color.decode("#FFD60A");
	public static final Color TEXT = Color.decode("#DBFCFF");
	public static final Color TEXT_DARK = Color.BLACK;
	public static final Color PLACEHOLDER = Color.GRAY;
	public static final Color BORDER = PRIMARY.darker();
	public static final Color ERROR_OUTLINE = DANGER;
	public static final Color PROMPT_BACKGROUND = new Color(136, 132, 255, 220).darker();
	public static final Color TRANSPARENT = new Color(0, 0, 0, 0);

	public static final Color CELL_BACKGROUND = TEXT;
	public static final Color CELL_FOREGROUND = TEXT_DARK;
	public static final Color CELL_SELECTED_BACKGROUND = PRIMARY;
	public static final Color CELL_SELECTED_FOREGROUND = TEXT;

	public static final String FONT_FAMILY = Font.DIALOG;
	public static final int MIN_FONT_SIZE = 8;

	public static final int PANEL_ARC = 70;
	public static final int BORDER_THICKNESS = 4;

	public enum ButtonStyle {

		CONFIRM(Theme.CONFIRM, TEXT_DARK),
		NAVIGATION(TEXT, TEXT_DARK),
		MENU(SECONDARY, TEXT_DARK),
		FEATURED(PRIMARY, TEXT_DARK),
		ADD(PRIMARY.brighter(), TEXT_DARK),
		SUCCESS(Theme.SUCCESS, TEXT_DARK),
		DANGER(Theme.DANGER, TEXT_DARK),
		NEUTRAL(Color.LIGHT_GRAY, TEXT_DARK);

		public final Color background;
		public final Color foreground;

		ButtonStyle ( Color background, Color foreground ) {

			this.background = background;
			this.foreground = foreground;

		}

	}

	public enum TextRole {

		TITLE(Font.BOLD, 0.7, 70),
		HEADING(Font.BOLD, 0.6, 40),
		LABEL(Font.BOLD, 0.6, 30),
		BODY(Font.PLAIN, 0.5, 24),
		BUTTON(Font.PLAIN, 0.3, 30),
		INPUT(Font.PLAIN, 0.4, 35),
		PROMPT(Font.ITALIC, 0.35, 40);

		public final int style;
		public final double heightRatio;
		public final int maxSize;

		TextRole ( int style, double heightRatio, int maxSize ) {

			this.style = style;
			this.heightRatio = heightRatio;
			this.maxSize = maxSize;

		}

	}

	public static Font font ( TextRole role, int size ) {

		return new Font(FONT_FAMILY, role.style, Math.max(MIN_FONT_SIZE, size));

	}

	public static Font fitFont ( JComponent component, TextRole role, String text, int width, int height ) {

		int size = Math.min(role.maxSize, (int) (height * role.heightRatio));

		if ( text == null || text.isEmpty() || width <= 0 ) return font(role, size);

		while ( size > MIN_FONT_SIZE ) {

			FontMetrics metrics = component.getFontMetrics(font(role, size));

			if ( metrics.stringWidth(text) <= width ) break;

			size--;

		}

		return font(role, size);

	}

	public static int arc ( int height, double ratio ) {

		return (int) (height * ratio);

	}

}
