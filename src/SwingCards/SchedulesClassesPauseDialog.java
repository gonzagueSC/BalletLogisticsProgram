package SwingCards;

import Entities.TopLevelEntities.SchedulesRegistry;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import databaseAccess.DatabaseCore;

import javax.swing.*;
import java.time.LocalDate;
import java.util.Map;

public class SchedulesClassesPauseDialog extends FormDialog {
	
	private static final EntityField START_DATE = FieldRules.text("Start Date");
	private static final EntityField END_DATE = FieldRules.text("End Date");
	
	private final SchedulesClasses panel;
	
	private final String classID;
	
	public SchedulesClassesPauseDialog ( JFrame parent, SchedulesClasses panel, String classID ) {
		
		super(parent, "Pause Class", 2, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		this.panel = panel;
		this.classID = classID;
		
		try {
			
			form.addField(START_DATE);
			form.addField(END_DATE);
			
			((TextField) form.getInput(START_DATE)).setPlaceholder("MM/dd/yyyy");
			((TextField) form.getInput(END_DATE)).setPlaceholder("MM/dd/yyyy");
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String start = values.get(START_DATE);
		
		try {
			
			LocalDate startDate = start.isBlank() ? LocalDate.now() : DatabaseCore.isValidDate(start);
			LocalDate endDate = DatabaseCore.isValidDate(values.get(END_DATE));
			
			EntityMapper.get(SchedulesRegistry.class).pauseClass(classID, startDate, endDate);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Enter the date as MM/DD/YYYY.");
			
			return false;
			
		}
		
		panel.Update();
		
		return true;
		
	}
	
}
