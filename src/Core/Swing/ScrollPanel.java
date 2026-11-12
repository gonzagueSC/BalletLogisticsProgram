package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;

public class ScrollPanel extends UIComponent<JScrollPane> {

	private static final int SCROLL_SPEED = 16;

	private final ContentHolder holder = new ContentHolder();

	private View content;

	private int contentHeight;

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

	public void setBordered ( boolean bordered ) {

		component.setBorder(bordered ? BorderFactory.createMatteBorder(Theme.BORDER_THICKNESS,
			   Theme.BORDER_THICKNESS, Theme.BORDER_THICKNESS, Theme.BORDER_THICKNESS, Theme.BORDER) :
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
	public void buildComponent ( Graphics g ) { }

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

			return getParent() != null && getParent().getHeight() > contentHeight;

		}

	}

}
