package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/** Admin roles: a name, one true/false column per permission, the top-role mark and "counts as teacher". */
public class AdminRolesRegistry extends SimpleRegistry {

	public static final String format = "ADMIN-ROLE-%04d";
	public static final EntityField[] fields = fields();

	private static EntityField[] fields () {

		List<EntityField> all = new ArrayList<>(List.of(NAME, TOP_ROLE, COUNTS_AS_TEACHER));
		all.addAll(List.of(Permissions));
		return all.toArray(EntityField[]::new);

	}

	public AdminRolesRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.adminRoles(), fields, format);
		if ( topRoleID() == null ) {
			Map<EntityField, String> top = new HashMap<>();
			top.put(NAME, TOP_ROLE_NAME);
			top.put(TOP_ROLE, "true");
			createNewEntry(top);
			Map<EntityField, String> seamstress = new HashMap<>(); // ready-made with a new studio: costumes, fittings and dancers' measurements only
			seamstress.put(NAME, "Seamstress");
			seamstress.put(PERM_COSTUMES, "true");
			createNewEntry(seamstress);
		}

	}

	public List<String> getAllRoles () { return getAllOfField(NAME); }

	public String getRoleID ( String roleName ) throws AppWarning { return getID(NAME, roleName); }

	public String topRoleID () {

		return getOrderedIDs().stream().filter(this::isTopRole).findFirst().orElse(null);

	}

	public boolean isTopRole ( String roleID ) { return roleID != null && is(roleID, TOP_ROLE); }

	public boolean countsAsTeacher ( String roleID ) { return roleID != null && is(roleID, COUNTS_AS_TEACHER); }

	/** The top role allows everything; TOP_ROLE itself asks "is this the top role?". */
	public boolean allows ( String roleID, EntityField permission ) {

		if ( !(roleID != null && getOrderedIDs().contains(roleID)) ) return false;
		return isTopRole(roleID) || permission != TOP_ROLE && is(roleID, permission);

	}

	public String createRole ( String name ) throws AppWarning, IOException {

		if ( name.isBlank() ) throw new AppWarning("Enter a role name.");
		if ( getAllRoles().stream().anyMatch(name.strip()::equalsIgnoreCase) ) throw new AppWarning("A role with that name already exists.");
		Map<EntityField, String> role = new HashMap<>();
		role.put(NAME, name.strip());
		return createNewEntry(role);

	}

	/** Saves a role's name, permissions and teacher setting. The top role keeps every permission whatever is passed. */
	public void editRole ( String roleID, String name, Map<EntityField, Boolean> permissions, boolean countsAsTeacher ) throws AppWarning, IOException {

		if ( name.isBlank() ) throw new AppWarning("Enter a role name.");
		for ( String other : getOrderedIDs() )
			if ( !other.equals(roleID) && name.strip().equalsIgnoreCase(getFieldValue(other, NAME)) )
				throw new AppWarning("A role with that name already exists.");
		changeRegisterValue(roleID, NAME, name.strip(), false);
		changeRegisterValue(roleID, COUNTS_AS_TEACHER, String.valueOf(countsAsTeacher), false);
		if ( isTopRole(roleID) ) return;
		for ( var p : permissions.entrySet() ) changeRegisterValue(roleID, p.getKey(), String.valueOf(p.getValue()), false);

	}

	public void deleteRole ( String roleID ) throws AppWarning, IOException {

		if ( isTopRole(roleID) ) throw new AppWarning("The " + getFieldValue(roleID, NAME) + " role can't be deleted.");
		deleteRegister(roleID);

	}

	private boolean is ( String roleID, EntityField field ) {

		Object value = getFieldValue(roleID, field);
		return Boolean.TRUE.equals(value) || "true".equals(String.valueOf(value));

	}

}
