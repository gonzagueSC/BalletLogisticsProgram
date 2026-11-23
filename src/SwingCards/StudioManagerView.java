package SwingCards;

import Core.Utilities.DataConstants;
import Entities.TopLevelEntities.StudiosRegistry;
import Core.Utilities.AppError;
import Core.Databases.EntityMapper;
import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import swingConstants.ViewConstants;

public class StudioManagerView extends RegistryManagerView {
	
	public StudioManagerView () {
		
		super(null, "All Studios", () -> EntityMapper.get(StudiosRegistry.class).getOrderedIDs().toArray(String[]::new));
		
		setDisplayName(id -> EntityMapper.get(StudiosRegistry.class).<String>getFieldValue(id, DataConstants.NAME));
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("Add New Studio\u2026", () -> DialogGenerator.createNewStudioFrame(this));
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH,
			   id -> AppError.attempt(() -> EntityMapper.get(StudiosRegistry.class).deleteStudio(id)));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
