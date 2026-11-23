package databaseAccess;

import Core.Utilities.AppError;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import control.Main;
import control.PromptsService;
import databaseConstants.*;
import swingConstants.ViewConstants;
import util.Globals;

public class LogInModule {
	
	
	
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
