package SwingCards;

import control.PickerDialogs;

import Core.ComposedObjects.WeekCalendar;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.TeachersRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.Prompt;
import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.DropdownMenu;
import Core.Swing.Label;
import Core.Swing.TextField;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;

public class NewRehearsalDialog extends Dialog {
	
	private static final String TIME_PATTERN = "[h]h:mm a";
	
	private static final int DATE_SUFFIX_LENGTH = 11;
	
	private String[] roles = new String[0];
	
	private String productionName = "";
	
	private final View content;
	
	private final Button selectRoles;
	
	public NewRehearsalDialog ( JFrame parent, SchedulesRehearsals panel ) {
		
		View newContent = ScheduleLayout.create();
		
		super(parent, "New Rehearsal", newContent, ScheduleLayout.WIDTH, ScheduleLayout.HEIGHT);
		
		content = newContent;
		
		WeekCalendar calendar = new WeekCalendar(content, WeekCalendar.Mode.PICK_DATE);
		calendar.setEvents(ScheduleLayout::eventsOn);
		
		TextField rehearsalName = new TextField(content);
		
		TextField rehearsalTime = new TextField(content);
		rehearsalTime.setPlaceholder("hh:mm AM/PM - hh:mm AM/PM");
		
		DropdownMenu studio = new DropdownMenu(content,
			   EntityMapper.get(StudiosRegistry.class).getAllStudioNames().toArray(String[]::new));
		
		DropdownMenu teacher = new DropdownMenu(content,
			   EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().toArray(String[]::new));
		
		DropdownMenu production = new DropdownMenu(content, EntityMapper.get(ProductionsRegistryEntity.class).getProductionList(false, false));
		
		productionName = productionOf(production.getSelected());
		
		production.onChange(() -> {
			
			String selection = productionOf(production.getSelected());
			
			if ( !selection.equals(productionName) ) setRoles(new String[0]);
			
			productionName = selection;
			
		});
		
		selectRoles = new Button(content, "Select Roles\u2026", ButtonStyle.MENU);
		selectRoles.onClick(() -> PickerDialogs.roles(dialog, productionOf(production.getSelected()), roles,
			   this::setRoles));
		
		Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(this::close);
		
		Button save = new Button(content, "Save", ButtonStyle.NAVIGATION);
		save.setRole(Button.Role.PRIMARY);
		
		save.onClick(() -> {
			
			save.setEnabled(false);
			
			if ( save(calendar.getSelectedDate(), rehearsalName.getText(), rehearsalTime.getText(),
				   studio.getSelected(), teacher.getSelected(), production.getSelected()) ) {
				
				panel.Update();
				
				close();
				
			}
			
			save.setEnabled(true);
			
		});
		
		try {
			
			content.add(new Label(content, "New Rehearsal", TextRole.HEADING), 2, ScheduleLayout.TITLE_ROW, 2, 1);
			content.add(calendar, 1, ScheduleLayout.CALENDAR_ROW, 4, 1);
			
			ScheduleLayout.place(content, "Rehearsal Name", rehearsalName, 1, 1);
			ScheduleLayout.place(content, "Rehearsal Start Time - End Time", rehearsalTime, 2, 1);
			ScheduleLayout.place(content, "Studio", studio, 1, 2);
			ScheduleLayout.place(content, "Teacher", teacher, 2, 2);
			ScheduleLayout.place(content, "Production", production, 1, 3);
			ScheduleLayout.place(content, "Roles", selectRoles, 2, 3);
			
			content.add(cancel, 2, ScheduleLayout.BUTTON_ROW);
			content.add(save, 3, ScheduleLayout.BUTTON_ROW);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		show();
		
	}
	
	private static String productionOf ( String selection ) {
		
		if ( selection.length() < DATE_SUFFIX_LENGTH ) return selection;
		
		return selection.substring(0, selection.length() - DATE_SUFFIX_LENGTH);
		
	}
	
	private boolean save ( String date, String name, String time, String studio, String teacher,
	                       String production ) {
		
		if ( date.isBlank() ) return fail("Please select a Date");
		
		if ( name.isBlank() ) return fail("Please Add a Name");
		
		String[] times = time.trim().split(" - ");
		
		if ( times.length != 2 || !FieldRules.isTimeValid(times[0], TIME_PATTERN)
			   || !FieldRules.isTimeValid(times[1], TIME_PATTERN) ) {
			
			return fail("Please Format Times as hh:mm AM/PM - hh:mm AM/PM");
			
		}
		
		if ( studio.isBlank() ) return fail("Please Select a Studio");
		
		if ( teacher.isBlank() ) return fail("Please Select a Teacher");
		
		if ( production.isBlank() ) return fail("Please Select a Production");
		
		if ( roles.length == 0 || roles.length < 2 && roles[0].isBlank() ) {
			
			return fail("Please Select at Least One Role");
			
		}
		
		try {
			
			EntityMapper.get(ProductionsRegistryEntity.class).addRehearsal(productionOf(production), name, date, studio, teacher, roles, times[0],
				   times[1]);
			
		} catch ( Exception ex ) {
			
			return fail(ex.getMessage());
			
		}
		
		return true;
		
	}
	
	private boolean fail ( String message ) {
		
		Prompt.error(content, message);
		
		return false;
		
	}
	
	public void setRoles ( String[] arr ) {
		
		this.roles = arr;
		
		selectRoles.setText(arr.length == 0 ? "Select Roles\u2026" : String.join(", ", arr));
		
	}
	
	public void setProductionName ( String name ) {
		
		this.productionName = name;
		
	}
	
}
