package SwingCards;

import Core.Utilities.DataConstants;
import Entities.TopLevelEntities.AdminRegistry;
import Core.Utilities.AppError;
import Core.Databases.EntityMapper;
import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;

public class AdminManagerView extends RegistryManagerView {
	
	public AdminManagerView () {
		
		super(null, "All Admins", () -> EntityMapper.get(AdminRegistry.class).getOrderedIDs().toArray(String[]::new));
		
		setDisplayName(id -> EntityMapper.get(AdminRegistry.class).<String>getFieldValue(id, DataConstants.USERNAME));
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("Add New Admin\u2026", () -> Main.Router.showView(ViewConstants.ADMIN_CREATION_VIEW));
		
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH,
			   id -> AppError.attempt(() -> EntityMapper.get(AdminRegistry.class).deleteRegister(id)));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
