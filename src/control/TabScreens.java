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
		private Runnable aside;

		private Spec ( Function<String, String> title ) { this.title = title; }

		public Spec back ( Payload back ) { this.back = back; return this; }

		/** A back button that depends on the page's context (back to this student's screen). */
		public Spec backFor ( Function<String, Payload> back ) { this.backFor = back; return this; }

		public Spec tab ( String name, Function<UIComponent<?>, Tab> create ) { tabs.add(new TabDef(name, create)); return this; }

		/** A button beside the tab bar (like Add New Production). */
		public Spec aside ( String text, ButtonStyle style, Icons icon, Runnable action ) {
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
					aside.onClick(spec.aside);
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

		private ListTab ( UIComponent<?> parent, Supplier<String[]> rows, Function<String, String> display, java.util.function.BiConsumer<String, ListTab> onClick,
		                  List<RowAction> actions, String addText, Consumer<ListTab> add ) {

			super(parent, new int[]{ 3, 1 }, new int[]{ 6, 1 });
			setPadding(0, 2);
			list = new ActionList(this, rows);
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
		public void refresh ( String ctx ) { refresh(); }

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
					  () -> schedules.getActiveClassIDs().toArray(String[]::new),
					  id -> schedules.getMapForID(id).get(DataConstants.NAME) + ": " + schedules.getMapForID(id).get(DataConstants.DAYS_OF_THE_WEEK),
					  ( id, tab ) -> ScheduleDialogs.editClass(id, tab::refresh),
					  List.of(new RowAction("Pause…", ButtonStyle.NEUTRAL, null, ( id, tab ) -> FormDialogs.pauseClass(id, tab::refresh)),
							 new RowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ( id, tab ) -> AppError.attempt(() -> schedules.endClass(id, java.time.LocalDate.now())))),
					  "Add Classes…", tab -> ScheduleDialogs.newClass(tab::refresh)))
			   .tab("Rehearsals", parent -> new ListTab(parent,
					  () -> {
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
			   .aside("Add New Production\u2026", ButtonStyle.ADD, Icons.PLUS, FormDialogs::newProduction)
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
			   .tab("Pending", parent -> new ListTab(parent, () -> bookings.withStatus(DataConstants.PENDING).toArray(String[]::new), row, details,
					  List.of(new RowAction("Approve", ButtonStyle.SUCCESS, Icons.CHECK, ( id, tab ) -> approve(bookings, id, tab)),
							 new RowAction("Deny\u2026", ButtonStyle.NEUTRAL, null, ( id, tab ) -> FormDialogs.denyBooking(id, tab::refresh))),
					  null, null))
			   .tab("Approved", parent -> new ListTab(parent,
					  () -> bookings.withStatus(DataConstants.APPROVED).stream().filter(id -> !bookings.date(id).isBefore(java.time.LocalDate.now())).toArray(String[]::new),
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

}
