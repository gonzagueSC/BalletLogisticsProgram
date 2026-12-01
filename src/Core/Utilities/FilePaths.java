package Core.Utilities;

import java.io.File;
import java.time.LocalDate;

import static Core.Utilities.DataConstants.*;


@SuppressWarnings("unused")
public class FilePaths {
	
	public static final String userHome = System.getProperty("user.home");
	// Per-OS app data folder: Application Support on macOS, %APPDATA% on Windows, XDG data dir elsewhere.
	// Each studio's data has this layout under its folder. The desktop's folder is the per-OS app data folder; on the
	// server each studio has its own. Worked out on every call, from whichever studio is current.
	public static File configFolder () { return Core.Databases.Studio.current().folder(); }
	public static File storageFolder () { return new File(configFolder(), "Data"); }
	public static File attendanceFolder () { return new File(storageFolder(), "Attendance"); }
	public static File studentsFolder () { return new File(storageFolder(), "StudentData"); }
	public static File adminFolder () { return new File(storageFolder(), ".AdminDetails"); }
	public static File adminUsersAndPassword () { return new File(adminFolder(), "util"); }
	public static File adminRoles () { return new File(adminFolder(), "adminRoles"); }
	public static File inbox () { return new File(adminFolder(), "inbox"); }
	public static File bookings () { return new File(adminFolder(), "bookings"); }
	public static File classChanges () { return new File(adminFolder(), "classChanges"); }
	public static File kioskDevices () { return new File(adminFolder(), "kioskDevices"); }
	public static File studentPins () { return new File(adminFolder(), "studentPins"); }
	public static File trialRequests () { return new File(adminFolder(), "trialRequests"); }
	public static File parents () { return new File(adminFolder(), "parents"); }

	public static File forms () { return new File(adminFolder(), "forms"); }
	public static File tuitionEntries () { return new File(adminFolder(), "tuition"); }
	public static File companyRanks () { return new File(adminFolder(), "companyRanks"); }
	public static File auditions () { return new File(adminFolder(), "auditions"); }
	public static File auditionScores () { return new File(adminFolder(), "auditionScores"); }
	public static File reportPresets () { return new File(adminFolder(), "reportPresets"); }
	public static File levels () { return new File(adminFolder(), "levels"); }
	public static File studios () { return new File(adminFolder(), "studios"); }
	public static File teachers () { return new File(adminFolder(), "teachers"); }
	public static File classSchedules () { return new File(adminFolder(), "active_schedules"); }
	public static File auditSchedules () { return new File(adminFolder(), "audit_schedules"); }
	public static File costumes () { return new File(adminFolder(), "costumes"); }
	public static File pieceTypes () { return new File(adminFolder(), "costume_types"); }
	public static File productionsFolder () { return new File(storageFolder(), "Productions"); }
	public static File productionsFile () { return new File(productionsFolder(), "AllProductions"); }
	public static File registeredStudents () { return new File(studentsFolder(), "RegisteredStudents"); }

	/** The desktop's data folder (the name never changes, for backwards compatibility). */
	public static File localDataFolder () { return appDataFolder("Data Management App"); }
	public static final String ATTENDANCE_PREFIX = "Attendance_";
	
	// Worked out from the date on every call, so a session running past midnight (or into a new month) uses the right file.
	public static File attendanceFile ( LocalDate date ) {
		
		File month = new File(attendanceFolder(), Months[date.getMonthValue() - 1] + " " + date.getYear());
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
