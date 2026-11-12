package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;

public class ScrollPanel extends UIComponent<JScrollPane> {

	private static final int SCROLL_SPEED = 16;

	private final ContentHolder holder = new ContentHolder();

	private View content;

	private int contentHeight;

	private boolean card = false;

	public ScrollPanel ( UIComponent<?> parent ) {

		super(parent);

		component.setViewportView(holder);

	}

	public void setContent ( View content, int contentHeight ) {

		this.content = content;
		this.contentHeight = contentHeight;

		holder.removeAll();
		holder.add(content.getComponent());

		holder.revalidate();
		holder.repaint();

	}

	public void setContentHeight ( int contentHeight ) {

		this.contentHeight = contentHeight;

		holder.revalidate();

	}

	public View getContent () {

		return content;

	}

	public Point getScrollPosition () {

		return component.getViewport().getViewPosition();

	}

	public void setScrollPosition ( Point position ) {

		SwingUtilities.invokeLater(() -> component.getViewport().setViewPosition(position));

	}

	public void setCard ( boolean card ) {

		this.card = card;

		component.setBorder(card ? BorderFactory.createEmptyBorder(8, 8, 8, 8) : BorderFactory.createEmptyBorder());
		component.repaint();

	}

	public void setBordered ( boolean bordered ) {

		component.setBorder(bordered ? BorderFactory.createMatteBorder(Theme.BORDER_THICKNESS,
			   Theme.BORDER_THICKNESS, Theme.BORDER_THICKNESS, Theme.BORDER_THICKNESS, Theme.border()) :
			   BorderFactory.createEmptyBorder());

	}

	@Override
	public void stylize () {

		this.component.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		this.component.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
		this.component.getVerticalScrollBar().setUnitIncrement(SCROLL_SPEED);
		this.component.setOpaque(false);
		this.component.getViewport().setOpaque(false);
		this.component.setBorder(BorderFactory.createEmptyBorder());

	}

	@Override
	protected JScrollPane createCustomObject () {

		return new JScrollPane() {
			@Override
			public void paintComponent ( Graphics g ) {

				super.paintComponent(g);

				buildComponent(g);

			}
		};

	}

	@Override
	public void buildComponent ( Graphics g ) {

		if ( !card ) return;

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setColor(Theme.card());
		g2.fillRoundRect(0, 0, component.getWidth(), component.getHeight(), Theme.CARD_ARC, Theme.CARD_ARC);

		g2.dispose();

	}

	private class ContentHolder extends JPanel implements Scrollable {

		ContentHolder () {

			super(null);

			setOpaque(false);

		}

		@Override
		public void doLayout () {

			if ( content != null ) content.getComponent().setBounds(0, 0, getWidth(), getHeight());

		}

		@Override
		public Dimension getPreferredSize () {

			return new Dimension(0, contentHeight);

		}

		@Override
		public Dimension getPreferredScrollableViewportSize () {

			return getPreferredSize();

		}

		@Override
		public int getScrollableUnitIncrement ( Rectangle visibleRect, int orientation, int direction ) {

			return SCROLL_SPEED;

		}

		@Override
		public int getScrollableBlockIncrement ( Rectangle visibleRect, int orientation, int direction ) {

			return visibleRect.height;

		}

		@Override
		public boolean getScrollableTracksViewportWidth () {

			return true;

		}

		@Override
		public boolean getScrollableTracksViewportHeight () {

			return false;

		}

	}

}
