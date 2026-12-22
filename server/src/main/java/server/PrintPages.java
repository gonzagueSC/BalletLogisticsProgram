package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.ConfigEntity;
import Reports.PdfReport;
import Reports.Report;
import Reports.ReportCatalog;
import control.Printing;
import control.Session;
import io.javalin.http.Context;

import java.io.File;
import java.util.Map;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Every report the signed-in admin may print: a preview on the page and the PDF to download, both from the admin's open
 * preset (the same presets as the desktop), made by the same code as the desktop's printouts.
 */
final class PrintPages {

	private PrintPages () { }

	static void register ( Web.Site site ) {

		site.get("/print", PrintPages::list);
		site.get("/print/{key}", ctx -> report(ctx, false));
		site.get("/print/{key}/pdf", ctx -> report(ctx, true));
		site.get("/print/{key}/csv", PrintPages::spreadsheet);
		site.post("/print/{key}/save", ctx -> { // the choices on the page become the admin's open preset, as on the desktop
			Report<?> report = ReportCatalog.REPORTS.get(ctx.pathParam("key"));
			if ( report == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( !Web.allowed(ctx, report.permission) ) return;
			Map<String, String> chosen = chosen(ctx, report, Printing.settings(report.key).filters());
			Printing.change(report.key, s -> s.with(s.columns(), chosen, s.sort(), s.descending(), s.group(), s.spanish()));
			ctx.redirect(query(ctx, "/print/" + report.key));
		});

	}

	/** A report's cells as a page table; group headings become rows of their own. */
	static View.Table table ( Report.Table t, String empty ) {

		List<View.Row> rows = new ArrayList<>();
		for ( Report.Table.Row r : t.rows() ) {
			if ( r.heading() != null ) {
				List<View.Cell> cells = new ArrayList<>(List.of(View.Cell.of(r.heading().isBlank() ? "—" : r.heading())));
				while ( cells.size() < t.headings().size() ) cells.add(View.Cell.of(""));
				rows.add(new View.Row(cells, List.of()));
				continue;
			}
			List<View.Cell> cells = new ArrayList<>();
			for ( int i = 0; i < r.cells().size(); i++ ) cells.add(new View.Cell(r.cells().get(i), null, r.low() != null && r.low().get(i)));
			rows.add(new View.Row(cells, List.of()));
		}
		return new View.Table(t.headings(), rows, empty);

	}

	/** The report's choices as a form, filled in with these filters (the hidden "chosen" says the form was sent, so an unticked box means none). */
	private static List<View.Filter> choices ( Report<?> report, Map<String, String> filters ) {

		List<View.Filter> fields = new ArrayList<>(List.of(new View.Filter("chosen", "", "1", null, "hidden")));
		for ( Report.Filter f : report.filters ) {
			String value = filters.getOrDefault(f.key(), "");
			switch ( f.kind() ) {
				case MANY -> fields.add(new View.Filter(f.key(), f.english(), value, f.options().get(), "checks"));
				case OPTION -> fields.add(new View.Filter(f.key(), f.english(), value.isEmpty() ? f.options().get().getFirst() : value, f.options().get()));
				case ONE -> {
					List<String> options = new ArrayList<>(List.of(""));
					options.addAll(f.options().get());
					fields.add(new View.Filter(f.key(), f.english(), value, options));
				}
				default -> fields.add(new View.Filter(f.key(), f.english(), value, null));
			}
		}
		return fields;

	}

	/** The filters sent with the page's address, for the report's own choices only (everything else is ignored). */
	private static Map<String, String> chosen ( Context ctx, Report<?> report, Map<String, String> saved ) {

		Map<String, String> filters = new java.util.LinkedHashMap<>(saved);
		for ( Report.Filter f : report.filters ) {
			List<String> allowed = f.typed() ? null : f.options().get();
			List<String> values = ctx.queryParams(f.key()).stream().map(String::strip).filter(v -> !v.isEmpty() && v.length() <= 100 && (allowed == null || allowed.contains(v))).toList();
			if ( values.isEmpty() ) filters.remove(f.key());
			else filters.put(f.key(), f.multiple() ? String.join("\n", values) : values.getFirst());
		}
		return filters;

	}

	/** path with this request's query string (the choices), so the PDF and saving use what's on the page. */
	private static String query ( Context ctx, String path ) { return ctx.queryString() == null || ctx.queryString().isBlank() ? path : path + "?" + ctx.queryString(); }

	/** The reports by area, each with what it's for, so the right one is easy to find. */
	private static final List<String[]> GROUPS = List.of(
		   new String[]{ "Students", "students", "Your students, with their level, age and contact details.", "medical", "Students' medical conditions, for teachers, trips and shows." },
		   new String[]{ "Attendance", "attendance", "Hours and classes attended over a period, for each student.", "history", "Every check-in and check-out over a period." },
		   new String[]{ "Shows and costumes", "casting", "Who dances each role, for each show and cast.", "costume-assignments", "Which dancer wears which costume, for each show.",
			   "costumes", "Every costume piece in the inventory." },
		   new String[]{ "Auditions", "auditions", "Scores and places for an audition.", "audition-pages", "A feedback page for each dancer, with their marks." },
		   new String[]{ "Money", "statements", "Tuition statements for families, with what each owes." },
		   new String[]{ "Schedule", "schedule", "The week's classes, ready to post on the wall." });

	private static void list ( Context ctx ) {

		View view = new View("Printing", null).add(View.Block.note(null, "Pick a report, choose what it includes, then download it as a PDF to print or email.", List.of()));
		List<String> listed = new ArrayList<>();
		for ( String[] g : GROUPS ) {
			List<View.Row> rows = new ArrayList<>();
			for ( int i = 1; i + 1 < g.length; i += 2 ) {
				Report<?> r = ReportCatalog.REPORTS.get(g[i]);
				listed.add(g[i]);
				if ( r != null && Session.allows(r.permission) ) rows.add(new View.Row(List.of(View.Cell.link(r.english, "/print/" + r.key), View.Cell.of(g[i + 1])), List.of()));
			}
			if ( !rows.isEmpty() ) view.add(View.Block.table(g[0], new View.Table(List.of("Report", "What it prints"), rows, ""), List.of()));
		}
		List<View.Row> others = new ArrayList<>(); // a report added later still shows, until it's given a place above
		for ( Report<?> r : ReportCatalog.REPORTS.values() )
			if ( !listed.contains(r.key) && Session.allows(r.permission) ) others.add(new View.Row(List.of(View.Cell.link(r.english, "/print/" + r.key), View.Cell.of("")), List.of()));
		if ( !others.isEmpty() ) view.add(View.Block.table("Other reports", new View.Table(List.of("Report", "What it prints"), others, ""), List.of()));
		if ( view.blocks().size() == 1 ) view.add(View.Block.note(null, "Your role can't print any reports.", List.of()));
		Web.render(ctx, view);

	}

	/** The report's tables as one spreadsheet: each section's heading on a row of its own, then its table. */
	private static void spreadsheet ( Context ctx ) throws Exception {

		Report<?> report = ReportCatalog.REPORTS.get(ctx.pathParam("key"));
		if ( report == null || report.isDrawn() ) {
			Web.notFound(ctx);
			return;
		}
		if ( !Web.allowed(ctx, report.permission) ) return;
		Report.Settings saved = Printing.settings(report.key);
		Report.Settings settings = ctx.queryParam("chosen") == null ? saved
			   : saved.with(saved.columns(), chosen(ctx, report, saved.filters()), saved.sort(), saved.descending(), saved.group(), saved.spanish());
		StringBuilder csv = new StringBuilder();
		for ( Report.Part part : report.parts(settings) ) {
			if ( part.section() != null ) csv.append(Csv.lines(List.of(List.of(part.section().heading()))));
			csv.append(Csv.of(View.Block.table(null, table(part.table(), ""), List.of())));
		}
		Csv.send(ctx, report.title(settings.spanish()), csv.toString());

	}

	private static void report ( Context ctx, boolean pdf ) throws Exception {

		String key = ctx.pathParam("key");
		Report<?> report = key == null ? null : ReportCatalog.REPORTS.get(key);
		if ( report == null ) {
			Web.notFound(ctx);
			return;
		}
		if ( !Web.allowed(ctx, report.permission) ) return;
		Report.Settings saved = Printing.settings(key);
		Report.Settings settings = ctx.queryParam("chosen") == null ? saved
			   : saved.with(saved.columns(), chosen(ctx, report, saved.filters()), saved.sort(), saved.descending(), saved.group(), saved.spanish());
		String title = report.title(settings.spanish()), subtitle = Printing.subtitle(report, settings);
		if ( !pdf ) {
			// in the order people work: what to include, download, then the preview of exactly what prints
			View view = new View(title, "/print");
			if ( !report.filters.isEmpty() ) view.add(new View.Block("What to include", "Tick what the report should cover, then Show to update the preview below.", List.of(),
				   List.of(View.Action.post("Keep these choices for next time", query(ctx, "/print/" + key + "/save"))), choices(report, settings.filters()), null, null));
			view.add(View.Block.note("Ready to print", subtitle, report.isDrawn() ? List.of(View.Action.link("Download PDF", query(ctx, "/print/" + key + "/pdf")).asMain())
				   : List.of(View.Action.link("Download PDF", query(ctx, "/print/" + key + "/pdf")).asMain(), View.Action.link("Download as a spreadsheet", query(ctx, "/print/" + key + "/csv")))));
			if ( report.isDrawn() ) view.add(View.Block.note("Preview", "This report is drawn as a picture: download the PDF to see it.", List.of()));
			else for ( Report.Part part : report.parts(settings) )
				view.add(View.Block.table(part.section() == null ? "Preview" : part.section().heading(), table(part.table(), "Nothing matches these choices."), List.of()));
			Web.render(ctx, view);
			return;
		}
		File file = Files.createTempFile("pointehq-print", ".pdf").toFile();
		try {
			PdfReport.Studio studio = Printing.studio(EntityMapper.get(ConfigEntity.class));
			if ( report.isDrawn() ) PdfReport.draw(file, studio, title, subtitle, settings.spanish(), settings.styleOrDefault(), canvas -> report.draw(canvas, settings));
			else PdfReport.write(file, studio, title, subtitle, report.parts(settings), settings.spanish(), settings.styleOrDefault());
			String name = (title + " " + Core.Utilities.Chronos.today()).replaceAll("[^A-Za-z0-9 ._-]", "") + ".pdf"; // safe in a header
			ctx.contentType("application/pdf").header("Content-Disposition", "attachment; filename=\"" + name + "\"").result(Files.readAllBytes(file.toPath()));
		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

}
