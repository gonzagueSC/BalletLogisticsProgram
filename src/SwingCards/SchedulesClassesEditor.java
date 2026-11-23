package SwingCards;

import java.util.Map;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.Prompt;
import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.DropdownMenu;
import Core.Swing.Label;
import Core.Swing.LegacyComponent;
import Core.Swing.TextField;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import systemSwing.MultipleSelectStaticCalendar;

import javax.swing.*;

import static Core.Utilities.DataConstants.*;

public class SchedulesClassesEditor extends Dialog {
	
	private static final String TIME_PATTERN = "h:mm a";
	
	private final View content;
	
	public SchedulesClassesEditor ( JFrame parent, SchedulesClasses panel, String classID ) {
		
		View newContent = ScheduleLayout.create();
		
		super(parent, "Edit Class", newContent, ScheduleLayout.WIDTH, ScheduleLayout.HEIGHT);
		
		content = newContent;
		
		Map<EntityField, String> details = EntityMapper.get(SchedulesRegistry.class).getMapForID(classID);
		String[] parts = { details.get(NAME), details.get(DAYS_OF_THE_WEEK), SchedulesRegistry.displayTime(details.get(START_TIME)),
			   SchedulesRegistry.displayTime(details.get(END_TIME)), details.get(LOCATION), details.get(TEACHER), details.get(LEVEL) };
		
		MultipleSelectStaticCalendar calendar = new MultipleSelectStaticCalendar(970, 240);
		
		for ( String day : parts[1].split(" ") ) {
			
			calendar.UpdateSelected(day);
			
		}
		
		TextField classTime = new TextField(content);
		classTime.setPlaceholder("hh:mm AM/PM - hh:mm AM/PM");
		classTime.setText(parts[2] + " - " + parts[3]);
		
		DropdownMenu studio = new DropdownMenu(content,
			   EntityMapper.get(StudiosRegistry.class).getAllStudioNames().toArray(String[]::new));
		studio.setSelected(parts[4]);
		
		DropdownMenu teacher = new DropdownMenu(content,
			   EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().toArray(String[]::new));
		teacher.setSelected(parts[5]);
		
		DropdownMenu level = new DropdownMenu(content,
			   EntityMapper.get(LevelsRegistry.class).getAllLevelNames().toArray(String[]::new));
		level.setSelected(parts[6]);
		
		Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(this::close);
		
		Button save = new Button(content, "Save", ButtonStyle.NAVIGATION);
		save.setRole(Button.Role.PRIMARY);
		
		save.onClick(() -> {
			
			save.setEnabled(false);
			
			if ( save(classID, calendar.getSelectedDays(), classTime.getText(), studio.getSelected(),
				   teacher.getSelected(), level.getSelected()) ) {
				
				panel.Update();
				
				close();
				
			}
			
			save.setEnabled(true);
			
		});
		
		try {
			
			content.add(new Label(content, parts[0], TextRole.HEADING), 2, ScheduleLayout.TITLE_ROW, 2, 1);
			content.add(new LegacyComponent<>(content, calendar), 1, ScheduleLayout.CALENDAR_ROW, 4, 1);
			
			ScheduleLayout.place(content, "Class Start Time - End Time", classTime, 2, 1);
			ScheduleLayout.place(content, "Studio", studio, 1, 2);
			ScheduleLayout.place(content, "Teacher", teacher, 2, 2);
			ScheduleLayout.place(content, "Level", level, 1, 3);
			
			content.add(cancel, 2, ScheduleLayout.BUTTON_ROW);
			content.add(save, 3, ScheduleLayout.BUTTON_ROW);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		show();
		
	}
	
	private boolean save ( String classID, String[] days, String time, String studio, String teacher,
	                       String level ) {
		
		if ( days.length < 1 || days[0].isBlank() ) return fail("Please select Day(s)");
		
		String[] times = ScheduleLayout.splitTimes(time);
		
		if ( times == null || !FieldRules.isTimeValid(times[0], TIME_PATTERN)
			   || !FieldRules.isTimeValid(times[1], TIME_PATTERN) ) {
			
			return fail("Please Format Times as hh:mm AM/PM - hh:mm AM/PM");
			
		}
		
		if ( studio.isBlank() ) return fail("Please Select a Studio");
		
		if ( teacher.isBlank() ) return fail("Please Select a Teacher");
		
		if ( level.isBlank() ) return fail("Please Select a Production");
		
		try {
			
			EntityMapper.get(SchedulesRegistry.class).editClass(classID, days, studio, teacher, level,
				   time.trim().split(" - ")[0], time.trim().split(" - ")[1]);
			
		} catch ( Exception ex ) {
			
			return fail(ex.getMessage());
			
		}
		
		return true;
		
	}
	
	private boolean fail ( String message ) {
		
		Prompt.error(content, message);
		
		return false;
		
	}
	
}
