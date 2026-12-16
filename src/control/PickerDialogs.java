package control;

import java.awt.Window;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import Core.ComposedObjects.ChoiceDialog;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.function.Function;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.SchedulesRegistry;
import static Core.Utilities.DataConstants.LEVEL;
import Core.Utilities.Theme.TextRole;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.AppWarning;
import Core.Utilities.AppError;
import Core.Swing.View;
import Core.Swing.Label;
import Core.Swing.Icons;
import Core.Swing.Dialog;
import Core.Swing.Button;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Alert;
import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;

import static Core.Utilities.FieldRules.birthDate;
import static Core.Utilities.FieldRules.fullName;

/** Dialogs that pick from a list: several items with checkboxes, or one item by search. */
public final class PickerDialogs {

	/** Pick several of options; emptyMessage (if set) replaces the list when there is nothing to pick. */
	public static void pickMany ( Window owner, String title, String[] options, String[] selected,
	                              Consumer<String[]> onSave, String emptyMessage ) {

		boolean empty = options.length == 0 || options.length == 1 && options[0].isBlank();

		ChoiceDialog dialog = ChoiceDialog.multiple(owner, title, empty && emptyMessage != null ? new String[0] : options,
			   selected, onSave);

		if ( empty && emptyMessage != null ) dialog.showEmptyMessage(emptyMessage);

		dialog.show();

	}

	// The pickers. A new one is a call here.

	public static void levels ( Window owner, String[] selected, Consumer<String[]> onSave ) {

		pickMany(owner, "Select Levels", EntityMapper.get(LevelsRegistry.class).getAllLevelNames().toArray(String[]::new),
			   selected, onSave, null);

	}

	public static void roles ( Window owner, String productionName, String[] selected, Consumer<String[]> onSave ) {

		pickMany(owner, "Select Roles", EntityMapper.get(ProductionsRegistryEntity.class)
			   .read(productionName, p -> p.getAllRoles().toArray(String[]::new), new String[0]),
			   selected, onSave, "No roles available");

	}

	public static void casts ( Window owner, String productionName, String[] selected, Consumer<String[]> onSave ) {

		pickMany(owner, "Select Casts", EntityMapper.get(ProductionsRegistryEntity.class)
			   .read(productionName, p -> p.getAllCasts().toArray(String[]::new), new String[0]),
			   selected, onSave, null);

	}

	/** Search students by name; onSelect gets the student's ID, or null for none. */
	public static void student ( Window owner, Consumer<String> onSelect ) {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);

		ChoiceDialog.single(owner, "Select Students", students::getRowsStartingWith,
			   row -> fullName(row) + " | " + birthDate(row), row -> {
				   onSelect.accept(row == null ? null : students.findID(fullName(row), birthDate(row)));
				   return true;
			   }).show();

	}

	public static final int RECOMMENDED = 5;
	
	/**
	 * Costumes free for this student in this role (nobody in one of their casts wears them, and they don't already
	 * have it), closest fit first; the closest few are starred. onPick gets the costume ID after the picker closes.
	 */
	public static void costume ( Window owner, String productionName, String role, String studentID, Consumer<String> onPick ) {
		
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
		List<String> ranked = freeCostumesByFit(productionName, role, studentID);
		Map<EntityField, Double> size = studentSize(studentID);
		Set<String> starred = new HashSet<>();
		
		for ( String id : ranked.subList(0, Math.min(RECOMMENDED, ranked.size())) )
			if ( costumes.fitDistance(id, size) != null ) starred.add(id);
		
		ChoiceDialog dialog = ChoiceDialog.single(owner, "Assign a Costume",
			   query -> ranked.stream().filter(id -> costumes.label(id).toLowerCase().contains(query.toLowerCase().trim()))
				   .toArray(String[]::new),
			   id -> (starred.contains(id) ? "\u2605 " : "") + costumes.label(id)
				   + (starred.contains(id) ? String.format("  \u00B7 about %.1f off", costumes.fitDistance(id, size)) : ""),
			   id -> {
				   if ( id == null ) return false;
				   javax.swing.SwingUtilities.invokeLater(() -> onPick.accept(id));
				   return true;
			   });
		
		if ( ranked.isEmpty() ) dialog.showEmptyMessage("No free costumes for this dancer");
		
		dialog.show();
		
	}
	
	/** The costume IDs the picker offers, in the order it offers them. */
	public static List<String> freeCostumesByFit ( String productionName, String role, String studentID ) {
		
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
		ProductionEntity production = EntityMapper.get(ProductionsRegistryEntity.class).read(productionName, p -> p, null);
		if ( production == null ) return List.of();
		
		Set<String> theirs = new HashSet<>();
		for ( String a : production.getCostumeAssignments().forStudent(role, studentID) )
			theirs.add(production.getCostumeAssignments().getFieldValue(a, Core.Utilities.DataConstants.COSTUME));
		
		List<String> free = costumes.getOrderedIDs().stream()
			   .filter(id -> !theirs.contains(id) && production.costumeClash(id, role, studentID) == null).toList();
		
		return costumes.rankByFit(free, studentSize(studentID));
		
	}
	
	private static Map<EntityField, Double> studentSize ( String studentID ) {
		
		try {
			
			return CostumesRegistry.measurementsOf(EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID));
			
		} catch ( Exception e ) {
			
			return Map.of();
			
		}
		
	}
	

	// ---- "pick, then confirm" dialogs ----

	/** Opens a picker, given the dialog and what is picked now; done receives the new pick. */
	public interface Opener { void open ( Window owner, String[] picked, Consumer<String[]> done ); }

	/** The confirm step, given each pick in order. An AppWarning's message is shown and the dialog stays open. */
	public interface Act { void run ( List<String[]> picked ) throws Exception; }

	private record PickRow( String button, String[] initial, Opener opener, Function<String[], String> show ) { }

	/** Everything a pick-then-confirm dialog can vary: a heading, rows of fixed text or picker buttons, Cancel and a primary button. */
	public static final class Chooser {

		private final String title;
		private final List<Object> rows = new ArrayList<>(); // String (fixed text) or PickRow
		private String cornerText;
		private ButtonStyle cornerStyle;
		private Icons cornerIcon;
		private Consumer<Dialog> corner;
		private String primary, need;
		private Act act;
		private Runnable after = () -> { };

		private Chooser ( String title ) { this.title = title; }

		public Chooser line ( String text ) { rows.add(text); return this; }

		/** A picker button with a line under it showing what is picked (show turns the pick into that line). */
		public Chooser pick ( String button, String[] initial, Opener opener, Function<String[], String> show ) {
			rows.add(new PickRow(button, initial, opener, show));
			return this;
		}

		/** A button beside the heading; it gets the dialog so it can close it. */
		public Chooser corner ( String text, ButtonStyle style, Icons icon, Consumer<Dialog> action ) {
			this.cornerText = text; this.cornerStyle = style; this.cornerIcon = icon; this.corner = action;
			return this;
		}

		/** The primary button; need is shown when any pick is still empty. */
		public Chooser confirm ( String text, String need, Act act ) { this.primary = text; this.need = need; this.act = act; return this; }

		public Chooser after ( Runnable after ) { this.after = after; return this; }

	}

	public static Chooser chooser ( String title ) { return new Chooser(title); }

	public static Dialog build ( Chooser spec ) {

		List<Integer> weights = new ArrayList<>(List.of(2));
		for ( Object row : spec.rows ) { if ( row instanceof PickRow ) weights.add(2); weights.add(1); }
		weights.add(2);

		View content = new View(null, new int[]{ 1, 2, 1 }, weights.stream().mapToInt(Integer::intValue).toArray());
		Dialog dialog = new Dialog(Main.frame, spec.title, content, Dialog.DEFAULT_WIDTH, Dialog.DEFAULT_HEIGHT);
		List<String[]> picked = new ArrayList<>();
		var BODY = TextRole.BODY;

		try {

			content.add(new Label(content, spec.title, TextRole.HEADING), 1, 1, spec.corner == null ? 3 : 2, 1);

			if ( spec.corner != null ) {
				Button corner = new Button(content, spec.cornerText, spec.cornerStyle);
				if ( spec.cornerIcon != null ) corner.setIcon(spec.cornerIcon);
				corner.onClick(() -> spec.corner.accept(dialog));
				content.add(corner, 3, 1);
			}

			int y = 2;
			for ( Object row : spec.rows ) {

				if ( row instanceof String text ) {
					content.add(new Label(content, text, BODY), 1, y++, 3, 1);
					continue;
				}

				PickRow pick = (PickRow) row;
				int slot = picked.size();
				picked.add(pick.initial());
				Label shown = new Label(content, pick.show().apply(pick.initial()), BODY);
				Button button = new Button(content, pick.button(), ButtonStyle.MENU);
				button.onClick(() -> pick.opener().open(dialog.getDialog(), picked.get(slot), now -> {
					picked.set(slot, now);
					shown.setText(pick.show().apply(now));
				}));
				content.add(button, 2, y++);
				content.add(shown, 1, y++, 3, 1);

			}

			Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
			cancel.setRole(Button.Role.CANCEL);
			cancel.onClick(dialog::close);

			Button confirm = new Button(content, spec.primary, ButtonStyle.NAVIGATION);
			confirm.setRole(Button.Role.PRIMARY);
			confirm.onClick(() -> {
				if ( picked.stream().anyMatch(p -> p.length == 0) ) {
					Prompt.error(content, spec.need);
					return;
				}
				try {
					spec.act.run(picked);
				} catch ( AppWarning e ) {
					Prompt.error(content, e.getMessage());
					return;
				} catch ( Exception e ) {
					AppError.report(e);
					return;
				}
				spec.after.run();
				dialog.close();
			});

			content.add(cancel, 1, y);
			content.add(confirm, 3, y);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		dialog.show();
		return dialog;

	}

	public static Dialog assignStudent ( String productionName, String role, Runnable after ) {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);

		return build(chooser("Assign Student")
			   .pick("Select Students\u2026", new String[0], ( owner, now, done ) -> student(owner, id -> done.accept(id == null ? new String[0] : new String[]{ id })),
					  ids -> ids.length == 0 ? "No student selected" : students.getDisplay(ids[0]))
			   .pick("Select Casts\u2026", new String[0], ( owner, now, done ) -> casts(owner, productionName, now, done),
					  casts -> casts.length == 0 ? "No casts selected" : Arrays.toString(casts))
			   .confirm("Assign", "Choose at least one student and one cast.", p ->
					  EntityMapper.get(ProductionsRegistryEntity.class).updateStudentRoles(p.get(0)[0], productionName, role, p.get(1)))
			   .after(after));

	}

	public static Dialog editCasting ( String productionName, String role, String studentID, String[] casts, Runnable after ) {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);

		return build(chooser("Edit Casting")
			   .corner("Remove", ButtonStyle.DANGER, Icons.TRASH, dialog ->
					  Alert.confirm(dialog.getDialog(), "Remove from \u201C" + role + "\u201D?",
							 "The student will be taken off every cast of this role.", "Remove", true, () -> {
								 AppError.attempt(() -> productions.getProduction(productionName).takeOffRole(studentID, role));
								 after.run();
								 dialog.close();
							 }).show())
			   .line(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID))
			   .pick("Select Casts\u2026", casts, ( owner, now, done ) -> casts(owner, productionName, now, done), Arrays::toString)
			   .confirm("Save", "Choose at least one cast.", p -> productions.getProduction(productionName).setCasts(studentID, role, p.get(0)))
			   .after(after));

	}

	/** Which class a student is checking in to: today's classes for their level, or Open Practice. */
	public static void checkIn ( String studentID, Runnable after ) {

		List<String> classes = new ArrayList<>();
		AppError.attempt(() -> classes.addAll(EntityMapper.get(SchedulesRegistry.class)
			   .getUpcomingClassNamesToday(EntityMapper.get(StudentsRegistryEntity.class).<String>getFieldValue(studentID, LEVEL))));
		classes.add("Open Practice");

		ChoiceDialog[] holder = new ChoiceDialog[1];
		holder[0] = ChoiceDialog.single(Main.frame, "What class will you be attending?", classes.toArray(String[]::new), name -> name, className -> {
			if ( className == null || className.isBlank() ) {
				Prompt.error(holder[0].getContent(), "Choose a class or activity.");
				return false;
			}
			try {
				AttendanceRegistry.checkIn(studentID, className);
			} catch ( Exception e ) {
				AppError.log(e);
				Prompt.error(holder[0].getContent(), "Couldn’t save the check-in. Try again.");
				return false;
			}
			holder[0].close();
			after.run();
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			boolean birthday = Core.Utilities.Chronos.isBirthday(Core.Utilities.Chronos.birthDate(students.getFieldValue(studentID, Core.Utilities.DataConstants.DATE_OF_BIRTH)), Core.Utilities.Chronos.today());
			PromptsService.SuccessPrompt(birthday ? "Checked in. Happy birthday, " + students.<String>getFieldValue(studentID, Core.Utilities.DataConstants.FIRST_NAME) + "!" : "Checked in.");
			Main.Router.showDynamicView(ViewConstants.STUDENT_VIEW);
			return true;
		});
		holder[0].show();

	}

	/** For the Teacher Panel: every audition the student took part in, newest first, opened with judges by name. */
	public static void pastAuditions ( String studentID ) {

		var auditions = EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class);
		var scores = EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class);
		String[] rows = scores.forStudent(studentID).stream()
			   .sorted(java.util.Comparator.comparing((String row) -> auditions.date(scores.getFieldValue(row, Core.Utilities.DataConstants.AUDITION))).reversed()).toArray(String[]::new);
		if ( rows.length == 0 ) {
			Alert.message(Main.frame, Alert.Kind.INFO, "Past Auditions", "This student hasn't auditioned yet.").show();
			return;
		}
		ChoiceDialog.single(Main.frame, "Past Auditions", rows, row -> {
			String audition = scores.getFieldValue(row, Core.Utilities.DataConstants.AUDITION);
			return auditions.label(audition) + " \u00B7 " + (scores.isComplete(row) ? TabScreens.trim(scores.total(row)) + " / " + auditions.maxTotal(audition) : "not scored")
				   + (auditions.isPublished(audition) ? "" : " (not published)");
		}, row -> {
			javax.swing.SwingUtilities.invokeLater(() -> SplitScreens.showResult(row, true));
			return true;
		}).show();

	}

}
