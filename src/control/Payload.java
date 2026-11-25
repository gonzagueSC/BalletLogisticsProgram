package control;

/** What a button does, as data. Main.Router.go(payload) carries it out. */
public sealed interface Payload {

	/** Show a screen as it was left. */
	record Show( String view ) implements Payload { }

	/** Show a screen after refreshing it with these parameters. */
	record Load( String view, String... params ) implements Payload { }

	/** Anything a screen change can't express, such as opening a dialog. */
	record Run( Runnable action ) implements Payload { }

	static Payload show ( String view ) { return new Show(view); }

	static Payload load ( String view, String... params ) { return new Load(view, params); }

	static Payload run ( Runnable action ) { return new Run(action); }

}
