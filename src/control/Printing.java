package control;

import Core.ComposedObjects.ActionList;
import Core.ComposedObjects.Alert;
import Core.ComposedObjects.Screen;
import Core.Databases.EntityMapper;
import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.DropdownMenu;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ReportPresetsRegistry;
import Reports.PdfReport;
import Reports.Report;
import Reports.ReportCatalog;

import javax.swing.SwingConstants;
import java.awt.Desktop;
import java.awt.FileDialog;
import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static control.Payload.*;
import static control.ViewConstants.*;

/**
 * Printing: the print page (one screen per report: column chips on the left, dropdowns and filter buttons on the
 * right, Save PDF… on top), which of the logged-in admin's presets is open, and saving through the OS's own dialogs.
 */
public final class Printing {

	private Printing () { }

	private static final String NEW_PRESET = "New preset…", DELETE_PRESET = "Delete this preset";

	/** The preset each admin has open per report, for this run of the app. */
	private static final Map<String, String> open = new HashMap<>();

	public static Report<?> report ( String key ) { return ReportCatalog.REPORTS.get(key); }

	private static ReportPresetsRegistry presets () { return EntityMapper.get(ReportPresetsRegistry.class); }

	public static String preset ( String key ) { return open.getOrDefault(openKey(key), ReportPresetsRegistry.DEFAULT_PRESET); }

	public static void usePreset ( String key, String name ) { open.put(openKey(key), name); }

	/** Studio, admin and report: admin IDs repeat between studios (each has an ADMIN-0001). */
	private static String openKey ( String key ) { return Core.Databases.Studio.current().folder() + "|" + Session.adminID() + "|" + key; }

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

	// ---- the print page ----

	/** The print page for one report; refresh(key) shows that report with the admin's open preset. */
	public static final class Page extends Screen {

		private String key;

		private Page () {

			super(null, "Print");
			setBackButton(() -> Main.Router.go(load(ADMIN_VIEW, "Print")));
			setRightButton("Save PDF…", ButtonStyle.SUCCESS, () -> { if ( key != null ) savePdf(key); }).setIcon(Icons.CHECK);

		}

		public void refresh ( String... params ) {

			if ( params.length > 0 ) key = params[0];
			if ( key == null ) return;
			Report<?> report = report(key);
			Report.Settings s = settings(key);
			setTitle("Print: " + report.english);

			boolean drawn = report.isDrawn();
			View body = new View(this, drawn ? new int[]{ 1, 2, 1 } : new int[]{ 3, 2 }, new int[]{ 1 });
			body.setPadding(0, 1);
			try {
				if ( drawn ) body.add(optionsCard(body, report, s), 2, 1); // a drawn schedule has no columns to pick
				else {
					body.add(columnsCard(body, report, s), 1, 1);
					body.add(optionsCard(body, report, s), 2, 1);
				}
			} catch ( AppWarning e ) {
				AppError.log(e);
			}
			setBody(body);

		}

		/** Every column as a chip: ticked ones print, in the order Column Order… sets. */
		private View columnsCard ( View parent, Report<?> report, Report.Settings s ) throws AppWarning {

			int rows = Math.max(5, (report.columns.size() + 2) / 3);
			View card = card(parent, new int[]{ 1 }, new int[]{ 1, rows, 1 });
			View chips = new View(card, new int[]{ 1, 1, 1 }, ones(rows));
			chips.setPadding(4, 4);
			int i = 0;
			for ( var column : report.columns ) {
				boolean on = s.columns().contains(column.key());
				Button chip = new Button(chips, (on ? "✓ " : "") + column.english(), on ? ButtonStyle.FEATURED : ButtonStyle.MENU);
				chip.onClick(() -> {
					change(key, x -> withColumns(x, toggled(x.columns(), column.key())));
					refresh();
				});
				chips.add(chip, i % 3 + 1, i / 3 + 1);
				i++;
			}
			Button order = new Button(card, "Column Order…", ButtonStyle.NAVIGATION);
			order.onClick(() -> columnOrder(key, this::refresh));
			card.add(heading(card, "Columns"), 1, 1);
			card.add(chips, 1, 2);
			card.add(order, 1, 3);
			return card;

		}

		/** Preset, style, language, sort, order and grouping as dropdowns; each filter as a button showing its pick. */
		private View optionsCard ( View parent, Report<?> report, Report.Settings s ) throws AppWarning {

			List<String> sortNames = new ArrayList<>(List.of("As listed"));
			List<String> groupNames = new ArrayList<>(List.of("No grouping"));
			for ( var c : report.columns ) {
				sortNames.add(c.english());
				groupNames.add(c.english());
			}

			boolean tabled = !report.paged() && !report.isDrawn(); // sections keep their own order; a drawing has no columns
			int rows = (tabled ? 6 : 3) + report.filters.size() + 1;
			View card = card(parent, new int[]{ 2, 3 }, ones(rows));
			int row = 1;

			List<String> presetNames = new ArrayList<>(presets().names(Session.adminID(), key));
			presetNames.add(NEW_PRESET);
			if ( !ReportPresetsRegistry.DEFAULT_PRESET.equals(preset(key)) ) presetNames.add(DELETE_PRESET);
			row = dropdown(card, row, "Preset", presetNames, preset(key), picked -> {
				if ( NEW_PRESET.equals(picked) ) javax.swing.SwingUtilities.invokeLater(() -> FormDialogs.newPreset(key, this::refresh));
				else if ( DELETE_PRESET.equals(picked) ) {
					AppError.attempt(() -> presets().delete(Session.adminID(), key, preset(key)));
					usePreset(key, ReportPresetsRegistry.DEFAULT_PRESET);
				} else usePreset(key, picked);
			});
			row = dropdown(card, row, "Style", List.of(PdfReport.STYLES), s.styleOrDefault(), picked -> change(key, x -> x.withStyle(picked)));
			row = dropdown(card, row, "Language", List.of("English", "Spanish"), s.spanish() ? "Spanish" : "English",
				   picked -> change(key, x -> x.with(x.columns(), x.filters(), x.sort(), x.descending(), x.group(), "Spanish".equals(picked))));
			if ( tabled ) row = dropdown(card, row, "Sort by", sortNames, s.sort() == null || report.column(s.sort()) == null ? "As listed" : report.column(s.sort()).english(),
				   picked -> change(key, x -> x.with(x.columns(), x.filters(), columnKey(report, picked), x.descending(), x.group(), x.spanish())));
			if ( tabled ) row = dropdown(card, row, "Order", List.of("A to Z, lowest first", "Z to A, highest first"), s.descending() ? "Z to A, highest first" : "A to Z, lowest first",
				   picked -> change(key, x -> x.with(x.columns(), x.filters(), x.sort(), picked.startsWith("Z"), x.group(), x.spanish())));
			if ( tabled ) row = dropdown(card, row, "Group by", groupNames, s.group() == null || report.column(s.group()) == null ? "No grouping" : report.column(s.group()).english(),
				   picked -> change(key, x -> x.with(x.columns(), x.filters(), x.sort(), x.descending(), columnKey(report, picked), x.spanish())));

			for ( Report.Filter filter : report.filters ) {
				Button pick = new Button(card, filterText(report, filter, s), ButtonStyle.NAVIGATION);
				pick.onClick(() -> chooseFilter(filter));
				card.add(label(card, filter.english()), 1, row);
				card.add(pick, 2, row++);
			}

			String counted = report.paged() ? "Pages to print: " : report.isDrawn() ? "On the schedule: " : "Rows to print: ";
			Label count = new Label(card, counted + report.count(s), TextRole.BODY);
			card.add(count, 1, row, 2, 1);
			return card;

		}

		private int dropdown ( View card, int row, String name, List<String> options, String selected, java.util.function.Consumer<String> onPick ) throws AppWarning {

			DropdownMenu menu = new DropdownMenu(card, options.toArray(String[]::new));
			menu.setSelected(selected);
			menu.onChange(() -> {
				onPick.accept(menu.getSelected());
				javax.swing.SwingUtilities.invokeLater(this::refresh);
			});
			card.add(label(card, name), 1, row);
			card.add(menu, 2, row);
			return row + 1;

		}

		/** A multi-select list for choices (nothing picked means everyone), a single pick, or a typed date or message. */
		private void chooseFilter ( Report.Filter filter ) {

			Report.Settings s = settings(key);
			if ( filter.typed() ) {
				FormDialogs.reportValue(filter.english(), s.filters().get(filter.key()), filter.kind() == Report.Kind.DATE,
					   value -> change(key, x -> withFilter(x, filter.key(), value)), this::refresh);
				return;
			}
			String[] options = filter.options().get().toArray(String[]::new);
			if ( !filter.multiple() ) {
				Core.ComposedObjects.ChoiceDialog.single(Main.frame, filter.english(), options, Printing::shown, picked -> {
					change(key, x -> withFilter(x, filter.key(), picked));
					javax.swing.SwingUtilities.invokeLater(this::refresh);
					return true;
				}).show();
				return;
			}
			PickerDialogs.pickMany(Main.frame, filter.english() + " (none picked means all)", options, Report.picked(s.filters(), filter.key()).toArray(String[]::new),
				   picked -> {
					   change(key, x -> withFilter(x, filter.key(), String.join("\n", picked)));
					   javax.swing.SwingUtilities.invokeLater(this::refresh);
				   }, "Nothing to choose from yet");

		}

	}

	public static Page page () { return new Page(); }

	private static String columnKey ( Report<?> report, String english ) {

		return report.columns.stream().filter(c -> c.english().equals(english)).map(c -> c.key()).findFirst().orElse(null);

	}

	/** "All", "Level 1, Level 2", "Level 1 and 3 more" for choices; the option picked; the date or "Default" for typed filters. */
	private static String filterText ( Report<?> report, Report.Filter filter, Report.Settings s ) {

		if ( filter.typed() ) {
			String value = s.filters().get(filter.key());
			if ( value == null || value.isBlank() ) return filter.kind() == Report.Kind.DATE ? "Default…" : "None…";
			return (value.length() > 24 ? value.substring(0, 23) + "…" : value) + "…";
		}
		if ( filter.kind() == Report.Kind.OPTION ) return report.option(s.filters(), filter.key()) + "…";
		List<String> picks = Report.picked(s.filters(), filter.key()).stream().map(Printing::shown).toList();
		if ( picks.isEmpty() ) return filter.multiple() ? "All…" : "Choose…";
		return (picks.size() <= 2 ? String.join(", ", picks) : picks.getFirst() + " and " + (picks.size() - 1) + " more") + "…";

	}

	/** A choice "Name · ID" shows as just the name. */
	private static String shown ( String choice ) { return choice.contains(" · ") ? choice.substring(0, choice.lastIndexOf(" · ")) : choice; }

	/** Up and down for the printed columns, in a small dialog, so the page itself needs no scrolling list. */
	private static void columnOrder ( String key, Runnable after ) {

		View content = new View(null, new int[]{ 1, 2, 1 }, new int[]{ 2, 9, 2 });
		content.setPadding(2, 1.5);
		Dialog dialog = new Dialog(Main.frame, "Column Order", content, Dialog.DEFAULT_WIDTH, Dialog.DEFAULT_HEIGHT);
		ActionList list = new ActionList(content, () -> settings(key).columns().toArray(String[]::new));
		list.setDisplayName(column -> report(key).column(column).english());
		list.setMoveActions(column -> change(key, x -> withColumns(x, moved(x.columns(), column, -1))),
			   column -> change(key, x -> withColumns(x, moved(x.columns(), column, 1))));
		Button done = new Button(content, "Done", ButtonStyle.NAVIGATION);
		done.setRole(Button.Role.PRIMARY);
		done.onClick(() -> {
			dialog.close();
			after.run();
		});
		try {
			content.add(new Label(content, "Column Order", TextRole.HEADING), 1, 1, 3, 1);
			content.add(list, 1, 2, 3, 1);
			content.add(done, 2, 3);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}
		list.refresh();
		dialog.show();

	}

	private static View card ( View parent, int[] x, int[] y ) {

		View card = new View(parent, x, y);
		card.setFill(Theme::cardBackground);
		card.setCornerRadius(Theme.CARD_ARC);
		card.setPadding(3, 2);
		return card;

	}

	private static Label heading ( View parent, String text ) {

		Label label = new Label(parent, text, TextRole.HEADING);
		label.setAlignment(SwingConstants.LEFT);
		return label;

	}

	private static Label label ( View parent, String text ) {

		Label label = new Label(parent, text, TextRole.BODY);
		label.setAlignment(SwingConstants.LEFT);
		return label;

	}

	private static int[] ones ( int n ) {

		int[] weights = new int[n];
		java.util.Arrays.fill(weights, 1);
		return weights;

	}

	// ---- saving ----

	/** Asks where to save in the OS's own dialog, writes the PDF and opens it. Needs the studio's name first. */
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

		String title = report.title(settings.spanish()), stamp = Core.Utilities.Chronos.today().format(DateTimeFormatter.ofPattern("MM-dd-yyyy"));
		if ( report.paged() && Report.FILE_EACH.equals(report.option(settings.filters(), Report.FILES)) ) {
			saveEach(report, settings, config, title, stamp);
			return;
		}
		File file = saveDialog(title + " " + stamp + ".pdf");
		if ( file == null ) return;

		AppError.attempt(() -> {
			if ( report.isDrawn() ) PdfReport.draw(file, studio(config), title, subtitle(report, settings), settings.spanish(), settings.styleOrDefault(), canvas -> report.draw(canvas, settings));
			else PdfReport.write(file, studio(config), title, subtitle(report, settings), report.parts(settings), settings.spanish(), settings.styleOrDefault());
			PromptsService.SuccessPrompt("Saved " + file.getName() + ".");
			if ( Desktop.isDesktopSupported() ) Desktop.getDesktop().open(file);
		});

	}

	/** One PDF per section ("Ana Lopez – Tuition Statement 11-27-2026.pdf") into a folder the admin picks. */
	private static void saveEach ( Report<?> report, Report.Settings settings, ConfigEntity config, String title, String stamp ) {

		List<Report.Part> parts = report.parts(settings);
		if ( parts.isEmpty() ) {
			Alert.message(Main.frame, Alert.Kind.INFO, "Nothing to save", "No one matches these filters.").show();
			return;
		}
		File folder = chooseFolder();
		if ( folder == null ) return;
		AppError.attempt(() -> {
			java.util.Set<String> used = new java.util.HashSet<>();
			for ( Report.Part part : parts ) {
				String name = (part.section().heading() + " \u2013 " + title + " " + stamp).replaceAll("[\\\\/:*?\"<>|]", "-");
				for ( int n = 2; !used.add(name.toLowerCase()); n++ ) name = name.replaceAll(" \\(\\d+\\)$", "") + " (" + n + ")"; // two students with one name
				PdfReport.write(new File(folder, name + ".pdf"), studio(config), title, subtitle(report, settings), List.of(part), settings.spanish(), settings.styleOrDefault());
			}
			PromptsService.SuccessPrompt("Saved " + parts.size() + " files to " + folder.getName() + ".");
			if ( Desktop.isDesktopSupported() ) Desktop.getDesktop().open(folder);
		});

	}

	/** The OS's own folder picker: the macOS Finder sheet in folder mode, Swing's chooser elsewhere; null when cancelled. */
	public static File chooseFolder () {

		if ( System.getProperty("os.name").toLowerCase().contains("mac") ) {
			System.setProperty("apple.awt.fileDialogForDirectories", "true");
			try {
				FileDialog dialog = new FileDialog(Main.frame, "Choose a folder", FileDialog.LOAD);
				dialog.setDirectory(new File(System.getProperty("user.home"), "Documents").getPath());
				dialog.setVisible(true);
				return dialog.getFile() == null ? null : new File(dialog.getDirectory(), dialog.getFile());
			} finally {
				System.setProperty("apple.awt.fileDialogForDirectories", "false");
			}
		}
		javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(new File(System.getProperty("user.home"), "Documents"));
		chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
		return chooser.showSaveDialog(Main.frame) == javax.swing.JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile() : null;

	}

	/**
	 * A Print… button offering a few reports for one record (labels and report keys in pairs); with one report it
	 * opens straight away.
	 */
	public static void printMenu ( String filter, String value, String... labelsAndKeys ) {

		if ( labelsAndKeys.length == 2 ) {
			printFor(labelsAndKeys[1], filter, value);
			return;
		}
		String[] labels = new String[labelsAndKeys.length / 2];
		for ( int i = 0; i < labels.length; i++ ) labels[i] = labelsAndKeys[i * 2];
		Core.ComposedObjects.ChoiceDialog.single(Main.frame, "Print", labels, label -> label, picked -> {
			String key = labelsAndKeys[java.util.Arrays.asList(labels).indexOf(picked) * 2 + 1];
			javax.swing.SwingUtilities.invokeLater(() -> printFor(key, filter, value));
			return true;
		}).show();

	}

	/** A Print… button elsewhere (a student's tuition, a production): opens the print page with that one picked. */
	public static void printFor ( String key, String filter, String value ) {

		change(key, s -> withFilter(s, filter, value));
		Main.Router.go(Payload.needs(report(key).permission, load(PRINT_VIEW, key)));

	}

	public static PdfReport.Studio studio ( ConfigEntity config ) {

		return new PdfReport.Studio(config.studioName(), config.studioAddress(), config.studioAccent(), config.studioLogo());

	}

	/** The OS's own Save dialog (the real macOS sheet), suggesting a file name in Documents; null when cancelled. */
	public static File saveDialog ( String suggested ) {

		FileDialog dialog = new FileDialog(Main.frame, "Save PDF", FileDialog.SAVE);
		dialog.setDirectory(new File(System.getProperty("user.home"), "Documents").getPath());
		dialog.setFile(suggested);
		dialog.setVisible(true);
		if ( dialog.getFile() == null ) return null;
		File file = new File(dialog.getDirectory(), dialog.getFile());
		return file.getName().toLowerCase().endsWith(".pdf") ? file : new File(file.getPath() + ".pdf");

	}

	/** The OS's own Open dialog for an image; null when cancelled. */
	public static File openImageDialog ( String title ) {

		FileDialog dialog = new FileDialog(Main.frame, title, FileDialog.LOAD);
		dialog.setFilenameFilter(( dir, name ) -> name.toLowerCase().matches(".*\\.(png|jpe?g|gif)$"));
		dialog.setVisible(true);
		return dialog.getFile() == null ? null : new File(dialog.getDirectory(), dialog.getFile());

	}

	/** "Level: Level 2 · 08/28/2026 to 11/26/2026" under the title, so a printout says what it was filtered to. */
	public static String subtitle ( Report<?> report, Report.Settings settings ) {

		List<String> parts = new ArrayList<>();
		for ( Report.Filter f : report.filters ) {
			if ( f.typed() || f.kind() == Report.Kind.OPTION ) continue;
			List<String> picks = Report.picked(settings.filters(), f.key()).stream().map(Printing::shown).toList();
			if ( !picks.isEmpty() ) parts.add(f.label(settings.spanish()) + ": " + String.join(", ", picks));
		}
		String note = report.note(settings.filters(), settings.spanish());
		if ( note != null ) parts.add(0, note);
		return String.join("  ·  ", parts);

	}

}
