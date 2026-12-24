package server;

import java.util.ArrayList;
import java.util.List;

/** Tables and charts as spreadsheet text (CSV), and the download that sends it. */
public final class Csv {

	private Csv () { }

	/** A block's table (group headings as rows of their own) or its chart's table, as CSV lines. */
	static String of ( View.Block block ) {

		List<List<String>> rows = new ArrayList<>();
		if ( block.chart() != null ) {
			View.Chart ch = block.chart();
			if ( "grid".equals(ch.kind()) ) {
				List<String> head = new ArrayList<>(List.of(""));
				head.addAll(ch.columns());
				rows.add(head);
				for ( View.Chart.Series se : ch.series() ) {
					List<String> row = new ArrayList<>(List.of(se.name()));
					se.values().forEach(v -> row.add(ch.value(v)));
					rows.add(row);
				}
			} else {
				List<String> head = new ArrayList<>(List.of(""));
				ch.series().forEach(se -> head.add(se.name()));
				rows.add(head);
				for ( int i = 0; i < ch.columns().size(); i++ ) {
					List<String> row = new ArrayList<>(List.of(ch.columns().get(i)));
					for ( View.Chart.Series se : ch.series() ) row.add(ch.value(se.values().get(i)));
					rows.add(row);
				}
			}
		} else {
			rows.add(block.table().columns().stream().map(c -> c.isBlank() ? "Details" : c).toList()); // a spreadsheet column needs a name
			for ( View.Row r : block.table().rows() ) rows.add(r.cells().stream().map(View.Cell::text).toList());
		}
		return lines(rows);

	}

	static String lines ( List<List<String>> rows ) {

		StringBuilder out = new StringBuilder();
		for ( List<String> row : rows ) {
			for ( int i = 0; i < row.size(); i++ ) out.append(i == 0 ? "" : ",").append(cell(row.get(i)));
			out.append("\r\n");
		}
		return out.toString();

	}

	/** The rows of a CSV file: quoted cells may hold commas, quotes (doubled) and line breaks. Empty lines are left out. */
	static List<List<String>> parse ( String text ) {

		List<List<String>> rows = new ArrayList<>();
		List<String> row = new ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;
		String t = text.startsWith("\uFEFF") ? text.substring(1) : text;
		for ( int i = 0; i <= t.length(); i++ ) {
			char c = i < t.length() ? t.charAt(i) : '\n';
			if ( quoted && i < t.length() ) {
				if ( c != '"' ) cell.append(c);
				else if ( i + 1 < t.length() && t.charAt(i + 1) == '"' ) cell.append(t.charAt(i++));
				else quoted = false;
			} else if ( c == '"' && cell.isEmpty() ) quoted = true;
			else if ( c == ',' || c == '\n' ) {
				row.add(cell.toString());
				cell.setLength(0);
				if ( c == '\n' ) {
					if ( row.stream().anyMatch(v -> !v.isBlank()) ) rows.add(row);
					row = new ArrayList<>();
				}
			} else if ( c != '\r' ) cell.append(c);
		}
		return rows;

	}

	/** An amount as the page shows it: "$1,234.50", "−$45.00", "+$12.00", "€3.00", "(paid)" not included. */
	private static final java.util.regex.Pattern AMOUNT = java.util.regex.Pattern.compile("([+\\-−]?)\\s?[$€£]\\s?(\\d{1,3}(?:,\\d{3})*|\\d+)(\\.\\d{1,2})?");

	/**
	 * Quoted, and a leading = + - @ (a formula to a spreadsheet) made plain text, unless it's a plain number. An amount
	 * becomes a plain number (−$1,234.50 is -1234.50) so a spreadsheet can add it up; the column's name says what it is.
	 */
	static String cell ( String text ) {

		String t = text == null ? "" : text.strip();
		java.util.regex.Matcher m = AMOUNT.matcher(t);
		if ( m.matches() ) t = (m.group(1).isEmpty() || m.group(1).equals("+") ? "" : "-") + m.group(2).replace(",", "") + (m.group(3) == null ? "" : m.group(3));
		else if ( t.matches("[−+]\\d[\\d,]*(\\.\\d+)?") ) t = (t.charAt(0) == '+' ? "" : "-") + t.substring(1).replace(",", ""); // a change, like −3 or +12
		if ( !t.isEmpty() && "=+-@\t\r".indexOf(t.charAt(0)) >= 0 && !t.matches("-?[$€£]?\\d[\\d,.]*%?") ) t = "'" + t;
		return "\"" + t.replace("\"", "\"\"") + "\"";

	}

	/**
	 * The download key of a page's table: its heading as a slug ("busiest-days-and-hours"), so a link keeps pointing at
	 * the same table when another one comes or goes (a month with no sales); its number on the page when it has no
	 * heading or shares it. n counts the page's downloadable blocks from 1.
	 */
	public static String key ( View view, View.Block block, int n ) {

		String slug = slug(block.heading());
		if ( slug.isEmpty() ) return String.valueOf(n);
		long same = java.util.stream.Stream.concat(view.blocks().stream(), view.side().stream()).filter(View.Block::downloadable).filter(b -> slug.equals(slug(b.heading()))).count();
		return same == 1 ? slug : String.valueOf(n);

	}

	/** The block a ?csv= value names (a key from key, or a number), or null. */
	static View.Block find ( View view, String asked ) {

		List<View.Block> tables = java.util.stream.Stream.concat(view.blocks().stream(), view.side().stream()).filter(View.Block::downloadable).toList();
		for ( int i = 0; i < tables.size(); i++ ) if ( key(view, tables.get(i), i + 1).equals(asked) ) return tables.get(i);
		int n = asked.matches("\\d{1,3}") ? Integer.parseInt(asked) : 0;
		return n >= 1 && n <= tables.size() ? tables.get(n - 1) : null;

	}

	private static String slug ( String heading ) {

		return heading == null ? "" : java.text.Normalizer.normalize(heading, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT)
			   .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");

	}

	/** Sends csv as a download named after title and today. */
	static void send ( io.javalin.http.Context ctx, String title, String csv ) {

		String name = ((title == null || title.isBlank() ? "Table" : title) + " " + Core.Utilities.Chronos.today()).replaceAll("[^A-Za-z0-9 ._-]", "") + ".csv"; // safe in a header
		ctx.contentType("text/csv; charset=utf-8").header("Content-Disposition", "attachment; filename=\"" + name + "\"").result("﻿" + csv); // the mark tells Excel it's UTF-8

	}

}
