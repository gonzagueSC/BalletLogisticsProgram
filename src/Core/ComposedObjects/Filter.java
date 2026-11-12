package Core.ComposedObjects;

import Core.Databases.DBEntity;
import Core.Swing.Dialog;
import Core.Swing.UIComponent;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static Core.Utilities.DataConstants.*;

public class Filter extends Dialog {
	
	public Filter ( UIComponent<?> parent, String title, EntityField[] filters, Consumer<Map<EntityField, String>> onApply ) throws AppWarning {
		
		Form filterForm = new Form(filters.length, null);
		
		for  (EntityField filter : filters) {
			
			filterForm.addField(filter);
			
		}
		
		filterForm.onSubmit(onApply);
		
		super(parent, title, filterForm);
		
	}
	
	public Filter ( UIComponent<?> parent, String title, EntityField[] filters, HashMap<EntityField, String> fields, Consumer<Map<EntityField, String>> onApply ) throws AppWarning {
		
		Form filterForm = new Form(filters.length, null);
		
		for  (EntityField filter : filters) {
			
			filterForm.addField(filter, fields.get(filter));
			
		}
		
		filterForm.onSubmit(onApply);
		
		super(parent, title, filterForm);
		
	}
	
}
