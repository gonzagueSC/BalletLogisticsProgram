package SwingCards;

import java.time.LocalDate;
import Entities.TopLevelEntities.SchedulesRegistry;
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
import java.util.Arrays;

public class NewClassDialog extends Dialog {
	
	private static final String TIME_PATTERN = "h:mm a";
	
	private String[] levels = new String[0];
	
	private final View content;
	
	private final Button selectLevels;
	
	public NewClassDialog ( JFrame parent, SchedulesClasses panel ) {
		
		View newContent = ScheduleLayout.create();
		
		super(parent, "New Class", newContent, ScheduleLayout.WIDTH, ScheduleLayout.HEIGHT);
		
		content = newContent;
		
		MultipleSelectStaticCalendar calendar = new MultipleSelectStaticCalendar(970, 240);
		
		TextField className = new TextField(content);
		
		TextField classTime = new TextField(content);
		classTime.setPlaceholder("hh:mm AM/PM - hh:mm AM/PM");
		
		DropdownMenu studio = new DropdownMenu(content,
			   EntityMapper.get(StudiosRegistry.class).getAllStudioNames().toArray(String[]::new));
		
		DropdownMenu teacher = new DropdownMenu(content,
			   EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().toArray(String[]::new));
		
		selectLevels = new Button(content, "Select Levels\u2026", ButtonStyle.MENU);
		selectLevels.onClick(() -> new LevelSelectionDialog(dialog, levels, this::setLevels));
		
		Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(this::close);
		
		Button save = new Button(content, "Save", ButtonStyle.NAVIGATION);
		save.setRole(Button.Role.PRIMARY);
		
		save.onClick(() -> {
			
			save.setEnabled(false);
			
			if ( save(calendar, className.getText(), classTime.getText(), studio.getSelected(),
				   teacher.getSelected()) ) {
				
				panel.Update();
				
				close();
				
				Prompt.success(panel, "Classes added.");
				
			}
			
			save.setEnabled(true);
			
		});
		
		try {
			
			content.add(new Label(content, "New Class", TextRole.HEADING), 2, ScheduleLayout.TITLE_ROW, 2, 1);
			content.add(new LegacyComponent<>(content, calendar), 1, ScheduleLayout.CALENDAR_ROW, 4, 1);
			
			ScheduleLayout.place(content, "Class Name", className, 1, 1);
			ScheduleLayout.place(content, "Class Start Time - End Time", classTime, 2, 1);
			ScheduleLayout.place(content, "Studio", studio, 1, 2);
			ScheduleLayout.place(content, "Teacher", teacher, 2, 2);
			ScheduleLayout.place(content, "Level", selectLevels, 1, 3);
			
			content.add(cancel, 2, ScheduleLayout.BUTTON_ROW);
			content.add(save, 3, ScheduleLayout.BUTTON_ROW);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		show();
		
	}
	
	private boolean save ( MultipleSelectStaticCalendar calendar, String name, String time, String studio,
	                       String teacher ) {
		
		String[] days = calendar.getSelectedDays();
		
		if ( days.length < 1 || days[0].isBlank() ) return fail("Please select Day(s)");
		
		if ( name.isBlank() ) return fail("Please Add a Name");
		
		String[] times = ScheduleLayout.splitTimes(time);
		
		if ( times == null || !FieldRules.isTimeValid(times[0], TIME_PATTERN)
			   || !FieldRules.isTimeValid(times[1], TIME_PATTERN) ) {
			
			return fail("Please Format Times as hh:mm AM/PM - hh:mm AM/PM");
			
		}
		
		if ( studio.isBlank() ) return fail("Please Select a Studio");
		
		if ( teacher.isBlank() ) return fail("Please Select a Teacher");
		
		if ( levels.length == 0 ) return fail("Please Select at least one Level");
		
		try {
			
			EntityMapper.get(SchedulesRegistry.class).addClass(name, days, studio, teacher, String.join("|", levels),
				   time.trim().split(" - ")[0], time.trim().split(" - ")[1], LocalDate.now());
			
		} catch ( Exception ex ) {
			
			return fail(ex.getMessage());
			
		}
		
		return true;
		
	}
	
	private boolean fail ( String message ) {
		
		Prompt.error(content, message);
		
		return false;
		
	}
	
	public void setLevels ( String[] arr ) {
		
		levels = arr;
		
		selectLevels.setText(arr.length == 0 ? "Select Levels\u2026" : String.join(", ", arr));
		
	}
	
}
