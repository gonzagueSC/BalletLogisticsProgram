package databaseAccess;

import Core.Utilities.AppError;
import Core.Utilities.Passwords;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import control.Main;
import control.PromptsService;
import databaseConstants.*;
import swingConstants.ViewConstants;
import util.Globals;

public class LogInModule {
	
	/** Checks a username and password, and re-saves an old-format password hash as PBKDF2. */
	public static boolean logIn(File database, String name, String password) {

		try {

			for (String line : DatabaseCore.returnAllFile(database)) {

				String[] parts = line.split(" ");
				if (parts.length < 2 || !parts[0].equals(name) || !Passwords.verify(password, parts[1])) continue;

				if (Passwords.needsUpgrade(parts[1])) {
					DatabaseCore.editLine(database, line, name + " " + Passwords.hash(password));
				}
				return true;

			}

		} catch (Exception e) {

			AppError.report(e);

		}

		return false;

	}
	
	public static void createAdmin(String Name, String Password) {
		
		if (!Name.isBlank() && !Password.isBlank() && Name.split(" ").length < 2) {

			DatabaseCore.writeToDatabase(Globals.AdminUsersAndPassword,
					Name + " " + Passwords.hash(Password));
			Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW);

		} else if (Name.split(" ").length > 1) { 
			
			PromptsService.FailurePrompt("Usernames can’t contain spaces.");
			
		} else {

			PromptsService.FailurePrompt("Enter a username and a password.");

		}
		
	}
	
	public static void LogStudentIn(String studentName, String birthDate) {
		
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
				
				AppError.report(ex);
				
				
			}
		} catch (DateTimeParseException ex) {

			PromptsService.FailurePrompt("Enter the birth date as MM/DD/YYYY.");

		}
		PromptsService.FailurePrompt("No student matches that name and birth date.");
		
	}

}
