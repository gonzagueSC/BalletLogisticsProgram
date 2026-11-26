package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Core.Utilities.Passwords;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

public class AdminRegistry extends SimpleRegistry {
	
	protected static final String format = "ADMIN-%04d";
	
	public static final EntityField[] ENTITY_FIELDS = {
		   USERNAME, PASSWORD, IS_ACTIVE, ADMIN_ROLE, EMAIL, DATE_JOINED, FIRST_NAME, LAST_NAME
	};
	
	private static final File ADMINS_REGISTRY = FilePaths.AdminUsersAndPassword;
	
	public AdminRegistry () throws AppWarning, IllegalClassFormatException, IOException {
		
		super(ADMINS_REGISTRY, ENTITY_FIELDS, format);
		
	}
	
	public String createAdmin ( String newAdminName, String password ) throws AppWarning, IOException,
		   NoSuchAlgorithmException {
		
		String ID = createAdmin(newAdminName);
		
		this.changeRegisterValue(ID, PASSWORD, Passwords.hash(password), false);
		this.changeRegisterValue(ID, DATE_JOINED, LocalDate.now().toString(), false);
		this.changeRegisterValue(ID, IS_ACTIVE, "true", false);
		
		return ID;
		
	}
	
	public String createAdmin ( String newAdminName ) throws AppWarning, IOException {
		
		HashMap<EntityField, String> adminData = new HashMap<EntityField, String>();
		
		adminData.put(USERNAME, newAdminName);
		
		return this.createNewEntry(adminData);
		
	}
	
	public boolean checkForAdmin ( String adminSearchName ) {
		
		return checkForRegister(USERNAME, adminSearchName);
		
	}
	
	/** Checks a plain-text password, and re-saves an old-format hash as PBKDF2. */
	public boolean isValidAdmin ( String adminSearchName, String adminSearchPassword ) throws AppWarning, IOException {
		
		if ( !checkForAdmin(adminSearchName) ) return false;
		
		String ID = getAdminID(adminSearchName);
		String stored = this.getFieldValue(ID, PASSWORD);
		if ( !isActive(ID) || !Passwords.verify(adminSearchPassword, stored) ) return false;
		
		if ( Passwords.needsUpgrade(stored) ) this.changeRegisterValue(ID, PASSWORD, Passwords.hash(adminSearchPassword), false);
		return true;
		
	}
	
	public Map<String, Map<String, String>> getAllAdmins () { return this.getDataMap(); }
	
	public List<String> getAllAdminNames () { return this.getAllOfField(USERNAME); }
	
	public String getAdminID ( String adminSearchName ) throws AppWarning {
		
		return this.getID(USERNAME, adminSearchName);
		
	}
	
	public Map<EntityField, String> getAdminData ( String adminSearchName ) throws AppWarning { return getMapForID(getAdminID(adminSearchName)); }
	
	
	
	/** Admins saved before activation existed have no value, and count as active. */
	public boolean isActive ( String adminID ) {
		Object active = getFieldValue(adminID, IS_ACTIVE);
		return active == null || Boolean.TRUE.equals(active) || "true".equals(String.valueOf(active));
	}

	public String roleOf ( String adminID ) { return getFieldValue(adminID, ADMIN_ROLE); }

	/** Gives every admin without a (still existing) role the given one; for the update that added roles. */
	public void giveRoleWhereMissing ( String roleID ) throws AppWarning, IOException {
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		for ( String id : getOrderedIDs() )
			if ( roleOf(id) == null || !roles.getOrderedIDs().contains(roleOf(id)) ) changeRegisterValue(id, ADMIN_ROLE, roleID, false);
	}

	/** Saves an admin's role, active state and name; refuses anything that would leave no active admin with the top role. */
	public void update ( String adminID, String roleID, boolean active, String firstName, String lastName ) throws Exception {
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		if ( firstName.isBlank() && getFieldValue(adminID, FIRST_NAME) != null ) firstName = getFieldValue(adminID, FIRST_NAME);
		if ( lastName.isBlank() && getFieldValue(adminID, LAST_NAME) != null ) lastName = getFieldValue(adminID, LAST_NAME);
		if ( roles.countsAsTeacher(roleID) && active && (firstName.isBlank() || lastName.isBlank()) )
			throw new AppWarning("This role counts as a teacher, so enter a first and last name.");
		if ( !(active && roles.isTopRole(roleID)) ) keepATopAdmin(adminID);
		changeRegisterValue(adminID, ADMIN_ROLE, roleID, false);
		changeRegisterValue(adminID, IS_ACTIVE, String.valueOf(active), false);
		if ( !firstName.isBlank() ) changeRegisterValue(adminID, FIRST_NAME, firstName.strip(), false);
		if ( !lastName.isBlank() ) changeRegisterValue(adminID, LAST_NAME, lastName.strip(), false);
		syncTeacher(adminID);
	}

	public void deleteAdmin ( String adminID ) throws Exception {
		keepATopAdmin(adminID);
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		String teacher = teachers.linkedTo(adminID);
		if ( teacher != null ) teachers.setActive(teacher, false);
		deleteRegister(adminID);
	}

	/** Refuses when this admin is the last active one with the top role. */
	private void keepATopAdmin ( String adminID ) throws AppWarning {
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		boolean another = getOrderedIDs().stream().anyMatch(id -> !id.equals(adminID) && isActive(id) && roles.isTopRole(roleOf(id)));
		if ( isActive(adminID) && roles.isTopRole(roleOf(adminID)) && !another )
			throw new AppWarning(getFieldValue(adminID, USERNAME) + " is the last active admin with the "
				   + roles.getFieldValue(roleOf(adminID), NAME) + " role. Give that role to someone else first.");
	}

	/**
	 * Keeps the admin's teacher entry in step: active while they're active in a role that counts as a teacher,
	 * inactive otherwise. Never deleted or renamed, because classes name their teacher by first and last name.
	 */
	public void syncTeacher ( String adminID ) throws AppWarning, IOException {
		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);
		String first = getFieldValue(adminID, FIRST_NAME), last = getFieldValue(adminID, LAST_NAME);
		boolean teaches = isActive(adminID) && EntityMapper.get(AdminRolesRegistry.class).countsAsTeacher(roleOf(adminID))
			   && first != null && last != null;
		String teacher = teachers.linkedTo(adminID);
		if ( teaches && teacher == null ) {
			teacher = teachers.getTeacherID(first, last); // a teacher of that name already exists: link it, don't duplicate
			if ( teacher == null ) teacher = teachers.createTeacher(first, last);
			teachers.editTeacherData(teacher, LINKED_ADMIN, adminID);
		}
		if ( teacher != null ) teachers.setActive(teacher, teaches);
	}
	
	public void editAdminData ( String ID, EntityField field, Object newValue ) throws AppWarning, IOException,
		   NoSuchAlgorithmException {
		
		if ( field == PASSWORD ) {
			
			this.changeRegisterValue(ID, field, Passwords.hash(newValue.toString()), false);
			return;
			
		}
		
		this.changeRegisterValue(ID, field, newValue, false);
	}
	
}
