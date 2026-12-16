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

/**
 * Every student's inbox in one list: booking decisions, published audition results, rank changes. Unread counts are
 * counted from the SEEN flags when asked, never stored, so they can't drift.
 */
public class InboxRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { STUDENT, DATE, INBOX_KIND, MESSAGE, SEEN };

	public InboxRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.inbox(), ENTITY_FIELDS, "MESSAGE-%05d");

	}

	public String send ( String studentID, String kind, String text ) throws AppWarning, IOException {

		Map<EntityField, String> message = new HashMap<>();
		message.put(STUDENT, studentID);
		message.put(DATE, Core.Utilities.Chronos.today().toString());
		message.put(INBOX_KIND, kind);
		message.put(MESSAGE, text);
		message.put(SEEN, "false");
		return createNewEntry(message);

	}

	/** A student's messages, newest first. */
	public List<String> forStudent ( String studentID ) {

		List<String> mine = new ArrayList<>(getOrderedIDs().stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT))).toList());
		Collections.reverse(mine);
		return mine;

	}

	public long unreadCount ( String studentID ) { return forStudent(studentID).stream().filter(id -> !isSeen(id)).count(); }

	public boolean isSeen ( String messageID ) {

		Object seen = getFieldValue(messageID, SEEN);
		return Boolean.TRUE.equals(seen) || "true".equals(String.valueOf(seen));

	}

	public void markSeen ( String messageID ) throws AppWarning, IOException { changeRegisterValue(messageID, SEEN, "true", false); }

	public void markAllSeen ( String studentID ) throws AppWarning, IOException {

		for ( String id : forStudent(studentID) ) if ( !isSeen(id) ) changeRegisterValue(id, SEEN, "true", true);
		save();

	}

}
