package SwingCards;

import Entities.TopLevelEntities.StudiosRegistry;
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

public class NewStudioDialog extends FormDialog {
	
	private static final EntityField NAME = FieldRules.text("Studio Name");
	
	public NewStudioDialog ( JFrame parent ) {
		
		super(parent, "New Studio", 1, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		try {
			
			form.addField(NAME);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String name = values.get(NAME);
		
		if ( name.isBlank() ) {
			
			form.showError(NAME, "Enter a studio name.");
			
			return false;
			
		}
		
		try {
			
			if ( EntityMapper.get(StudiosRegistry.class).checkForStudio(name) ) {
				
				form.showError(NAME, "A studio with that name already exists.");
				
				return false;
				
			}
			
			EntityMapper.get(StudiosRegistry.class).createStudio(name);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Something went wrong while saving. Try again.");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.STUDIO_MANAGER_VIEW);
		
		return true;
		
	}
	
}
