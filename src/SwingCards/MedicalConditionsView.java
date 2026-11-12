package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import databaseAccess.StudentsModule;
import swingConstants.ViewConstants;

public class MedicalConditionsView extends Screen {
	
	private static final EntityField MEDICAL_CONDITIONS = FieldRules.text("Medical Conditions");
	
	private Form form;
	
	private String studentFullName;
	private String studentBirthDate;
	private String[] studentData;
	
	public MedicalConditionsView () {
		
		super(null, "Medical Conditions");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		
		try {
			
			form = new Form(this, "", new EntityField[]{ MEDICAL_CONDITIONS });
			
			form.changeSaveButtonText("Save");
			form.changeSaveButtonIcon(Icons.CHECK);
			form.changeSaveButtonStyle(ButtonStyle.CONFIRM);
			form.onSubmit(values -> save(values.get(MEDICAL_CONDITIONS)));
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	public void Update ( String name ) {
		
		studentFullName = FieldRules.fullName(name);
		studentBirthDate = FieldRules.birthDate(name);
		
		studentData = StudentsModule.getStudentInfo(studentFullName, studentBirthDate);
		
		form.getInput(MEDICAL_CONDITIONS).setValue(studentData[5]);
		
	}
	
	private void save ( String medicalConditions ) {
		
		if ( !FieldRules.isFilled(medicalConditions) ) {
			
			Prompt.error(this, "Required Fields are missing");
			
			return;
			
		}
		
		studentData[5] = medicalConditions;
		
		StudentsModule.changeStudentMedical(studentFullName, studentBirthDate, medicalConditions);
		StudentsModule.writeToFile(studentFullName, studentBirthDate, studentData);
		
		Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW);
		
	}
	
}
