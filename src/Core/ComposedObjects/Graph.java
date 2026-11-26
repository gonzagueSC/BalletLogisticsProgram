package Core.ComposedObjects;

import Core.Swing.UIComponent;
import Core.Utilities.DataPoint;
import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.IntConsumer;

/**
 * A line graph: evenly spaced points joined by a line, a y-axis from 0 to just above the highest value
 * (never below the minimum height), x labels under each point, the value on hover, and an optional click per point.
 */
public class Graph extends UIComponent<JPanel> {
	
	private static final int POINT_RADIUS = 5;
	
	private DataPoint[] points = new DataPoint[0];
	private double minHeight = 10;
	private IntConsumer onPointClick;
	
	public Graph ( UIComponent<?> parent ) {
		
		super(parent);
		
		component.setToolTipText("");
		component.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked ( MouseEvent e ) {
				int index = pointAt(e.getPoint());
				if ( index >= 0 && onPointClick != null ) onPointClick.accept(index);
			}
		});
		component.addMouseMotionListener(new MouseAdapter() {
			@Override
			public void mouseMoved ( MouseEvent e ) {
				boolean clickable = onPointClick != null && pointAt(e.getPoint()) >= 0;
				component.setCursor(Cursor.getPredefinedCursor(clickable ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
			}
		});
		
	}
	
	public void setData ( DataPoint[] points, double minHeight ) {
		
		this.points = points;
		this.minHeight = minHeight;
		component.repaint();
		
	}
	
	public DataPoint[] getData () {
		
		return points;
		
	}
	
	/** Called with the point's index when it is clicked; null turns clicking off. */
	public void onPointClick ( IntConsumer onPointClick ) {
		
		this.onPointClick = onPointClick;
		
	}
	
	public int getUpperBound () {
		
		double highest = 0;
		for ( DataPoint point : points ) highest = Math.max(highest, point.value());
		return (int) Math.max(Math.round(highest * 1.1), minHeight);
		
	}
	
	private Rectangle plotArea () {
		
		int w = component.getWidth(), h = component.getHeight();
		return new Rectangle(w / 20, h / 20, w - w / 10, h - h / 20 - h / 8);
		
	}
	
	private Point pointPosition ( int index ) {
		
		Rectangle plot = plotArea();
		int startX = plot.x + plot.width / 20, endX = plot.x + plot.width - plot.width / 20;
		int x = points.length == 1 ? (startX + endX) / 2 : startX + (endX - startX) * index / (points.length - 1);
		int y = plot.y + plot.height - (int) (points[index].value() / getUpperBound() * plot.height);
		return new Point(x, y);
		
	}
	
	/** The index of the point under the mouse, or -1. */
	int pointAt ( Point mouse ) {
		
		for ( int i = 0; i < points.length; i++ ) {
			if ( pointPosition(i).distance(mouse) <= POINT_RADIUS * 2 ) return i;
		}
		return -1;
		
	}
	
	@Override
	public void stylize () {
		
		component.setOpaque(false);
		
	}
	
	@Override
	protected JPanel createCustomObject () {
		
		return new JPanel(null) {
			
			@Override
			public void paintComponent ( Graphics g ) {
				super.paintComponent(g);
				buildComponent(g);
			}
			
			@Override
			public String getToolTipText ( MouseEvent e ) {
				int index = pointAt(e.getPoint());
				if ( index < 0 ) return null;
				return "<html>" + points[index].tooltip().replace("\n", "<br>") + "</html>";
			}
			
		};
		
	}
	
	@Override
	public void buildComponent ( Graphics g ) {
		
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		
		Rectangle plot = plotArea();
		Color text = Theme.onBackground();
		g2.setFont(Theme.font(TextRole.BODY, Math.max(10, component.getWidth() / 50)));
		FontMetrics fm = g2.getFontMetrics();
		
		g2.setColor(text);
		String upper = Integer.toString(getUpperBound());
		g2.drawString("0", plot.x - plot.x / 4 - fm.stringWidth("0"), plot.y + plot.height);
		g2.drawString(upper, plot.x - plot.x / 4 - fm.stringWidth(upper), plot.y + fm.getAscent());
		
		g2.setColor(Theme.decoration());
		g2.setStroke(new BasicStroke(4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		for ( int i = 0; i < points.length - 1; i++ ) {
			Point a = pointPosition(i), b = pointPosition(i + 1);
			g2.drawLine(a.x, a.y, b.x, b.y);
		}
		
		g2.setColor(text);
		g2.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2.drawLine(plot.x, plot.y + plot.height, plot.x, plot.y);
		g2.drawLine(plot.x, plot.y + plot.height, plot.x + plot.width, plot.y + plot.height);
		
		for ( int i = 0; i < points.length; i++ ) {
			Point p = pointPosition(i);
			g2.setColor(Theme.decoration());
			g2.fillOval(p.x - POINT_RADIUS, p.y - POINT_RADIUS, POINT_RADIUS * 2, POINT_RADIUS * 2);
			g2.setColor(text);
			String label = points[i].label();
			g2.drawString(label, p.x - fm.stringWidth(label) / 2, plot.y + plot.height + (int) (fm.getHeight() * 1.3));
		}
		
		g2.dispose();
		
	}
	
}
