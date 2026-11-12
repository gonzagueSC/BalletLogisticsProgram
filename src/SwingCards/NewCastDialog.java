package SwingCards;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import databaseAccess.DatabaseCore;
import databaseAccess.ProductionsModule;
import swingConstants.ViewConstants;
import util.Globals;

import javax.swing.*;
import java.io.File;
import java.util.Map;

public class NewCastDialog extends FormDialog {
	
	private static final EntityField CAST_NAME = FieldRules.text("Cast Name");
	
	private final String productionName;
	
	public NewCastDialog ( JFrame parent, String name ) {
		
		super(parent, "New Cast", 1, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		productionName = name;
		
		try {
			
			form.addField(CAST_NAME);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String castName = values.get(CAST_NAME);
		
		if ( castName.isBlank() ) {
			
			Prompt.error(form, "Please do not leave Cast Name Empty");
			
			return false;
			
		}
		
		File cast = new File(new File(Globals.ProductionsFolder, productionName), "Casts");
		
		try {
			
			ProductionsModule.checkForCast(cast, castName);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Cast already Exists");
			
			return false;
			
		}
		
		try {
			
			DatabaseCore.writeToDatabase(cast, castName);
			ProductionsModule.UpdateProductions();
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Some other error occured");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.SHOW_VIEW, productionName);
		
		return true;
		
	}
	
}
