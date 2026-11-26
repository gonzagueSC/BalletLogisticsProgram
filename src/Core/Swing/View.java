package Core.Swing;

import Core.Utilities.AppError;

import Core.Utilities.AppWarning;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static Core.Utilities.SwingConstants.*;

public class View extends UIComponent<JPanel> {

	private record Placement( UIComponent<?> component, int x, int y, int spanX, int spanY ) { }

	private final List<Placement> placements = new ArrayList<>();

	private final int[] RATIOS_X;
	private final int[] RATIOS_Y;
	private int TOTAL_WEIGHT_X;
	private int TOTAL_WEIGHT_Y;
	private int SCREEN_WIDTH;
	private int SCREEN_HEIGHT;
	private double PADDING_X;
	private double PADDING_Y;
	private double VIEW_PADDING_X;
	private double VIEW_PADDING_Y;
	private double TOTAL_AREA_X;
	private double TOTAL_AREA_Y;

	private double outerPaddingPercent = PADDING_PERCENTAGE;
	private double gapPercent = BORDER_PADDING;
	
	private int fixedOuterPadding = -1;
	private int fixedGap = -1;

	private Supplier<Color> fill = null;
	private Supplier<Color> gradientEnd = null;
	private int cornerRadius = 0;

	public View ( UIComponent<?> parent, int[] X, int[] Y ) {

		RATIOS_X = X;
		RATIOS_Y = Y;

		super(parent);

	}

	public View ( UIComponent<?> parent, UIComponent<?>[][] components, int[] X, int[] Y ) throws AppWarning {

		this(parent, X, Y);

		for ( int x = 0; x < components.length; x++ ) {

			for ( int y = 0; y < components[x].length; y++ ) {

				if ( components[x][y] != null ) add(components[x][y], x + 1, y + 1);

			}

		}

	}

	public int getXLength () {

		return RATIOS_X.length;

	}

	public int getYLength () {

		return RATIOS_Y.length;

	}

	public void setPadding ( double outerPercent, double gapPercent ) {

		this.outerPaddingPercent = outerPercent;
		this.gapPercent = gapPercent;

		this.fixedOuterPadding = -1;
		this.fixedGap = -1;

		component.revalidate();

	}

	public void setFixedPadding ( int outerPixels, int gapPixels ) {

		this.fixedOuterPadding = outerPixels;
		this.fixedGap = gapPixels;

		component.revalidate();

	}

	public void setFill ( Color fill ) {

		setFill(() -> fill);

	}

	public void setFill ( Supplier<Color> fill ) {

		this.fill = fill;
		this.gradientEnd = null;

		component.repaint();

	}

	public void setGradient ( Color top, Color bottom ) {

		setGradient(() -> top, () -> bottom);

	}

	public void setGradient ( Supplier<Color> top, Supplier<Color> bottom ) {

		this.fill = top;
		this.gradientEnd = bottom;

		component.repaint();

	}

	public Color getFill () {

		return (fill == null) ? null : fill.get();

	}

	public int getCornerRadius () {

		return cornerRadius;

	}

	public void setCornerRadius ( int cornerRadius ) {

		this.cornerRadius = cornerRadius;

		component.repaint();

	}

	public void add ( UIComponent<?> newComponent, int X, int Y ) throws AppWarning {

		add(newComponent, X, Y, 1, 1);

	}

	public void add ( UIComponent<?> newComponent, int X, int Y, int spanX, int spanY ) throws AppWarning {

		ValidatePos(true, X);
		ValidatePos(false, Y);
		ValidatePos(true, X + spanX - 1);
		ValidatePos(false, Y + spanY - 1);

		Placement existing = findPlacement(X, Y);

		if ( existing != null ) remove(existing.component());

		placements.add(new Placement(newComponent, X, Y, spanX, spanY));

		component.add(newComponent.getComponent());

		component.revalidate();
		component.repaint();

	}

	public void remove ( UIComponent<?> oldComponent ) {

		placements.removeIf(placement -> placement.component() == oldComponent);

		component.remove(oldComponent.getComponent());

		component.revalidate();
		component.repaint();

	}

	@Override
	public void clear () {

		placements.clear();

		super.clear();

		component.revalidate();
		component.repaint();

	}

	public UIComponent<?> getComponentAt ( int X, int Y ) {

		Placement placement = findPlacement(X, Y);

		return (placement == null) ? null : placement.component();

	}

	private Placement findPlacement ( int X, int Y ) {

		for ( Placement placement : placements ) {

			if ( placement.x() == X && placement.y() == Y ) return placement;

		}

		return null;

	}

	public void refreshLayout () {

		component.revalidate();
		component.repaint();

	}

	protected void layoutChildren () {

		calculate();

		for ( Placement placement : placements ) {

			try {

				int lastX = placement.x() + placement.spanX() - 1;
				int lastY = placement.y() + placement.spanY() - 1;

				int x = calculateX(placement.x());
				int y = calculateY(placement.y());
				int width = calculateX(lastX) + calculateWidth(lastX) - x;
				int height = calculateY(lastY) + calculateHeight(lastY) - y;

				placement.component().setBounds(x, y, width, height);

			} catch ( AppWarning e ) {

				AppError.log(e);

			}

		}

	}

	public void calculate () {

		int calculateWeightX = 0;

		for ( int weight : RATIOS_X ) {
			calculateWeightX += weight;
		}

		TOTAL_WEIGHT_X = calculateWeightX;

		int calculateWeightY = 0;

		for ( int weight : RATIOS_Y ) {
			calculateWeightY += weight;
		}

		TOTAL_WEIGHT_Y = calculateWeightY;

		SCREEN_WIDTH = this.getComponent().getWidth();
		SCREEN_HEIGHT = this.getComponent().getHeight();

		if ( fixedOuterPadding >= 0 ) {

			PADDING_X = fixedOuterPadding;
			PADDING_Y = fixedOuterPadding;

			VIEW_PADDING_X = fixedGap;
			VIEW_PADDING_Y = fixedGap;

		} else {

			PADDING_X = (outerPaddingPercent * SCREEN_WIDTH) / 100.0;
			PADDING_Y = (outerPaddingPercent * SCREEN_HEIGHT) / 100.0;

			VIEW_PADDING_X = (gapPercent * SCREEN_WIDTH) / 100.0;
			VIEW_PADDING_Y = (gapPercent * SCREEN_HEIGHT) / 100.0;

		}

		TOTAL_AREA_X = SCREEN_WIDTH - 2 * PADDING_X - VIEW_PADDING_X * (RATIOS_X.length - 1);
		TOTAL_AREA_Y = SCREEN_HEIGHT - 2 * PADDING_Y - VIEW_PADDING_Y * (RATIOS_Y.length - 1);

	}

	public int calculatePos ( boolean hor, int Pos ) throws AppWarning {

		ValidatePos(hor, Pos);

		double totalArea = (hor) ? TOTAL_AREA_X : TOTAL_AREA_Y;

		double totalWeightBefore = 0;

		for ( int i = 0; i < Pos - 1; i++ ) {

			totalWeightBefore += (hor) ? RATIOS_X[i] : RATIOS_Y[i];

		}

		double areaToAdd = (totalArea * totalWeightBefore) / ((hor) ? TOTAL_WEIGHT_X : TOTAL_WEIGHT_Y);

		return (int) (((hor) ? PADDING_X : PADDING_Y) + ((hor) ? VIEW_PADDING_X : VIEW_PADDING_Y) * (Pos - 1) + areaToAdd);

	}

	public int calculateX ( int X ) throws AppWarning {

		return calculatePos(true, X);

	}

	public int calculateY ( int Y ) throws AppWarning {

		return calculatePos(false, Y);

	}

	public int calculateSize ( boolean hor, int Pos ) throws AppWarning {

		int correctedPos = Pos - 1;

		ValidatePos(hor, Pos);

		double totalArea = (hor) ? TOTAL_AREA_X : TOTAL_AREA_Y;
		int totalWeight = hor ? TOTAL_WEIGHT_X : TOTAL_WEIGHT_Y;

		double individualWeightSize = totalArea / totalWeight;

		return (int) (individualWeightSize * (hor ? RATIOS_X[correctedPos] : RATIOS_Y[correctedPos]));

	}

	public int calculateWidth ( int X ) throws AppWarning {

		return calculateSize(true, X);

	}

	public int calculateHeight ( int Y ) throws AppWarning {

		return calculateSize(false, Y);

	}

	public void ValidatePos ( boolean hor, int Pos ) throws AppWarning {

		if ( hor && Pos > RATIOS_X.length || !hor && Pos > RATIOS_Y.length || Pos < 1 )
			throw new AppWarning("Position is out of Bounds");

	}

	@Override
	public void stylize () {

		this.component.setOpaque(false);

	}

	@Override
	protected JPanel createCustomObject () {

		return new JPanel(null) {

			@Override
			public void doLayout () {

				layoutChildren();

			}

			@Override
			public void paintComponent ( Graphics g ) {

				super.paintComponent(g);

				buildComponent(g);

			}
		};

	}

	@Override
	public void buildComponent ( Graphics g ) {

		if ( fill == null ) return;

		Graphics2D g2 = (Graphics2D) g.create();

		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		if ( gradientEnd == null ) {
			g2.setColor(fill.get());
		} else {
			g2.setPaint(new GradientPaint(0, 0, fill.get(), 0, component.getHeight(), gradientEnd.get()));
		}

		g2.fillRoundRect(0, 0, component.getWidth(), component.getHeight(), cornerRadius, cornerRadius);

		g2.dispose();

	}

}
