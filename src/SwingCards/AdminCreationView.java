package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import databaseAccess.LogInModule;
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
			form.changeSaveButtonStyle(ButtonStyle.CONFIRM);
			form.onSubmit(values -> LogInModule.createAdmin(values.get(USERNAME), values.get(PASSWORD)));
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
}
