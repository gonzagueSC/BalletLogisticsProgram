package Entities.ObjectEntities;

import Core.Databases.EntityMapper;
import Core.Databases.JSONObjectEntity;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Entities.TopLevelEntities.StudentsRegistryEntity;

import static Core.Utilities.DataConstants.*;

import java.io.*;
import java.lang.instrument.IllegalClassFormatException;
import java.time.*;
import java.util.*;

public class StudentEntity extends JSONObjectEntity {
	
	public static final String PROFILEDATA = "PROFILEDATA";
	public static final String ATTENDANCE = "ATTENDANCE";
	public static final String LEVELCHANGE = "LEVELCHANGE";
	public static final String CASTING = "CASTING";
	public static final String BOOKING = "BOOKING";
	public static final String AUDITION = "AUDITION";
	public static final String FINANCIAL = "FINANCIAL";
	public static final String ADMINNOTE = "ADMINNOTE";
	
	public static final String ProfileChangeFormat = PROFILEDATA + " %s" + DELIMITER + " %s Changed to %s";
	public static final String ChangeTuitionPlanFormat = FINANCIAL + " %s" + DELIMITER + " Tuition Plan Changed to " +
		   "%s";
	public static final String ChangeAccountBalanceFormat = FINANCIAL + " %s" + DELIMITER + " Account Balance Changed" +
		   " to %s";
	public static final String ChangeLevelFormat = LEVELCHANGE + " %s" + DELIMITER + " Moved to %s";
	public static final String CastingFormat = CASTING + " %s: Casted as %s in casts: %s";
	public static final String CastSwitchFormat = CASTING + " %s: %s: Switched from %s to %s";
	public static final String CastRemovalFormat = CASTING + " %s: %s: Removed from %s";
	public static final String TeachersNoteFormat = ADMINNOTE + " %s: %s - %s";
	
	public static final String ACTIVE = "ACTIVE";
	public static final String INACTIVE = "INACTIVE";
	public static final String MEDICAL_LEAVE = "MEDICAL LEAVE";
	
	
	private static final EntityField[] FIELDS = {
		   FIRST_NAME, LAST_NAME, DATE_OF_BIRTH, LEVEL, EMAIL, PHONE_NUMBER, MEDICAL_CONDITIONS, GENDER,
		   DATE_JOINED, ADDRESS, ACTIVITY_STATUS, TUITION_PLAN, BALANCE, HEIGHT, GIRTH, WAIST, HIPS, BUST_CHEST
		   , INSEAM, SLEEVE_LENGTH, NECK, BACK_LENGTH, SHOE_SIZE, CLASSES_PER_WEEK, AUDIT_LOG, DISCOUNT, COMPANY_RANK
	};
	
	@Override
	protected EntityField[] fields () { return FIELDS; }
	
	/** Fields in the order the student screens use (the old text-file layout). Unset values read as "-1". */
	public static final EntityField[] INFO_ORDER = {
		   FIRST_NAME, LAST_NAME, LEVEL, EMAIL, PHONE_NUMBER, MEDICAL_CONDITIONS, DATE_OF_BIRTH, GENDER, DATE_JOINED,
		   ADDRESS, ACTIVITY_STATUS, TUITION_PLAN, BALANCE, HEIGHT, GIRTH, WAIST, HIPS, BUST_CHEST, INSEAM,
		   SLEEVE_LENGTH, NECK, BACK_LENGTH, SHOE_SIZE, CLASSES_PER_WEEK
	};
	
	/** The log line written when each INFO_ORDER field changes (date, new value); null means not logged. */
	private static final String[] CHANGE_LOGS = {
		   PROFILEDATA + " %s: First Name Modified to %s", PROFILEDATA + " %s: Last Name Modified to %s",
		   LEVELCHANGE + " %s: Moved to %s", PROFILEDATA + " %s: Email Changed to %s",
		   PROFILEDATA + " %s: Phone number changed to %s", PROFILEDATA + " %s: Medical Conditions Changed to %s",
		   PROFILEDATA + " %s: Date of Birth Modified to %s", PROFILEDATA + " %s: Gender Modified to %s",
		   PROFILEDATA + " %s: Date Joined Modified to %s", PROFILEDATA + " %s: Address Changed to %s",
		   PROFILEDATA + " %s: Status Changed to %s", FINANCIAL + " %s: Tuition Plan Changed to %s",
		   FINANCIAL + " %s: Account Balance Changed to %s", PROFILEDATA + " %s: Height Updated to %s",
		   PROFILEDATA + " %s: Girth Updated to %s", PROFILEDATA + " %s: Waist Updated to %s",
		   PROFILEDATA + " %s: Hips Updated to %s", PROFILEDATA + " %s: Bust/Chest Updated to %s",
		   PROFILEDATA + " %s: Inseam Updated to %s", PROFILEDATA + " %s: Sleeve Length Updated to %s",
		   PROFILEDATA + " %s: Neck Updated to %s", PROFILEDATA + " %s: Back Length Updated to %s",
		   PROFILEDATA + " %s: Shoe Size Updated to %s", null
	};
	
	@SuppressWarnings("unused")
	public static final String[] STATUSES = { ACTIVE, INACTIVE, MEDICAL_LEAVE };
	
	public StudentEntity ( String studentID ) throws IOException, IllegalClassFormatException, AppWarning {
		
		super(studentID, FilePaths.studentsFolder());
		
		
	}
	
	@SuppressWarnings("unused")
	public Map<EntityField, String> getStudentData () {
		
		return this.getObjectValues();
		
	}
	
	public String getDisplay () {
		
		return this.getFieldValue(FIRST_NAME) + " " + getFieldValue(LAST_NAME);
		
	}
	
	public String getDisplay ( boolean longFormat ) {
		
		return getDisplay() + ((longFormat) ? " " + this.getFieldType(DATE_OF_BIRTH) : "");
		
	}
	
	
	public String getID () { return file.getName(); }
	
	public String[] getInfo () {
		
		String[] info = new String[INFO_ORDER.length];
		for ( int i = 0; i < INFO_ORDER.length; i++ ) {
			String raw = this.entityData.get(INFO_ORDER[i].getName());
			info[i] = raw == null ? "-1" : raw;
		}
		return info;
		
	}
	
	/** Also updates the registry's copy of the field, which lists, rosters and billing read. In bulk, the caller does that. */
	@Override
	public void saveField ( EntityField field, String valueToSave, boolean bulk ) throws IOException, AppWarning {
		
		super.saveField(field, valueToSave, bulk);
		if ( !bulk && Arrays.asList(StudentsRegistryEntity.ENTITY_FIELDS).contains(field) )
			EntityMapper.get(StudentsRegistryEntity.class).changeRegisterValue(getID(), field, this.entityData.get(field.getName()), false);
		
	}
	
	/** Saves the screens' info array: logs each changed field and keeps the registry's copy in sync. */
	public void saveInfo ( String[] info ) throws IOException, AppWarning, IllegalClassFormatException {
		
		String[] current = getInfo();
		Map<EntityField, String> registryChanges = new HashMap<>();
		StringBuilder logs = new StringBuilder();
		
		for ( int i = 0; i < INFO_ORDER.length && i < info.length; i++ ) {
			
			EntityField field = INFO_ORDER[i];
			String value = info[i] == null ? "" : info[i];
			if ( current[i].equals(value) || value.isBlank() && current[i].equals("-1") ) continue;
			if ( value.isBlank() && field.getFieldType() == LocalDate.class ) continue;
			if ( value.isBlank() && field.getFieldType() != String.class ) value = "-1"; // the old "not set" marker
			
			saveField(field, value, true);
			if ( CHANGE_LOGS[i] != null ) logs.append(String.format(CHANGE_LOGS[i], Core.Utilities.Chronos.today(), value)).append("\n");
			if ( Arrays.asList(StudentsRegistryEntity.ENTITY_FIELDS).contains(field) )
				registryChanges.put(field, this.entityData.get(field.getName()));
			
		}
		
		if ( !logs.isEmpty() ) saveField(AUDIT_LOG, Objects.requireNonNullElse(this.<String>getFieldValue(AUDIT_LOG), "") + logs, true);
		save();
		if ( !registryChanges.isEmpty() )
			EntityMapper.get(StudentsRegistryEntity.class).changeRegister(getID(), registryChanges);
		
	}
	
	/** Percent off the class price, 0 to 100; 0 when none was set. */
	public double discount () {
		Object discount = getFieldValue(DISCOUNT);
		return discount == null ? 0 : Double.parseDouble(String.valueOf(discount));
	}

	/** An admin's decision about this student: what was decided, by whom, and why when a reason was given. */
	public void logDecision ( String category, String admin, String action, String reason ) throws IOException, AppWarning {
		
		addLog(category + " " + Core.Utilities.Chronos.today() + ": " + action + " \u2014 by " + admin
			   + (reason == null || reason.isBlank() ? "" : ". Reason: " + reason.strip()));
		
	}
	
	public void addLog ( String logValue ) throws IOException, AppWarning {
		
		String logs = Objects.requireNonNullElse(getFieldValue(AUDIT_LOG), "");
		saveField(AUDIT_LOG, logs + logValue + "\n", false);
		
	}
	
	@SuppressWarnings("unused")
	public void changeProfileData ( EntityField field, String newValue ) throws IOException, AppWarning {
		
		String log = String.format(ProfileChangeFormat, Core.Utilities.Chronos.today(), getFieldValue(field), newValue);
		
		addLog(log);
		
	}
	
	@SuppressWarnings("unused")
	public void changeFinancialData ( EntityField field, String newValue ) throws IOException, AppWarning {
		
		String log;
		
		if ( field == BALANCE ) {
			
			log = String.format(ChangeAccountBalanceFormat, Core.Utilities.Chronos.today(), newValue);
			
		} else if ( field == TUITION_PLAN ) {
			
			log = String.format(ChangeTuitionPlanFormat, Core.Utilities.Chronos.today(), newValue);
			
		} else {
			
			throw new IllegalArgumentException("Financial Data Logs must be either account balance changes or " +
				   "tuition plan changes");
			
		}
		
		addLog(log);
		
	}
	
	@SuppressWarnings("unused")
	public void changeLevel ( String newLevel ) throws IOException, AppWarning {
		
		String log = String.format(ChangeLevelFormat, Core.Utilities.Chronos.today(), newLevel);
		
		addLog(log);
		
	}
	
	@SuppressWarnings("unused")
	public void CastStudent ( String role, String[] casts ) throws IOException, AppWarning {
		
		String log = String.format(CastingFormat, Core.Utilities.Chronos.today(), role, readArrayNaturally(casts));
		
		addLog(log);
		
	}
	
	
	
	/** Measurements older than this need retaking before a costume is fitted. */
	public static final Period MEASUREMENTS_GOOD_FOR = Period.ofYears(1);
	
	/** When a measurement was last taken, from its newest dated "Updated to" log line; null if never. */
	public LocalDate measuredOn ( EntityField field ) {
		
		String format = CHANGE_LOGS[Arrays.asList(INFO_ORDER).indexOf(field)];
		String marker = format.substring(format.indexOf("%s") + 2, format.lastIndexOf("%s")); // ": Height Updated to "
		LocalDate newest = null;
		
		for ( String line : getAllOfRecords(new String[]{ PROFILEDATA + " " }) ) {
			int at = line.indexOf(marker);
			if ( at < 0 ) continue;
			try {
				LocalDate date = LocalDate.parse(line.substring(PROFILEDATA.length() + 1, at));
				if ( newest == null || date.isAfter(newest) ) newest = date;
			} catch ( DateTimeException ignored ) { } // another log line that happens to contain the marker
		}
		return newest;
		
	}
	
	/** Which of these measurements were never taken or are older than MEASUREMENTS_GOOD_FOR. */
	public List<EntityField> outdatedMeasurements ( EntityField... fields ) {
		
		LocalDate cutoff = Core.Utilities.Chronos.today().minus(MEASUREMENTS_GOOD_FOR);
		return Arrays.stream(fields).filter(f -> {
			LocalDate taken = measuredOn(f);
			return taken == null || taken.isBefore(cutoff);
		}).toList();
		
	}
	
	/** Re-logs every filled-in measurement as taken today, for when a re-measure found no changes. */
	public void markMeasurementsCurrent () throws IOException, AppWarning {
		
		String[] info = getInfo();
		StringBuilder logs = new StringBuilder();
		for ( EntityField field : MEASUREMENT_FIELDS ) {
			int i = Arrays.asList(INFO_ORDER).indexOf(field);
			if ( !info[i].isBlank() && !info[i].equals("-1") ) logs.append(String.format(CHANGE_LOGS[i], Core.Utilities.Chronos.today(), info[i])).append("\n");
		}
		if ( !logs.isEmpty() ) saveField(AUDIT_LOG, Objects.requireNonNullElse(this.<String>getFieldValue(AUDIT_LOG), "") + logs, false);
		
	}
	
	/** The log line for a change in a student's casts for a role; null when the casts are the same. */
	public static String castChangeLog ( String role, String[] before, String[] after ) {
		
		if ( Set.of(before).equals(Set.of(after)) ) return null;
		if ( before.length == 0 ) return String.format(CastingFormat, Core.Utilities.Chronos.today(), role, String.join(", ", after));
		if ( after.length == 0 ) return String.format(CastRemovalFormat, Core.Utilities.Chronos.today(), role, castList(before));
		return String.format(CastSwitchFormat, Core.Utilities.Chronos.today(), role, castList(before), castList(after));
		
	}
	
	private static String castList ( String[] casts ) {
		
		return (casts.length == 1 ? "Cast: " : "Casts: ") + String.join(", ", casts);
		
	}
	
	/** A note saved with the minute it was written (2026-12-09T14:03), on one line since the log is one record per line. */
	@SuppressWarnings("unused")
	public void addTeachersNote ( String teacher, String Note ) throws IOException, AppWarning {
		
		String log = String.format(TeachersNoteFormat, Core.Utilities.Chronos.now().withSecond(0).withNano(0), Note.replaceAll("\\s*\\R\\s*", " ").strip(), teacher);
		
		addLog(log);
		
	}
	
	/** Removes one record, exactly as saved; false when it isn't there. */
	public boolean removeRecord ( String record ) throws IOException, AppWarning {
		
		List<String> lines = new ArrayList<>(Arrays.asList(getAllRecords()));
		if ( !lines.remove(record) ) return false;
		saveField(AUDIT_LOG, lines.isEmpty() ? "" : String.join("\n", lines) + "\n", false);
		return true;
		
	}
	
	@SuppressWarnings("unused")
	public String[] getAllRecords () {
		
		String allLogs = this.getFieldValue(AUDIT_LOG);
		return allLogs == null ? new String[0] : allLogs.lines().filter(line -> !line.isBlank()).toArray(String[]::new);
		
	}
	
	public String[] getAllOfRecords ( String[] allowedTypes ) {
		
		return Arrays.stream(getAllRecords()).filter(line -> Arrays.stream(allowedTypes).anyMatch(line::startsWith)).toArray(String[]::new);
		
	}
	
	@SuppressWarnings("unused")
	public String[] getAllProfileRecords () {
		
		String[] allowedTypes = { PROFILEDATA, ADMINNOTE };
		
		return getAllOfRecords(allowedTypes);
		
	}
	
	@SuppressWarnings("unused")
	public String[] getAllProductionRecords () {
		
		String[] allowedTypes = { CASTING, AUDITION };
		
		return getAllOfRecords(allowedTypes);
		
	}
	
	@SuppressWarnings("unused")
	public String[] getAllAdminRecords () {
		
		String[] allowedTypes = { LEVELCHANGE, FINANCIAL, BOOKING };
		
		return getAllOfRecords(allowedTypes);
		
	}
	
	
	
}
