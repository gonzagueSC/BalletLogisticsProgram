package Core.Swing;

import Core.Utilities.Theme;
import Core.Utilities.Theme.Look;

import java.awt.*;

public final class Surface {
	
	private static final Color HIGHLIGHT = new Color(255, 255, 255, 110);
	private static final Color INNER_SHADOW = new Color(0, 0, 0, 35);
	
	private Surface () { }
	
	public static int pillArc ( Rectangle area ) {
		
		return Math.min(area.width, area.height);
		
	}
	
	public static final int OUTLINE_FILL_ALPHA = 12;
	
	public static Color textColor ( Color base ) {
		
		if ( Theme.getLook() != Look.OUTLINE_PILL ) return Theme.readableOn(base);
		
		double tint = OUTLINE_FILL_ALPHA / 255.0;
		
		return Theme.readableOnAll(Theme.blend(Theme.cardBackground(), base, tint),
			   Theme.blend(Theme.backgroundBottom(), base, tint));
		
	}
	
	public static void paint ( Graphics2D g2, Rectangle area, Color base, boolean raised, boolean pressed ) {
		
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		
		Look look = Theme.getLook();
		
		boolean shadow = raised && !pressed && look != Look.OUTLINE_PILL;
		
		int offset = (raised && pressed && look != Look.OUTLINE_PILL) ? Theme.SHADOW_OFFSET : 0;
		int height = raised && look != Look.OUTLINE_PILL ? area.height - Theme.SHADOW_OFFSET : area.height;
		
		Rectangle body = new Rectangle(area.x, area.y + offset, area.width, height);
		
		int arc = pillArc(body);
		
		if ( shadow ) {
			
			g2.setColor(Theme.SHADOW);
			g2.fillRoundRect(body.x, body.y + Theme.SHADOW_OFFSET, body.width, body.height, arc, arc);
			
		}
		
		switch ( look ) {
			
			case GLOSSY_PILL -> {
				
				g2.setPaint(new GradientPaint(0, body.y, Theme.blend(base, Color.WHITE, 0.35), 0,
					   body.y + body.height, Theme.blend(base, Color.BLACK, 0.1)));
				g2.fillRoundRect(body.x, body.y, body.width, body.height, arc, arc);
				
				Shape oldClip = g2.getClip();
				
				g2.clipRect(body.x, body.y, body.width, body.height / 2);
				g2.setColor(HIGHLIGHT);
				g2.setStroke(new BasicStroke(1.5f));
				g2.drawRoundRect(body.x + 1, body.y + 1, body.width - 3, body.height - 3, arc, arc);
				g2.setClip(oldClip);
				
			}
			
			case OUTLINE_PILL -> {
				
				g2.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), pressed ? 120 : OUTLINE_FILL_ALPHA));
				g2.fillRoundRect(body.x, body.y, body.width, body.height, arc, arc);
				
				g2.setColor(Theme.blend(base, Color.WHITE, 0.25));
				g2.setStroke(new BasicStroke(2.5f));
				g2.drawRoundRect(body.x + 1, body.y + 1, body.width - 3, body.height - 3, arc, arc);
				
			}
			
			default -> {
				
				g2.setColor(base);
				g2.fillRoundRect(body.x, body.y, body.width, body.height, arc, arc);
				
			}
			
		}
		
	}
	
	public static void paintInput ( Graphics2D g2, Rectangle area, Color fill, boolean focused ) {
		
		paintInput(g2, area, fill, focused, pillArc(area));
		
	}
	
	/** Same as the pill input, with a fixed corner radius (for tall inputs such as TextArea). */
	public static void paintInput ( Graphics2D g2, Rectangle area, Color fill, boolean focused, int arc ) {
		
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		
		g2.setColor(fill);
		g2.fillRoundRect(area.x, area.y, area.width, area.height, arc, arc);
		
		if ( Theme.getLook() == Look.GLOSSY_PILL ) {
			
			Shape oldClip = g2.getClip();
			
			g2.clip(new java.awt.geom.RoundRectangle2D.Float(area.x, area.y, area.width, area.height, arc, arc));
			g2.setPaint(new GradientPaint(0, area.y, INNER_SHADOW, 0, area.y + area.height / 2f,
				   new Color(0, 0, 0, 0)));
			g2.fillRect(area.x, area.y, area.width, area.height / 2);
			g2.setClip(oldClip);
			
		}
		
		boolean outline = Theme.getLook() == Look.OUTLINE_PILL;
		
		g2.setColor(focused ? Theme.focusRing() : outline ? Theme.decoration() : Theme.INPUT_OUTLINE);
		g2.setStroke(new BasicStroke(focused ? 3f : outline ? 2.5f : 1.5f));
		g2.drawRoundRect(area.x + 1, area.y + 1, area.width - 3, area.height - 3, arc, arc);
		
	}
	
	public static void paintFocusRing ( Graphics2D g2, Rectangle area ) {

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		int arc = pillArc(area);

		g2.setColor(Theme.focusRing());
		g2.setStroke(new BasicStroke(3f));
		g2.drawRoundRect(area.x + 1, area.y + 1, area.width - 3, area.height - 3, arc, arc);

	}

}
