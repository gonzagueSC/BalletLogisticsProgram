package SwingCards;

import Core.Utilities.DataConstants;
import Entities.TopLevelEntities.TeachersRegistry;
import Core.Utilities.AppError;
import Core.Databases.EntityMapper;
import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import swingConstants.ViewConstants;

public class TeacherManagerView extends RegistryManagerView {
	
	public TeacherManagerView () {
		
		super(null, "All Teachers", () -> EntityMapper.get(TeachersRegistry.class).getOrderedIDs().toArray(String[]::new));
		
		setDisplayName(id -> EntityMapper.get(TeachersRegistry.class).getFullName(id));
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("Add New Teacher\u2026", () -> DialogGenerator.createNewTeacherFrame(this));
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH,
			   id -> AppError.attempt(() -> EntityMapper.get(TeachersRegistry.class).deleteTeacher(id)));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
