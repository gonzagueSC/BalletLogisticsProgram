package Core.Swing;

public interface FieldInput {

	String getValue ();

	void setValue ( String value );

	void setError ( boolean error );

	void setEditable ( boolean editable );

	UIComponent<?> asComponent ();

}
