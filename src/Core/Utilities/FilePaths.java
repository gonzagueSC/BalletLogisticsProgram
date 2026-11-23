package Core.Utilities;

import java.io.File;
import java.time.LocalDate;

import static Core.Utilities.DataConstants.*;


@SuppressWarnings("unused")
public class FilePaths {
	
	public static final String userHome = System.getProperty("user.home");
	// Per-OS app data folder: Application Support on macOS, %APPDATA% on Windows, XDG data dir elsewhere.
	public static final File configFolder = appDataFolder("Data Management App");
	public static final File desktopFolder = new File(userHome, "Desktop");
	public static final File storageFolder = new File(configFolder, "Data");
	public static final File AttendanceFolder = new File(storageFolder, "Attendance");
	public static final File StudentsFolder = new File(storageFolder, "StudentData");
	public static final File AdminFolder = new File(storageFolder, ".AdminDetails");
	public static final File AdminUsersAndPassword = new File(AdminFolder, "util");
	public static final File AdminRoles = new File(AdminFolder, "adminRoles");
	public static final File Levels = new File(AdminFolder, "levels");
	public static final File Studios = new File(AdminFolder, "studios");
	public static final File Teachers = new File(AdminFolder, "teachers");
	public static final File ClassSchedules = new File(AdminFolder, "active_schedules");
	public static final File AuditSchedules = new File(AdminFolder, "audit_schedules");
	public static final File Costumes = new File(AdminFolder, "costumes");
	public static final File ProductionsFolder = new File(storageFolder, "Productions");
	public static final File ProductionsFile = new File(ProductionsFolder, "AllProductions");
	public static final File RegisteredStudents = new File(StudentsFolder, "RegisteredStudents");
	// Computed on every call so a session that runs past midnight (or into a new month) writes to the right file.
	public static File monthFolder() {
		LocalDate today = LocalDate.now();
		return new File(AttendanceFolder, Months[today.getMonthValue() - 1] + " " + today.getYear());
	}

	public static File attendanceToday() {
		File month = monthFolder();
		month.mkdirs();
		File file = new File(month, "Attendance_" + LocalDate.now());
		try {
			file.createNewFile();
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		return file;
	}
	public static final File[] folders = { storageFolder, AttendanceFolder, StudentsFolder, AdminFolder,
		   ProductionsFolder };
	public static final File[] files = { RegisteredStudents, AdminUsersAndPassword, ProductionsFile,
		   Levels, Studios, Teachers, ClassSchedules};
	
	private static File appDataFolder ( String appName ) {
		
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
