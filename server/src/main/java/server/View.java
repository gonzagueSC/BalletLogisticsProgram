package server;

import java.util.ArrayList;
import java.util.List;

/**
 * An admin page described in parts, all rendered by one template (view.jte), so every page looks and behaves the same
 * and everything shown is escaped. A page is a title, where Back goes when there's no history, and blocks.
 */
public record View( String title, String back, List<Block> blocks ) {

	public View ( String title, String back ) { this(title, back, new ArrayList<>()); }

	public View add ( Block block ) { blocks.add(block); return this; }

	/** A button: a plain link, or a POST form (with the CSRF token) for anything that changes data. */
	public record Action( String label, String href, boolean post, boolean danger, String confirm ) {

		public static Action link ( String label, String href ) { return new Action(label, href, false, false, null); }

		public static Action post ( String label, String href ) { return new Action(label, href, true, false, null); }

		/** A POST that removes or undoes something, asking first. */
		public static Action danger ( String label, String href, String confirm ) { return new Action(label, href, true, true, confirm); }

	}

	/** A table cell: text, optionally a link, optionally flagged (shown in red, like low compliance). */
	public record Cell( String text, String href, boolean flagged ) {

		public static Cell of ( String text ) { return new Cell(text == null ? "" : text, null, false); }

		public static Cell link ( String text, String href ) { return new Cell(text == null ? "" : text, href, false); }

	}

	public record Row( List<Cell> cells, List<Action> actions ) { }

	public record Table( List<String> columns, List<Row> rows, String empty ) { }

	public record Fact( String label, String value ) { }

	/**
	 * A filter in a GET form above a table, or a field of an Inline form: a text box, or a dropdown when options are
	 * given. type "file" is a file to upload, "checkbox" a box to tick (its label says what ticking means).
	 */
	public record Filter( String name, String label, String value, List<String> options, String type ) {

		public Filter ( String name, String label, String value, List<String> options ) { this(name, label, value, options, null); }

		public static Filter file ( String name, String label, String accept ) { return new Filter(name, label, accept, null, "file"); }

		public static Filter checkbox ( String name, String label ) { return new Filter(name, label, "", null, "checkbox"); }

	}

	/** A small POST form inside a block (with the form token): fields and one button. */
	public record Inline( String action, List<Filter> fields, String button ) {

		public boolean upload () { return fields.stream().anyMatch(f -> "file".equals(f.type())); }

	}

	public record Block( String heading, String note, List<Fact> facts, List<Action> actions, List<Filter> filters, Table table, Inline inline ) {

		public static Block facts ( String heading, List<Fact> facts, List<Action> actions ) { return new Block(heading, null, facts, actions, List.of(), null, null); }

		public static Block table ( String heading, Table table, List<Action> actions ) { return new Block(heading, null, List.of(), actions, List.of(), table, null); }

		public static Block filtered ( String heading, List<Filter> filters, Table table, List<Action> actions ) { return new Block(heading, null, List.of(), actions, filters, table, null); }

		public static Block note ( String heading, String note, List<Action> actions ) { return new Block(heading, note, List.of(), actions, List.of(), null, null); }

		public static Block form ( String heading, String note, Inline form ) { return new Block(heading, note, List.of(), List.of(), List.of(), null, form); }

	}

}
