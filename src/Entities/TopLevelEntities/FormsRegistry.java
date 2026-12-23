package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Forms for families to sign: a title, the current PDF (an uploaded file on the server) and its version, and who must
 * sign it: every student, nobody (optional), or the cast of one production. Replacing the PDF makes a new version;
 * signatures stay with the version they were given for. Forms are retired, never deleted, so signatures keep their form.
 */
public class FormsRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { NAME, FORM_FILE, FORM_VERSION, NEEDED_BY, IS_ACTIVE, SIGNERS };
	public static final String EVERYONE = "everyone", OPTIONAL = "optional";
	/** Who signs: a parent (or an adult student for themself), a parent and the student, or the student. */
	public static final String BY_PARENT = "parent", BY_BOTH = "both", BY_STUDENT = "student";

	public FormsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.forms(), ENTITY_FIELDS, "FORM-%04d");

	}

	public String add ( String title, String file, String neededBy ) throws AppWarning, IOException {

		if ( title == null || title.isBlank() || title.strip().length() > 100 ) throw new AppWarning("Enter the form's title (up to 100 characters).");
		Map<EntityField, String> form = new HashMap<>();
		form.put(NAME, title.strip());
		form.put(FORM_FILE, file);
		form.put(FORM_VERSION, "1");
		form.put(NEEDED_BY, neededBy);
		form.put(IS_ACTIVE, "true");
		return createNewEntry(form);

	}

	/** A new PDF for the form: its version goes up, and everyone who must sign it signs again. */
	public void replace ( String id, String file ) throws AppWarning, IOException {

		changeRegisterValue(id, FORM_FILE, file, true);
		changeRegisterValue(id, FORM_VERSION, String.valueOf(version(id) + 1), true);
		save();

	}

	/** BY_PARENT (also when never set), BY_BOTH or BY_STUDENT. */
	public String signers ( String id ) {

		String by = getFieldValue(id, SIGNERS);
		return BY_BOTH.equals(by) || BY_STUDENT.equals(by) ? by : BY_PARENT;

	}

	public void setSigners ( String id, String by ) throws AppWarning, IOException {

		if ( !java.util.List.of(BY_PARENT, BY_BOTH, BY_STUDENT).contains(by) ) throw new AppWarning("Choose who signs.");
		changeRegisterValue(id, SIGNERS, by, false);

	}

	public void setNeededBy ( String id, String neededBy ) throws AppWarning, IOException { changeRegisterValue(id, NEEDED_BY, neededBy, false); }

	public void setActive ( String id, boolean active ) throws AppWarning, IOException { changeRegisterValue(id, IS_ACTIVE, String.valueOf(active), false); }

	public String title ( String id ) { return getFieldValue(id, NAME); }

	public String file ( String id ) { return getFieldValue(id, FORM_FILE); }

	public int version ( String id ) { return Integer.parseInt(String.valueOf((Object) getFieldValue(id, FORM_VERSION))); }

	/** EVERYONE, OPTIONAL, or a production's ID (its cast must sign). */
	public String neededBy ( String id ) { return getFieldValue(id, NEEDED_BY); }

	public boolean isActive ( String id ) { Object active = getFieldValue(id, IS_ACTIVE); return Boolean.TRUE.equals(active) || "true".equals(String.valueOf(active)); }

	public List<String> active () { return getOrderedIDs().stream().filter(this::isActive).toList(); }

}
