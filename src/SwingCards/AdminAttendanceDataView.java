package SwingCards;

import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;
import Core.ComposedObjects.Graph;
import Core.ComposedObjects.Screen;
import Core.ComposedObjects.StatsPanel;
import Core.Swing.Button;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.DataPoint;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import control.Main;
import control.ViewConstants;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

import static Core.Utilities.DataConstants.Months;

/** A student's attendance hours by year, month or week, with total hours and compliance for the range. */
public class AdminAttendanceDataView extends Screen {
	
	private final Label rangeTitle;
	private final Graph graph;
	private final StatsPanel stats;
	private String ID;
	private LocalDate currentDay = Core.Utilities.Chronos.today();
	private ChronoUnit scope = ChronoUnit.MONTHS;
	
	public AdminAttendanceDataView () {
		
		super(null, "");
		setBackButton(() -> Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		setRightButton("Print\u2026", ButtonStyle.NAVIGATION, () -> control.Printing.printFor("history", "student",
			   EntityMapper.get(StudentsRegistryEntity.class).getDisplay(ID) + " \u00B7 " + ID));
		
		View body = createBody(new int[]{ 770, 300 }, new int[]{ 1 });
		body.setPadding(0, 1);
		
		View left = new View(body, new int[]{ 1, 1, 1, 1, 1 }, new int[]{ 2, 1, 9 });
		left.setPadding(0, 1);
		rangeTitle = new Label(left, "", TextRole.HEADING);
		graph = new Graph(left);
		stats = new StatsPanel(body, "Hours", "Compliance Score");
		
		Button back = new Button(left, "", ButtonStyle.MENU);
		back.setIconOnly(Icons.BACK, "Previous range");
		back.onClick(() -> show(currentDay.minus(1, scope), scope));
		Button year = new Button(left, "Year", ButtonStyle.MENU);
		year.onClick(() -> show(currentDay, ChronoUnit.YEARS));
		Button month = new Button(left, "Month", ButtonStyle.MENU);
		month.onClick(() -> show(currentDay, ChronoUnit.MONTHS));
		Button week = new Button(left, "Week", ButtonStyle.MENU);
		week.onClick(() -> show(currentDay, ChronoUnit.WEEKS));
		Button forward = new Button(left, "", ButtonStyle.MENU);
		forward.setIconOnly(Icons.NEXT, "Next range");
		forward.onClick(() -> show(currentDay.plus(1, scope), scope));
		
		try {
			
			left.add(rangeTitle, 1, 1, 5, 1);
			left.add(back, 1, 2);
			left.add(year, 2, 2);
			left.add(month, 3, 2);
			left.add(week, 4, 2);
			left.add(forward, 5, 2);
			left.add(graph, 1, 3, 5, 1);
			body.add(left, 1, 1);
			body.add(stats, 2, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String ID ) {
		
		this.ID = ID;
		setTitle(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(ID));
		show(Core.Utilities.Chronos.today(), ChronoUnit.MONTHS);
		
	}
	
	/** Shows the year, month or week containing the date; clicking a month or week point zooms into it. */
	public void show ( LocalDate date, ChronoUnit newScope ) {
		
		currentDay = date;
		scope = newScope;
		LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		
		rangeTitle.setText(switch ( scope ) {
			case YEARS -> "Year of " + date.getYear();
			case MONTHS -> Months[date.getMonthValue() - 1] + " " + date.getYear();
			default -> monday + " - " + date.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
		});
		
		try {
			
			String day = date.atStartOfDay().toString();
			DataPoint[] data = switch ( scope ) {
				case YEARS -> AttendanceRegistry.getYearData(day, ID);
				case MONTHS -> AttendanceRegistry.getMonthData(day, ID);
				default -> AttendanceRegistry.getWeekData(day, ID);
			};
			graph.setData(data, scope == ChronoUnit.YEARS ? 40 : scope == ChronoUnit.MONTHS ? 10 : 3);
			
			LocalDate firstOfYear = date.with(TemporalAdjusters.firstDayOfYear());
			LocalDate firstOfMonth = date.with(TemporalAdjusters.firstDayOfMonth());
			graph.onPointClick(switch ( scope ) {
				case YEARS -> i -> show(firstOfYear.plusMonths(i), ChronoUnit.MONTHS);
				case MONTHS -> i -> show(firstOfMonth.plusWeeks(i), ChronoUnit.WEEKS);
				default -> null;
			});
			
			double hours = 0;
			for ( DataPoint point : data ) hours += point.value();
			double compliance = switch ( scope ) {
				case YEARS -> AttendanceRegistry.getYearComplianceScore(day, ID);
				case MONTHS -> AttendanceRegistry.getMonthComplianceScore(day, ID);
				default -> AttendanceRegistry.getWeekComplianceScore(day, ID);
			};
			stats.setValue(0, Integer.toString((int) Math.round(hours)));
			stats.setValue(1, Double.toString(compliance));
			
		} catch ( Exception e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public Graph getGraph () {
		
		return graph;
		
	}
	
	public StatsPanel getStats () {
		
		return stats;
		
	}
	
}
