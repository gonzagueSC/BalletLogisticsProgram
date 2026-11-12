package SwingCards;

import Core.ComposedObjects.ChoiceDialog;
import Core.ComposedObjects.Prompt;
import control.Main;
import databaseAccess.AttendanceModule;
import databaseAccess.StudentsModule;
import swingConstants.ViewConstants;

import javax.swing.*;
import java.util.Arrays;
import java.util.stream.Stream;

public class CheckInDialog {
	
	private static final String OPEN_PRACTICE = "Open Practice";
	
	public CheckInDialog ( JFrame parent, String ID, StudentView panel ) {
		
		String[] classes = Stream.concat(
			   Arrays.stream(StudentsModule.getUpcomingClassesToday(ID)).map(entry -> entry.split(", ")[0]),
			   Stream.of(OPEN_PRACTICE)).toArray(String[]::new);
		
		ChoiceDialog[] holder = new ChoiceDialog[1];
		
		holder[0] = ChoiceDialog.single(parent, "What class will you be attending?", classes, name -> name,
			   className -> {
				   
				   if ( className == null || className.isBlank() ) {
					   
					   Prompt.error(holder[0].getContent(), "Please select a Class/Activity");
					   
					   return false;
					   
				   }
				   
				   try {
					   
					   AttendanceModule.CheckStudentIn(ID, className);
					   
				   } catch ( Exception e ) {
					   
					   e.printStackTrace();
					   
					   Prompt.error(holder[0].getContent(), "Database Error Code 2: Writing");
					   
					   return false;
					   
				   }
				   
				   holder[0].close();
				   
				   panel.Update(ID);
				   
				   Prompt.success(panel, "Successfully checked in!");
				   
				   Main.Router.showDynamicView(ViewConstants.STUDENT_VIEW);
				   
				   return true;
				   
			   });
		
		holder[0].show();
		
	}
	
}
