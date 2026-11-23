package SwingCards;

import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.Screen;
import Core.Swing.Button;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import control.DialogGenerator;
import control.Main;
import swingConstants.ViewConstants;

public class StudentRepertoryView extends Screen {
	
	private static final int COLUMNS = 3;
	private static final int ROWS = 5;
	private static final int PAGE_TOTAL = COLUMNS * ROWS;

	private static final int SORT_FIRST_NAME = 2;
	private static final int SORT_LAST_NAME = 3;
	private static final int SORT_DATE_JOINED = 5;
	private static final int SORT_AGE = 7;
	
	private static final int[] SORT_INDEXES = { SORT_FIRST_NAME, SORT_LAST_NAME, SORT_AGE, SORT_DATE_JOINED };
	private static final String[] SORT_NAMES = { "First Name", "Last Name", "Age", "Date Joined" };
	
	private final View grid;
	
	private final Button filterButton;
	
	private final Button[] sortButtons = new Button[SORT_INDEXES.length];
	
	private final Button previous;
	
	private final Button next;
	
	public StudentRepertoryView () {
		
		super(null, "Student Directory");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.ADMIN_VIEW));
		
		View body = createBody(new int[]{ 1 }, new int[]{ 3, 16, 2 });
		body.setPadding(0, 2);
		
		View toolbar = new View(body, new int[]{ 2, 3, 2, 3, 3, 3, 3 }, new int[]{ 1 });
		toolbar.setPadding(0, 1);
		
		filterButton = new Button(toolbar, "Filter\u2026", ButtonStyle.CONFIRM);
		filterButton.setIcon(Icons.FILTER);
		
		grid = new View(body, ones(COLUMNS), ones(ROWS));
		grid.setPadding(0, 2);
		
		View navigation = new View(body, new int[]{ 1, 6, 1 }, new int[]{ 1 });
		navigation.setPadding(0, 0);
		
		previous = new Button(navigation, "", ButtonStyle.CONFIRM);
		previous.setIconOnly(Icons.BACK, "Previous Page");
		
		next = new Button(navigation, "", ButtonStyle.CONFIRM);
		next.setIconOnly(Icons.NEXT, "Next Page");
		
		try {
			
			toolbar.add(filterButton, 1, 1);
			toolbar.add(new Label(toolbar, "Sort By:", TextRole.BODY), 3, 1);
			
			for ( int i = 0; i < SORT_INDEXES.length; i++ ) {
				
				sortButtons[i] = new Button(toolbar, SORT_NAMES[i], ButtonStyle.CONFIRM);
				
				toolbar.add(sortButtons[i], 4 + i, 1);
				
			}
			
			navigation.add(previous, 1, 1);
			navigation.add(next, 3, 1);
			
			body.add(toolbar, 1, 1);
			body.add(grid, 1, 2);
			body.add(navigation, 1, 3);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( int page, String[] filters ) {
		
		String[] allStudents = EntityMapper.get(StudentsRegistryEntity.class).getRows(filters);
		
		filterButton.onClick(() -> DialogGenerator.createFilterFrame(page, filters));
		
		for ( int i = 0; i < SORT_INDEXES.length; i++ ) {
			
			int sortIndex = SORT_INDEXES[i];
			
			Button sort = sortButtons[i];
			
			if ( filters[sortIndex] == null ) {
				sort.setStyle(ButtonStyle.CONFIRM);
			} else {
				sort.setStyle(ButtonStyle.FEATURED);
			}
			
			sort.onClick(() -> toggleSort(page, filters, sortIndex));
			
		}
		
		if ( page * PAGE_TOTAL > allStudents.length ) Main.Router.showStudentDirectoryView(page - 1, filters);
		
		next.setVisible(allStudents.length > PAGE_TOTAL * (page + 1));
		next.onClick(() -> Main.Router.showStudentDirectoryView(page + 1, filters));
		
		previous.setVisible(page != 0);
		previous.onClick(() -> Main.Router.showStudentDirectoryView(page - 1, filters));
		
		grid.clear();
		
		try {
			
			for ( int i = PAGE_TOTAL * page; i < PAGE_TOTAL * (page + 1) && i < allStudents.length; i++ ) {
				
				String student = allStudents[i];
				
				Button studentButton = new Button(grid, FieldRules.fullName(student), ButtonStyle.MENU);
				studentButton.onClick(() -> Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW,
					   student));
				
				int slot = i - PAGE_TOTAL * page;
				
				grid.add(studentButton, slot % COLUMNS + 1, slot / COLUMNS + 1);
				
			}
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	private static int[] ones ( int length ) {
		
		int[] weights = new int[length];
		
		java.util.Arrays.fill(weights, 1);
		
		return weights;
		
	}
	
	private static void toggleSort ( int page, String[] filters, int sortIndex ) {
		
		for ( int other : SORT_INDEXES ) {
			
			if ( other != sortIndex ) filters[other] = null;
			
		}
		
		filters[sortIndex] = ((filters[sortIndex] == null) || !filters[sortIndex].equals("Yes")) ? "Yes" : null;
		
		Main.Router.showStudentDirectoryView(page, filters);
		
	}
	
}
