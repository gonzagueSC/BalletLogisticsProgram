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

public class NewTeacherDialog extends FormDialog {
	
	private static final EntityField NAME = FieldRules.text("Teacher Name");
	
	public NewTeacherDialog ( JFrame parent ) {
		
		super(parent, "New Teacher", 1, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		try {
			
			form.addField(NAME);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String name = values.get(NAME);
		
		if ( name.isBlank() ) {
			
			Prompt.error(form, "Please do not leave Teacher Name Empty");
			
			return false;
			
		}
		
		try {
			
			if ( SystemSettingsModule.checkForSystemDetail(SystemSettingsModule.TEACHERS, name) ) {
				
				Prompt.error(form, "Teacher already Exists");
				
				return false;
				
			}
			
			SystemSettingsModule.addSystemDetail(SystemSettingsModule.TEACHERS, name);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Some other error occured");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.TEACHER_MANAGER_VIEW);
		
		return true;
		
	}
	
}
