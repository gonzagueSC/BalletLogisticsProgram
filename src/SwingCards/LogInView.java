package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Screen;
import Core.Swing.PasswordBox;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import databaseAccess.DatabaseCore;
import databaseAccess.LogInModule;
import swingConstants.ViewConstants;
import util.Globals;

import static Core.Utilities.DataConstants.PASSWORD;
import static Core.Utilities.DataConstants.USERNAME;

public class LogInView extends Screen {
	
	private Form form;
	
	public LogInView () {
		
		super(null, "Log-in");
		
		setMenuButton(() -> {
			
			clearFields();
			
			Main.Router.showView(ViewConstants.MAIN_MENU);
			
		});
		
		try {
			
			form = new Form(this, "", 2, 1);
			
			form.setRequireFields(false);
			form.addField(USERNAME, "Username", null);
			form.addField(PASSWORD, "Password", null);
			
			form.changeSaveButtonText("Log in");
			form.changeSaveButtonIcon(Icons.NEXT);
			form.changeSaveButtonStyle(ButtonStyle.CONFIRM);
			form.onSubmit(values -> logIn(values.get(USERNAME), values.get(PASSWORD)));
			
			((PasswordBox) form.getInput(PASSWORD)).onEnter(form::submit);
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	private void logIn ( String name, String password ) {
		
		if ( LogInModule.checkForAdmin(Globals.AdminUsersAndPassword, name, DatabaseCore.hash(password)) ) {
			
			Main.Router.showView(ViewConstants.ADMIN_VIEW);
			
			clearFields();
			
		} else {
			
			Prompt.error(this, "Wrong Log-In");
			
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
	
}
