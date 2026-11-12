package SwingCards;

import Core.ComposedObjects.Screen;
import Core.ComposedObjects.ThemeSettings;
import control.Main;
import swingConstants.ViewConstants;

public class AppearanceView extends Screen {

	public AppearanceView () {

		super(null, "Appearance");

		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));

		setBody(new ThemeSettings(this));

	}

}
