package Entities.ObjectEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/** One production's costume assignments: which costume a student wears for a role, its fitting status and notes. */
public class ProductionCostumesRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { ROLE, STUDENT, COSTUME, COSTUME_STATUS, NOTES };
	// shortcut: the older "Costumes" file (role names only, never used) is left on disk untouched
	public static final String RegistryName = "CostumeAssignments";
	public static final String format = "ASSIGNMENT-%04d";

	public ProductionCostumesRegistry ( File production ) throws AppWarning, IllegalClassFormatException, IOException {

		super(new File(production, RegistryName), ENTITY_FIELDS, format);

	}

	public String assign ( String role, String studentID, String costumeID, String notes ) throws AppWarning, IOException {

		Map<EntityField, String> data = new HashMap<>();
		data.put(ROLE, role);
		data.put(STUDENT, studentID);
		data.put(COSTUME, costumeID);
		data.put(COSTUME_STATUS, ASSIGNED);
		data.put(NOTES, notes == null || notes.isBlank() ? null : notes);

		return this.createNewEntry(data);

	}

	public void update ( String assignmentID, String status, String notes ) throws AppWarning, IOException {

		this.changeRegisterValue(assignmentID, COSTUME_STATUS, status, false);
		this.changeRegisterValue(assignmentID, NOTES, notes == null || notes.isBlank() ? null : notes, false);

	}

	public void unassign ( String assignmentID ) throws AppWarning, IOException {

		this.deleteRegister(assignmentID);

	}

	/** Assignment IDs matching every given field. */
	public List<String> find ( Map<EntityField, String> match ) {

		List<String> found = new ArrayList<>();

		for ( String id : getOrderedIDs() ) {

			if ( match.entrySet().stream().allMatch(e -> e.getValue().equals(this.<String>getFieldValue(id, e.getKey()))) )
				found.add(id);

		}

		return found;

	}

	public List<String> forStudent ( String role, String studentID ) { return find(Map.of(ROLE, role, STUDENT, studentID)); }

	public List<String> forCostume ( String costumeID ) { return find(Map.of(COSTUME, costumeID)); }

	public void renameRole ( String oldRole, String newRole ) throws AppWarning, IOException {

		for ( String id : find(Map.of(ROLE, oldRole)) ) this.changeRegisterValue(id, ROLE, newRole, false);

	}

	public void removeRole ( String role ) throws AppWarning, IOException {

		for ( String id : find(Map.of(ROLE, role)) ) unassign(id);

	}

}
