package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.ComposedObjects.ChoiceDialog;

import java.awt.*;
import java.util.function.Consumer;

public class RoleSelectionDialog {
	
	public RoleSelectionDialog ( Window owner, String productionName, String[] roles, Consumer<String[]> onSave ) {
		
		String[] allRoles = EntityMapper.get(ProductionsRegistryEntity.class).read(productionName, p -> p.getAllRoles().toArray(String[]::new), new String[0]);
		
		boolean noRoles = allRoles.length == 0 || allRoles.length < 2 && allRoles[0].isBlank();
		
		ChoiceDialog dialog = ChoiceDialog.multiple(owner, "Select Roles", noRoles ? new String[0] : allRoles, roles,
			   onSave);
		
		if ( noRoles ) dialog.showEmptyMessage("No roles available");
		
		dialog.show();
		
	}
	
}
