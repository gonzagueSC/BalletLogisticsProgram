package Core.ComposedObjects;

import Core.Swing.*;
import Core.Utilities.EntityField;

public final class FieldInputs {

	private FieldInputs () { }

	public static FieldInput create ( UIComponent<?> parent, EntityField field, String[] options ) {

		if ( options != null ) return new DropdownMenu(parent, options);

		if ( field.getFieldType() == Boolean.class ) return new Toggle(parent);

		if ( isPassword(field) ) return new PasswordBox(parent);

		return new TextField(parent);

	}

	public static boolean isPassword ( EntityField field ) {

		return field.getName().toLowerCase().contains("password");

	}

	public static String displayName ( EntityField field ) {

		StringBuilder name = new StringBuilder();

		for ( String word : field.getName().split("_") ) {

			if ( word.isEmpty() ) continue;

			if ( !name.isEmpty() ) name.append(' ');

			name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));

		}

		return name.toString();

	}

	public static String typeHint ( EntityField field ) {

		Class<?> type = field.getFieldType();

		if ( type == Integer.class ) return "a whole number";
		if ( type == Double.class ) return "a number";
		if ( type == java.time.LocalDate.class ) return "a date";
		if ( type == java.time.LocalTime.class ) return "a time";
		if ( type == Boolean.class ) return "true or false";

		return "valid";

	}

}
