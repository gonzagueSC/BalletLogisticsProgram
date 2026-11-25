package control;

import SwingCards.*;

public class DialogGenerator {


	
	
	


	public static void assignStudentDialog(String productionName, String role, ShowRolesAndCastingRight panel) {

		new AssignStudentDialog(Main.frame, panel, productionName, role);

	}

	public static void addRemoveDialog(String productionName, String role, ShowRolesAndCastingRight panel,
			String studentID, String[] casts) {

		new AddRemoveCastedDialog(Main.frame, panel, productionName, role, studentID, casts);

	}

	public static void newPerformanceDialog(String productionName, ShowPerformancesLeft panel) {

		new NewPerformanceDialog(Main.frame, panel, productionName);

	}
	
	public static void newRehearsalDataDialog(String rehearsal) {

		new showRehearsalDataDialog(Main.frame, rehearsal);

	}
	
	public static void newClassEditor(SchedulesClasses panel, String rehearsal) {
		
		new SchedulesClassesEditor(Main.frame, panel, rehearsal);
		
	}
	
	public static void newClassDialog(SchedulesClasses panel) {
		
		new NewClassDialog(Main.frame, panel);
		
	}
	
	public static void newRehearsalDialog(SchedulesRehearsals panel) {

		new NewRehearsalDialog(Main.frame, panel);

	}
	
	
	
	public static void createCheckInDialog(String studentID, StudentView panel) {
		
		new CheckInDialog(Main.frame, studentID, panel);
		
	}
	
	public static void createFilterFrame(int page, String[] filters) {

		new FilterDialog(Main.frame, page, filters);

	}
	

}
