package SwingCards;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import databaseAccess.ProductionsModule;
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
			
			e.printStackTrace();
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String productionName = values.get(PRODUCTION_NAME);
		
		if ( productionName.isBlank() ) {
			
			Prompt.error(form, "Please do not leave Production Name Empty");
			
			return false;
			
		}
		
		try {
			
			ProductionsModule.checkForShow(productionName);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Production already Exists");
			
			return false;
			
		}
		
		try {
			
			ProductionsModule.createProduction(productionName, values.get(END_DATE));
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Please format date as: MM/dd/yyyy");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.SHOW_DIRECTORY_VIEW);
		
		return true;
		
	}
	
}
