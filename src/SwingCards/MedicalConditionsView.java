package SwingCards;

import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Screen;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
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
			form.onSubmit(values -> save(values.get(MEDICAL_CONDITIONS)));
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name ) {
		
		studentFullName = FieldRules.fullName(name);
		studentBirthDate = FieldRules.birthDate(name);
		
		studentData = EntityMapper.get(StudentsRegistryEntity.class).getInfo(studentFullName, studentBirthDate);
		
		form.getInput(MEDICAL_CONDITIONS).setValue(studentData[5]);
		
	}
	
	private void save ( String medicalConditions ) {
		
		if ( !FieldRules.isFilled(medicalConditions) ) {
			
			Prompt.error(this, "Fill in the required fields marked with *.");
			
			return;
			
		}
		
		studentData[5] = medicalConditions;
		
		EntityMapper.get(StudentsRegistryEntity.class).saveInfo(studentFullName, studentBirthDate, studentData);
		
		Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW);
		
	}
	
}
