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

	private boolean raised = true;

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
		component.setBorder(BorderFactory.createEmptyBorder(0, 0, Theme.SHADOW_OFFSET, 0));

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

		component.setBorder(BorderFactory.createEmptyBorder(0, inset, Theme.SHADOW_OFFSET, inset));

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

	public void setRaised ( boolean raised ) {

		this.raised = raised;

		component.repaint();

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

		Color base = getColor();
		ButtonModel model = component.getModel();

		Color fill = base;

		if ( !component.isEnabled() ) {
			fill = Theme.blend(base, Color.GRAY, 0.35);
		} else if ( interactive && model.isPressed() ) {
			fill = Theme.pressed(base);
		} else if ( interactive && model.isRollover() ) {
			fill = Theme.hover(base);
		}

		Rectangle interior = getInteriorBounds();

		int arc = Theme.arc(Math.min(interior.height, 140), arcRatio);

		boolean pressedDown = interactive && model.isPressed();

		if ( !raised ) {

			Theme.paintCard(g2, interior, arc, fill, false);

		} else if ( component.isEnabled() && !pressedDown ) {

			Theme.paintCard(g2, interior, arc, fill, true);

		} else {

			Rectangle sunk = new Rectangle(interior.x, interior.y + Theme.SHADOW_OFFSET, interior.width,
				   interior.height - Theme.SHADOW_OFFSET);

			Theme.paintCard(g2, sunk, arc, fill, false);

		}

		g2.dispose();

	}

}
