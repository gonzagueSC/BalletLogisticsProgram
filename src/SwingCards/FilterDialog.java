package SwingCards;

import Core.Utilities.AppError;

import Core.ComposedObjects.Filter;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;

import javax.swing.*;
import java.util.HashMap;
import java.util.Map;

public class FilterDialog {
	
	private static final EntityField FIRST_NAME = FieldRules.text("First Name");
	private static final EntityField LAST_NAME = FieldRules.text("Last Name");
	private static final EntityField AGE = FieldRules.text("Age");
	private static final EntityField GENDER = FieldRules.text("Gender");
	private static final EntityField LEVEL = FieldRules.text("Level");
	private static final EntityField ACTIVITY_STATUS = FieldRules.text("Activity Status");
	private static final EntityField MEDICAL_CONDITIONS = new EntityField("Medical Conditions", Boolean.class);
	private static final EntityField MONEY_OWED = new EntityField("Money Owed", Boolean.class);
	
	private static final int FIRST_NAME_INDEX = 0;
	private static final int LAST_NAME_INDEX = 1;
	private static final int SORT_FIRST_NAME_INDEX = 2;
	private static final int SORT_LAST_NAME_INDEX = 3;
	private static final int MEDICAL_CONDITIONS_INDEX = 4;
	private static final int SORT_DATE_JOINED_INDEX = 5;
	private static final int AGE_INDEX = 6;
	private static final int SORT_AGE_INDEX = 7;
	private static final int GENDER_INDEX = 8;
	private static final int LEVEL_INDEX = 9;
	private static final int ACTIVITY_STATUS_INDEX = 10;
	private static final int OWES_MONEY_INDEX = 11;
	
	public FilterDialog ( JFrame parent, int page, String[] filters ) {
		
		Map<EntityField, String> current = new HashMap<>();
		
		current.put(FIRST_NAME, filters[FIRST_NAME_INDEX]);
		current.put(LAST_NAME, filters[LAST_NAME_INDEX]);
		current.put(AGE, filters[AGE_INDEX]);
		current.put(GENDER, filters[GENDER_INDEX]);
		current.put(LEVEL, filters[LEVEL_INDEX]);
		current.put(ACTIVITY_STATUS, filters[ACTIVITY_STATUS_INDEX]);
		current.put(MEDICAL_CONDITIONS, String.valueOf(filters[MEDICAL_CONDITIONS_INDEX] != null));
		current.put(MONEY_OWED, String.valueOf(filters[OWES_MONEY_INDEX] != null));
		
		try {
			
			new Filter(parent, "Filters", new EntityField[]{ FIRST_NAME, LAST_NAME, AGE, GENDER, LEVEL, ACTIVITY_STATUS,
				   MEDICAL_CONDITIONS, MONEY_OWED }, current, values -> apply(filters, values)).show();
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	private static void apply ( String[] filters, Map<EntityField, String> values ) {
		
		String[] newFilters = new String[filters.length];
		
		newFilters[SORT_FIRST_NAME_INDEX] = filters[SORT_FIRST_NAME_INDEX];
		newFilters[SORT_LAST_NAME_INDEX] = filters[SORT_LAST_NAME_INDEX];
		newFilters[SORT_DATE_JOINED_INDEX] = filters[SORT_DATE_JOINED_INDEX];
		newFilters[SORT_AGE_INDEX] = filters[SORT_AGE_INDEX];
		
		if ( Boolean.parseBoolean(values.get(MEDICAL_CONDITIONS)) ) newFilters[MEDICAL_CONDITIONS_INDEX] = "Yes";
		if ( Boolean.parseBoolean(values.get(MONEY_OWED)) ) newFilters[OWES_MONEY_INDEX] = "Yes";
		
		setIfFilled(newFilters, FIRST_NAME_INDEX, values.get(FIRST_NAME), false);
		setIfFilled(newFilters, LAST_NAME_INDEX, values.get(LAST_NAME), false);
		setIfFilled(newFilters, AGE_INDEX, values.get(AGE), false);
		setIfFilled(newFilters, GENDER_INDEX, values.get(GENDER), true);
		setIfFilled(newFilters, LEVEL_INDEX, values.get(LEVEL), true);
		setIfFilled(newFilters, ACTIVITY_STATUS_INDEX, values.get(ACTIVITY_STATUS), true);
		
		Main.Router.showStudentDirectoryView(0, newFilters);
		
	}
	
	private static void setIfFilled ( String[] filters, int index, String value, boolean lowerCase ) {
		
		if ( value != null && !value.isEmpty() ) filters[index] = lowerCase ? value.toLowerCase() : value;
		
	}
	
}
