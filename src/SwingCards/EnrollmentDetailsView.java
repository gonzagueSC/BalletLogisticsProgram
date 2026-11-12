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
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Map;

public class EnrollmentDetailsView extends Screen {
	
	private static final EntityField DATE_JOINED = FieldRules.text("Date Joined");
	private static final EntityField ACTIVITY_STATUS = FieldRules.text("Activity Status");
	private static final EntityField TUITION_PLAN = FieldRules.text("Tuition Plan");
	private static final EntityField ACCOUNT_BALANCE = FieldRules.text("Account Balance");
	private static final EntityField LEVEL = FieldRules.text("Level");
	
	private Form form;
	
	private String studentFullName;
	private String studentBirthDate;
	private String[] studentData;
	
	public EnrollmentDetailsView () {
		
		super(null, "Enrollment Details");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		
		try {
			
			form = new Form(this, "", new EntityField[]{ DATE_JOINED, ACTIVITY_STATUS, TUITION_PLAN, ACCOUNT_BALANCE,
				   LEVEL });
			
			form.setOptions(LEVEL, levelNames());
			form.changeSaveButtonText("Save");
			form.changeSaveButtonIcon(Icons.CHECK);
			form.changeSaveButtonStyle(ButtonStyle.CONFIRM);
			form.onSubmit(this::save);
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	static String[] levelNames () {
		
		return Arrays.stream(SystemSettingsModule.getAllOfSystemDetail(SystemSettingsModule.LEVELS))
			   .map(s -> s.split(", ")[0]).toArray(String[]::new);
		
	}
	
	public void Update ( String name ) {
		
		studentFullName = FieldRules.fullName(name);
		studentBirthDate = FieldRules.birthDate(name);
		
		studentData = StudentsModule.getStudentInfo(studentFullName, studentBirthDate);
		
		try {
			
			form.setOptions(LEVEL, levelNames());
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		form.getInput(DATE_JOINED).setValue(studentData[8]);
		form.getInput(ACTIVITY_STATUS).setValue(studentData[10]);
		form.getInput(TUITION_PLAN).setValue(studentData[11].equals("-1") ? "" : studentData[11]);
		form.getInput(ACCOUNT_BALANCE).setValue(studentData[12]);
		form.getInput(LEVEL).setValue(studentData[2]);
		
	}
	
	private void save ( Map<EntityField, String> values ) {
		
		String level = values.get(LEVEL);
		String activityStatus = values.get(ACTIVITY_STATUS);
		String tuitionPlan = values.get(TUITION_PLAN);
		String dateJoined = values.get(DATE_JOINED);
		String accountBalance = values.get(ACCOUNT_BALANCE);
		
		if ( level.isBlank() ) {
			
			Prompt.error(this, "No Levels Exist");
			
			return;
			
		}
		
		if ( !FieldRules.isSingleWord(activityStatus) || !FieldRules.isSingleWord(dateJoined) ) {
			
			Prompt.error(this, "Required Fields are missing");
			
			return;
			
		}
		
		try {
			
			LocalDate.parse(dateJoined, DateTimeFormatter.ofPattern("yyyy-MM-dd"));
			
		} catch ( Exception ex ) {
			
			Prompt.error(this, "Please format date as: yyyy-MM-dd");
			
			return;
			
		}
		
		if ( !FieldRules.isSingleWord(accountBalance) ) {
			
			Prompt.error(this, "Required Fields are missing");
			
			return;
			
		}
		
		try {
			
			Double.parseDouble(accountBalance);
			
		} catch ( Exception ex ) {
			
			Prompt.error(this, "Please use Numbers for Balance");
			
			return;
			
		}
		
		studentData[2] = level;
		studentData[10] = activityStatus;
		studentData[11] = FieldRules.isFilled(tuitionPlan) ? tuitionPlan : "-1";
		studentData[8] = dateJoined;
		studentData[12] = accountBalance;
		
		StudentsModule.writeToFile(studentFullName, studentBirthDate, studentData);
		
		Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW);
		
	}
	
}
