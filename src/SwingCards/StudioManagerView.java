package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

public class StudioManagerView extends RegistryManagerView {
	
	public StudioManagerView () {
		
		super(null, "All Studios", () -> SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.STUDIOS));
		
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("Add New Studio\u2026", () -> DialogGenerator.createNewStudioFrame(this));
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, studio -> SystemSettingsModule.removeSystemDetail("Studios", studio));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
