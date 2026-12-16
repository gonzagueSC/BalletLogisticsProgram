package Entities.TopLevelEntities;

import Core.Databases.ComplexRegistry;
import Core.Databases.DB;
import Core.Databases.DBEntity;
import Core.Utilities.AppWarning;
import java.time.Period;
import java.time.LocalDate;
import Core.Utilities.Chronos;
import Core.Utilities.AppError;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.StudentEntity;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.reflect.InvocationTargetException;
import java.util.*;
import static Core.Utilities.DataConstants.*;

public class StudentsRegistryEntity extends ComplexRegistry {
	
	public static final EntityField[] ENTITY_FIELDS = {FIRST_NAME, LAST_NAME, DATE_OF_BIRTH, LEVEL, GENDER, ACTIVITY_STATUS, TUITION_PLAN, BALANCE};
	
	Map<String, StudentEntity> loadedStudentEntities = new HashMap<>();
	
	public static Class<? extends DBEntity> ObjectType = StudentEntity.class;
	
	public static String format = "STUDENT-%04d";
	
	public StudentsRegistryEntity () throws IllegalClassFormatException, IOException, AppWarning {
		
		DB.fileStartup(FilePaths.registeredStudents(), FileType);
		
		super(FilePaths.registeredStudents(), ENTITY_FIELDS, format, ObjectType);
		
		initializeComponents();
		
	}
	
	@SuppressWarnings("unused")
	public StudentEntity getStudent ( String firstName, String lastName, String dateOfBirth ) throws InvocationTargetException, NoSuchMethodException, InstantiationException, IllegalAccessException, AppWarning {
		
		return getStudent(getStudentID(firstName, lastName, dateOfBirth));
		
	}
	
	public synchronized StudentEntity getStudent ( String ID ) throws InvocationTargetException,
		   NoSuchMethodException, InstantiationException, IllegalAccessException {
		
		return getEntity(ID);
		
	}
	
	/** Adds a student and returns its ID. Date joined, status and balance default like the old files did. */
	public synchronized String addStudent ( Map<EntityField, String> entityValues ) throws IllegalClassFormatException, IOException, InvocationTargetException, NoSuchMethodException, InstantiationException, IllegalAccessException, AppWarning {
		
		if ( !(entityValues.containsKey(FIRST_NAME) && entityValues.containsKey(LAST_NAME) && entityValues.containsKey(DATE_OF_BIRTH)) )
			throw new AppWarning("Missing crucial data to create Student");
		
		Map<EntityField, String> values = new HashMap<>(entityValues);
		values.putIfAbsent(DATE_JOINED, Core.Utilities.Chronos.today().toString());
		values.putIfAbsent(ACTIVITY_STATUS, "Active");
		values.putIfAbsent(BALANCE, "0");
		
		String ID = this.createNewEntry(values);
		this.getStudent(ID).saveFields(values);
		return ID;
		
	}
	
	/** The ID for a "First Last" name and a birth date in any accepted format, or null. */
	public String findID ( String fullName, String birthDate ) {
		
		String dob;
		try {
			dob = Chronos.standardizeDate(Chronos.getStandardizedDate(birthDate.strip()));
		} catch ( AppWarning e ) {
			return null;
		}
		
		for ( String ID : getOrderedIDs() ) {
			Map<String, String> raw = this.complexEntityData.get(ID);
			if ( (raw.get(FIRST_NAME.getName()) + " " + raw.get(LAST_NAME.getName())).equals(fullName.strip())
				   && dob.equals(raw.get(DATE_OF_BIRTH.getName())) ) return ID;
		}
		return null;
		
	}
	
	public String getDisplay ( String ID ) {
		
		Map<String, String> raw = this.complexEntityData.get(ID);
		return raw == null ? "404: Not Found" : raw.get(FIRST_NAME.getName()) + " " + raw.get(LAST_NAME.getName());
		
	}
	
	public StudentEntity getStudent ( String fullName, String birthDate ) throws Exception {
		
		String ID = findID(fullName, birthDate);
		if ( ID == null ) throw new AppWarning("No student matches that name and birth date.");
		return getStudent(ID);
		
	}
	
	/** The screens' info array for a student; on failure shows the error and returns an all-"-1" (unset) array. */
	public String[] getInfo ( String fullName, String birthDate ) {
		
		try {
			return getStudent(fullName, birthDate).getInfo();
		} catch ( Exception e ) {
			AppError.report(e);
			String[] blank = new String[StudentEntity.INFO_ORDER.length];
			Arrays.fill(blank, "-1");
			return blank;
		}
		
	}
	
	public void saveInfo ( String fullName, String birthDate, String[] info ) {
		
		AppError.attempt(() -> getStudent(fullName, birthDate).saveInfo(info));
		
	}
	
	/** Rows whose "First Last" name starts with the given text (the student picker's search). */
	public String[] getRowsStartingWith ( String start ) {
		
		return getOrderedIDs().stream().filter(ID -> getDisplay(ID).startsWith(start)).map(this::getRow).toArray(String[]::new);
		
	}
	
	/** The directory's row key: "First Last birthDate ID". */
	public String getRow ( String ID ) {
		
		return getDisplay(ID) + " " + this.complexEntityData.get(ID).get(DATE_OF_BIRTH.getName()) + " " + ID;
		
	}
	
	// Slots of the directory's filter array, in the order of Core.Utilities.Globals.filters.
	private static final int F_FIRST = 0, F_LAST = 1, SORT_FIRST = 2, SORT_LAST = 3, F_MEDICAL = 4, SORT_JOINED = 5,
		   F_AGE = 6, SORT_AGE = 7, F_GENDER = 8, F_LEVEL = 9, F_STATUS = 10, F_OWES = 11;
	
	/** Directory rows that pass the filters, sorted by the chosen sort (moved from the old Organizer). */
	public String[] getRows ( String[] filters ) {
		
		Map<String, String[]> infoByRow = new LinkedHashMap<>();
		Map<String, Double> balances = isSet(filters, F_OWES) ? Core.Databases.EntityMapper.get(TuitionEntriesRegistry.class).balances() : Map.of();
		for ( String ID : getOrderedIDs() ) {
			try {
				String[] info = getStudent(ID).getInfo();
				if ( isSet(filters, F_OWES) ) info[12] = String.valueOf(balances.getOrDefault(ID, 0.0)); // the computed balance, not the old typed one
				if ( matches(info, filters) ) infoByRow.put(getRow(ID), info);
			} catch ( Exception e ) {
				AppError.log(e); // one unreadable student shouldn't hide the whole directory
			}
		}
		
		Comparator<String[]> order = null;
		if ( isSet(filters, SORT_FIRST) ) order = Comparator.comparing(info -> info[0]);
		if ( isSet(filters, SORT_LAST) ) order = Comparator.comparing(info -> info[1]);
		if ( isSet(filters, SORT_JOINED) ) order = Comparator.comparing((String[] info) -> info[8]).reversed(); // newest first
		if ( isSet(filters, SORT_AGE) ) order = Comparator.comparing((String[] info) -> info[6]).reversed(); // youngest first
		
		List<String> rows = new ArrayList<>(infoByRow.keySet());
		if ( order != null ) {
			Comparator<String[]> byInfo = order;
			rows.sort((a, b) -> byInfo.compare(infoByRow.get(a), infoByRow.get(b)));
		}
		return rows.toArray(new String[0]);
		
	}
	
	private static boolean isSet ( String[] filters, int slot ) {
		
		return slot < filters.length && filters[slot] != null && !filters[slot].isEmpty();
		
	}
	
	private static boolean matches ( String[] info, String[] filters ) {
		
		for ( int i = 0; i < filters.length; i++ ) {
			
			if ( !isSet(filters, i) ) continue;
			String filter = filters[i];
			
			boolean pass = switch ( i ) {
				case F_FIRST -> info[0].equals(filter);
				case F_LAST -> info[1].equals(filter);
				case F_MEDICAL -> !info[5].equalsIgnoreCase("none");
				case F_AGE -> Period.between(LocalDate.parse(info[6]), Core.Utilities.Chronos.today()).getYears() == Integer.parseInt(filter);
				case F_GENDER -> info[7].toLowerCase().equals(filter);
				case F_LEVEL -> info[2].toLowerCase().equals(filter);
				case F_STATUS -> info[10].toLowerCase().equals(filter);
				case F_OWES -> Double.parseDouble(info[12]) < 0;
				default -> true;
			};
			if ( !pass ) return false;
			
		}
		return true;
		
	}
	
	public String getStudentID ( String firstName, String lastName, String dateOfBirth ) throws AppWarning {
		
		HashMap<EntityField, String> valuesMap = new HashMap<>();
		
		valuesMap.put(FIRST_NAME, firstName);
		valuesMap.put(LAST_NAME, lastName);
		valuesMap.put(DATE_OF_BIRTH, dateOfBirth);
		
		return this.getID(valuesMap);
		
	}
	
	public Map<String, Map<String, String>> studentsMap () {
		
		return this.getDataMap();
		
	}
	
	@SuppressWarnings("unused")
	public Map<String, StudentEntity> loadedStudents () {
		
		return this.loadedStudentEntities;
		
	}
	
	@SuppressWarnings("unused")
	public ArrayList<String> getAllStudentNames () {
		
		ArrayList<String> allNames = new ArrayList<>();
		
		for ( String key: getDataMap().keySet()) {
			
			String firstName = this.getFieldValue(key, FIRST_NAME);
			String lastName = this.getFieldValue(key, LAST_NAME);
			
			allNames.add(firstName + " " + lastName);
			
		}
		
		return allNames;
		
	}
	
	public void changeStudentValue ( String ID, EntityField field, String newValue ) throws IOException, AppWarning {
		
		
		this.changeRegisterValue(ID, field, newValue, false);
		
	}
	
	public boolean studentAlreadyExists ( String firstName, String lastName, String birthDate ) throws AppWarning {
		
		HashMap<EntityField, String> valuesMap = new HashMap<>();
		
		valuesMap.put(FIRST_NAME, firstName);
		valuesMap.put(LAST_NAME, lastName);
		valuesMap.put(DATE_OF_BIRTH, birthDate);
		
		return this.getID(valuesMap) != null;
		
	}
	
}
