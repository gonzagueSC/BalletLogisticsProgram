package control;

import Core.ComposedObjects.Alert;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ReportPresetsRegistry;
import Reports.PdfReport;
import Reports.Report;
import Reports.ReportCatalog;

import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Desktop;
import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** The print page's state: which of the logged-in admin's presets is open per report, changing it, and saving PDFs. */
public final class Printing {

	private Printing () { }

	/** The preset each admin has open per report, for this run of the app. */
	private static final Map<String, String> open = new HashMap<>();

	public static Report<?> report ( String key ) { return ReportCatalog.REPORTS.get(key); }

	private static ReportPresetsRegistry presets () { return EntityMapper.get(ReportPresetsRegistry.class); }

	public static String preset ( String key ) { return open.getOrDefault(Session.adminID() + "|" + key, ReportPresetsRegistry.DEFAULT_PRESET); }

	public static void usePreset ( String key, String name ) { open.put(Session.adminID() + "|" + key, name); }

	/** The open preset's choices, or the report's defaults when it hasn't been saved yet. */
	public static Report.Settings settings ( String key ) {

		Report.Settings saved = presets().load(Session.adminID(), key, preset(key));
		return saved != null ? saved : report(key).defaultSettings();

	}

	/** Applies a change and saves it to the open preset right away, so there's no separate save step. */
	public static void change ( String key, UnaryOperator<Report.Settings> edit ) {

		AppError.attempt(() -> presets().save(Session.adminID(), key, preset(key), edit.apply(settings(key))));

	}

	public static Report.Settings withColumns ( Report.Settings s, List<String> columns ) {

		return s.with(columns, s.filters(), s.sort(), s.descending(), s.group(), s.spanish());

	}

	public static Report.Settings withFilter ( Report.Settings s, String filter, String value ) {

		Map<String, String> filters = new LinkedHashMap<>(s.filters());
		if ( value == null || value.isBlank() ) filters.remove(filter);
		else filters.put(filter, value);
		return s.with(s.columns(), filters, s.sort(), s.descending(), s.group(), s.spanish());

	}

	public static List<String> toggled ( List<String> columns, String column ) {

		List<String> out = new ArrayList<>(columns);
		if ( !out.remove(column) ) out.add(column);
		return out;

	}

	public static List<String> moved ( List<String> columns, String column, int by ) {

		List<String> out = new ArrayList<>(columns);
		int at = out.indexOf(column), to = at + by;
		if ( at < 0 || to < 0 || to >= out.size() ) return out;
		out.remove(at);
		out.add(to, column);
		return out;

	}

	/** Asks where to save, writes the PDF and opens it. Needs the studio's name for the header first. */
	public static void savePdf ( String key ) {

		ConfigEntity config = EntityMapper.get(ConfigEntity.class);
		if ( config.studioName().isBlank() ) {
			Alert.message(Main.frame, Alert.Kind.INFO, "Studio name needed", "Every report starts with the studio's name and address. Add them first.").show();
			FormDialogs.studioInfo();
			return;
		}

		Report<?> report = report(key);
		Report.Settings settings = settings(key);
		if ( settings.columns().isEmpty() ) {
			Alert.message(Main.frame, Alert.Kind.INFO, "No columns", "Pick at least one column to print.").show();
			return;
		}

		JFileChooser chooser = new JFileChooser(new File(System.getProperty("user.home"), "Documents"));
		chooser.setFileFilter(new FileNameExtensionFilter("PDF", "pdf"));
		chooser.setSelectedFile(new File(report.title(settings.spanish()) + " " + LocalDate.now().format(DateTimeFormatter.ofPattern("MM-dd-yyyy")) + ".pdf"));
		if ( chooser.showSaveDialog(Main.frame) != JFileChooser.APPROVE_OPTION ) return;
		File file = chooser.getSelectedFile().getName().toLowerCase().endsWith(".pdf") ? chooser.getSelectedFile()
			   : new File(chooser.getSelectedFile().getPath() + ".pdf");

		AppError.attempt(() -> {
			PdfReport.write(file, config.studioName(), config.studioAddress(), report.title(settings.spanish()), subtitle(report, settings),
				   report.table(settings), settings.spanish());
			PromptsService.SuccessPrompt("Saved " + file.getName() + ".");
			if ( Desktop.isDesktopSupported() ) Desktop.getDesktop().open(file);
		});

	}

	/** "Level: Level 2 · From: 11/01/2026" under the title, so a printout says what it was filtered to. */
	public static String subtitle ( Report<?> report, Report.Settings settings ) {

		List<String> parts = new ArrayList<>();
		for ( Report.Filter f : report.filters ) {
			String value = settings.filters().get(f.key());
			if ( value != null && !value.isBlank() ) parts.add(f.label(settings.spanish()) + ": " + (value.contains(" · ") ? value.substring(0, value.lastIndexOf(" · ")) : value));
		}
		String note = report.note(settings.filters(), settings.spanish());
		if ( note != null ) { // the dates the rows actually cover replace the typed From / To
			java.util.Set<String> typed = new java.util.HashSet<>();
			for ( Report.Filter f : report.filters ) if ( f.typed() ) typed.add(f.label(settings.spanish()) + ": ");
			parts.removeIf(p -> typed.stream().anyMatch(p::startsWith));
			parts.add(0, note);
		}
		return String.join(" \u00B7 ", parts);

	}

}
