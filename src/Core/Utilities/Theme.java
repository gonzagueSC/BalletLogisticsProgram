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

		AUTOMATIC("Match System", null, null, null, null, null, null, null),
		MAUVE("Mauve", "#7A4F69", "#DBFCFF", "#8884FF", "#D7BCE8", "#E8CEE4", "#DBFCFF", "#000000"),
		MIDNIGHT("Midnight", "#1E2A44", "#EEF3FF", "#5B8CFF", "#A9C1F5", "#D6E2FF", "#EAF2FF", "#0B1220"),
		ROSE("Rose", "#8C3B5A", "#FFF4F8", "#FF8FAB", "#F7C6D9", "#FBE3EC", "#FFF0F5", "#2B0A17"),
		OCEAN("Ocean", "#0F4C5C", "#ECFBFD", "#3BC4D1", "#A7E1E6", "#D8F3F5", "#E8FBFF", "#062A33"),
		FOREST("Forest", "#2F4F3A", "#F4FAEE", "#8BC34A", "#C5E1A5", "#E8F5E9", "#F1F8E9", "#13261A"),
		// dark neutral, light neutral, accent (clickables only), mid-tone, soft tint; then text on each
		GLACIER("Glacier", "#1B2A41", "#DCEBF2", "#F4E04D", "#7F9BB5", "#EEF5F8", "#DCEBF2", "#1B2A41"),
		LAGOON("Lagoon", "#0B3B3C", "#F5EEDC", "#F28C3A", "#82B5AC", "#FBF7EE", "#F5EEDC", "#0B3B3C"),
		ORCHID("Orchid", "#1F2230", "#F4EEE1", "#E38BC0", "#9C8FA8", "#FAF6EE", "#F4EEE1", "#1F2230"),
		SAFFRON("Saffron", "#163F4D", "#FAF6EC", "#F2B33D", "#8FB2BE", "#FDFBF5", "#FAF6EC", "#163F4D"),
		PORCELAIN("Porcelain (light)", "#EFE8EE", "#FFFFFF", "#9A8CF7", "#D9CCE6", "#EADCF0", "#2E1F2A", "#1A1A1A");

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
			this.background = decode(background);
			this.surface = decode(surface);
			this.primary = decode(primary);
			this.secondary = decode(secondary);
			this.confirm = decode(confirm);
			this.onBackground = decode(onBackground);
			this.onSurface = decode(onSurface);

		}

		private static Color decode ( String hex ) {

			return (hex == null) ? null : Color.decode(hex);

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
		LARGE("Large", 1.15),
		EXTRA_LARGE("Extra Large", 1.3),
		LARGEST("Largest", 1.5);

		public final String displayName;
		public final double scale;

		TextSize ( String displayName, double scale ) {

			this.displayName = displayName;
			this.scale = scale;

		}

	}

	private static final Palette DEFAULT_PALETTE = Palette.AUTOMATIC;
	private static final Palette AUTOMATIC_DARK = Palette.MAUVE;
	private static final Palette AUTOMATIC_LIGHT = Palette.PORCELAIN;
	private static final Look DEFAULT_LOOK = Look.GLOSSY_PILL;
	private static final TextSize DEFAULT_TEXT_SIZE = TextSize.NORMAL;

	private static final Preferences PREFERENCES = Preferences.userNodeForPackage(Theme.class);

	private static final List<Runnable> LISTENERS = new ArrayList<>();

	private static Palette palette = DEFAULT_PALETTE;
	private static Look look = DEFAULT_LOOK;
	private static TextSize textSize = DEFAULT_TEXT_SIZE;

	private static boolean systemDark = true;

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

	public static Palette activePalette () {

		if ( palette != Palette.AUTOMATIC ) return palette;

		return systemDark ? AUTOMATIC_DARK : AUTOMATIC_LIGHT;

	}

	public static void refreshSystemAppearance () {

		Thread.ofVirtual().start(() -> {

			boolean dark = SystemAppearance.isDark();

			SwingUtilities.invokeLater(() -> {

				if ( dark == systemDark ) return;

				systemDark = dark;

				if ( palette == Palette.AUTOMATIC ) notifyListeners();

			});

		});

	}

	public static void addListener ( Runnable listener ) {

		LISTENERS.add(listener);

	}

	public static void load () {

		palette = read("palette", Palette.class, DEFAULT_PALETTE);
		look = read("look", Look.class, DEFAULT_LOOK);
		textSize = read("textSize", TextSize.class, DEFAULT_TEXT_SIZE);

		systemDark = SystemAppearance.isDark();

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

		notifyListeners();

	}

	private static void notifyListeners () {

		for ( Runnable listener : LISTENERS ) {

			listener.run();

		}

		for ( Window window : Window.getWindows() ) {

			window.revalidate();
			window.repaint();

		}

	}

	public static Color background () {

		return activePalette().background;

	}

	public static Color backgroundTop () {

		return blend(activePalette().background, Color.WHITE, 0.08);

	}

	public static Color backgroundBottom () {

		return blend(activePalette().background, Color.BLACK, 0.18);

	}

	public static Color surface () {

		return activePalette().surface;

	}

	public static Color primary () {

		return activePalette().primary;

	}

	public static Color secondary () {

		return activePalette().secondary;

	}

	public static Color confirm () {

		return activePalette().confirm;

	}

	public static Color onBackground () {

		return activePalette().onBackground;

	}

	public static Color onSurface () {

		return activePalette().onSurface;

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

		return ensureContrast(blend(onSurface(), surface(), 0.4), surface(), 4.5);

	}

	public static Color border () {

		return activePalette().primary.darker();

	}

	public static Color card () {

		boolean light = luminance(background()) > 0.4;

		Color on = light ? surface() : onBackground();

		return new Color(on.getRed(), on.getGreen(), on.getBlue(), light ? 150 : 14);

	}

	public static Color cardBackground () {

		Color card = card();

		return blend(backgroundTop(), new Color(card.getRed(), card.getGreen(), card.getBlue()), card.getAlpha() / 255.0);

	}

	public static Color errorText () {

		return ensureContrast(ensureContrast(DANGER_COLOR, cardBackground(), 4.5), backgroundBottom(), 4.5);

	}

	public static Color errorOutline () {

		return ensureContrast(ensureContrast(DANGER_COLOR, cardBackground(), 3.0), backgroundBottom(), 3.0);

	}


	/**
	 * For things drawn but not clickable (graph lines, info icons, field outlines): the mid-tone, nudged until it
	 * shows against the background. The accent is kept for clickables only.
	 */
	public static Color decoration () {

		return ensureContrast(ensureContrast(secondary(), cardBackground(), 3.0), backgroundBottom(), 3.0);

	}

	public static Color focusRing () {

		return ensureContrast(ensureContrast(primary(), cardBackground(), 3.0), backgroundBottom(), 3.0);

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

			return readableOn(background());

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

	public static double contrast ( Color first, Color second ) {

		double a = luminance(first);
		double b = luminance(second);

		return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);

	}

	private static double luminance ( Color color ) {

		return 0.2126 * channel(color.getRed()) + 0.7152 * channel(color.getGreen()) + 0.0722 * channel(color.getBlue());

	}

	private static double channel ( int value ) {

		double v = value / 255.0;

		return (v <= 0.03928) ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);

	}

	public static Color readableOn ( Color background ) {

		return readableOnAll(background, blend(background, Color.WHITE, 0.35), blend(background, Color.BLACK, 0.1));

	}

	public static Color readableOnAll ( Color... faces ) {

		Color best = onSurface();
		double bestContrast = 0;

		for ( Color candidate : new Color[]{ onSurface(), surface(), onBackground(), Color.BLACK, Color.WHITE } ) {

			double worst = Double.MAX_VALUE;

			for ( Color face : faces ) worst = Math.min(worst, contrast(candidate, face));

			if ( worst >= 4.5 ) return candidate;

			if ( worst > bestContrast ) {

				best = candidate;
				bestContrast = worst;

			}

		}

		return best;

	}

	public static Color ensureContrast ( Color color, Color background, double ratio ) {

		Color target = (luminance(background) > 0.18) ? Color.BLACK : Color.WHITE;

		Color adjusted = color;

		for ( double amount = 0.05; contrast(adjusted, background) < ratio && amount <= 1.0; amount += 0.05 ) {

			adjusted = blend(color, target, amount);

		}

		return adjusted;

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
