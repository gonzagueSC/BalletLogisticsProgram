package Core.Swing;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;

public enum Icons {
	
	PLUS, BACK, NEXT, UP, DOWN, CHECK, CLOSE, TRASH, SEARCH, FILTER, MENU, USER, CALENDAR, LOG_OUT,
	ALERT, INFO, ERROR, SUCCESS, SETTINGS;
	
	public Icon sizedTo ( JComponent owner ) {
		
		return new VectorIcon(this, owner, null);
		
	}
	
	public Icon sizedTo ( JComponent owner, java.util.function.Supplier<Color> color ) {
		
		return new VectorIcon(this, owner, color);
		
	}
	
	void paint ( Graphics2D g2, int x, int y, int size, Color color ) {
		
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setColor(color);
		g2.setStroke(new BasicStroke(Math.max(1.8f, size / 9f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		
		float s = size;
		float l = x + s * 0.2f;
		float r = x + s * 0.8f;
		float t = y + s * 0.2f;
		float b = y + s * 0.8f;
		float cx = x + s / 2f;
		float cy = y + s / 2f;
		
		Path2D.Float path = new Path2D.Float();
		
		switch ( this ) {
			
			case PLUS -> {
				path.moveTo(cx, t); path.lineTo(cx, b);
				path.moveTo(l, cy); path.lineTo(r, cy);
			}
			case BACK -> {
				path.moveTo(r, cy); path.lineTo(l, cy);
				path.moveTo(cx - s * 0.05f, t + s * 0.05f); path.lineTo(l, cy); path.lineTo(cx - s * 0.05f, b - s * 0.05f);
			}
			case NEXT -> {
				path.moveTo(l, cy); path.lineTo(r, cy);
				path.moveTo(cx + s * 0.05f, t + s * 0.05f); path.lineTo(r, cy); path.lineTo(cx + s * 0.05f, b - s * 0.05f);
			}
			case UP -> {
				path.moveTo(l, cy + s * 0.12f); path.lineTo(cx, t + s * 0.05f); path.lineTo(r, cy + s * 0.12f);
			}
			case DOWN -> {
				path.moveTo(l, cy - s * 0.12f); path.lineTo(cx, b - s * 0.05f); path.lineTo(r, cy - s * 0.12f);
			}
			case CHECK -> {
				path.moveTo(l, cy); path.lineTo(x + s * 0.42f, b - s * 0.05f); path.lineTo(r, t + s * 0.05f);
			}
			case CLOSE -> {
				path.moveTo(l, t); path.lineTo(r, b);
				path.moveTo(r, t); path.lineTo(l, b);
			}
			case TRASH -> {
				path.moveTo(l - s * 0.05f, t + s * 0.1f); path.lineTo(r + s * 0.05f, t + s * 0.1f);
				path.moveTo(cx - s * 0.12f, t + s * 0.1f); path.lineTo(cx - s * 0.12f, t - s * 0.02f);
				path.lineTo(cx + s * 0.12f, t - s * 0.02f); path.lineTo(cx + s * 0.12f, t + s * 0.1f);
				path.moveTo(l + s * 0.05f, t + s * 0.1f); path.lineTo(l + s * 0.1f, b);
				path.lineTo(r - s * 0.1f, b); path.lineTo(r - s * 0.05f, t + s * 0.1f);
			}
			case SEARCH -> {
				g2.drawOval((int) l, (int) t, (int) (s * 0.42f), (int) (s * 0.42f));
				path.moveTo(l + s * 0.38f, t + s * 0.38f); path.lineTo(r, b);
			}
			case FILTER -> {
				path.moveTo(l, t); path.lineTo(r, t); path.lineTo(cx + s * 0.08f, cy);
				path.lineTo(cx + s * 0.08f, b); path.lineTo(cx - s * 0.08f, b - s * 0.08f);
				path.lineTo(cx - s * 0.08f, cy); path.closePath();
			}
			case MENU -> {
				path.moveTo(l, t + s * 0.05f); path.lineTo(r, t + s * 0.05f);
				path.moveTo(l, cy); path.lineTo(r, cy);
				path.moveTo(l, b - s * 0.05f); path.lineTo(r, b - s * 0.05f);
			}
			case USER -> {
				g2.drawOval((int) (cx - s * 0.15f), (int) t, (int) (s * 0.3f), (int) (s * 0.3f));
				path.moveTo(l, b); path.curveTo(l, cy, r, cy, r, b);
			}
			case CALENDAR -> {
				g2.drawRoundRect((int) l, (int) (t + s * 0.05f), (int) (s * 0.6f), (int) (s * 0.55f), (int) (s * 0.12f), (int) (s * 0.12f));
				path.moveTo(l, t + s * 0.22f); path.lineTo(r, t + s * 0.22f);
				path.moveTo(cx - s * 0.15f, t - s * 0.03f); path.lineTo(cx - s * 0.15f, t + s * 0.1f);
				path.moveTo(cx + s * 0.15f, t - s * 0.03f); path.lineTo(cx + s * 0.15f, t + s * 0.1f);
			}
			case ALERT -> {
				path.moveTo(cx, t - s * 0.05f); path.lineTo(r + s * 0.08f, b + s * 0.02f);
				path.lineTo(l - s * 0.08f, b + s * 0.02f); path.closePath();
				path.moveTo(cx, cy - s * 0.12f); path.lineTo(cx, cy + s * 0.1f);
				path.moveTo(cx, b - s * 0.1f); path.lineTo(cx, b - s * 0.09f);
			}
			case INFO -> {
				g2.drawOval((int) (l - s * 0.05f), (int) (t - s * 0.05f), (int) (s * 0.7f), (int) (s * 0.7f));
				path.moveTo(cx, cy - s * 0.02f); path.lineTo(cx, b - s * 0.12f);
				path.moveTo(cx, t + s * 0.14f); path.lineTo(cx, t + s * 0.15f);
			}
			case ERROR -> {
				g2.drawOval((int) (l - s * 0.05f), (int) (t - s * 0.05f), (int) (s * 0.7f), (int) (s * 0.7f));
				path.moveTo(cx - s * 0.13f, cy - s * 0.13f); path.lineTo(cx + s * 0.13f, cy + s * 0.13f);
				path.moveTo(cx + s * 0.13f, cy - s * 0.13f); path.lineTo(cx - s * 0.13f, cy + s * 0.13f);
			}
			case SUCCESS -> {
				g2.drawOval((int) (l - s * 0.05f), (int) (t - s * 0.05f), (int) (s * 0.7f), (int) (s * 0.7f));
				path.moveTo(cx - s * 0.15f, cy); path.lineTo(cx - s * 0.03f, cy + s * 0.12f); path.lineTo(cx + s * 0.16f, cy - s * 0.12f);
			}
			case SETTINGS -> {
				g2.drawOval((int) (cx - s * 0.12f), (int) (cy - s * 0.12f), (int) (s * 0.24f), (int) (s * 0.24f));
				for ( int spoke = 0; spoke < 8; spoke++ ) {
					double angle = spoke * Math.PI / 4;
					path.moveTo(cx + Math.cos(angle) * s * 0.2f, cy + Math.sin(angle) * s * 0.2f);
					path.lineTo(cx + Math.cos(angle) * s * 0.32f, cy + Math.sin(angle) * s * 0.32f);
				}
			}
			case LOG_OUT -> {
				path.moveTo(cx, t); path.lineTo(l, t); path.lineTo(l, b); path.lineTo(cx, b);
				path.moveTo(cx - s * 0.05f, cy); path.lineTo(r, cy);
				path.moveTo(r - s * 0.15f, cy - s * 0.15f); path.lineTo(r, cy); path.lineTo(r - s * 0.15f, cy + s * 0.15f);
			}
			
		}
		
		g2.draw(path);
		
	}
	
	private record VectorIcon( Icons icon, JComponent owner, java.util.function.Supplier<Color> color ) implements Icon {
		
		@Override
		public int getIconWidth () {
			
			return Math.max(10, (int) (owner.getFont().getSize() * 1.15));
			
		}
		
		@Override
		public int getIconHeight () {
			
			return getIconWidth();
			
		}
		
		@Override
		public void paintIcon ( Component c, Graphics g, int x, int y ) {
			
			Graphics2D g2 = (Graphics2D) g.create();
			
			icon.paint(g2, x, y, getIconWidth(), (color == null) ? c.getForeground() : color.get());
			
			g2.dispose();
			
		}
		
	}
	
}
