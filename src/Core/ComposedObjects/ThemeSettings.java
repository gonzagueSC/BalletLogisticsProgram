package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Button;
import Core.Swing.DropdownMenu;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.BasicStroke;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class ThemeSettings extends View {

	private final DropdownMenu palettePicker;
	private final DropdownMenu lookPicker;
	private final DropdownMenu textSizePicker;

	private boolean syncing = false;

	public ThemeSettings ( UIComponent<?> parent ) {

		super(parent, new int[]{ 2, 3 }, new int[]{ 1, 1, 1, 1, 1 });

		setPadding(2, 4);

		palettePicker = picker(Theme.Palette.values(), palette -> palette.displayName, Theme::setPalette);
		lookPicker = picker(Theme.Look.values(), look -> look.displayName, Theme::setLook);
		textSizePicker = picker(Theme.TextSize.values(), size -> size.displayName, Theme::setTextSize);

		try {

			add(rowLabel("Color Palette"), 1, 1);
			add(palettePicker, 2, 1);

			add(rowLabel("Button Look"), 1, 2);
			add(lookPicker, 2, 2);

			add(rowLabel("Text Size"), 1, 3);
			add(textSizePicker, 2, 3);

			add(rowLabel("Preview"), 1, 4);
			add(buildPreview(), 2, 4);

			add(buildFooter(), 1, 5, 2, 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		syncSelections();

		Theme.addListener(this::syncSelections);

	}

	private <E> DropdownMenu picker ( E[] options, Function<E, String> name, Consumer<E> apply ) {

		DropdownMenu picker = new DropdownMenu(this, Arrays.stream(options).map(name).toArray(String[]::new));

		picker.onChange(() -> {

			if ( syncing ) return;

			for ( E option : options ) {

				if ( name.apply(option).equals(picker.getSelected()) ) apply.accept(option);

			}

		});

		return picker;

	}

	private Label rowLabel ( String text ) {

		Label label = new Label(this, text, TextRole.LABEL);

		label.setAlignment(SwingConstants.LEFT);

		return label;

	}

	private View buildPreview () throws AppWarning {

		View preview = new View(this, new int[]{ 1, 1, 1, 1, 1, 4, 4 }, new int[]{ 1 });

		preview.setPadding(0, 2);

		java.util.List<Supplier<Color>> swatches = java.util.List.of(Theme::background, Theme::surface,
			   Theme::primary, Theme::secondary, Theme::confirm);

		int column = 1;

		for ( Supplier<Color> swatch : swatches ) {

			preview.add(new Swatch(preview, swatch), column++, 1);

		}

		Button confirm = new Button(preview, "Confirm", ButtonStyle.CONFIRM);
		confirm.setIcon(Icons.CHECK);
		confirm.setInteractive(false);

		Button menu = new Button(preview, "Menu", ButtonStyle.MENU);
		menu.setInteractive(false);

		preview.add(confirm, 6, 1);
		preview.add(menu, 7, 1);

		return preview;

	}

	private View buildFooter () throws AppWarning {

		View footer = new View(this, new int[]{ 1, 1, 1 }, new int[]{ 1 });

		footer.setPadding(0, 2);

		Button reset = new Button(footer, "Reset to Defaults", ButtonStyle.NEUTRAL);

		reset.onClick(Theme::resetToDefaults);

		footer.add(reset, 2, 1);

		return footer;

	}

	private void syncSelections () {

		syncing = true;

		palettePicker.setSelected(Theme.getPalette().displayName);
		lookPicker.setSelected(Theme.getLook().displayName);
		textSizePicker.setSelected(Theme.getTextSize().displayName);

		syncing = false;

	}

	private static class Swatch extends UIComponent<JPanel> {

		private final Supplier<Color> color;

		Swatch ( UIComponent<?> parent, Supplier<Color> color ) {

			super(parent);

			this.color = color;

		}

		@Override
		public void stylize () {

			component.setOpaque(false);

		}

		@Override
		protected JPanel createCustomObject () {

			return new JPanel() {
				@Override
				public void paintComponent ( Graphics g ) {

					buildComponent(g);

				}
			};

		}

		@Override
		public void buildComponent ( Graphics g ) {

			if ( color == null ) return;

			Graphics2D g2 = (Graphics2D) g.create();

			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

			int diameter = Math.min(component.getWidth(), component.getHeight()) - 4;
			int x = (component.getWidth() - diameter) / 2;
			int y = (component.getHeight() - diameter) / 2;

			g2.setColor(color.get());
			g2.fillOval(x, y, diameter, diameter);

			g2.setStroke(new BasicStroke(2f));
			g2.setColor(Theme.border());
			g2.drawOval(x, y, diameter, diameter);

			g2.dispose();

		}

	}

}
