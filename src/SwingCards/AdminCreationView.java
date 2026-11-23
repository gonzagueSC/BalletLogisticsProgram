package SwingCards;

import Core.ComposedObjects.Prompt;
import Entities.TopLevelEntities.AdminRegistry;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import control.Main;
import swingConstants.ViewConstants;

import static Core.Utilities.DataConstants.PASSWORD;
import static Core.Utilities.DataConstants.USERNAME;

public class AdminCreationView extends Screen {
	
	public AdminCreationView () {
		
		super(null, "New Admin");
		
		setBackButton(() -> Main.Router.showDynamicView(ViewConstants.ADMIN_MANAGER_VIEW));
		
		try {
			
			Form form = new Form(this, "", 2, 1);
			
			form.setRequireFields(false);
			form.addField(USERNAME, "Username", null);
			form.addField(PASSWORD, "Password", null);
			
			form.changeSaveButtonText("Create Account");
			form.changeSaveButtonIcon(Icons.USER);
			form.onSubmit(values -> createAdmin(values.get(USERNAME), values.get(PASSWORD)));
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	private void createAdmin ( String name, String password ) {
		
		if ( name.isBlank() || password.isBlank() ) {
			Prompt.error(this, "Enter a username and a password.");
			return;
		}
		if ( name.strip().contains(" ") ) {
			Prompt.error(this, "Usernames can’t contain spaces.");
			return;
		}
		
		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		if ( admins.checkForAdmin(name.strip()) ) {
			Prompt.error(this, "An admin with that username already exists.");
			return;
		}
		
		AppError.attempt(() -> {
			admins.createAdmin(name.strip(), password);
			Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW);
		});
		
	}
	
}
