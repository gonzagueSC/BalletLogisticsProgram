package Entities.ObjectEntities;

import Core.Databases.ListRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.List;

/** A production's roles, in the order they were added. */
public class RolesEntity extends ListRegistry {

	private static final String filePath = "Roles";
	public static final String format = "ROLE-%04d";

	public RolesEntity ( File folder ) throws IOException, IllegalClassFormatException, AppWarning {

		super(new File(folder, filePath), new EntityField[0], format);

	}

	public void addRole ( String roleName ) throws IOException, AppWarning {

		this.createNewEntry(roleName);

	}

	public void removeRole ( String roleName ) throws IOException, AppWarning {

		String ID = this.getID(ENTRY_NAME, roleName);
		if ( ID != null ) this.deleteRegister(ID);

	}

	public boolean roleExists ( String roleName ) {

		return this.checkForRegister(ENTRY_NAME, roleName);

	}

	public List<String> getAllRoles () {

		return this.getAllOfField(ENTRY_NAME);

	}

	public void changeRole ( String oldRole, String newRole ) throws IOException, AppWarning {

		String ID = this.getID(ENTRY_NAME, oldRole);
		if ( ID != null ) this.changeRegisterValue(ID, ENTRY_NAME, newRole, false);

	}

}
