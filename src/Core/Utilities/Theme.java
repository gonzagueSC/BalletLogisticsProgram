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

	public static final Color BACKGROUND_TOP = blend(BACKGROUND, Color.WHITE, 0.08);
	public static final Color BACKGROUND_BOTTOM = blend(BACKGROUND, Color.BLACK, 0.18);
	public static final Color CARD = new Color(255, 255, 255, 26);
	public static final Color SHADOW = new Color(0, 0, 0, 60);
	public static final Color INPUT_OUTLINE = new Color(0, 0, 0, 45);
	public static final Color FOCUS = PRIMARY;

	public static final int SHADOW_OFFSET = 3;
	public static final int CARD_ARC = 40;

	public static final String FONT_FAMILY = pickFont("Avenir Next", "Helvetica Neue", "Segoe UI", "Inter",
		   Font.SANS_SERIF);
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
		BUTTON(Font.PLAIN, 0.38, 28),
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

	public static Color blend ( Color from, Color to, double amount ) {

		double keep = 1 - amount;

		return new Color((int) (from.getRed() * keep + to.getRed() * amount),
			   (int) (from.getGreen() * keep + to.getGreen() * amount),
			   (int) (from.getBlue() * keep + to.getBlue() * amount), from.getAlpha());

	}

	public static Color hover ( Color base ) {

		return blend(base, Color.WHITE, 0.2);

	}

	public static Color pressed ( Color base ) {

		return blend(base, Color.BLACK, 0.15);

	}

	public static void paintCard ( Graphics2D g2, Rectangle area, int arc, Color fill, boolean shadow ) {

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		int bodyHeight = shadow ? area.height - SHADOW_OFFSET : area.height;

		if ( shadow ) {

			g2.setColor(SHADOW);
			g2.fillRoundRect(area.x, area.y + SHADOW_OFFSET, area.width, bodyHeight, arc, arc);

		}

		g2.setColor(fill);
		g2.fillRoundRect(area.x, area.y, area.width, bodyHeight, arc, arc);

	}

	private static String pickFont ( String... families ) {

		try {

			java.util.Set<String> installed = new java.util.HashSet<>(java.util.Arrays.asList(
				   GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));

			for ( String family : families ) {

				if ( installed.contains(family) ) return family;

			}

		} catch ( Exception ignored ) { }

		return Font.DIALOG;

	}

	public static int arc ( int height, double ratio ) {

		return (int) (height * ratio);

	}

}
