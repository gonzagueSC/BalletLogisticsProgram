package SwingCards;

import Entities.TopLevelEntities.AdminRegistry;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Screen;
import Core.Swing.PasswordBox;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import swingConstants.ViewConstants;

import static Core.Utilities.DataConstants.PASSWORD;
import static Core.Utilities.DataConstants.USERNAME;

public class LogInView extends Screen {
	
	private Form form;
	
	public LogInView () {
		
		super(null, "Log In");
		
		setMenuButton(() -> {
			
			clearFields();
			
			Main.Router.showView(ViewConstants.MAIN_MENU);
			
		});
		
		try {
			
			form = new Form(this, "", 2, 1);
			
			form.setRequireFields(false);
			form.addField(USERNAME, "Username", null);
			form.addField(PASSWORD, "Password", null);
			
			form.changeSaveButtonText("Log In");
			form.changeSaveButtonIcon(Icons.NEXT);
			form.onSubmit(values -> logIn(values.get(USERNAME), values.get(PASSWORD)));
			
			((PasswordBox) form.getInput(PASSWORD)).onEnter(form::submit);
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	private void logIn ( String name, String password ) {
		
		if ( isValidAdmin(name, password) ) {
			
			Main.Router.showView(ViewConstants.ADMIN_VIEW);
			
			clearFields();
			
		} else {
			
			Prompt.error(this, "The username or password is incorrect.");
			
			form.getInput(PASSWORD).setValue("");
			
		}
		
	}
	
	private void clearFields () {
		
		form.getInput(USERNAME).setValue("");
		form.getInput(PASSWORD).setValue("");
		
	}
	
	public void Update () {
		
		clearFields();
		
	}
	
	private boolean isValidAdmin ( String name, String password ) {
		
		try {
			return EntityMapper.get(AdminRegistry.class).isValidAdmin(name.strip(), password);
		} catch ( Exception e ) {
			AppError.report(e);
			return false;
		}
		
	}
	
}
