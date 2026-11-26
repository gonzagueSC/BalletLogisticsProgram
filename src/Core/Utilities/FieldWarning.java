package Core.Utilities;

/** A warning about one form field; forms show it under that field instead of in a popup. */
public class FieldWarning extends AppWarning {

	public final String field;

	public FieldWarning ( String field, String message ) {

		super(message);
		this.field = field;

	}

}
