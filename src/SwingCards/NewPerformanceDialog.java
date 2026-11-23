package SwingCards;

import Core.Utilities.AppError;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import control.Main;
import databaseAccess.DatabaseCore;
import databaseAccess.ProductionsModule;
import swingConstants.ViewConstants;
import util.Globals;

import javax.swing.*;
import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

public class NewPerformanceDialog extends FormDialog {
	
	private static final EntityField PERFORMANCE_NAME = FieldRules.text("Performance Name");
	private static final EntityField PERFORMANCE_DATE = FieldRules.text("Performance Date");
	
	private final String productionName;
	
	private final ShowPerformancesLeft panel;
	
	public NewPerformanceDialog ( JFrame parent, ShowPerformancesLeft panel, String name ) {
		
		super(parent, "New Performance", 2, 1, DEFAULT_WIDTH, SMALL_HEIGHT);
		
		this.productionName = name;
		this.panel = panel;
		
		try {
			
			form.addField(PERFORMANCE_NAME);
			form.addField(PERFORMANCE_DATE);
			
			((TextField) form.getInput(PERFORMANCE_DATE)).setPlaceholder("MM/dd/yyyy hh:mm a");
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		onSave(this::save);
		
		show();
		
	}
	
	private boolean save ( Map<EntityField, String> values ) {
		
		String performanceName = values.get(PERFORMANCE_NAME);
		String date = values.get(PERFORMANCE_DATE);
		
		if ( performanceName.isBlank() ) {
			
			form.showError(PERFORMANCE_NAME, "Enter a performance name.");
			
			return false;
			
		}
		
		if ( date.isBlank() ) {
			
			form.showError(PERFORMANCE_DATE, "Enter a date.");
			
			return false;
			
		}
		
		try {
			
			LocalDateTime.parse(date, DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a"));
			
		} catch ( Exception ex ) {
			
			form.showError(PERFORMANCE_DATE, "Enter the date and time as MM/DD/YYYY hh:mm AM/PM.");
			
			return false;
			
		}
		
		File performances = new File(new File(Globals.ProductionsFolder, productionName), "Performances");
		
		try {
			
			DatabaseCore.checkForSameLine(performances, performanceName + ", " + date);
			
		} catch ( Exception ex ) {
			
			form.showError(PERFORMANCE_NAME, "A performance with that name already exists.");
			
			return false;
			
		}
		
		try {
			
			DatabaseCore.writeToDatabase(performances, performanceName + ", " + date);
			ProductionsModule.UpdateProductions();
			ProductionsModule.createPerformance(productionName, performanceName);
			
			panel.Update(productionName);
			
		} catch ( Exception ex ) {
			
			Prompt.error(form, "Something went wrong while saving. Try again.");
			
			return false;
			
		}
		
		Main.Router.showDynamicView(ViewConstants.SHOW_VIEW, productionName);
		
		return true;
		
	}
	
}
