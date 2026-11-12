package SwingCards;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

import javax.swing.*;
import java.util.Map;

public class NewLevelDialog extends FormDialog {
	
	private static final EntityField LEVEL_NAME = FieldRules.text("Level Name");
	private static final EntityField RECOMMENDED_HOURS = FieldRules.text("Recommended Hours to be Promoted");
	private static final EntityField REQUIRED_CLASSES = FieldRules.text("Required Classes Per Week");
	
	public NewLevelDialog ( JFrame parent ) {
		
		super(parent, "New Level", 3, 1, DEFAULT_WIDTH, DEFAULT_HEIGHT);
		
		try {
			
			form.addField(LEVEL_NAME);
			form.addField(RECOMMENDED_HOURS);
			form.addField(REQUIRED_CLASSES);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String levelName = values.get(LEVEL_NAME);
		
		if ( levelName.isBlank() ) {
			
			Prompt.error(form, "Please do not leave Level Name Empty");
			
			return false;
			
		}
		
		double recommendedHours;
		double requiredClasses;
		
		try {
			
			recommendedHours = Double.parseDouble(values.get(RECOMMENDED_HOURS));
			requiredClasses = Double.parseDouble(values.get(REQUIRED_CLASSES));
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Please use only Numbers for measurements");
			
			return false;
			
		}
		
		try {
			
			if ( SystemSettingsModule.checkForSystemDetail(SystemSettingsModule.LEVELS, levelName) ) {
				
				Prompt.error(form, "Level already Exists");
				
				return false;
				
			}
			
			SystemSettingsModule.addSystemDetail(SystemSettingsModule.LEVELS,
				   levelName + ", " + recommendedHours + ", " + requiredClasses);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Some other error occured");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.LEVEL_MANAGER_VIEW);
		
		return true;
		
	}
	
}
