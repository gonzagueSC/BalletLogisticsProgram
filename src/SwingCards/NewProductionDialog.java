package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.FormDialog;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import swingConstants.ViewConstants;

import javax.swing.*;
import java.util.Map;

public class NewProductionDialog extends FormDialog {
	
	private static final EntityField PRODUCTION_NAME = FieldRules.text("Production Name");
	private static final EntityField END_DATE = FieldRules.text("Production End");
	
	public NewProductionDialog ( JFrame parent ) {
		
		super(parent, "New Production", 2, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		try {
			
			form.addField(PRODUCTION_NAME);
			form.addField(END_DATE);
			
			((TextField) form.getInput(END_DATE)).setPlaceholder("MM/dd/yyyy");
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String productionName = values.get(PRODUCTION_NAME);
		
		if ( productionName.isBlank() ) {
			
			form.showError(PRODUCTION_NAME, "Enter a production name.");
			
			return false;
			
		}
		
		try {
			
			if ( EntityMapper.get(ProductionsRegistryEntity.class).productionExists(productionName) ) throw new Exception();
			
		} catch ( Exception ex ) {
			
			form.showError(PRODUCTION_NAME, "A production with that name already exists.");
			
			return false;
			
		}
		
		try {
			
			EntityMapper.get(ProductionsRegistryEntity.class).createProduction(productionName, values.get(END_DATE));
			
		} catch ( Exception ex ) {
			
			form.showError(END_DATE, "Enter the date as MM/DD/YYYY.");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.SHOW_DIRECTORY_VIEW);
		
		return true;
		
	}
	
}
