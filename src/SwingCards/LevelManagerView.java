package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

public class LevelManagerView extends RegistryManagerView {
	
	public LevelManagerView () {
		
		super(null, "All Levels", () -> SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.LEVELS));
		
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setHint("Higher in the list means a more advanced level.");
		setAddButton("Add New Level\u2026", () -> DialogGenerator.createNewLevelFrame(this));
		
		setDisplayName(level -> level.split(", ")[0]);
		
		setMoveActions(level -> SystemSettingsModule.moveSystemDetailUp("Levels", level),
			   level -> SystemSettingsModule.moveSystemDetailDown("Levels", level));
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, level -> SystemSettingsModule.removeSystemDetail("Levels", level));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
