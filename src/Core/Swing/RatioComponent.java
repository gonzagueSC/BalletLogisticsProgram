package Core.Swing;

import javax.swing.*;
import java.awt.*;

public abstract class RatioComponent<T extends JComponent> extends UIComponent<T> {

	private int REF_X = -1;
	private int REF_Y = -1;
	private int REF_WIDTH = -1;
	private int REF_HEIGHT = -1;

	private int INTERIOR_X = 0;
	private int INTERIOR_Y = 0;
	private int INTERIOR_WIDTH = -1;
	private int INTERIOR_HEIGHT = -1;

	public RatioComponent ( UIComponent<?> parent ) {

		super(parent);

	}

	public RatioComponent ( UIComponent<?> parent, int RefX, int RefY ) {

		this(parent, RefX, RefY, RefX, RefY);

	}

	public RatioComponent ( UIComponent<?> parent, int RefX, int RefY, int RefWidth, int RefHeight ) {

		this(parent);

		REF_X = RefX;
		REF_Y = RefY;
		REF_WIDTH = RefWidth;
		REF_HEIGHT = RefHeight;

	}

	public void setInteriorPos ( int X, int Y ) {

		INTERIOR_X = X;
		INTERIOR_Y = Y;

		applyInteriorMargins();

	}

	public void setInteriorSize ( int width, int height ) {

		INTERIOR_WIDTH = width;
		INTERIOR_HEIGHT = height;

		applyInteriorMargins();

	}

	public boolean hasInterior () {

		return REF_X > 0 && REF_Y > 0 && REF_WIDTH > 0 && REF_HEIGHT > 0;

	}

	public Rectangle getInteriorBounds () {

		int width = component.getWidth();
		int height = component.getHeight();

		if ( !hasInterior() ) return new Rectangle(0, 0, width, height);

		int x = width * INTERIOR_X / REF_X;
		int y = height * INTERIOR_Y / REF_Y;

		int interiorWidth = (INTERIOR_WIDTH < 0) ? width - x : width * INTERIOR_WIDTH / REF_WIDTH;
		int interiorHeight = (INTERIOR_HEIGHT < 0) ? height - y : height * INTERIOR_HEIGHT / REF_HEIGHT;

		return new Rectangle(x, y, interiorWidth, interiorHeight);

	}

	public boolean isWithinBounds ( int x, int y ) {

		return getInteriorBounds().contains(x, y);

	}

	@Override
	protected void onResize () {

		applyInteriorMargins();

	}

	private void applyInteriorMargins () {

		if ( !hasInterior() ) return;

		Rectangle interior = getInteriorBounds();

		int top = interior.y;
		int left = interior.x;
		int bottom = component.getHeight() - interior.y - interior.height;
		int right = component.getWidth() - interior.x - interior.width;

		component.setBorder(BorderFactory.createEmptyBorder(top, left, Math.max(0, bottom), Math.max(0, right)));

	}

}
