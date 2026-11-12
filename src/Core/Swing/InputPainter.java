package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;

public final class InputPainter {

	public static final double INPUT_ARC_RATIO = 0.6;

	private InputPainter () { }

	public static void paintBackground ( JTextComponent field, Graphics g, Rectangle area ) {

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setColor(field.isEditable() ? field.getBackground() : field.getBackground().darker());

		int arc = Theme.arc(Math.min(area.height, 120), INPUT_ARC_RATIO);

		g2.fillRoundRect(area.x, area.y, area.width, area.height, arc, arc);

		paintOutline(g2, area, arc, field.hasFocus());

		g2.dispose();

	}

	public static void paintOutline ( Graphics2D g2, Rectangle area, int arc, boolean focused ) {

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setColor(focused ? Theme.FOCUS : Theme.INPUT_OUTLINE);
		g2.setStroke(new BasicStroke(focused ? 2.5f : 1.5f));
		g2.drawRoundRect(area.x + 1, area.y + 1, area.width - 3, area.height - 3, arc, arc);

	}

	public static void paintErrorOutline ( Graphics g, Rectangle area ) {

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setColor(Theme.ERROR_OUTLINE);
		g2.setStroke(new BasicStroke(3f));

		int arc = Theme.arc(Math.min(area.height, 120), INPUT_ARC_RATIO);

		g2.drawRoundRect(area.x + 1, area.y + 1, area.width - 3, area.height - 3, arc, arc);

		g2.dispose();

	}

	public static void paintPlaceholder ( JTextComponent field, String placeholder, Graphics g, boolean empty ) {

		if ( !empty || field.hasFocus() || placeholder == null || placeholder.isEmpty() ) return;

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g2.setColor(Theme.PLACEHOLDER);
		g2.setFont(field.getFont());

		Insets insets = field.getInsets();
		FontMetrics metrics = g2.getFontMetrics();

		int availableWidth = field.getWidth() - insets.left - insets.right;
		boolean centered = field instanceof JTextField textField && textField.getHorizontalAlignment() == JTextField.CENTER;

		int x = centered ? insets.left + Math.max(0, (availableWidth - metrics.stringWidth(placeholder)) / 2) : insets.left;
		int y = (field.getHeight() + metrics.getAscent() - metrics.getDescent()) / 2;

		g2.drawString(placeholder, x, y);

		g2.dispose();

	}

}
