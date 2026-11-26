package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Button;
import Core.Swing.Button.Role;
import Core.Swing.Dialog;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.util.function.Supplier;

public class Alert extends Dialog {

	public enum Kind {

		ERROR(Icons.ERROR, () -> Theme.DANGER_COLOR),
		WARNING(Icons.ALERT, () -> Theme.WARNING_COLOR),
		SUCCESS(Icons.SUCCESS, () -> Theme.SUCCESS_COLOR),
		INFO(Icons.INFO, Theme::decoration);

		final Icons icon;
		final Supplier<Color> tint;

		Kind ( Icons icon, Supplier<Color> tint ) {

			this.icon = icon;
			this.tint = tint;

		}

		Color iconColor () {

			return Theme.ensureContrast(tint.get(), Theme.surface(), 3.0);

		}

	}

	public static final int MIN_WIDTH = 520;
	public static final int MAX_WIDTH = 760;
	public static final int HEIGHT_WITH_MESSAGE = 230;
	public static final int HEIGHT_TITLE_ONLY = 170;
	public static final int SIDE_PADDING = 140;

	private final View buttons;

	private Alert ( Window owner, View content, View buttons, String title, int width, int height ) {

		this.buttons = buttons;

		super(owner, title, content, width, height);

	}

	private static Alert build ( Window owner, Kind kind, String title, String message ) {

		View content = new View(null, new int[]{ 1 }, (message == null) ? new int[]{ 3, 2 } : new int[]{ 3, 2, 3 });

		content.setFill(Theme::surface);
		content.setCornerRadius(Theme.CARD_ARC);
		content.setPadding(5, 3);

		Label heading = new Label(content, title, TextRole.HEADING);
		heading.setColor(Theme::onSurface);

		if ( kind != null ) {

			heading.setIcon(kind.icon, kind::iconColor);

		}

		View buttons = new View(content, new int[]{ 1, 1, 1 }, new int[]{ 1 });
		buttons.setPadding(0, 3);

		try {

			content.add(heading, 1, 1);

			if ( message != null ) {

				Label body = new Label(content, message, TextRole.BODY);
				body.setColor(Theme::onSurface);

				content.add(body, 1, 2);
				content.add(buttons, 1, 3);

			} else {

				content.add(buttons, 1, 2);

			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		return new Alert(owner, content, buttons, title, widthFor(title, message),
			   (message == null) ? HEIGHT_TITLE_ONLY : HEIGHT_WITH_MESSAGE);

	}

	private static int widthFor ( String title, String message ) {

		JLabel probe = new JLabel();

		int titleWidth = probe.getFontMetrics(Theme.font(TextRole.HEADING, 26)).stringWidth(title) + 60;
		int messageWidth = (message == null) ? 0 : probe.getFontMetrics(Theme.font(TextRole.BODY, 18)).stringWidth(message);

		return Math.clamp(Math.max(titleWidth, messageWidth) + SIDE_PADDING, MIN_WIDTH, MAX_WIDTH);

	}

	private Button addButton ( String text, Role role, int column, Runnable action ) {

		Button button = new Button(buttons, text, ButtonStyle.NAVIGATION);

		button.setRole(role);
		button.onClick(action);

		try {

			buttons.add(button, column, 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		return button;

	}

	public static Alert message ( Window owner, Kind kind, String title, String message ) {

		Alert alert = build(owner, kind, title, message);

		alert.addButton("OK", Role.PRIMARY, 3, alert::close);

		return alert;

	}

	public static Alert message ( UIComponent<?> parent, Kind kind, String title, String message ) {

		return message(findWindow(parent), kind, title, message);

	}

	public static Alert confirm ( Window owner, String title, String message, String actionText,
	                              boolean destructive, Runnable onConfirm ) {

		Alert alert = build(owner, destructive ? Kind.WARNING : null, title, message);

		alert.addButton("Cancel", Role.CANCEL, 2, alert::close);

		alert.addButton(actionText, destructive ? Role.DESTRUCTIVE : Role.PRIMARY, 3, () -> {

			alert.close();

			onConfirm.run();

		});

		return alert;

	}

	public static Alert confirm ( UIComponent<?> parent, String title, String message, String actionText,
	                              boolean destructive, Runnable onConfirm ) {

		return confirm(findWindow(parent), title, message, actionText, destructive, onConfirm);

	}

}
