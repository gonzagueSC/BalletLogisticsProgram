package control;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Stream;

import javax.swing.SwingConstants;

import Core.ComposedObjects.Alert;
import Core.ComposedObjects.ItemList;
import Core.Databases.EntityMapper;
import Core.Swing.Button;
import Core.Swing.DropdownMenu;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import Entities.ObjectEntities.ProductionCostumesRegistry;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;

import static Core.Utilities.DataConstants.*;

/** List-and-details panels: pick an item on the left, its rows show on the right. Used as tabs of a TabScreens page. */
public final class SplitScreens {

	private SplitScreens () { }

	/** What a button or row does; it gets the split, for its context, selection and refresh. */
	public interface Action { void run ( Split split ) throws Exception; }

	/** Builds one right-hand row for a key. */
	public interface RowView { UIComponent<?> build ( View list, String key, Split split ); }

	private record Btn( String text, Icons icon, boolean needsSelection, Action action ) { }

	/** Everything a split can vary. ctx is what the whole page is about (a production); selected is the left pick. */
	public static final class Spec {

		private Function<String, String[]> items = ctx -> new String[0];
		private Function<String, String> itemText = item -> item;
		private int leftHeight = 70, leftGap = 20, rightHeight = 70, rightGap = 20;
		private final List<Btn> leftButtons = new ArrayList<>(), rightButtons = new ArrayList<>();
		private BiFunction<String, String, String[]> rows = ( ctx, selected ) -> new String[0];
		private RowView rowView;
		private Function<String, String> hint;

		public Spec items ( Function<String, String[]> items, Function<String, String> text ) { this.items = items; this.itemText = text; return this; }

		public Spec leftRows ( int height, int gap ) { this.leftHeight = height; this.leftGap = gap; return this; }

		public Spec leftButton ( String text, Icons icon, Action action ) { leftButtons.add(new Btn(text, icon, false, action)); return this; }

		/** The right-hand rows: their keys for a selection, and how each looks. */
		public Spec rows ( BiFunction<String, String, String[]> keys, RowView view ) { this.rows = keys; this.rowView = view; return this; }

		public Spec rightRows ( int height, int gap ) { this.rightHeight = height; this.rightGap = gap; return this; }

		/** A button under the right list; with needsSelection it hides until something is picked. */
		public Spec rightButton ( String text, Icons icon, boolean needsSelection, Action action ) {
			rightButtons.add(new Btn(text, icon, needsSelection, action));
			return this;
		}

		/** A line under the right list instead of buttons, given the selection (null when nothing is picked). */
		public Spec hint ( Function<String, String> hint ) { this.hint = hint; return this; }

	}

	public static Spec split () { return new Spec(); }

	/** A built split. refresh(ctx) keeps the selection only while ctx stays the same. */
	public static final class Split extends View implements TabScreens.Tab {

		private final Spec spec;
		private final ItemList left, right;
		private final List<Button> leftButtons = new ArrayList<>(), rightButtons = new ArrayList<>();
		private final Label hint;
		private String ctx, selected;

		private Split ( UIComponent<?> parent, Spec spec ) {

			super(parent, new int[]{ 1, 1 }, new int[]{ 1 });
			this.spec = spec;
			setPadding(0, 2);

			View leftSide = new View(this, new int[]{ 1, 1 }, new int[]{ 6, 1 });
			leftSide.setPadding(1, 2);
			left = new ItemList(leftSide);
			left.setRowHeight(spec.leftHeight, spec.leftGap);

			boolean bottom = spec.hint != null || !spec.rightButtons.isEmpty();
			View rightSide = new View(this, spec.hint != null ? new int[]{ 1 } : new int[]{ 1, 1 }, bottom ? new int[]{ 6, 1 } : new int[]{ 1 });
			rightSide.setPadding(1, 2);
			right = new ItemList(rightSide);
			right.setRowHeight(spec.rightHeight, spec.rightGap);
			hint = spec.hint == null ? null : new Label(rightSide, "", TextRole.BODY);

			try {

				leftSide.add(left, 1, 1, 2, 1);
				for ( Btn b : spec.leftButtons ) leftSide.add(button(leftSide, b, leftButtons), leftButtons.size(), 2);

				rightSide.add(right, 1, 1, spec.hint != null ? 1 : 2, 1);
				if ( hint != null ) rightSide.add(hint, 1, 2);
				for ( Btn b : spec.rightButtons ) rightSide.add(button(rightSide, b, rightButtons), rightButtons.size(), 2);

				add(leftSide, 1, 1);
				add(rightSide, 2, 1);

			} catch ( AppWarning e ) {

				AppError.log(e);

			}

		}

		private Button button ( View side, Btn b, List<Button> built ) {

			Button button = new Button(side, b.text(), ButtonStyle.NAVIGATION);
			if ( b.icon() != null ) button.setIcon(b.icon());
			button.onClick(() -> AppError.attempt(() -> b.action().run(this)));
			built.add(button);
			return button;

		}

		public String ctx () { return ctx; }

		public String selected () { return selected; }

		@Override
		public UIComponent<?> view () { return this; }

		@Override
		public void refresh ( String ctx ) { refresh(ctx, ctx != null && ctx.equals(this.ctx) ? selected : null); }

		/** Redraws both sides for the current context and selection. */
		public void refresh () { refresh(ctx, selected); }

		public void refresh ( String ctx, String selected ) {

			this.ctx = ctx;
			this.selected = selected;

			String[] items = spec.items.apply(ctx);
			left.setRows(items.length, ( row, i ) -> ItemList.selectableButton(row, spec.itemText.apply(items[i]), items[i].equals(selected),
				   () -> refresh(ctx, items[i])));

			for ( int i = 0; i < rightButtons.size(); i++ ) rightButtons.get(i).setVisible(selected != null || !spec.rightButtons.get(i).needsSelection());
			if ( hint != null ) hint.setText(spec.hint.apply(selected));

			String[] keys = selected == null ? new String[0] : spec.rows.apply(ctx, selected);
			right.setRows(keys.length, ( list, i ) -> spec.rowView.build(list, keys[i], this));

		}

	}

	public static Split build ( UIComponent<?> parent, Spec spec ) {

		return new Split(parent, spec);

	}

	// ---- variants: a production's tabs; ctx is the production name ----

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static String[] roles ( String production ) { return productions().read(production, p -> p.getAllRoles().toArray(String[]::new), new String[0]); }

	private static String[] castsOf ( String production, String studentID, String role ) {
		return productions().read(production, p -> p.getCastsByStudentRole(studentID, role), new String[0]);
	}

	public static Split rolesAndCasting ( UIComponent<?> parent ) {

		return build(parent, split()
			   .items(SplitScreens::roles, role -> role)
			   .leftButton("Add Role…", Icons.PLUS, s -> FormDialogs.newRole(s.ctx()))
			   .rows(( production, role ) -> productions().read(production, p -> p.getStudentsByRole(role), new String[0]), SplitScreens::castingRow)
			   .rightRows(90, 20)
			   .rightButton("Add Cast…", Icons.PLUS, false, s -> FormDialogs.newCast(s.ctx()))
			   .rightButton("Assign Student…", null, true, s -> PickerDialogs.assignStudent(s.ctx(), s.selected(), s::refresh)));

	}

	private static View castingRow ( View list, String studentID, Split s ) {

		View row = card(list, new int[]{ 1 }, new int[]{ 3, 2 });
		Button student = new Button(row, EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID), ButtonStyle.ADD);
		student.setAlignment(SwingConstants.LEFT);
		student.setTextRole(TextRole.HEADING);
		student.setRaised(false);
		student.onClick(() -> PickerDialogs.editCasting(s.ctx(), s.selected(), studentID, castsOf(s.ctx(), studentID, s.selected()), s::refresh));
		Label casts = new Label(row, Arrays.toString(castsOf(s.ctx(), studentID, s.selected())), TextRole.BODY);
		casts.setAlignment(SwingConstants.RIGHT);
		casts.setColor(ButtonStyle.MENU.foreground());
		place(row, student, 1, 1);
		place(row, casts, 1, 2);
		return row;

	}

	public static Split performances ( UIComponent<?> parent ) {

		return build(parent, split()
			   .items(production -> productions().read(production, ProductionEntity::getPerformanceLines, new String[0]), line -> line.split(", ")[0])
			   .leftButton("Add Performance…", Icons.PLUS, s -> FormDialogs.newPerformance(s.ctx(), s::refresh))
			   .rows(( production, performance ) -> roles(production), SplitScreens::performanceRow));

	}

	private static View performanceRow ( View list, String role, Split s ) {

		String production = s.ctx(), performance = s.selected().split(", ")[0];
		String[] casts = productions().read(production, p -> Stream.concat(Stream.of("None"), p.getAllCasts().stream()).toArray(String[]::new), new String[]{ "None" });

		View row = card(list, new int[]{ 1, 1 }, new int[]{ 1 });
		row.setPadding(1, 2);
		Label name = new Label(row, role, TextRole.HEADING);
		name.setAlignment(SwingConstants.LEFT);
		name.setColor(ButtonStyle.MENU.foreground());
		name.getComponent().setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 30, 0, 0)); // same inset a left-aligned button has
		DropdownMenu cast = new DropdownMenu(row, casts);
		cast.setSelected(productions().read(production, p -> p.getCastFor(performance, role), "None"));
		cast.onChange(() -> AppError.attempt(() -> productions().getProduction(production).setCastFor(performance, role, cast.getSelected())));
		place(row, name, 1, 1);
		place(row, cast, 2, 1);
		return row;

	}

	/** Roles on the left; each dancer in the role on the right, followed by their costume pieces. */
	public static Split costumes ( UIComponent<?> parent ) {

		return build(parent, split()
			   .items(SplitScreens::roles, role -> role)
			   .leftButton("Add Role…", Icons.PLUS, s -> FormDialogs.newRole(s.ctx()))
			   .rows(SplitScreens::costumeRows, ( list, key, s ) -> key.contains("|") ? pieceRow(list, key, s) : dancerRow(list, key, s))
			   .rightRows(90, 12)
			   .hint(role -> role != null ? "★ marks the closest fits when you assign." : "Select a role to see its dancers’ costumes."));

	}

	/** "studentID" for a dancer, then "studentID|assignmentID" for each of their pieces. */
	private static String[] costumeRows ( String production, String role ) {

		ProductionCostumesRegistry assignments = productions().read(production, ProductionEntity::getCostumeAssignments, null);
		List<String> keys = new ArrayList<>();
		for ( String studentID : productions().read(production, p -> p.getStudentsByRole(role), new String[0]) ) {
			keys.add(studentID);
			if ( assignments != null ) for ( String a : assignments.forStudent(role, studentID) ) keys.add(studentID + "|" + a);
		}
		return keys.toArray(String[]::new);

	}

	private static View dancerRow ( View list, String studentID, Split s ) {

		String production = s.ctx(), role = s.selected();
		View row = card(list, new int[]{ 3, 2 }, new int[]{ 3, 2 });
		Label dancer = new Label(row, EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID), TextRole.HEADING);
		dancer.setAlignment(SwingConstants.LEFT);
		dancer.setColor(ButtonStyle.MENU.foreground());
		Label casts = new Label(row, Arrays.toString(castsOf(production, studentID, role)), TextRole.BODY);
		casts.setAlignment(SwingConstants.LEFT);
		casts.setColor(ButtonStyle.MENU.foreground());
		Button assign = new Button(row, "Assign Costume…", ButtonStyle.NAVIGATION);
		assign.onClick(() -> PickerDialogs.costume(Main.frame, production, role, studentID,
			   costumeID -> AppError.attempt(() -> FormDialogs.assignCostume(production, role, studentID, costumeID, s::refresh))));
		place(row, dancer, 1, 1);
		place(row, casts, 1, 2);
		try {
			row.add(assign, 2, 1, 1, 2);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}
		return row;

	}

	private static View pieceRow ( View list, String key, Split s ) {

		String production = s.ctx(), assignmentID = key.substring(key.indexOf('|') + 1);
		ProductionCostumesRegistry assignments = productions().read(production, ProductionEntity::getCostumeAssignments, null);
		String costumeID = assignments.getFieldValue(assignmentID, COSTUME);
		String status = assignments.getFieldValue(assignmentID, COSTUME_STATUS);
		String notes = assignments.getFieldValue(assignmentID, NOTES);
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);

		View row = new View(list, new int[]{ 1, 6, 2, 2 }, new int[]{ 1, 1 });
		row.setPadding(2, 0);
		Label piece = new Label(row, costumes.idTaken(costumeID) ? costumes.label(costumeID) : costumeID, TextRole.BODY);
		piece.setAlignment(SwingConstants.LEFT);
		Label fitting = new Label(row, status + (notes == null ? "" : " · " + notes), TextRole.PROMPT);
		fitting.setAlignment(SwingConstants.LEFT);
		Button edit = new Button(row, "Fitting…", ButtonStyle.NAVIGATION);
		edit.onClick(() -> AppError.attempt(() -> FormDialogs.editFitting(production, assignmentID, s::refresh)));
		Button unassign = new Button(row, "Unassign", ButtonStyle.DANGER);
		unassign.onClick(() -> Alert.confirm(s, "Unassign " + costumeID + "?", "It goes back to storage.", "Unassign", true,
			   () -> AppError.attempt(() -> {
				   assignments.unassign(assignmentID);
				   s.refresh();
			   })).show());
		place(row, piece, 2, 1);
		place(row, fitting, 2, 2);
		try {
			row.add(edit, 3, 1, 1, 2);
			row.add(unassign, 4, 1, 1, 2);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}
		return row;

	}

	/** A rounded row in the light "add" colour, like a card. */
	private static View card ( View list, int[] x, int[] y ) {

		View row = new View(list, x, y);
		row.setFill(ButtonStyle.MENU::background);
		row.setCornerRadius(40);
		row.setPadding(2, 0);
		return row;

	}

	private static void place ( View row, UIComponent<?> part, int x, int y ) {

		try {
			row.add(part, x, y);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}

	}

	// ---- auditions ----

	private static Entities.TopLevelEntities.AuditionsRegistry auditions () { return EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class); }

	private static Entities.TopLevelEntities.AuditionScoresRegistry scores () { return EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class); }

	/** Auditions with scores on the left; their full ranked results on the right (admins only: judge names show). */
	public static Split rankings ( UIComponent<?> parent ) {

		return build(parent, split()
			   .items(ctx -> auditions().newestFirst().stream().filter(id -> !scores().ranked(id).isEmpty()).toArray(String[]::new), id -> auditions().label(id))
			   .rows(( ctx, audition ) -> scores().ranked(audition).toArray(String[]::new), SplitScreens::rankingRow)
			   .rightRows(90, 12)
			   .hint(audition -> audition == null ? "Pick an audition to see everyone's results."
					  : auditions().isPublished(audition) ? "Published: students can see their own results." : "Not published: students can't see these yet."));

	}

	private static View rankingRow ( View list, String row, Split s ) {

		View card = card(list, new int[]{ 1 }, new int[]{ 3, 2 });
		Button name = new Button(card, scores().place(row) + ". " + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(scores().getFieldValue(row, STUDENT))
			   + " \u2014 " + TabScreens.trim(scores().total(row)) + " / " + auditions().maxTotal(s.selected()), ButtonStyle.ADD);
		name.setAlignment(SwingConstants.LEFT);
		name.setTextRole(TextRole.HEADING);
		name.setRaised(false);
		name.onClick(() -> showResult(row, true));
		Label breakdown = new Label(card, breakdown(row), TextRole.BODY);
		breakdown.setAlignment(SwingConstants.RIGHT);
		breakdown.setColor(ButtonStyle.MENU.foreground());
		place(card, name, 1, 1);
		place(card, breakdown, 1, 2);
		return card;

	}

	/** "Technique 9 · Artistry 7.5 · Musicality 4" */
	static String breakdown ( String row ) {

		var scores = scores().scores(row);
		return auditions().rubric(scores().getFieldValue(row, AUDITION)).stream()
			   .map(c -> c.name() + " " + (scores.containsKey(c.name()) ? TabScreens.trim(scores.get(c.name())) : "\u2013"))
			   .collect(java.util.stream.Collectors.joining(" \u00B7 "));

	}

	/**
	 * One student's result: total, each category with its band, and each judge's comment. Admins see judges by
	 * name; students see "Judge A", "Judge B"… (lettered by the judges' order, so a letter is always the same judge).
	 */
	public static void showResult ( String row, boolean judgeNames ) {

		String audition = scores().getFieldValue(row, AUDITION);
		var scores = scores().scores(row);
		var comments = scores().comments(row);
		java.util.LinkedHashMap<String, String> details = new java.util.LinkedHashMap<>();
		details.put("Total", TabScreens.trim(scores().total(row)) + " out of " + auditions().maxTotal(audition));
		for ( var c : auditions().rubric(audition) ) {
			Double score = scores.get(c.name());
			var band = score == null ? null : c.bandFor(score);
			details.put(c.name(), (score == null ? "\u2013" : TabScreens.trim(score)) + " out of " + c.max() + (band == null ? "" : " \u2014 " + band.text()));
		}
		List<String> judges = auditions().judges(audition);
		for ( int i = 0; i < judges.size(); i++ )
			if ( comments.containsKey(judges.get(i)) ) details.put(judgeNames ? judges.get(i) : "Judge " + (char) ('A' + i), comments.get(judges.get(i)));
		new Core.ComposedObjects.DetailsDialog(Main.frame, auditions().label(audition), details).show();

	}

	/** The attendance range the Placement view shows, for this run of the app; the last 90 days until an admin picks one. */
	private static java.time.LocalDate rangeFrom = Core.Utilities.Chronos.today().minusDays(90), rangeTo = Core.Utilities.Chronos.today();

	/**
	 * Placement: each student from the picked audition with their place, total, scores, attendance hours and
	 * compliance over a range, a flag when their score doesn't match their company standing, and a rank to choose.
	 */
	public static Split placement ( UIComponent<?> parent ) {

		java.time.format.DateTimeFormatter shortDate = java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy");
		return build(parent, split()
			   .items(ctx -> auditions().newestFirst().stream().filter(id -> !scores().ranked(id).isEmpty()).toArray(String[]::new), id -> auditions().label(id))
			   .rows(( ctx, audition ) -> scores().ranked(audition).toArray(String[]::new), SplitScreens::placementRow)
			   .rightRows(100, 12)
			   .rightButton("Attendance Range\u2026", null, false, s -> FormDialogs.attendanceRange(rangeFrom.format(shortDate), rangeTo.format(shortDate), ( from, to ) -> {
				   rangeFrom = from;
				   rangeTo = to;
				   s.refresh();
			   })));

	}

	private static View placementRow ( View list, String row, Split s ) {

		String studentID = scores().getFieldValue(row, STUDENT);
		var ranks = EntityMapper.get(Entities.TopLevelEntities.CompanyRanksRegistry.class);
		String current, flag, attendance;
		try {
			current = Entities.TopLevelEntities.AuditionScoresRegistry.rankOf(studentID);
			flag = scores().flag(row);
			attendance = TabScreens.trim(Entities.TopLevelEntities.AttendanceRegistry.getHoursOverRange(rangeFrom, rangeTo, studentID)) + " h, "
				   + Math.round(Entities.TopLevelEntities.AttendanceRegistry.getComplianceScoreOverRange(rangeFrom, rangeTo, studentID)) + "% compliance";
		} catch ( Exception e ) {
			AppError.report(e);
			current = null;
			flag = null;
			attendance = "attendance unavailable";
		}

		View card = card(list, new int[]{ 1, 1 }, new int[]{ 3, 2 });
		Label name = new Label(card, scores().place(row) + ". " + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID) + " \u2014 "
			   + TabScreens.trim(scores().total(row)) + " / " + auditions().maxTotal(s.selected()), TextRole.HEADING);
		name.setAlignment(SwingConstants.LEFT);
		name.setColor(ButtonStyle.MENU.foreground());
		Label details = new Label(card, breakdown(row) + " \u00B7 " + attendance + (flag == null ? "" : " \u00B7 \u2691 " + flag), TextRole.BODY);
		details.setAlignment(SwingConstants.LEFT);
		details.setColor(ButtonStyle.MENU.foreground());

		String[] options = java.util.stream.Stream.concat(java.util.stream.Stream.of(NO_RANK), ranks.names().stream()).toArray(String[]::new);
		DropdownMenu rank = new DropdownMenu(card, options);
		rank.setSelected(current == null ? NO_RANK : current);
		rank.onChange(() -> choosePlacement(row, NO_RANK.equals(rank.getSelected()) ? null : rank.getSelected(), s));

		place(card, name, 1, 1);
		place(card, rank, 2, 1);
		try {
			card.add(details, 1, 2, 2, 1);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}
		return card;

	}

	private static final String NO_RANK = "No rank";

	/** Places at once when it follows the scores; otherwise says who it puts out of order and asks for a written reason. */
	private static void choosePlacement ( String row, String newRank, Split s ) {

		java.util.List<String> inverted;
		try {
			inverted = scores().inversions(row, newRank);
		} catch ( Exception e ) {
			AppError.report(e);
			s.refresh();
			return;
		}
		if ( inverted.isEmpty() ) {
			AppError.attempt(() -> scores().place(row, newRank, Session.adminName(), null));
			s.refresh();
			return;
		}
		Core.ComposedObjects.Alert.confirm(Main.frame, "This placement goes against the scores", String.join("; ", inverted) + ". You can still place them, with a reason.",
			   "Write Reason\u2026", false, () -> FormDialogs.placementReason(row, newRank, s::refresh)).show();
		s.refresh(); // shows the current rank again until the reason is saved

	}

}
