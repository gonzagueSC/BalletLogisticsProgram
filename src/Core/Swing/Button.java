package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;

public class Button extends RatioComponent<JButton> {

	public enum Role { NORMAL, PRIMARY, CANCEL, DESTRUCTIVE }

	private static final String CANCEL_ACTION = "cancelButton";

	private Role role = Role.NORMAL;

	private ButtonStyle style;

	private Color color;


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
		component.setRequestFocusEnabled(false);
		component.setHorizontalAlignment(SwingConstants.CENTER);
		component.setVerticalAlignment(SwingConstants.CENTER);
		component.setForeground(Theme.readableOn(current.background()));
		component.setBorder(BorderFactory.createEmptyBorder(0, 0, Theme.SHADOW_OFFSET, 0));

	}

	public void setStyle ( ButtonStyle style ) {

		this.style = style;
		this.color = null;

		component.repaint();

	}

	public void setRole ( Role role ) {

		this.role = role;

		switch ( role ) {
			case PRIMARY -> setStyle(ButtonStyle.FEATURED);
			case DESTRUCTIVE -> setStyle(ButtonStyle.DANGER);
			default -> { }
		}

		if ( role == Role.CANCEL ) {

			int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();

			InputMap keys = component.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);

			keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CANCEL_ACTION);
			keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_PERIOD, menuKey), CANCEL_ACTION);

			component.getActionMap().put(CANCEL_ACTION, new AbstractAction() {
				@Override
				public void actionPerformed ( java.awt.event.ActionEvent e ) {

					if ( component.isShowing() && component.isEnabled() ) component.doClick();

				}
			});

		}

		if ( role == Role.PRIMARY ) {

			component.addHierarchyListener(e -> {

				if ( (e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 ) claimDefault();

			});

			claimDefault();

		}

	}

	public Role getRole () {

		return role;

	}

	private void claimDefault () {

		JRootPane root = SwingUtilities.getRootPane(component);

		if ( root == null ) return;

		if ( component.isShowing() ) {

			root.setDefaultButton(component);

		} else if ( root.getDefaultButton() == component ) {

			root.setDefaultButton(null);

		}

	}

	public void setAccessibleLabel ( String label ) {

		component.getAccessibleContext().setAccessibleName(label);
		component.setToolTipText(label);

	}

	public void setColor ( Color color ) {

		this.color = color;

		component.repaint();

	}

	public Color getColor () {

		if ( color != null ) return color;

		return (style == null) ? ButtonStyle.CONFIRM.background() : style.background();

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

	public void setIcon ( Icons icon ) {

		component.setIcon(icon == null ? null : icon.sizedTo(component));
		component.setIconTextGap(10);

		fitText();

	}

	public void setIconOnly ( Icons icon ) {

		setText("");
		setIcon(icon);

	}

	public void setIconOnly ( Icons icon, String label ) {

		setIconOnly(icon);
		setAccessibleLabel(label);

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

		TextRole role = (textRole == null) ? TextRole.BUTTON : textRole;

		Insets insets = component.getInsets();

		int available = interior.width - insets.left - insets.right - (int) (interior.height * 0.3);
		int availableHeight = interior.height - insets.top - insets.bottom;

		int size = Math.min(role.maxSize, (int) (availableHeight * role.heightRatio));

		while ( size > Theme.MIN_FONT_SIZE ) {

			Font font = Theme.font(role, size);

			int needed = component.getFontMetrics(font).stringWidth(component.getText());

			if ( component.getIcon() != null ) needed += Math.max(10, (int) (size * 1.15)) + component.getIconTextGap();

			if ( needed <= available ) break;

			size--;

		}

		component.setFont(Theme.font(role, size));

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
		} else if ( interactive && model.isRollover() && !model.isPressed() ) {
			fill = Theme.hover(base);
		}

		Color text = Surface.textColor(base);

		if ( !text.equals(component.getForeground()) ) component.setForeground(text);

		Surface.paint(g2, getInteriorBounds(), fill, raised, interactive && model.isPressed());

		if ( interactive && component.isFocusOwner() ) Surface.paintFocusRing(g2, getInteriorBounds());

		g2.dispose();

	}

}
