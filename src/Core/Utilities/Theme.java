package Core.Utilities;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

public final class Theme {

	private Theme () { }

	public static final int SCREEN_WIDTH = 1200;
	public static final int SCREEN_HEIGHT = 800;
	public static final int MIN_SCREEN_WIDTH = 900;
	public static final int MIN_SCREEN_HEIGHT = 600;

	public static final Color TRANSPARENT = new Color(0, 0, 0, 0);
	public static final Color SHADOW = new Color(0, 0, 0, 60);
	public static final Color INPUT_OUTLINE = new Color(0, 0, 0, 45);
	public static final Color NEUTRAL = Color.LIGHT_GRAY;
	public static final Color DANGER_COLOR = Color.decode("#FF331F");
	public static final Color SUCCESS_COLOR = Color.decode("#0CCA4A");
	public static final Color WARNING_COLOR = Color.decode("#FFD60A");

	public static final int SHADOW_OFFSET = 3;
	public static final int CARD_ARC = 40;
	public static final int PANEL_ARC = 70;
	public static final int BORDER_THICKNESS = 4;

	public static final String FONT_FAMILY = pickFont("Avenir Next", "Helvetica Neue", "Segoe UI", "Inter",
		   Font.SANS_SERIF);
	public static final int MIN_FONT_SIZE = 8;

	public enum Palette {

		MAUVE("Mauve", "#7A4F69", "#DBFCFF", "#8884FF", "#D7BCE8", "#E8CEE4", "#DBFCFF", "#000000"),
		MIDNIGHT("Midnight", "#1E2A44", "#EEF3FF", "#5B8CFF", "#A9C1F5", "#D6E2FF", "#EAF2FF", "#0B1220"),
		ROSE("Rose", "#8C3B5A", "#FFF4F8", "#FF8FAB", "#F7C6D9", "#FBE3EC", "#FFF0F5", "#2B0A17"),
		OCEAN("Ocean", "#0F4C5C", "#ECFBFD", "#3BC4D1", "#A7E1E6", "#D8F3F5", "#E8FBFF", "#062A33"),
		FOREST("Forest", "#2F4F3A", "#F4FAEE", "#8BC34A", "#C5E1A5", "#E8F5E9", "#F1F8E9", "#13261A"),
		PORCELAIN("Porcelain (light)", "#EFE8EE", "#FFFFFF", "#7C6CF2", "#D9CCE6", "#EADCF0", "#2E1F2A", "#1A1A1A");

		public final String displayName;
		final Color background;
		final Color surface;
		final Color primary;
		final Color secondary;
		final Color confirm;
		final Color onBackground;
		final Color onSurface;

		Palette ( String displayName, String background, String surface, String primary, String secondary,
		          String confirm, String onBackground, String onSurface ) {

			this.displayName = displayName;
			this.background = Color.decode(background);
			this.surface = Color.decode(surface);
			this.primary = Color.decode(primary);
			this.secondary = Color.decode(secondary);
			this.confirm = Color.decode(confirm);
			this.onBackground = Color.decode(onBackground);
			this.onSurface = Color.decode(onSurface);

		}

	}

	public enum Look {

		SOFT_PILL("Soft Pill"),
		GLOSSY_PILL("Glossy Pill"),
		OUTLINE_PILL("Outline Pill");

		public final String displayName;

		Look ( String displayName ) {

			this.displayName = displayName;

		}

	}

	public enum TextSize {

		SMALL("Small", 0.88),
		NORMAL("Normal", 1.0),
		LARGE("Large", 1.15);

		public final String displayName;
		public final double scale;

		TextSize ( String displayName, double scale ) {

			this.displayName = displayName;
			this.scale = scale;

		}

	}

	private static final Palette DEFAULT_PALETTE = Palette.MAUVE;
	private static final Look DEFAULT_LOOK = Look.GLOSSY_PILL;
	private static final TextSize DEFAULT_TEXT_SIZE = TextSize.NORMAL;

	private static final Preferences PREFERENCES = Preferences.userNodeForPackage(Theme.class);

	private static final List<Runnable> LISTENERS = new ArrayList<>();

	private static Palette palette = DEFAULT_PALETTE;
	private static Look look = DEFAULT_LOOK;
	private static TextSize textSize = DEFAULT_TEXT_SIZE;

	public static Palette getPalette () {

		return palette;

	}

	public static Look getLook () {

		return look;

	}

	public static TextSize getTextSize () {

		return textSize;

	}

	public static void setPalette ( Palette newPalette ) {

		palette = newPalette;

		changed();

	}

	public static void setLook ( Look newLook ) {

		look = newLook;

		changed();

	}

	public static void setTextSize ( TextSize newTextSize ) {

		textSize = newTextSize;

		changed();

	}

	public static void resetToDefaults () {

		palette = DEFAULT_PALETTE;
		look = DEFAULT_LOOK;
		textSize = DEFAULT_TEXT_SIZE;

		changed();

	}

	public static void addListener ( Runnable listener ) {

		LISTENERS.add(listener);

	}

	public static void load () {

		palette = read("palette", Palette.class, DEFAULT_PALETTE);
		look = read("look", Look.class, DEFAULT_LOOK);
		textSize = read("textSize", TextSize.class, DEFAULT_TEXT_SIZE);

	}

	private static <E extends Enum<E>> E read ( String key, Class<E> type, E fallback ) {

		try {

			return Enum.valueOf(type, PREFERENCES.get(key, fallback.name()));

		} catch ( Exception e ) {

			return fallback;

		}

	}

	private static void save () {

		PREFERENCES.put("palette", palette.name());
		PREFERENCES.put("look", look.name());
		PREFERENCES.put("textSize", textSize.name());

	}

	private static void changed () {

		save();

		for ( Runnable listener : LISTENERS ) {

			listener.run();

		}

		for ( Window window : Window.getWindows() ) {

			window.revalidate();
			window.repaint();

		}

	}

	public static Color background () {

		return palette.background;

	}

	public static Color backgroundTop () {

		return blend(palette.background, Color.WHITE, 0.08);

	}

	public static Color backgroundBottom () {

		return blend(palette.background, Color.BLACK, 0.18);

	}

	public static Color surface () {

		return palette.surface;

	}

	public static Color primary () {

		return palette.primary;

	}

	public static Color secondary () {

		return palette.secondary;

	}

	public static Color confirm () {

		return palette.confirm;

	}

	public static Color onBackground () {

		return palette.onBackground;

	}

	public static Color onSurface () {

		return palette.onSurface;

	}

	public static Color danger () {

		return DANGER_COLOR;

	}

	public static Color success () {

		return SUCCESS_COLOR;

	}

	public static Color warning () {

		return WARNING_COLOR;

	}

	public static Color placeholder () {

		return blend(palette.onSurface, palette.surface, 0.5);

	}

	public static Color border () {

		return palette.primary.darker();

	}

	public static Color card () {

		Color on = palette.onBackground;

		return new Color(on.getRed(), on.getGreen(), on.getBlue(), 26);

	}

	public static Color promptBackground () {

		Color prompt = palette.primary.darker();

		return new Color(prompt.getRed(), prompt.getGreen(), prompt.getBlue(), 220);

	}

	public enum ButtonStyle {

		CONFIRM, NAVIGATION, MENU, FEATURED, ADD, SUCCESS, DANGER, NEUTRAL;

		public Color background () {

			return switch ( this ) {
				case CONFIRM -> confirm();
				case NAVIGATION -> surface();
				case MENU -> secondary();
				case FEATURED -> primary();
				case ADD -> blend(primary(), Color.WHITE, 0.3);
				case SUCCESS -> success();
				case DANGER -> danger();
				case NEUTRAL -> Theme.NEUTRAL;
			};

		}

		public Color foreground () {

			return onSurface();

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

		return new Font(FONT_FAMILY, role.style, Math.max(MIN_FONT_SIZE, (int) Math.round(size * textSize.scale)));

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
