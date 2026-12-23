package server;

import java.util.ArrayList;
import java.util.List;

/** Tables and charts as spreadsheet text (CSV), and the download that sends it. */
final class Csv {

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

	/** Quoted, and a leading = + - @ (a formula to a spreadsheet) made plain text, unless it's a plain number or amount. */
	static String cell ( String text ) {

		String t = text == null ? "" : text;
		if ( !t.isEmpty() && "=+-@\t\r".indexOf(t.charAt(0)) >= 0 && !t.matches("-?[$€£]?\\d[\\d,.]*%?") ) t = "'" + t;
		return "\"" + t.replace("\"", "\"\"") + "\"";

	}

	/** Sends csv as a download named after title and today. */
	static void send ( io.javalin.http.Context ctx, String title, String csv ) {

		String name = ((title == null || title.isBlank() ? "Table" : title) + " " + Core.Utilities.Chronos.today()).replaceAll("[^A-Za-z0-9 ._-]", "") + ".csv"; // safe in a header
		ctx.contentType("text/csv; charset=utf-8").header("Content-Disposition", "attachment; filename=\"" + name + "\"").result("﻿" + csv); // the mark tells Excel it's UTF-8

	}

}
