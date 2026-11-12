package Core.ComposedObjects;

import Core.Swing.Dialog;
import Core.Swing.UIComponent;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.util.Map;
import java.util.function.Consumer;

public class Filter extends Dialog {

	private final Form filterForm;

	public Filter ( UIComponent<?> parent, String title, EntityField[] filters,
	                Consumer<Map<EntityField, String>> onApply ) throws AppWarning {

		this(parent, title, filters, Map.of(), onApply);

	}

	public Filter ( UIComponent<?> parent, String title, EntityField[] filters, Map<EntityField, String> current,
	                Consumer<Map<EntityField, String>> onApply ) throws AppWarning {

		Form form = new Form(parent, title, filters.length, Math.min(2, filters.length));

		super(parent, title, form);

		this.filterForm = form;

		filterForm.setRequireFields(false);

		for ( EntityField filter : filters ) {

			filterForm.addField(filter, current.get(filter));

		}

		filterForm.changeSaveButtonText("Apply");
		filterForm.addCancelButton("Cancel", this::close);

		filterForm.onSubmit(values -> {

			close();

			onApply.accept(values);

		});

	}

	public Form getForm () {

		return filterForm;

	}

	public void setOptions ( EntityField field, String[] options ) throws AppWarning {

		filterForm.setOptions(field, options);

	}

}
