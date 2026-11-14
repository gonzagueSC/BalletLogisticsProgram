package Core.ComposedObjects;

import static Core.Utilities.SwingConstants.*;

import Core.Swing.*;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;
import Core.Utilities.TypeController;

public class FormField extends View {

	private final EntityField field;

	private final String displayName;

	private final Label label;

	private final String labelText;

	private boolean error = false;

	private final FieldInput input;

	public FormField ( UIComponent<?> parent, EntityField field, String value ) throws AppWarning {

		this(parent, field, FieldInputs.displayName(field), value, null);

	}

	public FormField ( UIComponent<?> parent, EntityField field, String displayName, String value,
	                   String[] options ) throws AppWarning {
		
		this(parent, field, displayName, value, options, true);
		
	}
	
	public FormField ( UIComponent<?> parent, EntityField field, String displayName, String value,
	                   String[] options, boolean showRequired ) throws AppWarning {

		int[] X = { FIELD_PADDING, FIELD_WIDTH, FIELD_PADDING };
		int[] Y = { FIELD_TITLE_HEIGHT, FIELD_HEIGHT };

		super(parent, X, Y);

		this.setPadding(0, 2);

		this.field = field;
		this.displayName = displayName;

		boolean required = field.isNotNull() && field.getFieldType() != Boolean.class && showRequired;
		
		labelText = required ? displayName + " *" : displayName;

		label = new Label(this, labelText, TextRole.LABEL);

		input = FieldInputs.create(this, field, options);

		setValue(value);

		this.add(label, 1, 1, 3, 1);
		this.add(input.asComponent(), 2, 2);

	}

	public String validate () {

		return validate(true);

	}

	public String validate ( boolean checkRequired ) {

		String value = getValue();

		boolean blank = value == null || value.isBlank();

		String problem = null;

		if ( blank && checkRequired && field.isNotNull() ) {

			problem = displayName + " is required";

		} else if ( !blank && TypeController.getValue(value.strip(), field.getFieldType()) == null ) {

			problem = displayName + " must be " + FieldInputs.typeHint(field);

		}

		setError(problem);

		return problem;

	}

	public boolean dataIsValid () {

		return validate() == null;

	}

	public String getValue () {

		return input.getValue();

	}

	public void setValue ( String value ) {

		if ( value == null && field.getDefaultValue() != null ) value = field.getDefaultValue().toString();

		input.setValue((value == null) ? "" : value);

	}

	public void setError ( String problem ) {

		error = problem != null;

		input.setError(error);

		label.setText(error ? problem : labelText);
		label.setIcon(error ? Icons.ALERT : null);
		label.setColor(error ? Theme::errorText : null);

	}

	public boolean hasError () {

		return error;

	}

	public void focus () {

		input.asComponent().getComponent().requestFocusInWindow();

	}

	public void setEditable ( boolean editable ) {

		input.setEditable(editable);

	}

	public FieldInput getInput () {

		return input;

	}

	public EntityField getField () {

		return field;

	}

	public String getDisplayName () {

		return displayName;

	}

}
