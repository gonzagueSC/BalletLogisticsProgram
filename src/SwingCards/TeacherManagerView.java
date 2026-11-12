package SwingCards;

import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

public class TeacherManagerView extends RegistryManagerView {
	
	public TeacherManagerView () {
		
		super(null, "All Teachers", () -> SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.TEACHERS));
		
		setLeftButton("Back", ButtonStyle.NAVIGATION, () -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("+ ADD NEW TEACHER", () -> DialogGenerator.createNewTeacherFrame(this));
		
		addRowAction("Remove", ButtonStyle.DANGER,
			   teacher -> SystemSettingsModule.removeSystemDetail("Teachers", teacher));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
