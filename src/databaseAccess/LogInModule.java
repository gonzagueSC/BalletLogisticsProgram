package databaseAccess;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import control.Main;
import control.PromptsService;
import databaseConstants.*;
import swingConstants.ViewConstants;
import util.Globals;

public class LogInModule {
	
	public static boolean checkForAdmin(File database, String AdminName, String ID) {

		String regex = " ";

		try {

			// use DatabaseReader to check for a line matching AdminName and ID
			return DatabaseCore.checkForLine(database, regex, AdminName, ID);

		} catch (Exception e) {

			e.printStackTrace();

		}

		return false;

	}
	
	public static void createAdmin(String Name, String Password) {
		
		if (!Name.isBlank() && !Password.isBlank() && Name.split(" ").length < 2) {

			DatabaseCore.writeToDatabase(Globals.AdminUsersAndPassword,
					Name + " " + DatabaseCore.hash(Password));
			Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW);

		} else if (Name.split(" ").length > 1) { 
			
			PromptsService.FailurePrompt("Usernames can’t contain spaces.");
			
		} else {

			PromptsService.FailurePrompt("Enter a username and a password.");

		}
		
	}
	
	public static void LogStudentIn(String studentName, String birthDate) {
		
		File AttendanceToday = Databases.AttendanceToday;
		File Students = Databases.RegisteredStudents;
		
		if (studentName.equals("")) return;
		try {
			try {
				
				LocalDate check = DatabaseCore.isValidDate(birthDate);
				
				if (StudentsModule.checkForDuplicateStudent(Students, studentName, birthDate)) {
					
					Main.Router.showDynamicView(ViewConstants.STUDENT_VIEW, StudentsModule.getStudentID(studentName, birthDate));
					return;
					
				}
			} catch (Exception ex) {
				
				ex.printStackTrace();
				
				
			}
		} catch (DateTimeParseException ex) {

			PromptsService.FailurePrompt("Enter the birth date as MM/DD/YYYY.");

		}
		PromptsService.FailurePrompt("No student matches that name and birth date.");
		
	}

}
