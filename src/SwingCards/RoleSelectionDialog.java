package SwingCards;

import Core.ComposedObjects.ChoiceDialog;
import databaseAccess.ProductionsModule;

import java.awt.*;
import java.util.function.Consumer;

public class RoleSelectionDialog {
	
	public RoleSelectionDialog ( Window owner, String productionName, String[] roles, Consumer<String[]> onSave ) {
		
		String[] allRoles = ProductionsModule.getAllRolesByProduction(productionName);
		
		boolean noRoles = allRoles.length == 0 || allRoles.length < 2 && allRoles[0].isBlank();
		
		ChoiceDialog dialog = ChoiceDialog.multiple(owner, "Select Roles", noRoles ? new String[0] : allRoles, roles,
			   onSave);
		
		if ( noRoles ) dialog.showEmptyMessage("No roles available");
		
		dialog.show();
		
	}
	
}
