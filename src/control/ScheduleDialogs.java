package control;

import java.awt.Window;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.WeekCalendar;
import Core.Databases.EntityMapper;
import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.DropdownMenu;
import Core.Swing.Label;
import Core.Swing.TextField;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;
import Core.Utilities.FieldRules;

import static Core.Utilities.DataConstants.*;

/** Calendar dialogs (classes, rehearsals): a week calendar on top, a grid of labelled inputs, Cancel and Save. */
public final class ScheduleDialogs {

	private ScheduleDialogs () { }

	/** What the inputs hold when Save is pressed: text and dropdowns by label, picks by label, and the calendar's choice. */
	public record Values( Map<String, String> text, Map<String, String[]> picks, String[] days, String date ) {

		public String get ( String label ) { return text.get(label); }

		public String[] picked ( String label ) { return picks.getOrDefault(label, new String[0]); }

	}

	public interface Save { void run ( Values values ) throws Exception; }

	/** Opens a picker for a pick cell, given the dialog, what the other inputs hold now, and what is picked. */
	public interface Opener { void open ( Window owner, Values now, String[] picked, Consumer<String[]> done ); }

	private sealed interface Cell permits Text, Choice, Pick, Gap { }

	private record Text( String label, String placeholder, String value ) implements Cell { }

	private record Choice( String label, String[] options, String value, String clears ) implements Cell { }

	private record Pick( String label, String empty, Opener opener ) implements Cell { }

	private record Gap() implements Cell { }

	/** Everything a schedule dialog can vary. Cells fill the grid left to right, two per row, three rows. */
	public static final class Spec {

		private final String window, heading;
		private final WeekCalendar.Mode mode;
		private final List<Cell> cells = new ArrayList<>();
		private String[] days = new String[0];
		private LocalDate selected;
		private final Map<String, String[]> preset = new HashMap<>();
		private boolean events;
		private Save save;
		private Runnable after = () -> { };
		private String success;

		private Spec ( String window, String heading, WeekCalendar.Mode mode ) {
			this.window = window;
			this.heading = heading;
			this.mode = mode;
		}

		public Spec text ( String label, String placeholder, String value ) { cells.add(new Text(label, placeholder, value)); return this; }

		public Spec choice ( String label, String[] options, String value ) { cells.add(new Choice(label, options, value, null)); return this; }

		/** A dropdown that empties a pick cell when its choice changes (the roles of another production). */
		public Spec choiceClearing ( String label, String[] options, String clears ) { cells.add(new Choice(label, options, null, clears)); return this; }

		public Spec pick ( String label, String empty, Opener opener ) { cells.add(new Pick(label, empty, opener)); return this; }

		/** Leaves a grid cell empty. */
		public Spec gap () { cells.add(new Gap()); return this; }

		/** Weekdays ticked when the dialog opens. */
		public Spec days ( String... days ) { this.days = days; return this; }

		/** The date picked when the dialog opens (null for none). */
		public Spec selected ( LocalDate date ) { this.selected = date; return this; }

		/** What a pick cell holds when the dialog opens. */
		public Spec picked ( String label, String... values ) { preset.put(label, values); return this; }

		/** Shows the classes and rehearsals already on each date. */
		public Spec events () { this.events = true; return this; }

		public Spec save ( Save save ) { this.save = save; return this; }

		/** Runs after a successful save, before the dialog closes; success is shown as a toast. */
		public Spec after ( Runnable after, String success ) { this.after = after; this.success = success; return this; }

	}

	public static Spec weekdays ( String window, String heading ) { return new Spec(window, heading, WeekCalendar.Mode.PICK_WEEKDAYS); }

	public static Spec date ( String window, String heading ) { return new Spec(window, heading, WeekCalendar.Mode.PICK_DATE); }

	public static Dialog build ( Spec spec ) {

		View content = ScheduleLayout.create();
		Dialog dialog = new Dialog(Main.frame, spec.window, content, ScheduleLayout.WIDTH, ScheduleLayout.HEIGHT);

		WeekCalendar calendar = new WeekCalendar(content, spec.mode);
		if ( spec.events ) calendar.setEvents(ScheduleLayout::eventsOn);
		for ( String day : spec.days ) calendar.toggleDay(day);
		if ( spec.selected != null ) calendar.selectDate(spec.selected);

		Map<String, TextField> texts = new HashMap<>();
		Map<String, DropdownMenu> choices = new HashMap<>();
		Map<String, String[]> picks = new HashMap<>();
		Map<String, Button> pickButtons = new HashMap<>();
		List<UIComponent<?>> inputs = new ArrayList<>();

		java.util.function.Supplier<Values> now = () -> {
			Map<String, String> text = new HashMap<>();
			texts.forEach(( label, field ) -> text.put(label, field.getText()));
			choices.forEach(( label, menu ) -> text.put(label, menu.getSelected()));
			return new Values(text, new HashMap<>(picks), calendar.getSelectedDays(),
				   spec.mode == WeekCalendar.Mode.PICK_DATE ? calendar.getSelectedDate() : null);
		};

		for ( Cell cell : spec.cells ) {

			switch ( cell ) {

				case Text t -> {
					TextField field = new TextField(content);
					if ( t.placeholder() != null ) field.setPlaceholder(t.placeholder());
					if ( t.value() != null ) field.setText(t.value());
					texts.put(t.label(), field);
					inputs.add(field);
				}
				case Choice c -> {
					DropdownMenu menu = new DropdownMenu(content, c.options());
					if ( c.value() != null ) menu.setSelected(c.value());
					if ( c.clears() != null ) {
						String[] was = { menu.getSelected() };
						menu.onChange(() -> {
							if ( !menu.getSelected().equals(was[0]) ) setPick(c.clears(), new String[0], spec, picks, pickButtons);
							was[0] = menu.getSelected();
						});
					}
					choices.put(c.label(), menu);
					inputs.add(menu);
				}
				case Pick p -> {
					Button button = new Button(content, p.empty(), ButtonStyle.MENU);
					picks.put(p.label(), new String[0]);
					pickButtons.put(p.label(), button);
					button.onClick(() -> p.opener().open(dialog.getDialog(), now.get(), picks.get(p.label()),
						   picked -> setPick(p.label(), picked, spec, picks, pickButtons)));
					inputs.add(button);
				}
				case Gap g -> inputs.add(null);

			}

		}

		spec.preset.forEach(( label, values ) -> setPick(label, values, spec, picks, pickButtons));

		Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(dialog::close);

		Button save = new Button(content, "Save", ButtonStyle.NAVIGATION);
		save.setRole(Button.Role.PRIMARY);
		save.onClick(() -> {
			save.setEnabled(false);
			try {
				spec.save.run(now.get());
				spec.after.run();
				dialog.close();
				if ( spec.success != null ) PromptsService.SuccessPrompt(spec.success);
			} catch ( AppWarning e ) {
				Prompt.error(content, e.getMessage());
			} catch ( Exception e ) {
				Prompt.error(content, e.getMessage() == null ? "Something went wrong while saving. Try again." : e.getMessage());
			}
			save.setEnabled(true);
		});

		try {

			content.add(new Label(content, spec.heading, TextRole.HEADING), 2, ScheduleLayout.TITLE_ROW, 2, 1);
			content.add(calendar, 1, ScheduleLayout.CALENDAR_ROW, 4, 1);

			for ( int i = 0; i < spec.cells.size(); i++ )
				if ( inputs.get(i) != null )
					ScheduleLayout.place(content, label(spec.cells.get(i)), inputs.get(i), i % 2 + 1, i / 2 + 1);

			content.add(cancel, 2, ScheduleLayout.BUTTON_ROW);
			content.add(save, 3, ScheduleLayout.BUTTON_ROW);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		dialog.show();
		return dialog;

	}

	private static void setPick ( String label, String[] picked, Spec spec, Map<String, String[]> picks, Map<String, Button> buttons ) {

		picks.put(label, picked);
		String empty = spec.cells.stream().filter(c -> c instanceof Pick p && p.label().equals(label)).map(c -> ((Pick) c).empty()).findFirst().orElse("");
		buttons.get(label).setText(picked.length == 0 ? empty : String.join(", ", picked));

	}

	private static String label ( Cell cell ) {

		return switch ( cell ) {
			case Text t -> t.label();
			case Choice c -> c.label();
			case Pick p -> p.label();
			case Gap g -> "";
		};

	}

	// ---- variants ----

	private static final String TIMES_HINT = "e.g. 4:30 - 6 PM";

	public static Dialog newClass ( Runnable after ) {

		return build(weekdays("New Class", "New Class")
			   .text("Class Name", null, null)
			   .text("Class Start Time - End Time", TIMES_HINT, null)
			   .choice("Studio", studios(), null)
			   .choice("Teacher", teachers(), null)
			   .pick("Level", "Select Levels…", ( owner, now, picked, done ) -> PickerDialogs.levels(owner, picked, done))
			   .save(v -> {
				   need(v.days().length > 0 && !v.days()[0].isBlank(), "Please select Day(s)");
				   need(!v.get("Class Name").isBlank(), "Please Add a Name");
				   String[] times = classChecks(v);
				   need(v.picked("Level").length > 0, "Please Select at least one Level");
				   EntityMapper.get(SchedulesRegistry.class).addClass(v.get("Class Name"), v.days(), v.get("Studio"), v.get("Teacher"),
						  String.join("|", v.picked("Level")), times[0], times[1], Core.Utilities.Chronos.today());
			   })
			   .after(after, "Classes added."));

	}

	public static Dialog editClass ( String classID, Runnable after ) {

		Map<EntityField, String> c = EntityMapper.get(SchedulesRegistry.class).getMapForID(classID);

		return build(weekdays("Edit Class", c.get(NAME))
			   .days(c.get(DAYS_OF_THE_WEEK).split(" "))
			   .gap()
			   .text("Class Start Time - End Time", TIMES_HINT,
					  SchedulesRegistry.displayTime(c.get(START_TIME)) + " - " + SchedulesRegistry.displayTime(c.get(END_TIME)))
			   .choice("Studio", studios(), c.get(LOCATION))
			   .choice("Teacher", withCurrent(teachers(), c.get(TEACHER)), c.get(TEACHER))
			   .choice("Level", EntityMapper.get(LevelsRegistry.class).getAllLevelNames().toArray(String[]::new), c.get(LEVEL))
			   .save(v -> {
				   String[] times = classChecks(v);
				   need(!v.get("Level").isBlank(), "Please Select a Level");
				   EntityMapper.get(SchedulesRegistry.class).editClass(classID, v.days(), v.get("Studio"), v.get("Teacher"),
						  v.get("Level"), times[0], times[1]);
			   })
			   .after(after, null));

	}

	public static Dialog newRehearsal ( Runnable after ) {

		return build(date("New Rehearsal", "New Rehearsal")
			   .events()
			   .text("Rehearsal Name", null, null)
			   .text("Rehearsal Start Time - End Time", TIMES_HINT, null)
			   .choice("Studio", studios(), null)
			   .choice("Teacher", teachers(), null)
			   .choiceClearing("Production", EntityMapper.get(ProductionsRegistryEntity.class).getProductionList(false, false), "Roles")
			   .pick("Roles", "Select Roles…", ( owner, now, picked, done ) ->
					  PickerDialogs.roles(owner, productionOf(now.get("Production")), picked, done))
			   .save(v -> {
				   need(!v.date().isBlank(), "Please select a Date");
				   need(!v.get("Rehearsal Name").isBlank(), "Please Add a Name");
				   String[] times = times(v.get("Rehearsal Start Time - End Time"));
				   need(!v.get("Studio").isBlank(), "Please Select a Studio");
				   need(!v.get("Teacher").isBlank(), "Please Select a Teacher");
				   need(!v.get("Production").isBlank(), "Please Select a Production");
				   need(v.picked("Roles").length > 0, "Please Select at Least One Role");
				   EntityMapper.get(ProductionsRegistryEntity.class).addRehearsal(productionOf(v.get("Production")), v.get("Rehearsal Name"),
						  v.date(), v.get("Studio"), v.get("Teacher"), v.picked("Roles"), times[0], times[1]);
			   })
			   .after(after, null));

	}

	private static final String HELD = "Held as shown", CANCEL = "Cancelled this day";

	/**
	 * One date of a weekly class: pick the date on the calendar, then the times, studio and teacher for that day only,
	 * or cancel it. changeID is a change being edited (its date and values fill the form), or null.
	 */
	public static Dialog changeDay ( String className, String changeID, Runnable after ) {

		var changes = EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class);
		SchedulesRegistry classes = EntityMapper.get(SchedulesRegistry.class);
		Map<EntityField, String> usual = classes.getActiveClassIDs().stream().map(classes::getMapForID).filter(c -> className.equals(c.get(NAME))).findFirst().orElse(Map.of());
		java.util.function.Function<EntityField, String> start = f -> changeID != null && changes.text(changeID, f) != null ? changes.text(changeID, f) : usual.get(f);
		boolean cancelled = changeID != null && Entities.TopLevelEntities.ClassChangesRegistry.CANCELLED.equals(changes.kind(changeID));
		String times = start.apply(START_TIME) == null ? null : SchedulesRegistry.displayTime(start.apply(START_TIME)) + " - " + SchedulesRegistry.displayTime(start.apply(END_TIME));

		return build(date("Change One Day", className + ": One Day")
			   .events()
			   .selected(changeID == null ? null : changes.date(changeID))
			   .text("Start Time - End Time", TIMES_HINT, times)
			   .choice("This Day", new String[]{ HELD, CANCEL }, cancelled ? CANCEL : HELD)
			   .choice("Studio", withCurrent(studios(), start.apply(LOCATION)), start.apply(LOCATION))
			   .choice("Teacher", withCurrent(teachers(), start.apply(TEACHER)), start.apply(TEACHER))
			   .text("Reason (optional)", "Sent to students with the change", changeID == null ? null : changes.text(changeID, REASON))
			   .save(v -> {
				   need(!v.date().isBlank(), "Pick the date on the calendar.");
				   boolean cancel = CANCEL.equals(v.get("This Day"));
				   String[] t = cancel ? new String[2] : times(v.get("Start Time - End Time"));
				   LocalDate day = LocalDate.parse(v.date());
				   changes.change(className, day, cancel, t[0], t[1], v.get("Studio"), v.get("Teacher"), v.get("Reason (optional)"), Session.adminName());
				   if ( changeID != null && !changes.date(changeID).equals(day) ) changes.remove(changeID); // moved to another date: the old one is undone once the new one is saved
			   })
			   .after(after, "Saved. Students in this class's levels were told."));

	}

	/** A class held once on the picked date. changeID is a one-off being edited, or null. */
	public static Dialog oneOff ( String changeID, Runnable after ) {

		var changes = EntityMapper.get(Entities.TopLevelEntities.ClassChangesRegistry.class);
		java.util.function.Function<EntityField, String> was = f -> changeID == null ? null : changes.text(changeID, f);
		Spec spec = date("One-Off Class", changeID == null ? "New One-Off Class" : "Edit One-Off Class")
			   .events()
			   .selected(changeID == null ? null : changes.date(changeID))
			   .text("Class Name", null, was.apply(NAME))
			   .text("Class Start Time - End Time", TIMES_HINT, was.apply(START_TIME) == null ? null
					  : SchedulesRegistry.displayTime(was.apply(START_TIME)) + " - " + SchedulesRegistry.displayTime(was.apply(END_TIME)))
			   .choice("Studio", withCurrent(studios(), was.apply(LOCATION)), was.apply(LOCATION))
			   .choice("Teacher", withCurrent(teachers(), was.apply(TEACHER)), was.apply(TEACHER))
			   .pick("Level", "Select Levels…", ( owner, now, picked, done ) -> PickerDialogs.levels(owner, picked, done))
			   .text("Reason (optional)", "Sent to students with the notice", was.apply(REASON))
			   .save(v -> {
				   need(!v.date().isBlank(), "Pick the date on the calendar.");
				   need(!v.get("Class Name").isBlank(), "Please Add a Name");
				   String[] t = times(v.get("Class Start Time - End Time"));
				   need(!v.get("Studio").isBlank(), "Please Select a Studio");
				   need(!v.get("Teacher").isBlank(), "Please Select a Teacher");
				   need(v.picked("Level").length > 0, "Please Select at least one Level");
				   changes.oneOff(v.get("Class Name"), LocalDate.parse(v.date()), t[0], t[1], v.get("Studio"), v.get("Teacher"),
						  String.join("|", v.picked("Level")), v.get("Reason (optional)"), Session.adminName(), changeID);
			   })
			   .after(after, "Saved. Students in its levels were told.");
		if ( was.apply(LEVEL) != null ) spec.picked("Level", was.apply(LEVEL).split("\\|"));
		return build(spec);

	}

	/** A rehearsal's details, from its "production, name, date, start, end, studio, teacher, roles" row. */
	public static void rehearsalDetails ( String rehearsal ) {

		String[] parts = rehearsal.split(", ");
		java.util.LinkedHashMap<String, String> details = new java.util.LinkedHashMap<>();
		details.put("Production Name", parts[0]);
		details.put("Date", parts[2] + ": " + parts[3] + " - " + parts[4]);
		details.put("Studio - Teacher", parts[5] + " - " + parts[6]);
		details.put("Roles", java.util.Arrays.toString(parts[7].split("\\|")));
		new Core.ComposedObjects.DetailsDialog(Main.frame, parts[1], details).show();

	}

	// ---- helpers ----

	/** Checks shared by new and edited classes; returns the two times. */
	private static String[] classChecks ( Values v ) throws AppWarning {

		need(v.days().length > 0 && !v.days()[0].isBlank(), "Please select Day(s)");
		String[] times = times(v.get("Class Start Time - End Time"));
		need(!v.get("Studio").isBlank(), "Please Select a Studio");
		need(!v.get("Teacher").isBlank(), "Please Select a Teacher");
		return times;

	}

	private static String[] times ( String typed ) throws AppWarning {

		String[] times = FieldRules.timeRange(typed);
		need(times != null, "Enter the times like 4:30 - 6 PM or 16:30 - 18:00.");
		return times;

	}

	private static void need ( boolean ok, String message ) throws AppWarning {

		if ( !ok ) throw new AppWarning(message);

	}

	/** A production list row is "Name MM/dd/yyyy"; this drops the date. */
	private static String productionOf ( String row ) {

		return row == null || row.length() < 11 ? row : row.substring(0, row.length() - 11);

	}

	private static String[] studios () { return EntityMapper.get(StudiosRegistry.class).getAllStudioNames().toArray(String[]::new); }

	/** Keeps a class's current teacher choosable even after they stopped teaching, so saving doesn't swap them silently. */
	private static String[] withCurrent ( String[] options, String current ) {

		return current == null || java.util.Arrays.asList(options).contains(current) ? options
			   : java.util.stream.Stream.concat(java.util.Arrays.stream(options), java.util.stream.Stream.of(current)).toArray(String[]::new);

	}

	private static String[] teachers () { return EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().toArray(String[]::new); }

}
