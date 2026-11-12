package Core.Swing;

import javax.swing.*;
import java.awt.*;

public class LegacyComponent<T extends JComponent> extends UIComponent<JPanel> {

	private final T legacy;

	private boolean stretch = false;

	public LegacyComponent ( UIComponent<?> parent, T legacy ) {

		super(parent);

		this.legacy = legacy;

		component.add(legacy);

	}

	public T getLegacy () {

		return legacy;

	}

	public void setStretch ( boolean stretch ) {

		this.stretch = stretch;

		component.revalidate();

	}

	@Override
	public void stylize () {

		component.setOpaque(false);

	}

	@Override
	protected JPanel createCustomObject () {

		return new JPanel(null) {
			@Override
			public void doLayout () {

				if ( legacy == null ) return;

				if ( stretch || legacy.getWidth() == 0 || legacy.getHeight() == 0 ) {

					legacy.setBounds(0, 0, getWidth(), getHeight());

				} else {

					int x = Math.max(0, (getWidth() - legacy.getWidth()) / 2);
					int y = Math.max(0, (getHeight() - legacy.getHeight()) / 2);

					legacy.setLocation(x, y);

				}

			}
		};

	}

	@Override
	public void buildComponent ( Graphics g ) { }

}
