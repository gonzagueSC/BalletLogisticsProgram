package SwingCards;

import Core.Utilities.Chronos;
import Core.Utilities.InputValidator;
import java.util.HashMap;
import control.PromptsService;
import Core.Utilities.DataConstants;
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

import java.util.Map;

public class StudentCreationView extends Screen {
	
	private static final EntityField FIRST_NAME = FieldRules.text("First Name");
	private static final EntityField LAST_NAME = FieldRules.text("Last Name");
	private static final EntityField LEVEL = FieldRules.text("Level");
	private static final EntityField EMAIL = FieldRules.text("Email");
	private static final EntityField PHONE_NUMBER = FieldRules.text("Phone No.");
	private static final EntityField MEDICAL_CONDITIONS = FieldRules.text("Medical Conditions");
	private static final EntityField DATE_OF_BIRTH = FieldRules.text("Date Of Birth");
	private static final EntityField GENDER = FieldRules.text("Gender");
	
	private static final String[] GENDERS = { "Female", "Male", "Other" };
	
	private Form form;
	
	public StudentCreationView () {
		
		super(null, "New Student");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.ADMIN_VIEW));
		
		try {
			
			form = new Form(this, "", new EntityField[]{ FIRST_NAME, LAST_NAME, LEVEL, EMAIL, PHONE_NUMBER,
				   MEDICAL_CONDITIONS, DATE_OF_BIRTH, GENDER });
			
			form.setOptions(LEVEL, EnrollmentDetailsView.levelNames());
			form.setOptions(GENDER, GENDERS);
			form.changeSaveButtonText("Save");
			form.changeSaveButtonIcon(Icons.CHECK);
			form.onSubmit(this::save);
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update () {
		
		try {
			
			form.setOptions(LEVEL, EnrollmentDetailsView.levelNames());
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		form.clearValues();
		
		form.getInput(GENDER).setValue(GENDERS[0]);
		
	}
	
	private void save ( Map<EntityField, String> values ) {
		
		String firstName = values.get(FIRST_NAME);
		String lastName = values.get(LAST_NAME);
		String level = values.get(LEVEL);
		String email = values.get(EMAIL);
		String phoneNumber = values.get(PHONE_NUMBER);
		String medicalConditions = values.get(MEDICAL_CONDITIONS);
		String dateOfBirth = values.get(DATE_OF_BIRTH);
		
		if ( firstName.split(" ").length != 1 || lastName.split(" ").length != 1 ) {
			
			Prompt.error(this, "First and last names can’t contain spaces.");
			
			return;
			
		}
		
		if ( level.isBlank() ) {
			
			Prompt.error(this, "Add a level in System Settings before adding students.");
			
			return;
			
		}
		
		try {
			
			InputValidator.isValidEmail(email);
			
		} catch ( Exception ex ) {
			
			Prompt.error(this, "Enter an email address like name@example.com.");
			
			return;
			
		}
		
		try {
			
			InputValidator.isValidPhoneNumber(phoneNumber);
			
		} catch ( Exception ex ) {
			
			Prompt.error(this, "Enter a US or Mexican phone number, like 801-555-1234, or N/A.");
			
			return;
			
		}
		
		try {
			
			Chronos.isValidDate(dateOfBirth);
			
		} catch ( Exception ex ) {
			
			Prompt.error(this, "Enter the birth date as MM/DD/YYYY.");
			
			return;
			
		}
		
		try {
			
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			String birthDate = Chronos.isValidDate(dateOfBirth).toString();
			
			if ( students.findID(firstName + " " + lastName, birthDate) != null ) {
				PromptsService.FailurePrompt("This student is already registered.");
				return;
			}
			
			Map<EntityField, String> student = new HashMap<>();
			student.put(DataConstants.FIRST_NAME, firstName);
			student.put(DataConstants.LAST_NAME, lastName);
			student.put(DataConstants.LEVEL, level);
			student.put(DataConstants.EMAIL, email);
			student.put(DataConstants.PHONE_NUMBER, phoneNumber);
			student.put(DataConstants.MEDICAL_CONDITIONS, medicalConditions.isBlank() ? "none" : medicalConditions);
			student.put(DataConstants.DATE_OF_BIRTH, birthDate);
			student.put(DataConstants.GENDER, values.get(GENDER));
			students.addStudent(student);
			
			Main.Router.showView(ViewConstants.ADMIN_VIEW);
			PromptsService.SuccessPrompt("Student added to the directory.");
			
		} catch ( Exception ex ) {
			
			AppError.log(ex);
			
			Prompt.error(this, "Something went wrong while saving. Try again.");
			
		}
		
	}
	
}
