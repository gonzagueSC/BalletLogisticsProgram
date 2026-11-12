package Core.ComposedObjects;

import Core.Swing.Icons;
import Core.Swing.UIComponent;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.awt.*;
import java.util.Map;
import java.util.function.Consumer;

public class Filter extends FormDialog {

	public Filter ( UIComponent<?> parent, String title, EntityField[] filters,
	                Consumer<Map<EntityField, String>> onApply ) throws AppWarning {

		this(parent, title, filters, Map.of(), onApply);

	}

	public Filter ( UIComponent<?> parent, String title, EntityField[] filters, Map<EntityField, String> current,
	                Consumer<Map<EntityField, String>> onApply ) throws AppWarning {

		super(parent, title, filters.length, Math.min(2, filters.length), DEFAULT_WIDTH, DEFAULT_HEIGHT);

		setUp(filters, current, onApply);

	}

	public Filter ( Window owner, String title, EntityField[] filters, Map<EntityField, String> current,
	                Consumer<Map<EntityField, String>> onApply ) throws AppWarning {

		super(owner, title, filters.length, Math.min(2, filters.length), DEFAULT_WIDTH, DEFAULT_HEIGHT);

		setUp(filters, current, onApply);

	}

	private void setUp ( EntityField[] filters, Map<EntityField, String> current,
	                     Consumer<Map<EntityField, String>> onApply ) throws AppWarning {

		form.setRequireFields(false);

		for ( EntityField filter : filters ) {

			form.addField(filter, current.get(filter));

		}

		form.changeSaveButtonText("Apply");
		form.changeSaveButtonIcon(Icons.FILTER);

		onSave(values -> {

			onApply.accept(values);

			return true;

		});

	}

	public void setOptions ( EntityField field, String[] options ) throws AppWarning {

		form.setOptions(field, options);

	}

}
