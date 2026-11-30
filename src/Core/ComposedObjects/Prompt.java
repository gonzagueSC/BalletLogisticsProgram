package Core.ComposedObjects;

import Core.ComposedObjects.Alert.Kind;
import Core.Swing.Dialog;
import Core.Swing.UIComponent;

import java.awt.*;

import static Core.Utilities.SwingConstants.*;

public final class Prompt {

	private Prompt () { }

	private static Kind kindOf ( String type ) {

		return switch ( type ) {
			case ERROR -> Kind.ERROR;
			case WARNING -> Kind.WARNING;
			case SUCCESS -> Kind.SUCCESS;
			default -> Kind.INFO;
		};

	}

	public static void show ( Window owner, String text, String type ) {

		if ( Core.Databases.Studio.onServer() ) return; // the web shows its own messages; there's no screen on a server

		if ( SUCCESS.equals(type) ) {

			Toast.show(owner, Kind.SUCCESS, text);

			return;

		}

		Alert.message(owner, kindOf(type), text, null).show();

	}

	public static void show ( UIComponent<?> parent, String text, String type ) {

		show(Dialog.findWindow(parent), text, type);

	}

	public static void error ( UIComponent<?> parent, String text ) {

		show(parent, text, ERROR);

	}

	public static void success ( UIComponent<?> parent, String text ) {

		show(parent, text, SUCCESS);

	}

	public static void warning ( UIComponent<?> parent, String text ) {

		show(parent, text, WARNING);

	}

	public static void info ( UIComponent<?> parent, String text ) {

		show(parent, text, INFO);

	}

}
