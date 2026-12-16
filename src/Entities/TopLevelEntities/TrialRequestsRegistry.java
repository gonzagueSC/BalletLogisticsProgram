package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/** Trial-class requests sent from the studio's own website (the trial embed), until an admin marks them handled. */
public class TrialRequestsRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { DATE, NAME, EMAIL, PHONE_NUMBER, NOTES, TRIAL_STATUS };
	public static final String NEW = "New", HANDLED = "Handled";

	public TrialRequestsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.trialRequests(), ENTITY_FIELDS, "TRIAL-%05d");

	}

	public String add ( String name, String email, String phone, String details ) throws AppWarning, IOException {

		Map<EntityField, String> request = new HashMap<>();
		request.put(DATE, Core.Utilities.Chronos.today().toString());
		request.put(NAME, name);
		request.put(EMAIL, email);
		request.put(PHONE_NUMBER, phone);
		request.put(NOTES, details);
		request.put(TRIAL_STATUS, NEW);
		return createNewEntry(request);

	}

	/** Newest first. */
	public List<String> newestFirst () {

		List<String> ids = new ArrayList<>(getOrderedIDs());
		Collections.reverse(ids);
		return ids;

	}

	public long newCount () { return getOrderedIDs().stream().filter(id -> NEW.equals(getFieldValue(id, TRIAL_STATUS))).count(); }

	public void markHandled ( String id ) throws AppWarning, IOException { changeRegisterValue(id, TRIAL_STATUS, HANDLED, false); }

}
