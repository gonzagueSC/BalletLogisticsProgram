package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import swingConstants.ViewConstants;

import javax.swing.*;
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
			
			AppError.log(e);
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String roleName = values.get(ROLE_NAME);
		
		if ( roleName.isBlank() ) {
			
			form.showError(ROLE_NAME, "Enter a role name.");
			
			return false;
			
		}
		
		try {
			
			if ( EntityMapper.get(ProductionsRegistryEntity.class).getProduction(productionName).roleExists(roleName) ) throw new Exception();
			
		} catch ( Exception ex ) {
			
			form.showError(ROLE_NAME, "A role with that name already exists.");
			
			return false;
			
		}
		
		try {
			
			EntityMapper.get(ProductionsRegistryEntity.class).getProduction(productionName).addRole(roleName);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Something went wrong while saving. Try again.");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.SHOW_VIEW, productionName);
		
		return true;
		
	}
	
}
