package Core.Swing;

import Core.Utilities.Theme;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

public abstract class UIComponent<T extends JComponent> {

	private static final Set<UIComponent<?>> LIVE_COMPONENTS =
		   Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

	static {

		Theme.addListener(UIComponent::refreshTheme);

	}

	protected final T component;

	protected final UIComponent<?> parent;

	public UIComponent ( UIComponent<?> parent ) {

		this.component = createCustomObject();

		this.parent = parent;

		stylize();

		LIVE_COMPONENTS.add(this);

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

	protected void applyTheme () { }

	public static void refreshTheme () {

		List<UIComponent<?>> snapshot;

		synchronized ( LIVE_COMPONENTS ) {

			snapshot = new ArrayList<>(LIVE_COMPONENTS);

		}

		for ( UIComponent<?> live : snapshot ) {

			live.applyTheme();
			live.onResize();
			live.component.repaint();

		}

	}

	public abstract void stylize ();

	protected abstract T createCustomObject ();

	public abstract void buildComponent ( Graphics g );

}
