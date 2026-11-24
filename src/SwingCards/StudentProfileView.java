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
import control.ViewConstants;
import Core.Utilities.Globals;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

public class StudentProfileView extends Screen {
	
	private static final EntityField FIRST_NAME = FieldRules.text(Globals.StudentInfo[0]);
	private static final EntityField LAST_NAME = FieldRules.text(Globals.StudentInfo[1]);
	private static final EntityField EMAIL = FieldRules.text(Globals.StudentInfo[3]);
	private static final EntityField DATE_OF_BIRTH = FieldRules.text(Globals.StudentInfo[6]);
	private static final EntityField GENDER = FieldRules.text(Globals.StudentInfo[7]);
	private static final EntityField ADDRESS = FieldRules.text(Globals.StudentInfo[9]);
	
	private Form form;
	
	private String name;
	private String studentFullName;
	private String studentBirthDate;
	private String[] studentData;
	
	public StudentProfileView () {
		
		super(null, "Student Profile");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		
		try {
			
			form = new Form(this, "", new EntityField[]{ FIRST_NAME, LAST_NAME, EMAIL, DATE_OF_BIRTH, GENDER,
				   ADDRESS });
			
			form.changeSaveButtonText("Save");
			form.changeSaveButtonIcon(Icons.CHECK);
			form.onSubmit(this::save);
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name ) {
		
		this.name = name;
		
		studentFullName = FieldRules.fullName(name);
		studentBirthDate = FieldRules.birthDate(name);
		
		studentData = EntityMapper.get(StudentsRegistryEntity.class).getInfo(studentFullName, studentBirthDate);
		
		form.getInput(FIRST_NAME).setValue(studentData[0]);
		form.getInput(LAST_NAME).setValue(studentData[1]);
		form.getInput(EMAIL).setValue(studentData[3]);
		form.getInput(DATE_OF_BIRTH).setValue(studentData[6]);
		form.getInput(GENDER).setValue(studentData[7]);
		form.getInput(ADDRESS).setValue(studentData[9].equals("-1") ? "" : studentData[9]);
		
	}
	
	private void save ( Map<EntityField, String> values ) {
		
		String firstName = values.get(FIRST_NAME);
		String lastName = values.get(LAST_NAME);
		String email = values.get(EMAIL);
		String dateOfBirth = values.get(DATE_OF_BIRTH);
		String gender = values.get(GENDER);
		String address = values.get(ADDRESS);
		
		if ( !FieldRules.isSingleWord(firstName) || !FieldRules.isSingleWord(lastName)
			   || !FieldRules.isSingleWord(email) ) {
			
			Prompt.error(this, "Fill in the required fields marked with *.");
			
			return;
			
		}
		
		if ( !FieldRules.isSingleWord(dateOfBirth) ) {
			
			Prompt.error(this, "Fill in the required fields marked with *.");
			
			return;
			
		}
		
		try {
			
			LocalDate.parse(dateOfBirth, DateTimeFormatter.ofPattern("MM/dd/yyyy"));
			
		} catch ( Exception ex ) {
			
			Prompt.error(this, "Enter the date as MM/DD/YYYY.");
			
			return;
			
		}
		
		if ( !FieldRules.isSingleWord(gender) ) {
			
			Prompt.error(this, "Fill in the required fields marked with *.");
			
			return;
			
		}
		
		studentData[0] = firstName;
		studentData[1] = lastName;
		studentData[3] = email;
		studentData[6] = dateOfBirth;
		studentData[7] = gender.strip();
		studentData[9] = FieldRules.isFilled(address) ? address.strip() : "-1";
		
		String newName = studentData[0] + " " + studentData[1] + " " + name.split(" ")[2] + " " + name.split(" ")[3];
		
		EntityMapper.get(StudentsRegistryEntity.class).saveInfo(studentFullName, studentBirthDate, studentData);
		
		Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW, newName);
		
	}
	
}
