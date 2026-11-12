package SwingCards;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import databaseAccess.ProductionsModule;
import swingConstants.ViewConstants;
import util.Globals;

import javax.swing.*;
import java.io.File;
import java.util.Map;

public class NewRoleDialog extends FormDialog {
	
	private static final EntityField ROLE_NAME = FieldRules.text("Role Name");
	
	private final String productionName;
	
	public NewRoleDialog ( JFrame parent, String name ) {
		
		super(parent, "New Role", 1, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		productionName = name;
		
		try {
			
			form.addField(ROLE_NAME);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String roleName = values.get(ROLE_NAME);
		
		if ( roleName.isBlank() ) {
			
			Prompt.error(form, "Please do not leave Role Name Empty");
			
			return false;
			
		}
		
		File roles = new File(new File(Globals.ProductionsFolder, productionName), "Roles");
		
		try {
			
			ProductionsModule.checkForRole(roles, roleName);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Role already Exists");
			
			return false;
			
		}
		
		try {
			
			ProductionsModule.addRole(productionName, roleName);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Some other error occured");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.SHOW_VIEW, productionName);
		
		return true;
		
	}
	
}
