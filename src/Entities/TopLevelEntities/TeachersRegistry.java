package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static Core.Utilities.DataConstants.*;

public class TeachersRegistry extends SimpleRegistry {
	
	protected static final String format = "TEACHER-%04d";
	
	public static final EntityField[] ENTITY_FIELDS = {
		   FIRST_NAME, LAST_NAME, EMAIL, PHONE_NUMBER, IS_ACTIVE, LINKED_ADMIN
	};
	
	private static final File TEACHERS_REGISTRY = FilePaths.Teachers;
	
	public TeachersRegistry () throws AppWarning, IllegalClassFormatException, IOException {
		
		super(TEACHERS_REGISTRY, ENTITY_FIELDS, format);
		
	}
	
	public String createTeacher ( String newTeacherFirstName, String newTeacherLastName ) throws AppWarning,
		   IOException {
		
		HashMap<EntityField, String> teacherData = new HashMap<EntityField, String>();
		
		teacherData.put(FIRST_NAME, newTeacherFirstName);
		teacherData.put(LAST_NAME, newTeacherLastName);
		teacherData.put(IS_ACTIVE, "true");
		
		return this.createNewEntry(teacherData);
		
	}
	
	public boolean checkForTeacher ( String teacherSearchFirstName, String teacherSearchLastName ) throws AppWarning {
		
		HashMap<EntityField, String> teacherData = new HashMap<EntityField, String>();
		
		teacherData.put(FIRST_NAME, teacherSearchFirstName);
		teacherData.put(LAST_NAME, teacherSearchLastName);
		
		return getID(teacherData) != null;
	}
	
	public Map<String, Map<String, String>> getAllTeachers () { return this.getDataMap(); }
	
	/** Teachers who can be put on classes; inactive ones (an admin who stopped teaching) are left out. */
	public List<String> getAllTeacherNames () {
		return getOrderedIDs().stream().filter(this::isActive).map(this::getFullName).toList();
	}

	public boolean isActive ( String teacherID ) {
		Object active = getFieldValue(teacherID, IS_ACTIVE);
		return active == null || Boolean.TRUE.equals(active) || "true".equals(String.valueOf(active));
	}

	public void setActive ( String teacherID, boolean active ) throws AppWarning, IOException {
		changeRegisterValue(teacherID, IS_ACTIVE, String.valueOf(active), false);
	}

	/** The teacher entry made for this admin, or null. */
	public String linkedTo ( String adminID ) {
		return getOrderedIDs().stream().filter(id -> adminID.equals(getFieldValue(id, LINKED_ADMIN))).findFirst().orElse(null);
	}
	
	public String getTeacherID ( String teacherSearchFirstName, String teacherSearchLastName ) throws AppWarning {
		
		HashMap<EntityField, String> teacherData = new HashMap<EntityField, String>();
		
		teacherData.put(FIRST_NAME, teacherSearchFirstName);
		teacherData.put(LAST_NAME, teacherSearchLastName);
		
		return this.getID(teacherData);
	}
	
	public Map<EntityField, String> getTeacherData ( String teacherSearchFirstName, String teacherSearchLastName ) throws AppWarning { return getMapForID(getTeacherID(teacherSearchFirstName, teacherSearchLastName)); }
	
	public void deleteTeacher ( String teacherID ) throws AppWarning, IOException { this.deleteRegister(teacherID); }
	
	/** Splits a full name at the first space: "Ana María López" -> "Ana" + "María López". */
	public static String[] splitName ( String fullName ) {
		
		String[] parts = fullName.strip().split("\\s+", 2);
		return new String[]{ parts[0], parts.length > 1 ? parts[1] : "" };
		
	}
	
	public String getFullName ( String teacherID ) {
		
		return (this.getFieldValue(teacherID, FIRST_NAME) + " " + this.getFieldValue(teacherID, LAST_NAME)).strip();
		
	}
	
	public void editTeacherData ( String ID, EntityField field, String newValue ) throws AppWarning, IOException {
		
		this.changeRegisterValue(ID, field, newValue, false);
		
	}
	
}
