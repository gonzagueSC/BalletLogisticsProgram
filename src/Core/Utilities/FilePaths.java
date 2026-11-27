package Core.Utilities;

import java.io.File;
import java.time.LocalDate;

import static Core.Utilities.DataConstants.*;


@SuppressWarnings("unused")
public class FilePaths {
	
	public static final String userHome = System.getProperty("user.home");
	// Per-OS app data folder: Application Support on macOS, %APPDATA% on Windows, XDG data dir elsewhere.
	public static final File configFolder = appDataFolder("Data Management App");
	public static final File storageFolder = new File(configFolder, "Data");
	public static final File AttendanceFolder = new File(storageFolder, "Attendance");
	public static final File StudentsFolder = new File(storageFolder, "StudentData");
	public static final File AdminFolder = new File(storageFolder, ".AdminDetails");
	public static final File AdminUsersAndPassword = new File(AdminFolder, "util");
	public static final File AdminRoles = new File(AdminFolder, "adminRoles");
	public static final File Inbox = new File(AdminFolder, "inbox");
	public static final File Bookings = new File(AdminFolder, "bookings");
	public static final File ClassChanges = new File(AdminFolder, "classChanges");
	public static final File TuitionEntries = new File(AdminFolder, "tuition");
	public static final File CompanyRanks = new File(AdminFolder, "companyRanks");
	public static final File Auditions = new File(AdminFolder, "auditions");
	public static final File AuditionScores = new File(AdminFolder, "auditionScores");
	public static final File ReportPresets = new File(AdminFolder, "reportPresets");
	public static final File Levels = new File(AdminFolder, "levels");
	public static final File Studios = new File(AdminFolder, "studios");
	public static final File Teachers = new File(AdminFolder, "teachers");
	public static final File ClassSchedules = new File(AdminFolder, "active_schedules");
	public static final File AuditSchedules = new File(AdminFolder, "audit_schedules");
	public static final File Costumes = new File(AdminFolder, "costumes");
	public static final File PieceTypes = new File(AdminFolder, "costume_types");
	public static final File ProductionsFolder = new File(storageFolder, "Productions");
	public static final File ProductionsFile = new File(ProductionsFolder, "AllProductions");
	public static final File RegisteredStudents = new File(StudentsFolder, "RegisteredStudents");
	public static final String ATTENDANCE_PREFIX = "Attendance_";
	
	// Worked out from the date on every call, so a session running past midnight (or into a new month) uses the right file.
	public static File attendanceFile ( LocalDate date ) {
		
		File month = new File(AttendanceFolder, Months[date.getMonthValue() - 1] + " " + date.getYear());
		return new File(month, ATTENDANCE_PREFIX + date);
		
	}
	
	private static File appDataFolder ( String appName ) {
		
		String override = System.getProperty("ballet.dataDir"); // the compatibility check points the app at sample data this way
		if ( override != null ) return new File(override);
		String os = System.getProperty("os.name").toLowerCase();
		if ( os.contains("win") ) {
			String appData = System.getenv("APPDATA");
			return new File(appData != null ? appData : userHome, appName);
		}
		if ( os.contains("mac") ) return new File(userHome, "Library/Application Support/" + appName);
		String xdg = System.getenv("XDG_DATA_HOME");
		return new File(xdg != null ? xdg : userHome + "/.local/share", appName);
		
	}
	
}
