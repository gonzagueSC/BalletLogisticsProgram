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

	private static void list ( Context ctx ) {

		List<View.Row> rows = new ArrayList<>();
		for ( Report<?> r : ReportCatalog.REPORTS.values() )
			if ( Session.allows(r.permission) ) rows.add(new View.Row(List.of(View.Cell.link(r.english, "/print/" + r.key)), List.of()));
		Web.render(ctx, new View("Print", "/").add(View.Block.table(null, new View.Table(List.of("Report"), rows, "Your role can't print any reports."), List.of())
			   ).add(View.Block.note(null, "Columns, filters, sorting and style come from your report presets, the same ones the desktop app uses.", List.of())));

	}

	private static void report ( Context ctx, boolean pdf ) throws Exception {

		String key = ctx.pathParam("key");
		Report<?> report = key == null ? null : ReportCatalog.REPORTS.get(key);
		if ( report == null ) {
			Web.notFound(ctx);
			return;
		}
		if ( !Web.allowed(ctx, report.permission) ) return;
		Report.Settings settings = Printing.settings(key);
		String title = report.title(settings.spanish()), subtitle = Printing.subtitle(report, settings);
		if ( !pdf ) {
			View view = new View(title, "/print");
			if ( report.isDrawn() ) view.add(View.Block.note(subtitle, "This report is a drawing; download the PDF to see it.", List.of()));
			else for ( Report.Part part : report.parts(settings) )
				view.add(View.Block.table(part.section() == null ? subtitle : part.section().heading(), table(part.table(), "Nothing to show."), List.of()));
			view.blocks().addFirst(View.Block.note(null, subtitle, List.of(View.Action.link("Download PDF", "/print/" + key + "/pdf"))));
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
