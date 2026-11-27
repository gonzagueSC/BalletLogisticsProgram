package control;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import Core.ComposedObjects.ActionList;
import Core.ComposedObjects.Screen;
import Core.ComposedObjects.TabBar;
import Core.ComposedObjects.WeekCalendar;
import Core.Databases.EntityMapper;
import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.DataConstants;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;

import static control.Payload.*;
import static control.ViewConstants.*;

/** Pages with a tab bar; each tab is built the first time it is shown and refreshed every time after. */
public final class TabScreens {

	private TabScreens () { }

	/** A tab's content. ctx is what the page is about (a production), or null. */
	public interface Tab {

		UIComponent<?> view ();

		void refresh ( String ctx );

	}

	private record TabDef( String name, Function<UIComponent<?>, Tab> create ) { }

	public static final class Spec {

		private final Function<String, String> title;
		private final List<TabDef> tabs = new ArrayList<>();
		private Payload back;
		private Function<String, Payload> backFor;
		private String asideText;
		private ButtonStyle asideStyle;
		private Icons asideIcon;
		private Consumer<String> aside;

		private Spec ( Function<String, String> title ) { this.title = title; }

		public Spec back ( Payload back ) { this.back = back; return this; }

		/** A back button that depends on the page's context (back to this student's screen). */
		public Spec backFor ( Function<String, Payload> back ) { this.backFor = back; return this; }

		public Spec tab ( String name, Function<UIComponent<?>, Tab> create ) { tabs.add(new TabDef(name, create)); return this; }

		/** A button beside the tab bar (like Add New Production). */
		public Spec aside ( String text, ButtonStyle style, Icons icon, Consumer<String> action ) {
			this.asideText = text; this.asideStyle = style; this.asideIcon = icon; this.aside = action;
			return this;
		}

	}

	/** A fixed title. */
	public static Spec tabs ( String title ) { return new Spec(ctx -> title); }

	/** A title taken from the page's context (a production's name). */
	public static Spec tabsTitled ( Function<String, String> title ) { return new Spec(title); }

	public static final class Page extends Screen {

		private final Spec spec;
		private final View body;
		private final TabBar bar;
		private final Tab[] built;
		private int current;
		private String ctx;

		private Page ( Spec spec ) {

			super(null, spec.title.apply(null) == null ? "" : spec.title.apply(null));
			this.spec = spec;
			this.built = new Tab[spec.tabs.size()];
			if ( spec.back != null ) setBackButton(() -> Main.Router.go(spec.back));

			body = spec.aside == null ? createBody(new int[]{ 3, 2 }, new int[]{ 1, 6 }) : createBody(new int[]{ 3, 1, 2 }, new int[]{ 1, 5 });
			body.setPadding(0, 2);
			// a single tab needs no tab bar
			bar = spec.tabs.size() < 2 ? null : new TabBar(body, spec.tabs.stream().map(TabDef::name).toArray(String[]::new), index -> {
				current = index;
				show();
			});

			try {
				if ( bar != null ) body.add(bar, 1, 1);
				if ( spec.aside != null ) {
					Button aside = new Button(body, spec.asideText, spec.asideStyle);
					if ( spec.asideIcon != null ) aside.setIcon(spec.asideIcon);
					aside.onClick(() -> spec.aside.accept(ctx));
					body.add(aside, 3, 1);
				}
			} catch ( AppWarning e ) {
				AppError.log(e);
			}

		}

		/** Shows the page for a context (none for pages without one), on the tab last chosen. */
		public void refresh ( String... params ) {

			ctx = params.length > 0 ? params[0] : null;
			String title = spec.title.apply(ctx);
			setTitle(title == null ? "" : title);
			if ( spec.backFor != null ) setBackButton(() -> Main.Router.go(spec.backFor.apply(ctx)));
			show();

		}

		private void show () {

			if ( bar != null ) bar.setSelected(current);
			if ( built[current] == null ) built[current] = spec.tabs.get(current).create().apply(body);
			built[current].refresh(ctx);

			try {
				body.add(built[current].view(), 1, bar == null ? 1 : 2, spec.aside == null ? 2 : 3, bar == null ? 2 : 1);
			} catch ( AppWarning e ) {
				AppError.log(e);
			}

		}

	}

	public static Page build ( Spec spec ) {

		return new Page(spec);

	}

	// ---- reusable tabs ----

	/** A row button on a list tab: text, style, icon, and what it does with the row and the tab. */
	public record RowAction( String text, ButtonStyle style, Icons icon, java.util.function.BiConsumer<String, ListTab> action ) { }

	/** A list with row buttons and one button under it, like the Classes and Rehearsals tabs. */
	public static final class ListTab extends View implements Tab {

		private final ActionList list;

		private String ctx;

		private ListTab ( UIComponent<?> parent, Function<String, String[]> rows, Function<String, String> display, java.util.function.BiConsumer<String, ListTab> onClick,
		                  List<RowAction> actions, String addText, Consumer<ListTab> add ) {

			super(parent, new int[]{ 3, 1 }, new int[]{ 6, 1 });
			setPadding(0, 2);
			list = new ActionList(this, () -> rows.apply(ctx));
			list.setNameRole(TextRole.BODY);
			list.setDisplayName(display);
			list.onItemClick(row -> onClick.accept(row, this));
			for ( RowAction a : actions ) list.addRowAction(a.text(), a.style(), a.icon(), row -> a.action().accept(row, this)); // the list refreshes itself after

			try {
				add(list, 1, 1, 2, addText == null ? 2 : 1);
				if ( addText != null ) {
					Button addButton = new Button(this, addText, ButtonStyle.NAVIGATION);
					addButton.setIcon(Icons.PLUS);
					addButton.onClick(() -> add.accept(this));
					add(addButton, 2, 2);
				}
			} catch ( AppWarning e ) {
				AppError.log(e);
			}

		}

		public void refresh () { list.refresh(); }

		@Override
		public UIComponent<?> view () { return this; }

		@Override
		public void refresh ( String ctx ) { this.ctx = ctx; refresh(); }

		/** What the page is about (an audition), or null. */
		public String ctx () { return ctx; }

	}

	/** A plain clickable list, refreshed each time its tab is shown. */
	public static Tab list ( UIComponent<?> parent, Supplier<String[]> rows, Function<String, String> display, Consumer<String> onClick ) {

		ActionList list = new ActionList(parent, rows);
		list.setDisplayName(display);
		list.onItemClick(onClick);

		return new Tab() {
			public UIComponent<?> view () { return list; }
			public void refresh ( String ctx ) { list.refresh(); }
		};

	}

	/** A week calendar of every class, rehearsal and approved booking, as the page's context (a student, or null for admins) may see them. */
	private static Tab calendar ( UIComponent<?> parent ) {

		View view = new View(parent, new int[]{ 1 }, new int[]{ 1 });
		WeekCalendar calendar = new WeekCalendar(view, WeekCalendar.Mode.BROWSE_WEEK);
		try {
			view.add(calendar, 1, 1);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}

		return new Tab() {
			public UIComponent<?> view () { return view; }
			public void refresh ( String viewer ) { calendar.setEvents(date -> ScheduleLayout.eventsOn(date, viewer)); }
		};

	}

	// ---- variants ----

	/** A production: Roles & Casting, Performances, Costumes. */
	public static Page production () {

		return build(tabsTitled(name -> name)
			   .back(show(SHOW_DIRECTORY_VIEW))
			   .tab("Roles & Casting", SplitScreens::rolesAndCasting)
			   .tab("Performances", SplitScreens::performances)
			   .tab("Costumes", SplitScreens::costumes));

	}

	public static Page schedules () {

		SchedulesRegistry schedules = EntityMapper.get(SchedulesRegistry.class);
		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);

		return build(tabs("Schedule Center")
			   .back(show(ADMIN_VIEW))
			   .tab("Classes", parent -> new ListTab(parent,
					  ctx -> schedules.getActiveClassIDs().toArray(String[]::new),
					  id -> schedules.getMapForID(id).get(DataConstants.NAME) + ": " + schedules.getMapForID(id).get(DataConstants.DAYS_OF_THE_WEEK),
					  ( id, tab ) -> ScheduleDialogs.editClass(id, tab::refresh),
					  List.of(new RowAction("Pause…", ButtonStyle.NEUTRAL, null, ( id, tab ) -> FormDialogs.pauseClass(id, tab::refresh)),
							 new RowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ( id, tab ) -> AppError.attempt(() -> schedules.endClass(id, java.time.LocalDate.now())))),
					  "Add Classes…", tab -> ScheduleDialogs.newClass(tab::refresh)))
			   .tab("Rehearsals", parent -> new ListTab(parent,
					  ctx -> {
						  try {
							  return productions.getAllUpcomingRehearsals();
						  } catch ( Exception e ) {
							  AppError.report(e);
							  return new String[0];
						  }
					  },
					  row -> row.split(", ")[1] + ": " + row.split(", ")[2],
					  ( row, tab ) -> ScheduleDialogs.rehearsalDetails(row),
					  List.of(new RowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ( row, tab ) -> AppError.attempt(() -> productions.removeRehearsal(row)))),
					  "Add Rehearsal…", tab -> ScheduleDialogs.newRehearsal(tab::refresh)))
			   .tab("General", TabScreens::calendar));

	}

	/** Every production, filtered by tab; a row opens the production. */
	public static Page productions () {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		Function<String, String> name = row -> row.substring(0, row.length() - 11); // rows end in " MM/dd/yyyy"
		Consumer<String> open = row -> Main.Router.showDynamicView(SHOW_VIEW, name.apply(row));

		return build(tabs("All Productions")
			   .back(show(ADMIN_VIEW))
			   .aside("Add New Production\u2026", ButtonStyle.ADD, Icons.PLUS, ctx -> FormDialogs.newProduction())
			   .tab("All", parent -> list(parent, () -> productions.getProductionList(false, false), name, open))
			   .tab("Upcoming", parent -> list(parent, () -> productions.getProductionList(true, false), name, open))
			   .tab("Past", parent -> list(parent, () -> productions.getProductionList(false, true), name, open)));

	}

	/** Booking requests: Pending (approve or deny), Approved (upcoming; cancel with a reason), History. */
	public static Page bookings () {

		var bookings = EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class);
		var students = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class);
		Function<String, String> row = id -> students.getDisplay(bookings.getFieldValue(id, DataConstants.STUDENT)) + " \u00B7 " + bookings.describe(id);
		java.util.function.BiConsumer<String, ListTab> details = ( id, tab ) -> Core.ComposedObjects.Alert.message(Main.frame,
			   Core.ComposedObjects.Alert.Kind.INFO, row.apply(id), bookingDetails(bookings, id)).show();

		return build(tabs("Booking Requests")
			   .back(show(ADMIN_VIEW))
			   .tab("Pending", parent -> new ListTab(parent, ctx -> bookings.withStatus(DataConstants.PENDING).toArray(String[]::new), row, details,
					  List.of(new RowAction("Approve", ButtonStyle.SUCCESS, Icons.CHECK, ( id, tab ) -> approve(bookings, id, tab)),
							 new RowAction("Deny\u2026", ButtonStyle.NEUTRAL, null, ( id, tab ) -> FormDialogs.denyBooking(id, tab::refresh))),
					  null, null))
			   .tab("Approved", parent -> new ListTab(parent,
					  ctx -> bookings.withStatus(DataConstants.APPROVED).stream().filter(id -> !bookings.date(id).isBefore(java.time.LocalDate.now())).toArray(String[]::new),
					  row, details,
					  List.of(new RowAction("Cancel\u2026", ButtonStyle.NEUTRAL, null, ( id, tab ) -> FormDialogs.cancelBooking(id, tab::refresh))),
					  null, null))
			   .tab("History", parent -> list(parent, () -> {
				   List<String> past = new ArrayList<>(bookings.getOrderedIDs().stream().filter(id -> !DataConstants.PENDING.equals(bookings.status(id))
						  && !(DataConstants.APPROVED.equals(bookings.status(id)) && !bookings.date(id).isBefore(java.time.LocalDate.now()))).toList());
				   java.util.Collections.reverse(past);
				   return past.toArray(String[]::new);
			   }, id -> row.apply(id) + " \u00B7 " + bookings.status(id), id -> details.accept(id, null))));

	}

	/** Approves, first confirming when it will deny other requests that overlap it. */
	private static void approve ( Entities.TopLevelEntities.BookingsRegistry bookings, String id, ListTab tab ) {

		Runnable go = () -> {
			AppError.attempt(() -> {
				int bumped = bookings.approve(id, Session.adminName()).size();
				PromptsService.SuccessPrompt(bumped == 0 ? "Booking approved." : "Booking approved. " + bumped + " overlapping request"
					   + (bumped == 1 ? " was" : "s were") + " denied.");
			});
			tab.refresh();
		};

		long overlapping = bookings.onDate(bookings.date(id), bookings.getFieldValue(id, DataConstants.LOCATION), DataConstants.PENDING).stream()
			   .filter(other -> !other.equals(id) && bookings.start(other).isBefore(bookings.end(id)) && bookings.start(id).isBefore(bookings.end(other))).count();
		if ( overlapping == 0 ) go.run();
		else Core.ComposedObjects.Alert.confirm(Main.frame, "Approve and deny " + overlapping + " other request" + (overlapping == 1 ? "" : "s") + "?",
			   overlapping + " pending request" + (overlapping == 1 ? " overlaps" : "s overlap") + " this one. They'll be denied with \u201C"
					  + DataConstants.ALREADY_BOOKED + "\u201D and the students told.", "Approve", false, go).show();

	}

	static String bookingDetails ( Entities.TopLevelEntities.BookingsRegistry bookings, String id ) {

		String reason = bookings.getFieldValue(id, DataConstants.REASON);
		String decided = bookings.getFieldValue(id, DataConstants.DECIDED_BY);
		return bookings.status(id) + (decided == null ? "" : " by " + decided) + (reason == null ? "" : ". Reason: " + reason)
			   + ". Requested " + String.valueOf((Object) bookings.getFieldValue(id, DataConstants.REQUESTED_ON)).replace('T', ' ') + ".";

	}

	/** The kiosk's Schedule: the week's classes, rehearsals and bookings, with other students' bookings shown only as reserved. */
	public static Page studentSchedule () {

		return build(tabs("Schedule")
			   .backFor(studentID -> load(STUDENT_VIEW, studentID))
			   .tab("Week", TabScreens::calendar));

	}

	private static Entities.TopLevelEntities.AuditionsRegistry auditionsRegistry () { return EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class); }

	private static Entities.TopLevelEntities.AuditionScoresRegistry scoresRegistry () { return EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class); }

	/** Every audition, newest first; a row opens its setup and scores. */
	public static Page auditions () {

		var auditions = auditionsRegistry();
		var scores = scoresRegistry();

		return build(tabs("Auditions")
			   .back(show(ADMIN_VIEW))
			   .aside("Company Ranks\u2026", ButtonStyle.NAVIGATION, null, ctx -> Main.Router.go(load(COMPANY_RANKS_VIEW)))
			   .tab("Auditions", parent -> new ListTab(parent, ctx -> auditions.newestFirst().toArray(String[]::new),
					  id -> auditions.label(id) + " \u00B7 " + (auditions.isPublished(id) ? "published"
							 : scores.forAudition(id).stream().filter(scores::isComplete).count() + " of " + scores.forAudition(id).size() + " scored"),
					  ( id, tab ) -> Main.Router.go(load(AUDITION_VIEW, id)),
					  List.of(new RowAction("Publish", ButtonStyle.SUCCESS, Icons.CHECK, ( id, tab ) -> publish(id, tab))),
					  "New Audition\u2026", tab -> FormDialogs.newAudition(tab::refresh)))
			   .tab("Rankings", SplitScreens::rankings)
			   .tab("Placement", SplitScreens::placement));

	}

	/** Shows the results to students after a confirm; it can't be taken back. */
	private static void publish ( String id, ListTab tab ) {

		var auditions = auditionsRegistry();
		if ( auditions.isPublished(id) ) {
			Core.ComposedObjects.Prompt.info(tab, "These results are already published.");
			return;
		}
		int students = scoresRegistry().forAudition(id).size();
		Core.ComposedObjects.Alert.confirm(Main.frame, "Publish " + auditions.label(id) + "?",
			   students + (students == 1 ? " student" : " students") + " will see their own results and get an inbox message. This can't be taken back.",
			   "Publish", false, () -> {
				   AppError.attempt(() -> {
					   int told = auditions.publish(id, Session.adminName());
					   PromptsService.SuccessPrompt("Results published. " + told + (told == 1 ? " student was" : " students were") + " told.");
				   });
				   tab.refresh();
			   }).show();

	}

	/** One audition: its participants and their scores, and its rubric. The page's context is the audition's ID. */
	public static Page audition () {

		var auditions = auditionsRegistry();
		var scores = scoresRegistry();
		var students = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class);

		return build(tabsTitled(id -> id == null ? "Audition" : auditions.label(id))
			   .back(load(AUDITIONS_VIEW))
			   .aside("Judges\u2026", ButtonStyle.NAVIGATION, null, id -> FormDialogs.editJudges(id))
			   .tab("Scores", parent -> new ListTab(parent, id -> id == null ? new String[0] : scores.forAudition(id).toArray(String[]::new),
					  row -> students.getDisplay(scores.getFieldValue(row, DataConstants.STUDENT)) + " \u00B7 " + (scores.isComplete(row)
							 ? trim(scores.total(row)) + " / " + auditions.maxTotal(scores.getFieldValue(row, DataConstants.AUDITION)) : "not scored yet"),
					  ( row, tab ) -> FormDialogs.enterScores(row, tab::refresh),
					  List.of(new RowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ( row, tab ) -> AppError.attempt(() -> scores.removeParticipant(row)))),
					  "Add Students\u2026", tab -> addParticipants(tab)))
			   .tab("Rubric", parent -> new ListTab(parent,
					  id -> id == null ? new String[0] : auditions.rubric(id).stream().map(c -> id + "|" + c.name()).toArray(String[]::new),
					  key -> {
						  var c = category(key);
						  return c.name() + " — out of " + c.max() + " · " + c.bands().size() + (c.bands().size() == 1 ? " band" : " bands");
					  },
					  ( key, tab ) -> Main.Router.go(load(CATEGORY_VIEW, key)),
					  List.of(new RowAction("Edit…", ButtonStyle.NAVIGATION, null, ( key, tab ) -> FormDialogs.editCategory(tab.ctx(), category(key).name(), tab::refresh)),
							 new RowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ( key, tab ) -> AppError.attempt(() -> auditions.removeCategory(tab.ctx(), category(key).name())))),
					  "Add Category…", tab -> FormDialogs.editCategory(tab.ctx(), null, tab::refresh))));

	}

	/** The category a key "auditionID|category name" points at. */
	private static Entities.TopLevelEntities.AuditionsRegistry.Category category ( String key ) {

		String id = key.substring(0, key.indexOf('|')), name = key.substring(key.indexOf('|') + 1);
		return auditionsRegistry().rubric(id).stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();

	}

	/** The audition ID and band index inside keys "auditionID|category" and "auditionID|category|index". */
	private static String auditionOf ( String key ) { return key.substring(0, key.indexOf('|')); }

	private static int bandIndex ( String bandKey ) { return Integer.parseInt(bandKey.substring(bandKey.lastIndexOf('|') + 1)); }

	/** One rubric category's bands, lowest scores first. The page's context is "auditionID|category name". */
	public static Page category () {

		var auditions = auditionsRegistry();

		return build(tabsTitled(key -> key == null ? "Category" : category(key).name() + ", out of " + category(key).max())
			   .backFor(key -> load(AUDITION_VIEW, key == null ? "" : auditionOf(key)))
			   .tab("Bands", parent -> new ListTab(parent,
					  key -> key == null ? new String[0] : java.util.stream.IntStream.range(0, category(key).bands().size()).mapToObj(i -> key + "|" + i).toArray(String[]::new),
					  band -> {
						  var b = category(band.substring(0, band.lastIndexOf('|'))).bands().get(bandIndex(band));
						  return (b.from() == b.to() ? String.valueOf(b.from()) : b.from() + "-" + b.to()) + ": " + b.text();
					  },
					  ( band, tab ) -> FormDialogs.editBand(auditionOf(tab.ctx()), category(tab.ctx()).name(), bandIndex(band), tab::refresh),
					  List.of(new RowAction("Remove", ButtonStyle.DANGER, Icons.TRASH,
							 ( band, tab ) -> AppError.attempt(() -> auditions.removeBand(auditionOf(tab.ctx()), category(tab.ctx()).name(), bandIndex(band))))),
					  "Add Band…", tab -> FormDialogs.editBand(auditionOf(tab.ctx()), category(tab.ctx()).name(), -1, tab::refresh))));

	}

	/** Picks students to add to the open audition; options read "Name · ID" so two students with one name stay apart. */
	private static void addParticipants ( ListTab tab ) {

		var students = EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class);
		var scores = scoresRegistry();
		String[] options = students.getOrderedIDs().stream().map(id -> students.getDisplay(id) + " \u00B7 " + id).toArray(String[]::new);
		String[] already = scores.forAudition(tab.ctx()).stream().map(row -> scores.<String>getFieldValue(row, DataConstants.STUDENT))
			   .map(id -> students.getDisplay(id) + " \u00B7 " + id).toArray(String[]::new);
		PickerDialogs.pickMany(Main.frame, "Who is auditioning?", options, already, picked -> {
			AppError.attempt(() -> scores.addParticipants(tab.ctx(), java.util.Arrays.stream(picked).map(p -> p.substring(p.lastIndexOf(" \u00B7 ") + 3)).toList()));
			tab.refresh();
		}, "No students yet");

	}

	static String trim ( double value ) { return value == Math.rint(value) ? String.valueOf((long) value) : String.format("%.1f", value); }

	// ---- printing ----

	/**
	 * Prints one report (the page's context is its key). Columns: tick to include, Up / Down to reorder. Options:
	 * preset, language, sort, order, grouping and filters. Every change saves to the admin's open preset.
	 */
	public static Page print () {

		return build(tabsTitled(key -> key == null ? "Print" : "Print: " + Printing.report(key).english)
			   .back(load(REPORTS_VIEW))
			   .aside("Save PDF\u2026", ButtonStyle.SUCCESS, Icons.CHECK, Printing::savePdf)
			   .tab("Columns", parent -> new ListTab(parent,
					  key -> {
						  if ( key == null ) return new String[0];
						  List<String> chosen = Printing.settings(key).columns();
						  return java.util.stream.Stream.concat(chosen.stream(), Printing.report(key).columns.stream().map(c -> c.key()).filter(c -> !chosen.contains(c)))
								 .map(c -> key + "|" + c).toArray(String[]::new);
					  },
					  row -> {
						  String key = auditionOf(row), column = row.substring(row.indexOf('|') + 1);
						  boolean on = Printing.settings(key).columns().contains(column);
						  return (on ? "\u2713 " : "\u2003 ") + Printing.report(key).column(column).english() + (on ? "" : " (not printed)");
					  },
					  ( row, tab ) -> {
						  String column = row.substring(row.indexOf('|') + 1);
						  Printing.change(tab.ctx(), s -> Printing.withColumns(s, Printing.toggled(s.columns(), column)));
						  tab.refresh();
					  },
					  List.of(new RowAction("Up", ButtonStyle.NAVIGATION, Icons.UP, ( row, tab ) ->
								 Printing.change(tab.ctx(), s -> Printing.withColumns(s, Printing.moved(s.columns(), row.substring(row.indexOf('|') + 1), -1)))),
							 new RowAction("Down", ButtonStyle.NAVIGATION, Icons.DOWN, ( row, tab ) ->
								 Printing.change(tab.ctx(), s -> Printing.withColumns(s, Printing.moved(s.columns(), row.substring(row.indexOf('|') + 1), 1))))),
					  null, null))
			   .tab("Options", parent -> new ListTab(parent,
					  key -> {
						  if ( key == null ) return new String[0];
						  List<String> rows = new java.util.ArrayList<>(List.of("preset", "language", "sort", "order", "group"));
						  for ( var f : Printing.report(key).filters ) rows.add("filter:" + f.key());
						  rows.add("count");
						  return rows.stream().map(r -> key + "|" + r).toArray(String[]::new);
					  },
					  row -> optionText(auditionOf(row), row.substring(row.indexOf('|') + 1)),
					  ( row, tab ) -> changeOption(auditionOf(row), row.substring(row.indexOf('|') + 1), tab),
					  List.of(), null, null)));

	}

	private static String optionText ( String key, String option ) {

		var report = Printing.report(key);
		var s = Printing.settings(key);
		return switch ( option ) {
			case "preset" -> "Preset: " + Printing.preset(key);
			case "language" -> "Language: " + (s.spanish() ? "Spanish" : "English");
			case "sort" -> "Sort by: " + (s.sort() == null || report.column(s.sort()) == null ? "(as listed)" : report.column(s.sort()).english());
			case "order" -> "Order: " + (s.descending() ? "Z to A / highest first" : "A to Z / lowest first");
			case "group" -> "Group by: " + (s.group() == null || report.column(s.group()) == null ? "(none)" : report.column(s.group()).english());
			case "count" -> "Rows to print: " + report.table(s).count();
			default -> {
				String filter = option.substring("filter:".length());
				var f = report.filters.stream().filter(x -> x.key().equals(filter)).findFirst().orElseThrow();
				String value = s.filters().get(filter);
				yield f.english() + ": " + (value == null || value.isBlank() ? (f.typed() ? "(default)" : "any") : value.contains(" \u00B7 ") ? value.substring(0, value.lastIndexOf(" \u00B7 ")) : value);
			}
		};

	}

	/** Each option opens a short choice (or a one-field form for dates); the change saves to the open preset. */
	private static void changeOption ( String key, String option, ListTab tab ) {

		var report = Printing.report(key);
		var columns = report.columns.stream().map(c -> c.key()).toList();
		java.util.function.BiConsumer<String[], java.util.function.Consumer<String>> choose = ( options, done ) ->
			   Core.ComposedObjects.ChoiceDialog.single(Main.frame, optionText(key, option).split(":")[0], options, o -> o, picked -> {
				   done.accept(picked);
				   javax.swing.SwingUtilities.invokeLater(tab::refresh);
				   return true;
			   }).show();

		switch ( option ) {
			case "preset" -> {
				List<String> names = EntityMapper.get(Entities.TopLevelEntities.ReportPresetsRegistry.class).names(Session.adminID(), key);
				List<String> options = new java.util.ArrayList<>(names);
				options.add("New preset\u2026");
				if ( !Entities.TopLevelEntities.ReportPresetsRegistry.DEFAULT_PRESET.equals(Printing.preset(key))) options.add("Delete this preset");
				choose.accept(options.toArray(String[]::new), picked -> {
					if ( picked.equals("New preset\u2026") ) javax.swing.SwingUtilities.invokeLater(() -> FormDialogs.newPreset(key, tab::refresh));
					else if ( picked.equals("Delete this preset") ) {
						AppError.attempt(() -> EntityMapper.get(Entities.TopLevelEntities.ReportPresetsRegistry.class).delete(Session.adminID(), key, Printing.preset(key)));
						Printing.usePreset(key, Entities.TopLevelEntities.ReportPresetsRegistry.DEFAULT_PRESET);
					} else Printing.usePreset(key, picked);
				});
			}
			case "language" -> choose.accept(new String[]{ "English", "Spanish" }, picked -> Printing.change(key, s ->
				   s.with(s.columns(), s.filters(), s.sort(), s.descending(), s.group(), "Spanish".equals(picked))));
			case "sort", "group" -> {
				List<String> options = new java.util.ArrayList<>(List.of(option.equals("sort") ? "(as listed)" : "(none)"));
				options.addAll(report.columns.stream().map(c -> c.english()).toList());
				choose.accept(options.toArray(String[]::new), picked -> {
					String column = columns.stream().filter(c -> report.column(c).english().equals(picked)).findFirst().orElse(null);
					Printing.change(key, s -> option.equals("sort") ? s.with(s.columns(), s.filters(), column, s.descending(), s.group(), s.spanish())
						   : s.with(s.columns(), s.filters(), s.sort(), s.descending(), column, s.spanish()));
				});
			}
			case "order" -> {
				Printing.change(key, s -> s.with(s.columns(), s.filters(), s.sort(), !s.descending(), s.group(), s.spanish()));
				tab.refresh();
			}
			case "count" -> tab.refresh();
			default -> {
				String filter = option.substring("filter:".length());
				var f = report.filters.stream().filter(x -> x.key().equals(filter)).findFirst().orElseThrow();
				if ( f.typed() ) FormDialogs.reportDate(f.english(), Printing.settings(key).filters().get(filter),
					   value -> Printing.change(key, s -> Printing.withFilter(s, filter, value)), tab::refresh);
				else {
					List<String> options = new java.util.ArrayList<>(List.of("Any"));
					options.addAll(f.options().get());
					choose.accept(options.toArray(String[]::new), picked -> Printing.change(key, s -> Printing.withFilter(s, filter, "Any".equals(picked) ? null : picked)));
				}
			}
		}

	}

}
