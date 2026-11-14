package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

public class TeacherManagerView extends RegistryManagerView {
	
	public TeacherManagerView () {
		
		super(null, "All Teachers", () -> SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.TEACHERS));
		
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("Add New Teacher\u2026", () -> DialogGenerator.createNewTeacherFrame(this));
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH,
			   teacher -> SystemSettingsModule.removeSystemDetail("Teachers", teacher));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
