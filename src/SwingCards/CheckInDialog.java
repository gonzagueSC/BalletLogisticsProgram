package SwingCards;

import Core.Utilities.DataConstants;
import databaseAccess.SchedulesModule;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.ChoiceDialog;
import Core.ComposedObjects.Prompt;
import control.Main;
import databaseAccess.AttendanceModule;
import swingConstants.ViewConstants;

import javax.swing.*;
import java.util.Arrays;
import java.util.stream.Stream;

public class CheckInDialog {
	
	private static final String OPEN_PRACTICE = "Open Practice";
	
	public CheckInDialog ( JFrame parent, String ID, StudentView panel ) {
		
		String[] classes = Stream.concat(
			   Arrays.stream(SchedulesModule.getAllUpcomingClassesBelowLevelToday(EntityMapper.get(StudentsRegistryEntity.class).<String>getFieldValue(ID, DataConstants.LEVEL))).map(entry -> entry.split(", ")[0]),
			   Stream.of(OPEN_PRACTICE)).toArray(String[]::new);
		
		ChoiceDialog[] holder = new ChoiceDialog[1];
		
		holder[0] = ChoiceDialog.single(parent, "What class will you be attending?", classes, name -> name,
			   className -> {
				   
				   if ( className == null || className.isBlank() ) {
					   
					   Prompt.error(holder[0].getContent(), "Choose a class or activity.");
					   
					   return false;
					   
				   }
				   
				   try {
					   
					   AttendanceModule.CheckStudentIn(ID, className);
					   
				   } catch ( Exception e ) {
					   
					   AppError.log(e);
					   
					   Prompt.error(holder[0].getContent(), "Couldn’t save the check-in. Try again.");
					   
					   return false;
					   
				   }
				   
				   holder[0].close();
				   
				   panel.Update(ID);
				   
				   Prompt.success(panel, "Checked in.");
				   
				   Main.Router.showDynamicView(ViewConstants.STUDENT_VIEW);
				   
				   return true;
				   
			   });
		
		holder[0].show();
		
	}
	
}
