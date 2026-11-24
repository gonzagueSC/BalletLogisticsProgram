package Entities.ObjectEntities;

import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Databases.ListRegistry;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CastRegistry extends ListRegistry {
	
	public static final String RegistryName = "Casts";
	public static final String format = "CAST-%04d";

	public CastRegistry(File Production) throws IllegalClassFormatException, IOException, AppWarning {
		
		File Registry = new File(Production, RegistryName);
		
		super(Registry, new EntityField[0], format);
	
	}
	
	public Map<String, Map<String, String>> getCastList() {
		
		return complexEntityData;
		
	}
	
	public Map<String, String> getCast(String castName) throws AppWarning {
	
		Map<EntityField, String> castNameCheck = new HashMap<>();
		
		castNameCheck.put(ListRegistry.ENTRY_NAME, castName);
		
		String ID = this.getID(castNameCheck);
		
		if (ID.equals("-1"))
			throw new AppWarning("Could not find Cast with that name");
		
		return getCastList().get(ID);
	
	}
	
	public String getCastID(String castName) throws AppWarning {
		
		Map<EntityField, String> castNameCheck = new HashMap<>();
		
		castNameCheck.put(ListRegistry.ENTRY_NAME, castName);
		
		return this.getID(castNameCheck);
		
	}
	
	public void addCast(String castName) throws AppWarning, IOException {
	
		Map<EntityField, String> presetValues = new HashMap<>();
		
		presetValues.put(ListRegistry.ENTRY_NAME, castName);
		
		this.createNewEntry(presetValues);
	
	}
	
	public void removeCast(String castName) throws AppWarning, IOException {
		
		this.deleteRegister(this.getCastID(castName));
		
	}
	
	public List<String> getAllCastNames() {
	
		return this.getAllOfField(ListRegistry.ENTRY_NAME);
	
	}
	
	@SuppressWarnings("unused")
	/** Students in a cast's role; empty when the role has no one yet. */
	public List<String> getStudents ( String ID, String role ) {
		
		String casting = this.getEntryValue(ID, role);
		return casting == null || casting.isBlank() ? new ArrayList<>() : new ArrayList<>(List.of(casting.split(", ")));
		
	}
	
	/** Adds a student to a cast's role; a role the cast doesn't have yet is created, a repeat does nothing. */
	public void castStudent ( String ID, String role, String studentID ) throws AppWarning, IOException {
		
		ValidateID(ID);
		List<String> students = getStudents(ID, role);
		if ( students.contains(studentID) ) return;
		students.add(studentID);
		this.editEntry(ID, role, String.join(", ", students));
		
	}
	
	public void uncastStudent ( String ID, String role, String studentID ) throws AppWarning, IOException {
		
		List<String> students = getStudents(ID, role);
		if ( !students.remove(studentID) ) return;
		this.editEntry(ID, role, students.isEmpty() ? null : String.join(", ", students));
		
	}
	
	public void editRoleName(String oldRoleName, String newRoleName) throws AppWarning, IOException {
	
		for (String ID : this.complexEntityData.keySet()) {
			
			editRole(ID, oldRoleName, newRoleName);
			
		}
	
	}
	
	public void editRole(String ID, String oldRoleName, String newRoleName) throws AppWarning, IOException {
	
		this.addEntry(ID, newRoleName, getEntryValue(ID, oldRoleName));
		this.removeEntry(ID, oldRoleName);
	
	}
	
	public void removeRole(String roleName) throws AppWarning, IOException {
		
		for (String ID : this.complexEntityData.keySet()) {
			
			removeRole(ID, roleName);
			
		}
	
	}
	
	public void removeRole(String ID, String roleName) throws AppWarning, IOException {
		
		this.removeEntry(ID, roleName);
		
	}
	
	public void addRole(String roleName) throws AppWarning, IOException {
		
		for (String ID : this.complexEntityData.keySet()) {
			
			addRole(ID, roleName);
			
		}
	
	}
	
	public void addRole(String ID, String roleName) throws AppWarning, IOException {
		
		this.addEntry(ID, roleName, null);
		
	}

}
