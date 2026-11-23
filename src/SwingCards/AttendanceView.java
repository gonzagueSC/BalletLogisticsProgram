package SwingCards;

import control.PromptsService;
import Core.Utilities.Chronos;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;

public class AttendanceView extends Screen {
	
	private static final EntityField FULL_NAME = FieldRules.text("Full Name");
	private static final EntityField BIRTH_DATE = FieldRules.text("Birth Date");
	
	private Form form;
	
	public AttendanceView () {
		
		super(null, "Student Log In");
		
		setMenuButton(() -> Main.Router.showView(ViewConstants.MAIN_MENU));
		setRightButton("Admin", ButtonStyle.DANGER, () -> Main.Router.showView(ViewConstants.LOGIN_VIEW));
		
		try {
			
			form = new Form(this, "", new EntityField[]{ FULL_NAME, BIRTH_DATE });
			
			form.changeSaveButtonText("Log in");
			form.changeSaveButtonIcon(Icons.NEXT);
			form.onSubmit(values -> logStudentIn(values.get(FULL_NAME), values.get(BIRTH_DATE)));
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update () {
		
		form.clearValues();
		
	}
	
	private void logStudentIn ( String fullName, String birthDate ) {
		
		if ( fullName.isBlank() ) return;
		
		try {
			Chronos.getStandardizedDate(birthDate.strip());
		} catch ( AppWarning e ) {
			PromptsService.FailurePrompt("Enter the birth date as MM/DD/YYYY.");
			return;
		}
		
		String ID = EntityMapper.get(StudentsRegistryEntity.class).findID(fullName, birthDate);
		if ( ID == null ) {
			PromptsService.FailurePrompt("No student matches that name and birth date.");
			return;
		}
		Main.Router.showDynamicView(ViewConstants.STUDENT_VIEW, ID);
		
	}
	
}
