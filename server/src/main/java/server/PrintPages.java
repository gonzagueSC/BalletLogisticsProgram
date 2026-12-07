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

	private static void list ( Context ctx ) {

		List<View.Row> rows = new ArrayList<>();
		for ( Report<?> r : ReportCatalog.REPORTS.values() )
			if ( Session.allows(r.permission) ) rows.add(new View.Row(List.of(View.Cell.link(r.english, "/print/" + r.key)), List.of()));
		Web.render(ctx, new View("Printing", null).add(View.Block.table(null, new View.Table(List.of("Report"), rows, "Your role can't print any reports."), List.of())
			   ).add(View.Block.note(null, "Each report lets you choose what it includes before you print; \"Save as my preset\" keeps your choices. Columns, sorting and style come from your report presets, the same ones the desktop app uses.", List.of())));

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
			View view = new View(title, "/print");
			if ( !report.filters.isEmpty() ) view.add(new View.Block("Choose what to print", null, List.of(), List.of(View.Action.post("Save as my preset", query(ctx, "/print/" + key + "/save"))),
				   choices(report, settings.filters()), null, null));
			if ( report.isDrawn() ) view.add(View.Block.note(subtitle, "This report is a drawing; download the PDF to see it.", List.of()));
			else for ( Report.Part part : report.parts(settings) )
				view.add(View.Block.table(part.section() == null ? subtitle : part.section().heading(), table(part.table(), "Nothing to show."), List.of()));
			view.blocks().addFirst(View.Block.note(null, subtitle, List.of(View.Action.link("Download PDF", query(ctx, "/print/" + key + "/pdf")))));
			Web.render(ctx, view);
			return;
		}
		File file = Files.createTempFile("pointehq-print", ".pdf").toFile();
		try {
			PdfReport.Studio studio = Printing.studio(EntityMapper.get(ConfigEntity.class));
			if ( report.isDrawn() ) PdfReport.draw(file, studio, title, subtitle, settings.spanish(), settings.styleOrDefault(), canvas -> report.draw(canvas, settings));
			else PdfReport.write(file, studio, title, subtitle, report.parts(settings), settings.spanish(), settings.styleOrDefault());
			String name = (title + " " + java.time.LocalDate.now()).replaceAll("[^A-Za-z0-9 ._-]", "") + ".pdf"; // safe in a header
			ctx.contentType("application/pdf").header("Content-Disposition", "attachment; filename=\"" + name + "\"").result(Files.readAllBytes(file.toPath()));
		} finally {
			Files.deleteIfExists(file.toPath());
		}

	}

}
