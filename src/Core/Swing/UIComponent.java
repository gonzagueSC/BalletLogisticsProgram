package Core.Swing;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

public abstract class UIComponent<T extends JComponent> {

	protected final T component;

	protected final UIComponent<?> parent;

	public UIComponent ( UIComponent<?> parent ) {

		this.component = createCustomObject();

		this.parent = parent;

		stylize();

		component.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized ( ComponentEvent e ) {

				onResize();

			}
		});

	}

	public void Update () {

		this.stylize();

		component.revalidate();
		component.repaint();

	}

	public UIComponent<?> getParent () {

		return parent;

	}

	public void setPos ( int X, int Y ) {

		this.component.setLocation(X, Y);

	}

	public void setSize ( int width, int height ) {

		this.component.setSize(width, height);

	}

	public void setBounds ( int X, int Y, int width, int height ) {

		this.component.setBounds(X, Y, width, height);

	}

	public void setVisible ( boolean visible ) {

		this.component.setVisible(visible);

	}

	public void add ( JComponent newComponent ) {

		this.component.add(newComponent);

	}

	public void clear () {

		this.component.removeAll();

	}

	public T getComponent () {

		return component;

	}

	protected void onResize () { }

	public abstract void stylize ();

	protected abstract T createCustomObject ();

	public abstract void buildComponent ( Graphics g );

}
