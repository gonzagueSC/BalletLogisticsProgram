package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.FieldInput;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import java.util.*;
import java.util.function.Consumer;

import static Core.Utilities.SwingConstants.*;

public class Form extends View {

	private final Label titleLabel;

	private final View formContentView;

	private final View buttonView;

	private final Button saveButton;

	private Button cancelButton;

	private final List<FormField> fields = new ArrayList<>();

	private final Map<EntityField, String[]> options = new HashMap<>();

	private Consumer<Map<EntityField, String>> onSubmit = values -> { };

	private Consumer<List<String>> onInvalid = problems -> focusFirstError();

	private final int columns;

	private final int totalFields;

	private boolean editMode = false;
	
	private boolean requireFields = true;

	public Form ( int fields, UIComponent<?> parent ) throws AppWarning {

		this(parent, "", fields, autoColumns(fields));

	}

	public Form ( UIComponent<?> parent, String title, EntityField[] fields ) throws AppWarning {

		this(parent, title, fields, null, autoColumns(fields.length));

	}

	public Form ( UIComponent<?> parent, String title, EntityField[] fields,
	              Map<EntityField, String> initialValues ) throws AppWarning {

		this(parent, title, fields, initialValues, autoColumns(fields.length));

	}

	public Form ( UIComponent<?> parent, String title, EntityField[] fields, Map<EntityField, String> initialValues,
	              int columns ) throws AppWarning {

		this(parent, title, fields.length, columns);

		this.editMode = initialValues != null;

		for ( EntityField field : fields ) {

			addField(field, (initialValues == null) ? null : initialValues.get(field));

		}

	}

	public Form ( UIComponent<?> parent, String title, int totalFields, int columns ) throws AppWarning {

		int[] X = { FORM_PADDING, FORM_WIDTH, FORM_PADDING };
		int[] Y = { (title == null || title.isBlank()) ? 1 : FORM_TITLE_HEIGHT, FORM_CONTENT_HEIGHT, FORM_BUTTON_HEIGHT };

		super(parent, X, Y);

		this.totalFields = totalFields;
		this.columns = Math.max(1, columns);

		int rows = Math.max(1, (totalFields + this.columns - 1) / this.columns);

		formContentView = new View(this, ones(this.columns), ones(rows));
		formContentView.setPadding(0, 2);

		titleLabel = new Label(this, title, TextRole.HEADING);

		buttonView = new View(this, new int[]{ 1, 1, 1 }, new int[]{ 1 });
		buttonView.setPadding(0, 2);

		saveButton = new Button(buttonView, "Submit", ButtonStyle.NAVIGATION);
		saveButton.setRole(Button.Role.PRIMARY);
		saveButton.onClick(this::submit);

		buttonView.add(saveButton, 2, 1);

		this.add(titleLabel, 1, 1, 3, 1);
		this.add(formContentView, 2, 2);
		this.add(buttonView, 2, 3);

	}

	private static int autoColumns ( int fields ) {

		return (fields <= 3) ? 1 : FORM_MAX_AUTO_COLUMNS;

	}

	private static int[] ones ( int length ) {

		int[] weights = new int[length];

		Arrays.fill(weights, 1);

		return weights;

	}

	public void setTitle ( String title ) {

		titleLabel.setText(title);

	}

	public void changeSaveButtonText ( String text ) {

		saveButton.setText(text);

	}

	public void changeSaveButtonIcon ( Icons icon ) {

		saveButton.setIcon(icon);

	}

	public void changeSaveButtonStyle ( ButtonStyle style ) {

		saveButton.setStyle(style);

	}

	public void changeSaveButtonEnabled ( boolean enabled ) {

		saveButton.setEnabled(enabled);

	}

	public void addCancelButton ( String text, Runnable onCancel ) throws AppWarning {

		if ( cancelButton == null ) {

			cancelButton = new Button(buttonView, text, ButtonStyle.NAVIGATION);
			cancelButton.setRole(Button.Role.CANCEL);

			buttonView.remove(saveButton);
			buttonView.add(cancelButton, 1, 1);
			buttonView.add(saveButton, 3, 1);

		}

		cancelButton.setText(text);
		cancelButton.setIcon(Icons.CLOSE);
		cancelButton.onClick(onCancel);

	}

	public void setOptions ( EntityField field, String[] fieldOptions ) throws AppWarning {

		options.put(field, fieldOptions);

		for ( int index = 0; index < fields.size(); index++ ) {

			FormField existing = fields.get(index);

			if ( existing.getField() != field ) continue;

			FormField replacement = new FormField(formContentView, field, existing.getDisplayName(),
				   existing.getValue(), fieldOptions, requireFields);

			if ( editMode && field.isImmutable() ) replacement.setEditable(false);

			fields.set(index, replacement);

			formContentView.add(replacement, index % columns + 1, index / columns + 1);

		}

	}

	public void setRequireFields ( boolean requireFields ) {
		
		this.requireFields = requireFields;
		
	}
	
	public void onSubmit ( Consumer<Map<EntityField, String>> onSubmit ) {

		this.onSubmit = onSubmit;

	}

	public void onInvalid ( Consumer<List<String>> onInvalid ) {

		this.onInvalid = onInvalid;

	}

	public Map<EntityField, String> getValues () {

		Map<EntityField, String> values = new LinkedHashMap<>();

		for ( FormField formField : fields ) {

			values.put(formField.getField(), formField.getValue());

		}

		return values;

	}

	public void setValues ( Map<EntityField, String> values ) {

		for ( FormField formField : fields ) {

			if ( values.containsKey(formField.getField()) ) formField.setValue(values.get(formField.getField()));

		}

	}

	public void clearValues () {

		for ( FormField formField : fields ) {

			formField.setValue(null);
			formField.setError(null);

		}

	}

	public FieldInput getInput ( EntityField field ) {

		for ( FormField formField : fields ) {

			if ( formField.getField() == field ) return formField.getInput();

		}

		return null;

	}

	public void showError ( EntityField field, String message ) {

		for ( FormField formField : fields ) {

			if ( formField.getField() == field ) {

				formField.setError(message);
				formField.focus();

				return;

			}

		}

	}

	private void focusFirstError () {

		for ( FormField formField : fields ) {

			if ( formField.hasError() ) {

				formField.focus();

				return;

			}

		}

	}

	public List<String> validate () {

		List<String> problems = new ArrayList<>();

		for ( FormField formField : fields ) {

			String problem = formField.validate(requireFields);

			if ( problem != null ) problems.add(problem);

		}

		return problems;

	}

	public void submit () {

		List<String> problems = validate();

		if ( !problems.isEmpty() ) {

			onInvalid.accept(problems);

			return;

		}

		saveButton.setEnabled(false);

		try {

			onSubmit.accept(getValues());

		} finally {

			saveButton.setEnabled(true);

		}

	}

	public void addField ( EntityField field ) throws AppWarning {

		addField(field, FieldInputs.displayName(field), null);

	}

	public void addField ( EntityField field, String value ) throws AppWarning {

		addField(field, FieldInputs.displayName(field), value);

	}

	public void addField ( EntityField field, String displayName, String value ) throws AppWarning {

		if ( fields.size() >= totalFields ) throw new AppWarning("Fields limit reached");

		int index = fields.size();

		int nextX = index % columns + 1;
		int nextY = index / columns + 1;

		FormField formField = new FormField(formContentView, field, displayName, value, options.get(field),
			   requireFields);

		if ( editMode && field.isImmutable() ) formField.setEditable(false);

		fields.add(formField);

		formContentView.add(formField, nextX, nextY);

	}

}
