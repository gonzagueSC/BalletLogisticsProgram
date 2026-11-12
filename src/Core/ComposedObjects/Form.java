package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static Core.Utilities.DataConstants.*;
import static Core.Utilities.SwingConstants.*;

public class Form extends View {
	
	View generalFormView;
	Button saveButton;
	View formContentView;
	List<FormField> fields = new ArrayList<>();
	
	Consumer<Map<EntityField, String>> onSubmit = values -> { };
	
	int fieldsUsed = 0;
	int totalFields;
	
	public Form ( int fields, UIComponent<?> parent ) throws AppWarning {
		
		int[] X = { FORM_PADDING, FORM_WIDTH, FORM_PADDING };
		
		int[] Y = { DEFAULT_TITLE, FORM_HEIGHT, FORM_PADDING };
		
		super(parent, X, Y);
		
		int[] generalFormX = { 1 };
		int[] generalFormY = { FORM_CONTENT_HEIGHT, FORM_SUBMIT_BUTTON_HEIGHT };
		
		generalFormView = new View(this, generalFormX, generalFormY);
		
		totalFields = fields;
		
		int sizeX = 5;
		int sizeY = 5;
		
		boolean notMax = true;
		
		while ( notMax ) {
			
			if ( (sizeX - 1) * sizeY > totalFields ) {
				
				sizeX--;
				
			} else if ( sizeX * (sizeY - 1) > totalFields ) {
				
				sizeY--;
				
			} else {
				
				notMax = false;
				
			}
		}
		
		int[] formX = new int[sizeX];
		
		int[] formY = new int[sizeY];
		
		for (int i = 0; i < Math.max(sizeX, sizeY); i++) {
			
			if (i < sizeX) formX[i] = 1;
			if (i< sizeY) formY[i] = 1;
			
		}
		
		formContentView = new View(this, formX, formY);
		
		saveButton = new Button(this);
		
		saveButton.setText("Submit");
		
		saveButton.onClick(this::submit);
		
		generalFormView.add(saveButton, 1, 2);
		
	}
	
	public void changeSaveButtonText(String text) {
	
		saveButton.setText(text);
	
	}
	
	public void changeSaveButtonEnabled(boolean enabled) {
		
		saveButton.setEnabled(enabled);
		
	}
	
	public void onSubmit ( Consumer<Map<EntityField, String>> onSubmit ) {
		
		this.onSubmit = onSubmit;
		
	}
	
	public Map<EntityField, String> getValues () {
		
		Map<EntityField, String> values = new LinkedHashMap<>();
		
		for ( FormField formField : fields ) {
			
			values.put(formField.getField(), formField.getValue());
			
		}
		
		return values;
		
	}
	
	public void submit () {
		
		onSubmit.accept(getValues());
		
	}
	
	public void addField ( EntityField field, String value ) throws AppWarning {
		
		if ( fieldsUsed >= totalFields ) throw new AppWarning("Fields limit reached");
		
		int nextX = ++fieldsUsed%formContentView.getXLength();
		int nextY = fieldsUsed/formContentView.getYLength();
		
		FormField formField = new FormField(this, field, value);
		
		fields.add(formField);
		
		formContentView.add(formField, nextX, nextY);
		
	}
	
	public void addField ( EntityField field ) throws AppWarning {
		
		this.addField(field, "");
		
	}
	
}
