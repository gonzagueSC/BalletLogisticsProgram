package control;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;
import javax.swing.Timer;

import Core.Utilities.AppError;
import SwingCards.*;

import static control.ViewConstants.*;

public class ViewFactory {

	private static final int LOADING_TIME_MS = 100;

	/** How to build a screen, and how to refresh it; needs = parameters the refresh requires (fewer given: no refresh). */
	private record Entry<T>( Supplier<T> create, BiConsumer<T, String[]> refresh, int needs ) { }

	private static <T> Map.Entry<String, Entry<?>> screen ( String name, Supplier<T> create ) {

		return Map.entry(name, new Entry<>(create, null, 0));

	}

	private static <T> Map.Entry<String, Entry<?>> screen ( String name, Supplier<T> create, int needs,
	                                                         BiConsumer<T, String[]> refresh ) {

		return Map.entry(name, new Entry<>(create, refresh, needs));

	}

	// Every screen the router can show: add a screen here and it can be reached by name.
	private static final Map<String, Entry<?>> SCREENS = Map.ofEntries(
		   screen(MAIN_MENU, MenuScreens::mainMenu),
		   screen(ADMIN_CREATION_VIEW, FormScreens::newAdmin, 0, FormScreens.Page::refresh),
		   screen(ADMIN_VIEW, MenuScreens::adminMenu),
		   screen(SYSTEM_SETTINGS_VIEW, MenuScreens::settingsMenu),
		   screen(ATTENDANCE_VIEW, FormScreens::studentLogIn, 0, FormScreens.Page::refresh),
		   screen(LOGIN_VIEW, FormScreens::logIn, 0, FormScreens.Page::refresh),
		   screen(STUDENT_CREATION_VIEW, FormScreens::newStudent, 0, FormScreens.Page::refresh),
		   screen(SCHEDULES_VIEW, TabScreens::schedules, 0, TabScreens.Page::refresh),
		   screen(LEVEL_MANAGER_VIEW, ManagerScreens::levels, 0, ( v, p ) -> v.refresh()),
		   screen(STUDIO_MANAGER_VIEW, ManagerScreens::studios, 0, ( v, p ) -> v.refresh()),
		   screen(ADMIN_MANAGER_VIEW, ManagerScreens::admins, 0, ( v, p ) -> v.refresh()),
		   screen(TEACHER_MANAGER_VIEW, ManagerScreens::teachers, 0, ( v, p ) -> v.refresh()),
		   screen(COSTUMES_VIEW, ManagerScreens::costumes, 0, ( v, p ) -> v.refresh()),
		   screen(RESERVATIONS_VIEW, MenuScreens::reservations, 1, MenuScreens.Page::refresh),
		   screen(BOOKINGS_VIEW, TabScreens::bookings, 0, TabScreens.Page::refresh),
		   screen(TUITION_VIEW, MenuScreens::tuition, 1, MenuScreens.Page::refresh),
		   screen(STUDENT_SCHEDULE_VIEW, TabScreens::studentSchedule, 1, TabScreens.Page::refresh),
		   screen(AUDITIONS_VIEW, TabScreens::auditions, 0, TabScreens.Page::refresh),
		   screen(AUDITION_VIEW, TabScreens::audition, 1, TabScreens.Page::refresh),
		   screen(CATEGORY_VIEW, TabScreens::category, 1, TabScreens.Page::refresh),
		   screen(COMPANY_RANKS_VIEW, ManagerScreens::companyRanks, 0, ( v, p ) -> v.refresh()),
		   screen(PAST_AUDITIONS_VIEW, MenuScreens::pastAuditions, 1, MenuScreens.Page::refresh),
		   screen(REPORTS_VIEW, MenuScreens::reports),
		   screen(PRINT_VIEW, TabScreens::print, 1, TabScreens.Page::refresh),
		   screen(INBOX_VIEW, MenuScreens::inbox, 1, MenuScreens.Page::refresh),
		   screen(ADMIN_ROLES_VIEW, ManagerScreens::adminRoles, 0, ( v, p ) -> v.refresh()),
		   screen(PIECE_TYPES_VIEW, ManagerScreens::pieceTypes, 0, ( v, p ) -> v.refresh()),
		   screen(SHOW_DIRECTORY_VIEW, TabScreens::productions, 0, TabScreens.Page::refresh),
		   screen(COSTUME_MEASUREMENTS_VIEW, FormScreens::costumeMeasurements, 1, FormScreens.Page::refresh),
		   screen(ENROLLMENT_DETAILS_VIEW, FormScreens::enrollmentDetails, 1, FormScreens.Page::refresh),
		   screen(INDIVIDUAL_STUDENT_VIEW, MenuScreens::student, 1, MenuScreens.Page::refresh),
		   screen(MEDICAL_CONDITIONS_VIEW, FormScreens::medicalConditions, 1, FormScreens.Page::refresh),
		   screen(STUDENT_PROFILE_VIEW, FormScreens::studentProfile, 1, FormScreens.Page::refresh),
		   screen(SHOW_VIEW, TabScreens::production, 1, TabScreens.Page::refresh),
		   screen(STUDENT_VIEW, MenuScreens::welcome, 1, MenuScreens.Page::refresh),
		   screen(TEACHER_VIEW, TeacherPanelView::new, 1, ( v, p ) -> v.Update(p[0])),
		   screen(ADMIN_ATTENDANCE_VIEW, AdminAttendanceDataView::new, 1, ( v, p ) -> v.Update(p[0])),
		   // params: page, then the filters
		   screen(STUDENT_DIRECTORY_VIEW, MenuScreens::studentDirectory, 1, MenuScreens.Page::refresh)
	);

	private final Map<String, Object> built = new ConcurrentHashMap<>();

	public void setUp() {

		Main.Router.setViewToPanel(LOADING_SCREEN, loadingScreen());

	}

	/** Builds the screen once, refreshes it if asked (and given enough parameters), then shows it. */
	@SuppressWarnings("unchecked")
	public void load ( String name, boolean refresh, String... params ) {

		Entry<Object> entry = (Entry<Object>) SCREENS.get(name);

		if ( entry == null ) throw new IllegalArgumentException("Unexpected value: " + name);

		Timer loadingTimer = new Timer(LOADING_TIME_MS, e -> Main.Router.showLoadingScreen());
		loadingTimer.setRepeats(false);
		loadingTimer.start();

		new Thread(() -> {

			try {

				boolean isNew = !built.containsKey(name);
				Object view = built.computeIfAbsent(name, n -> entry.create().get());
				boolean refreshed = refresh && entry.refresh() != null && params.length >= entry.needs();

				if ( refreshed ) entry.refresh().accept(view, params);

				if ( isNew || refresh ) Main.Router.setViewToPanel(name, view);

				SwingUtilities.invokeLater(() -> {

					loadingTimer.stop();
					Main.Router.displayView(name);

				});

			} catch ( RuntimeException e ) {

				loadingTimer.stop();
				AppError.report(e);

			}

		}).start();

	}

	/** "Loading…" in the middle of the window, shown while a slow screen is built. */
	public static Core.Swing.View loadingScreen () {

		Core.Swing.View view = new Core.Swing.View(null, new int[]{ 1 }, new int[]{ 1, 1, 1 });
		view.setFill(Core.Utilities.Theme::background);
		try {
			view.add(new Core.Swing.Label(view, "Loading\u2026", Core.Utilities.Theme.TextRole.TITLE), 1, 2);
		} catch ( Core.Utilities.AppWarning e ) {
			AppError.log(e);
		}
		return view;

	}

}
