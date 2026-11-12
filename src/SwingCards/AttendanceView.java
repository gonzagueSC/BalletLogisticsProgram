package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import databaseAccess.LogInModule;
import swingConstants.ViewConstants;

public class AttendanceView extends Screen {
	
	private static final EntityField FULL_NAME = FieldRules.text("Full Name");
	private static final EntityField BIRTH_DATE = FieldRules.text("Birth Date");
	
	private Form form;
	
	public AttendanceView () {
		
		super(null, "Student Log-In");
		
		setMenuButton(() -> Main.Router.showView(ViewConstants.MAIN_MENU));
		setRightButton("Admin", ButtonStyle.DANGER, () -> Main.Router.showView(ViewConstants.LOGIN_VIEW));
		
		try {
			
			form = new Form(this, "", new EntityField[]{ FULL_NAME, BIRTH_DATE });
			
			form.changeSaveButtonText("Log in");
			form.changeSaveButtonIcon(Icons.NEXT);
			form.changeSaveButtonStyle(ButtonStyle.CONFIRM);
			form.onSubmit(values -> LogInModule.LogStudentIn(values.get(FULL_NAME), values.get(BIRTH_DATE)));
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	public void Update () {
		
		form.clearValues();
		
	}
	
}
