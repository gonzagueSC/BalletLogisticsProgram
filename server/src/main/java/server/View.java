package server;

import java.util.ArrayList;
import java.util.List;

/**
 * An admin page described in parts, all rendered by one template (view.jte), so every page looks and behaves the same
 * and everything shown is escaped. A page is a title, where Back goes when there's no history, and blocks.
 */
public record View( String title, String back, List<Block> blocks, List<Block> side ) {

	public View ( String title, String back ) { this(title, back, new ArrayList<>(), new ArrayList<>()); }

	public View ( String title, String back, List<Block> blocks ) { this(title, back, blocks, new ArrayList<>()); }

	public View add ( Block block ) { blocks.add(block); return this; }

	/** A block for the side column: with any, wide screens show the page as two columns (one on phones). */
	public View aside ( Block block ) { side.add(block); return this; }

	/** A label in sentence case ("Date Of Birth" reads "Date of birth"); short capitals (PIN, PDF) and anything after "(" stay as they are. */
	public static String sentence ( String label ) {

		if ( label == null || label.isBlank() ) return label;
		String[] words = label.split(" ");
		StringBuilder out = new StringBuilder(words[0]);
		boolean inside = words[0].contains("(");
		for ( int i = 1; i < words.length; i++ ) {
			String w = words[i];
			inside |= w.startsWith("(");
			boolean keep = inside || w.length() > 1 && w.equals(w.toUpperCase(java.util.Locale.ROOT));
			out.append(' ').append(keep ? w : w.toLowerCase(java.util.Locale.ROOT));
		}
		return out.toString();

	}

	/** An option as people read it: a value saved in capitals ("MEDICAL LEAVE") shows as "Medical leave"; a choice carrying its ID ("Ana Lopez · STUDENT-0001") shows the name. */
	public static String label ( String option ) {

		if ( option != null && option.matches(".+ · [A-Z]+-\\d+") ) return option.substring(0, option.lastIndexOf(" · ")); // the value sent keeps the ID
		if ( option == null || option.isEmpty() || !option.equals(option.toUpperCase(java.util.Locale.ROOT)) || option.chars().noneMatch(Character::isLetter) ) return option;
		String lower = option.toLowerCase(java.util.Locale.ROOT);
		return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);

	}

	/** A button: a plain link, or a POST form (with the CSRF token) for anything that changes data. */
	public record Action( String label, String href, boolean post, boolean danger, String confirm, boolean primary ) {

		public Action ( String label, String href, boolean post, boolean danger, String confirm ) { this(label, href, post, danger, confirm, false); }

		public static Action link ( String label, String href ) { return new Action(label, href, false, false, null); }

		/** The screen's main thing to do, drawn in the studio's color (one per screen). */
		public Action asMain () { return new Action(label, href, post, danger, confirm, true); }

		public static Action post ( String label, String href ) { return new Action(label, href, true, false, null); }

		/** A POST that removes or undoes something, asking first. */
		public static Action danger ( String label, String href, String confirm ) { return new Action(label, href, true, true, confirm); }

	}

	/** A table cell: text, optionally a link, optionally flagged (shown in red, like low compliance). */
	public record Cell( String text, String href, boolean flagged, Double meter, String warning ) {

		public Cell ( String text, String href, boolean flagged ) { this(text, href, flagged, null, ""); }

		/** A warning under the text (none when it's empty), so on a phone it takes no width from the row's buttons. */
		public static Cell warned ( String text, String warning ) { return new Cell(text == null ? "" : text, null, false, null, warning); }

		/** A progress bar (0 to 1) with its text beside it. */
		public static Cell meter ( String text, double share ) { return new Cell(text == null ? "" : text, null, false, Math.max(0, Math.min(1, share)), ""); }

		public static Cell of ( String text ) { return new Cell(text == null ? "" : text, null, false); }

		public static Cell link ( String text, String href ) { return new Cell(text == null ? "" : text, href, false); }

	}

	/** more: the row's less used actions, folded behind a More button so the row still fits a phone. */
	public record Row( List<Cell> cells, List<Action> actions, List<Action> more ) {

		public Row ( List<Cell> cells, List<Action> actions ) { this(cells, actions, List.of()); }

	}

	public record Table( List<String> columns, List<Row> rows, String empty ) { }

	/** A labelled value; change (optional) says how it moved and against what, like "+6 vs last month". */
	public record Fact( String label, String value, String change ) {

		public Fact ( String label, String value ) { this(label, value, null); }

	}

	/**
	 * A filter in a GET form above a table, or a field of an Inline form: a text box, or a dropdown when options are
	 * given. type "file" is a file to upload, "checkbox" a box to tick (its label says what ticking means),
	 * "notes" a few lines of writing that may stay empty.
	 */
	public record Filter( String name, String label, String value, List<String> options, String type ) {

		public Filter ( String name, String label, String value, List<String> options ) { this(name, label, value, options, null); }

		public static Filter file ( String name, String label, String accept ) { return new Filter(name, label, accept, null, "file"); }

		public static Filter checkbox ( String name, String label ) { return new Filter(name, label, "", null, "checkbox"); }

		/** A box for a few lines of writing, up to most characters (value: what's already typed). */
		public static Filter textarea ( String name, String label, String value ) { return new Filter(name, label, value, null, "textarea"); }

	}

	/**
	 * A chart drawn on the page as SVG, always with a legend (two or more series) and the same numbers as a table.
	 * kind: "bars" (series side by side per column), "line", or "grid" (each series a row of shaded cells, for many rows).
	 * unit says how values read: "count", "percent", "hours" or "money" (cents).
	 */
	public record Chart( String kind, List<String> columns, List<Series> series, String unit ) {

		public record Series( String name, List<Double> values ) { }

		public String svg () { return Charts.svg(this); }

		public String value ( double v ) { return Charts.format(unit, v); }

	}

	/** A small POST form inside a block (with the form token): fields and one button. */
	public record Inline( String action, List<Filter> fields, String button ) {

		public boolean upload () { return fields.stream().anyMatch(f -> "file".equals(f.type())); }

	}

	/** One message in a conversation; mine is the side reading it (drawn on the right); report, when set, links to reporting it. */
	public record Bubble( String who, String when, String text, boolean mine, String report, boolean reported ) {

		public Bubble ( String who, String when, String text, boolean mine ) { this(who, when, text, mine, null, false); }

	}

	public record Block( String heading, String note, List<Fact> facts, List<Action> actions, List<Filter> filters, Table table, Inline inline, Calendar calendar, Chart chart,
	                     List<Bubble> thread ) {

		public Block ( String heading, String note, List<Fact> facts, List<Action> actions, List<Filter> filters, Table table, Inline inline, Calendar calendar, Chart chart ) {
			this(heading, note, facts, actions, filters, table, inline, calendar, chart, List.of());
		}

		public Block ( String heading, String note, List<Fact> facts, List<Action> actions, List<Filter> filters, Table table, Inline inline, Calendar calendar ) {
			this(heading, note, facts, actions, filters, table, inline, calendar, null);
		}

		public Block ( String heading, String note, List<Fact> facts, List<Action> actions, List<Filter> filters, Table table, Inline inline ) {
			this(heading, note, facts, actions, filters, table, inline, null, null);
		}

		/** Charts and tables of data (two or more columns, with rows) download as a spreadsheet (CSV); a one-column list doesn't. */
		public boolean downloadable () { return chart != null || table != null && table.columns().size() > 1 && !table.rows().isEmpty(); }

		/** Number tiles, each with its change. */
		public static Block tiles ( String heading, List<Fact> facts, List<Action> actions ) { return new Block(heading, null, facts, actions, List.of(), null, null); }

		/** A conversation, oldest first, with a reply form under it. */
		public static Block thread ( List<Bubble> thread, String empty, Inline reply ) { return new Block(null, thread.isEmpty() ? empty : null, List.of(), List.of(), List.of(), null, reply, null, null, thread); }

		/** A chart with a short note, facts (stat tiles) above it and actions (its period switch) below. */
		public static Block chart ( String heading, String note, List<Fact> facts, Chart chart, List<Action> actions ) { return new Block(heading, note, facts, actions, List.of(), null, null, null, chart); }

		public static Block facts ( String heading, List<Fact> facts, List<Action> actions ) { return new Block(heading, null, facts, actions, List.of(), null, null); }

		public static Block table ( String heading, Table table, List<Action> actions ) { return new Block(heading, null, List.of(), actions, List.of(), table, null); }

		public static Block filtered ( String heading, List<Filter> filters, Table table, List<Action> actions ) { return new Block(heading, null, List.of(), actions, filters, table, null); }

		public static Block note ( String heading, String note, List<Action> actions ) { return new Block(heading, note, List.of(), actions, List.of(), null, null); }

		public static Block form ( String heading, String note, Inline form ) { return new Block(heading, note, List.of(), List.of(), List.of(), null, form); }

		/** A calendar, with optional filters above it (a GET form) and actions below. */
		public static Block calendar ( List<Filter> filters, Calendar calendar, List<Action> actions ) { return new Block(null, null, List.of(), actions, filters, null, null, calendar); }

	}

	/**
	 * A month, week or day calendar. Month: days holds whole weeks (7 per row), each Monday carrying its week's link.
	 * Week: 7 days. Day: rooms are the columns of a time grid from firstHour to lastHour; its items carry their room and
	 * minutes, and elsewhere lists what has no studio or no time. zoom moves between month, week and day.
	 */
	public record Calendar( String view, String title, Action previous, Action next, List<Action> zoom, List<Day> days, List<String> rooms, int firstHour, int lastHour,
	                        List<Item> elsewhere, List<String> legend ) {

		public int hours () { return lastHour - firstHour; }

	}

	public record Day( String label, String href, String weekLabel, String weekHref, boolean other, boolean today, List<Item> items ) { }

	/** kind is a CSS-safe name (classes, one-off, rehearsals, bookings, performances, auditions); from/to are minutes after firstHour. */
	public record Item( String time, String name, String kind, String detail, String note, boolean cancelled, String href, int room, int from, int to ) { }

}
