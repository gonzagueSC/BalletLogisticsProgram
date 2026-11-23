package SwingCards;

import Core.Utilities.DataConstants;
import Entities.TopLevelEntities.LevelsRegistry;
import Core.Utilities.AppError;
import Core.Databases.EntityMapper;
import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import swingConstants.ViewConstants;

public class LevelManagerView extends RegistryManagerView {
	
	public LevelManagerView () {
		
		super(null, "All Levels", () -> EntityMapper.get(LevelsRegistry.class).getOrderedIDs().toArray(String[]::new));
		
		setDisplayName(id -> EntityMapper.get(LevelsRegistry.class).<String>getFieldValue(id, DataConstants.NAME));
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setHint("Higher in the list means a more advanced level.");
		setAddButton("Add New Level\u2026", () -> DialogGenerator.createNewLevelFrame(this));
		
		
		
		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		setMoveActions(id -> AppError.attempt(() -> levels.swapUp(id)), id -> AppError.attempt(() -> levels.swapDown(id)));
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, id -> AppError.attempt(() -> levels.deleteLevel(id)));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
