package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Dialog;
import Core.Swing.FieldInput;
import Core.Swing.Icons;
import Core.Swing.UIComponent;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;

import java.awt.*;
import java.util.Map;
import java.util.function.Predicate;

public class FormDialog extends Dialog {

	public static final int SMALL_HEIGHT = 400;

	protected final Form form;

	public FormDialog ( Window owner, String title, int fields, int columns, int width, int height ) {

		Form newForm = buildForm(title, fields, columns);

		super(owner, title, newForm, width, height);

		this.form = newForm;

		setUpButtons();

	}

	public FormDialog ( UIComponent<?> parent, String title, int fields, int columns, int width, int height ) {

		Form newForm = buildForm(title, fields, columns);

		super(parent, title, newForm, width, height);

		this.form = newForm;

		setUpButtons();

	}

	private static Form buildForm ( String title, int fields, int columns ) {

		try {

			return new Form(null, title, fields, columns);

		} catch ( AppWarning e ) {

			throw new IllegalStateException(e);

		}

	}

	private void setUpButtons () {

		form.changeSaveButtonText("Save");
		form.changeSaveButtonIcon(Icons.CHECK);

		try {

			form.addCancelButton("Cancel", this::close);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	public Form getForm () {

		return form;

	}

	public FieldInput addField ( EntityField field, String displayName, String value ) throws AppWarning {

		form.addField(field, displayName, value);

		return form.getInput(field);

	}

	public void onSave ( Predicate<Map<EntityField, String>> handler ) {

		form.onSubmit(values -> {

			if ( handler.test(values) ) close();

		});

	}

}
