package Reports;

import Core.Utilities.EntityField;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A printable table: what it lists, the columns it can show (each labelled in English and Spanish), the filters it
 * takes, and which permission reading it needs. An admin's preset picks columns, order, filters, sort, grouping and
 * language; the data is read fresh each time it prints. A new report is one of these in ReportCatalog.
 */
public final class Report<T> {

	public record Column<T>( String key, String english, String spanish, Function<T, String> value ) {

		public String label ( boolean spanishLabels ) { return spanishLabels ? spanish : english; }

	}

	/** A filter: a choice from options ("" means any), or typed text such as a date. */
	public record Filter( String key, String english, String spanish, Supplier<List<String>> options ) {

		public String label ( boolean spanishLabels ) { return spanishLabels ? spanish : english; }

		public boolean typed () { return options == null; }

	}

	/** What an admin chose: columns in order, filters, sort (with direction), grouping and language. */
	public record Settings( List<String> columns, Map<String, String> filters, String sort, boolean descending, String group, boolean spanish ) {

		public Settings with ( List<String> columns, Map<String, String> filters, String sort, boolean descending, String group, boolean spanish ) {
			return new Settings(columns, filters, sort, descending, group, spanish);
		}

	}

	public final String key, english, spanish;
	public final EntityField permission;
	public final List<Column<T>> columns = new ArrayList<>();
	public final List<Filter> filters = new ArrayList<>();
	private final Function<Map<String, String>, List<T>> rows;
	private List<String> defaultColumns = List.of();
	private String defaultSort, defaultGroup;
	private java.util.function.BiFunction<Map<String, String>, Boolean, String> note;

	public Report ( String key, String english, String spanish, EntityField permission, Function<Map<String, String>, List<T>> rows ) {

		this.key = key;
		this.english = english;
		this.spanish = spanish;
		this.permission = permission;
		this.rows = rows;

	}

	public Report<T> column ( String key, String english, String spanish, Function<T, String> value ) {

		columns.add(new Column<>(key, english, spanish, value));
		return this;

	}

	public Report<T> choice ( String key, String english, String spanish, Supplier<List<String>> options ) {

		filters.add(new Filter(key, english, spanish, options));
		return this;

	}

	public Report<T> typed ( String key, String english, String spanish ) {

		filters.add(new Filter(key, english, spanish, null));
		return this;

	}

	/** A line under the title worked out from the filters, such as the dates a report covers (filters, spanish). */
	public Report<T> note ( java.util.function.BiFunction<Map<String, String>, Boolean, String> note ) { this.note = note; return this; }

	public String note ( Map<String, String> filters, boolean spanish ) { return note == null ? null : note.apply(filters, spanish); }

	/** What a new preset starts with. */
	public Report<T> defaults ( List<String> columns, String sort, String group ) {

		this.defaultColumns = columns;
		this.defaultSort = sort;
		this.defaultGroup = group;
		return this;

	}

	public String title ( boolean spanishLabels ) { return spanishLabels ? spanish : english; }

	public Settings defaultSettings () {

		return new Settings(new ArrayList<>(defaultColumns), new LinkedHashMap<>(), defaultSort, false, defaultGroup, false);

	}

	public Column<T> column ( String key ) { return columns.stream().filter(c -> c.key().equals(key)).findFirst().orElse(null); }

	/** The rows as cell text, in the chosen columns, sorted (and grouped first, when grouping). */
	public Table table ( Settings settings ) {

		List<Column<T>> shown = settings.columns().stream().map(this::column).filter(java.util.Objects::nonNull).toList();
		Column<T> sortBy = settings.sort() == null ? null : column(settings.sort());
		Column<T> groupBy = settings.group() == null ? null : column(settings.group());

		Comparator<T> order = (a, b) -> 0;
		if ( groupBy != null ) order = order.thenComparing((a, b) -> compare(groupBy.value().apply(a), groupBy.value().apply(b)));
		if ( sortBy != null ) {
			Comparator<T> bySort = (a, b) -> compare(sortBy.value().apply(a), sortBy.value().apply(b));
			order = order.thenComparing(settings.descending() ? bySort.reversed() : bySort);
		}

		List<T> data = new ArrayList<>(rows.apply(settings.filters()));
		data.sort(order);

		List<Table.Row> out = new ArrayList<>();
		String lastGroup = null;
		for ( T row : data ) {
			if ( groupBy != null ) {
				String group = groupBy.value().apply(row);
				if ( !group.equals(lastGroup) ) out.add(new Table.Row(group, null));
				lastGroup = group;
			}
			out.add(new Table.Row(null, shown.stream().map(c -> c.value().apply(row)).toList()));
		}
		return new Table(shown.stream().map(c -> c.label(settings.spanish())).toList(), out, data.size());

	}

	/** Cells as they'll print: a group heading row (heading set) or a data row (cells set). */
	public record Table( List<String> headings, List<Row> rows, int count ) {

		public record Row( String heading, List<String> cells ) { }

	}

	/** Numbers (including $1,200.50 and 85%) compare as numbers, everything else as text ignoring case. */
	static int compare ( String a, String b ) {

		Double x = number(a), y = number(b);
		if ( x != null && y != null ) return Double.compare(x, y);
		java.time.LocalDate d = date(a), e = date(b);
		if ( d != null && e != null ) return d.compareTo(e);
		return String.CASE_INSENSITIVE_ORDER.compare(a == null ? "" : a, b == null ? "" : b);

	}

	/** Dates print as MM/dd/yyyy, which would sort wrongly as text across years. */
	private static java.time.LocalDate date ( String text ) {

		try {
			return text == null ? null : java.time.LocalDate.parse(text.strip(), java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy"));
		} catch ( java.time.format.DateTimeParseException e ) {
			return null;
		}

	}

	private static Double number ( String text ) {

		if ( text == null ) return null;
		try {
			return Double.parseDouble(text.replace("$", "").replace(",", "").replace("%", "").strip());
		} catch ( NumberFormatException e ) {
			return null;
		}

	}

}
