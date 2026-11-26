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

import java.util.Map;

public class CostumeMeasurementsView extends Screen {
	
	private static final int FIRST_MEASUREMENT = 13;
	private static final int LAST_MEASUREMENT = 22;
	
	private static final EntityField[] MEASUREMENTS = new EntityField[LAST_MEASUREMENT - FIRST_MEASUREMENT + 1];
	
	static {
		
		for ( int i = 0; i < MEASUREMENTS.length; i++ ) {
			
			MEASUREMENTS[i] = FieldRules.text(Globals.StudentInfo[FIRST_MEASUREMENT + i]);
			
		}
		
	}
	
	private Form form;
	
	private String studentFullName;
	private String studentBirthDate;
	private String[] studentData;
	
	public CostumeMeasurementsView () {
		
		super(null, "Costume Measurements");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		setRightButton("Mark as Current", Core.Utilities.Theme.ButtonStyle.NAVIGATION, this::markCurrent);
		
		try {
			
			form = new Form(this, "", MEASUREMENTS);
			
			form.changeSaveButtonText("Save");
			form.changeSaveButtonIcon(Icons.CHECK);
			form.onSubmit(this::save);
			
			setBody(form);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name ) {
		
		studentFullName = FieldRules.fullName(name);
		studentBirthDate = FieldRules.birthDate(name);
		
		studentData = EntityMapper.get(StudentsRegistryEntity.class).getInfo(studentFullName, studentBirthDate);
		
		for ( int i = 0; i < MEASUREMENTS.length; i++ ) {
			
			String value = studentData[FIRST_MEASUREMENT + i];
			
			form.getInput(MEASUREMENTS[i]).setValue(value.equals("-1") ? "" : value);
			
		}
		
	}
	
	/** Logs the measurements on file as taken today, so costume fittings stop warning that they're out of date. */
	private void markCurrent () {
		
		AppError.attempt(() -> {
			EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentFullName, studentBirthDate).markMeasurementsCurrent();
			Prompt.success(this, "Measurements marked as current.");
		});
		
	}
	
	private void save ( Map<EntityField, String> values ) {
		
		String[] measurements = new String[MEASUREMENTS.length];
		
		for ( int i = 0; i < MEASUREMENTS.length; i++ ) {
			
			String value = values.get(MEASUREMENTS[i]);
			
			if ( FieldRules.isSingleWord(value) ) {
				
				try {
					
					Double.parseDouble(value);
					
				} catch ( Exception ex ) {
					
					Prompt.error(this, "Enter measurements as numbers.");
					
					return;
					
				}
				
				measurements[i] = value;
				
			} else {
				
				measurements[i] = "-1";
				
			}
			
		}
		
		System.arraycopy(measurements, 0, studentData, FIRST_MEASUREMENT, measurements.length);
		
		EntityMapper.get(StudentsRegistryEntity.class).saveInfo(studentFullName, studentBirthDate, studentData);
		
		Main.Router.showView(ViewConstants.INDIVIDUAL_STUDENT_VIEW);
		
	}
	
}
