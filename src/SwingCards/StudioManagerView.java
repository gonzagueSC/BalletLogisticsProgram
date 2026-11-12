package SwingCards;

import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

public class StudioManagerView extends RegistryManagerView {
	
	public StudioManagerView () {
		
		super(null, "All Studios", () -> SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.STUDIOS));
		
		setLeftButton("Back", ButtonStyle.NAVIGATION, () -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("+ ADD NEW STUDIO", () -> DialogGenerator.createNewStudioFrame(this));
		
		addRowAction("Remove", ButtonStyle.DANGER, studio -> SystemSettingsModule.removeSystemDetail("Studios", studio));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
