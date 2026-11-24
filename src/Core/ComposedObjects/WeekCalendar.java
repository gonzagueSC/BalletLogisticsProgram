package Core.ComposedObjects;

import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.TextField;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static Core.Utilities.DataConstants.Months;

/**
 * A Monday–Sunday row of day cells, in one of three modes:
 * PICK_WEEKDAYS (toggle weekday names, no dates), BROWSE_WEEK (move between weeks and see each day's events),
 * PICK_DATE (browse, and click one date to select it).
 */
public class WeekCalendar extends View {

	public enum Mode { PICK_WEEKDAYS, BROWSE_WEEK, PICK_DATE }

	public static final String[] DAYS = { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun" };

	private static final int EVENT_ROWS = 6;
	private static final DateTimeFormatter JUMP_FORMAT = DateTimeFormatter.ofPattern("MM/dd/yyyy");

	private final Mode mode;
	private final Label title;
	private final View[] cells = new View[7];
	private final Set<String> selectedDays = new LinkedHashSet<>();
	private LocalDate monday = mondayOf(LocalDate.now());
	private LocalDate selectedDate;
	private Function<LocalDate, List<String>> events = date -> List.of();
	private boolean wheelReady = true;

	public WeekCalendar ( UIComponent<?> parent, Mode mode ) {

		super(parent, new int[]{ 1, 1, 1, 1, 1, 1, 1 }, mode == Mode.PICK_WEEKDAYS ? new int[]{ 3, 9 } : new int[]{ 2, 1, 6 });
		this.mode = mode;
		setPadding(1, 1.5);

		title = new Label(this, "Week Calendar", TextRole.TITLE);
		int cellRow = mode == Mode.PICK_WEEKDAYS ? 2 : 3;

		try {

			add(title, 1, 1, 7, 1);
			if ( mode != Mode.PICK_WEEKDAYS ) addNavigation();

			for ( int i = 0; i < 7; i++ ) {

				int day = i;
				int[] rows = new int[EVENT_ROWS + 1];
				java.util.Arrays.fill(rows, 1);
				cells[i] = new View(this, new int[]{ 1 }, rows);
				cells[i].setPadding(4, 0);
				cells[i].setCornerRadius(24);
				cells[i].setFill(() -> isSelected(day) ? Theme.primary() : Theme.cardBackground());
				if ( mode != Mode.BROWSE_WEEK ) {
					cells[i].getComponent().setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
					cells[i].getComponent().addMouseListener(new MouseAdapter() {
						@Override
						public void mouseClicked ( MouseEvent e ) { onDayClicked(day); }
					});
				}
				add(cells[i], i + 1, cellRow);

			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		refresh();

	}

	private void addNavigation () throws AppWarning {

		Button back = new Button(this, "", ButtonStyle.NAVIGATION);
		back.setIconOnly(Icons.BACK, "Previous week");
		back.onClick(() -> showWeek(monday.minusWeeks(1)));

		Button forward = new Button(this, "", ButtonStyle.NAVIGATION);
		forward.setIconOnly(Icons.NEXT, "Next week");
		forward.onClick(() -> showWeek(monday.plusWeeks(1)));

		TextField jumpField = new TextField(this);
		jumpField.setPlaceholder("MM/dd/yyyy");
		Button jump = new Button(this, "Jump To Date", ButtonStyle.MENU);
		jump.onClick(() -> jumpTo(jumpField.getText()));
		jumpField.onEnter(() -> jumpTo(jumpField.getText()));

		add(back, 1, 2);
		add(jumpField, 3, 2, 2, 1);
		add(jump, 5, 2);
		add(forward, 7, 2);

		// one week per scroll gesture: the timer re-arms once the wheel has been quiet for 20 ms
		Timer quiet = new Timer(20, e -> wheelReady = true);
		quiet.setRepeats(false);
		getComponent().addMouseWheelListener(e -> {
			quiet.restart();
			if ( !wheelReady || e.getUnitsToScroll() == 0 ) return;
			if ( e.isShiftDown() || e.getScrollType() == MouseWheelEvent.WHEEL_UNIT_SCROLL ) {
				wheelReady = false;
				showWeek(monday.plusWeeks(e.getUnitsToScroll() < 0 ? -1 : 1));
			}
		});

	}

	private void jumpTo ( String text ) {

		if ( text == null || text.isBlank() ) {
			Prompt.error(this, "Enter a date.");
			return;
		}
		try {
			showWeek(LocalDate.parse(text.strip(), JUMP_FORMAT));
		} catch ( Exception e ) {
			Prompt.error(this, "Enter the date as MM/DD/YYYY.");
		}

	}

	/** Supplies each date's events as "name, ..., start time" strings; shown in BROWSE_WEEK and PICK_DATE. */
	public void setEvents ( Function<LocalDate, List<String>> events ) {

		this.events = events;
		refresh();

	}

	public void showWeek ( LocalDate date ) {

		monday = mondayOf(date);
		refresh();

	}

	public LocalDate getMonday () {

		return monday;

	}

	/** PICK_WEEKDAYS: turns a weekday ("Mon".."Sun") on or off. */
	public void toggleDay ( String day ) {

		if ( !selectedDays.remove(day) ) selectedDays.add(day);
		refresh();

	}

	/** PICK_WEEKDAYS: the selected weekday names, in the order they were picked. */
	public String[] getSelectedDays () {

		return selectedDays.toArray(new String[0]);

	}

	/** PICK_DATE: selects a date and shows its week. */
	public void selectDate ( LocalDate date ) {

		selectedDate = date;
		showWeek(date);

	}

	/** PICK_DATE: the selected date as yyyy-MM-dd, or "" when none is picked. */
	public String getSelectedDate () {

		return selectedDate == null ? "" : selectedDate.toString();

	}

	private void onDayClicked ( int day ) {

		if ( mode == Mode.PICK_WEEKDAYS ) toggleDay(DAYS[day]);
		else if ( mode == Mode.PICK_DATE ) selectDate(monday.plusDays(day));

	}

	private boolean isSelected ( int day ) {

		return mode == Mode.PICK_WEEKDAYS ? selectedDays.contains(DAYS[day])
			   : mode == Mode.PICK_DATE && monday.plusDays(day).equals(selectedDate);

	}

	public void refresh () {

		if ( mode != Mode.PICK_WEEKDAYS ) {
			title.setText("Week of " + Months[monday.getMonthValue() - 1] + " " + monday.getDayOfMonth() + ", " + monday.getYear());
		}

		for ( int i = 0; i < 7; i++ ) {

			int day = i;
			View cell = cells[i];
			cell.clear();
			LocalDate date = monday.plusDays(i);
			List<String> dayEvents = mode == Mode.PICK_WEEKDAYS ? List.of() : events.apply(date);

			try {

				cell.add(cellLabel(cell, mode == Mode.PICK_WEEKDAYS ? DAYS[i] : DAYS[i] + ": " + date.getDayOfMonth(), TextRole.LABEL, day), 1, 1);

				for ( int e = 0; e < dayEvents.size() && e < EVENT_ROWS; e++ ) {

					String text = (e == EVENT_ROWS - 1 && dayEvents.size() > EVENT_ROWS)
						   ? "And " + (dayEvents.size() - e) + " others..."
						   : eventText(dayEvents.get(e));
					cell.add(cellLabel(cell, text, TextRole.BODY, day), 1, e + 2);

				}

			} catch ( AppWarning ex ) {

				AppError.log(ex);

			}

			cell.refreshLayout();

		}

		getComponent().repaint();

	}

	private Label cellLabel ( View cell, String text, TextRole role, int day ) {

		Label label = new Label(cell, text, role);
		label.setAlignment(SwingConstants.LEFT);
		label.setColor(() -> Theme.readableOn(isSelected(day) ? Theme.primary() : Theme.cardBackground()));
		return label;

	}

	/** "Ballet 1, Mon Wed, 5:00 PM, ..." shows as "Ballet 1: 5:00 PM", like the old week view. */
	static String eventText ( String event ) {

		String[] parts = event.split(", ");
		return parts.length > 2 ? parts[0] + ": " + parts[2] : parts[0];

	}

	private static LocalDate mondayOf ( LocalDate date ) {

		return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

	}

}
