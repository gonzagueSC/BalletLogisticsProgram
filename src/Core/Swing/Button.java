package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionListener;

public class Button extends RatioComponent<JButton> {

	public static final double DEFAULT_ARC_RATIO = 0.7;

	private ButtonStyle style;

	private Color color;

	private double arcRatio = DEFAULT_ARC_RATIO;

	private TextRole textRole = TextRole.BUTTON;

	private boolean interactive = true;

	public Button ( UIComponent<?> parent ) {

		super(parent);

	}

	public Button ( UIComponent<?> parent, String text ) {

		this(parent);

		setText(text);

	}

	public Button ( UIComponent<?> parent, String text, ButtonStyle style ) {

		this(parent, text);

		setStyle(style);

	}

	public Button ( UIComponent<?> parent, int RefX, int RefY, int RefWidth, int RefHeight ) {

		super(parent, RefX, RefY, RefWidth, RefHeight);

	}

	@Override
	public void stylize () {

		ButtonStyle current = (style == null) ? ButtonStyle.CONFIRM : style;

		component.setContentAreaFilled(false);
		component.setFocusPainted(false);
		component.setBorderPainted(false);
		component.setOpaque(false);
		component.setRolloverEnabled(true);
		component.setHorizontalAlignment(SwingConstants.CENTER);
		component.setVerticalAlignment(SwingConstants.CENTER);
		component.setForeground(current.foreground);

	}

	public void setStyle ( ButtonStyle style ) {

		this.style = style;
		this.color = null;

		component.setForeground(style.foreground);
		component.repaint();

	}

	public void setColor ( Color color ) {

		this.color = color;

		component.repaint();

	}

	public Color getColor () {

		if ( color != null ) return color;

		return (style == null) ? ButtonStyle.CONFIRM.background : style.background;

	}

	public void setArcRatio ( double arcRatio ) {

		this.arcRatio = arcRatio;

		component.repaint();

	}

	public void setTextRole ( TextRole textRole ) {

		this.textRole = textRole;

		fitText();

	}

	public void setAlignment ( int alignment ) {

		component.setHorizontalAlignment(alignment);

		int inset = (alignment == SwingConstants.CENTER) ? 0 : 30;

		component.setBorder(BorderFactory.createEmptyBorder(0, inset, 0, inset));

	}

	public void setText ( String text ) {

		getComponent().setText(text);

		fitText();

	}

	public String getText () {

		return getComponent().getText();

	}

	public void setEnabled ( boolean enabled ) {

		getComponent().setEnabled(enabled);

	}

	public void setInteractive ( boolean interactive ) {

		this.interactive = interactive;

		component.setFocusable(interactive);
		component.setRolloverEnabled(interactive);

		if ( !interactive ) {

			for ( ActionListener actionListener : component.getActionListeners() ) {
				component.removeActionListener(actionListener);
			}

		}

		component.repaint();

	}

	public void onClick ( Runnable action ) {

		for ( ActionListener actionListener : component.getActionListeners() ) {
			component.removeActionListener(actionListener);
		}

		this.component.addActionListener(e -> {

			if ( interactive ) action.run();

		});

	}

	@Override
	protected void onResize () {

		super.onResize();

		fitText();

	}

	private void fitText () {

		Rectangle interior = getInteriorBounds();

		if ( interior.width <= 0 || interior.height <= 0 ) return;

		Insets insets = component.getInsets();

		int textWidth = interior.width - insets.left - insets.right - interior.height / 4;

		component.setFont(Theme.fitFont(component, (textRole == null) ? TextRole.BUTTON : textRole,
			   component.getText(), textWidth, interior.height));

	}

	@Override
	protected JButton createCustomObject () {

		return new JButton() {
			@Override
			public void paintComponent ( Graphics g ) {

				buildComponent(g);

				super.paintComponent(g);

			}

			@Override
			public boolean contains ( int x, int y ) {

				return isWithinBounds(x, y);

			}
		};

	}

	@Override
	public void buildComponent ( Graphics g ) {

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		Color base = getColor();
		ButtonModel model = component.getModel();

		if ( !component.isEnabled() || !interactive ) {
			g2.setColor(base);
		} else if ( model.isPressed() ) {
			g2.setColor(base.darker());
		} else if ( model.isRollover() ) {
			g2.setColor(base.brighter());
		} else {
			g2.setColor(base);
		}

		Rectangle interior = getInteriorBounds();

		int arc = Theme.arc(Math.min(interior.height, 140), arcRatio);

		g2.fillRoundRect(interior.x, interior.y, interior.width, interior.height, arc, arc);

		g2.dispose();

	}

}
