package SwingCards;

import Entities.TopLevelEntities.AttendanceRegistry;
import java.util.List;
import java.util.ArrayList;
import Entities.TopLevelEntities.SchedulesRegistry;
import Core.Utilities.DataConstants;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.ChoiceDialog;
import Core.ComposedObjects.Prompt;
import control.Main;
import swingConstants.ViewConstants;

import javax.swing.*;
import java.util.stream.Stream;

public class CheckInDialog {
	
	private static final String OPEN_PRACTICE = "Open Practice";
	
	public CheckInDialog ( JFrame parent, String ID, StudentView panel ) {
		
		List<String> upcoming = new ArrayList<>();
		AppError.attempt(() -> upcoming.addAll(EntityMapper.get(SchedulesRegistry.class).getUpcomingClassNamesToday(EntityMapper.get(StudentsRegistryEntity.class).<String>getFieldValue(ID, DataConstants.LEVEL))));
		String[] classes = Stream.concat(upcoming.stream(), Stream.of(OPEN_PRACTICE)).toArray(String[]::new);
		
		ChoiceDialog[] holder = new ChoiceDialog[1];
		
		holder[0] = ChoiceDialog.single(parent, "What class will you be attending?", classes, name -> name,
			   className -> {
				   
				   if ( className == null || className.isBlank() ) {
					   
					   Prompt.error(holder[0].getContent(), "Choose a class or activity.");
					   
					   return false;
					   
				   }
				   
				   try {
					   
					   AttendanceRegistry.checkIn(ID, className);
					   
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
