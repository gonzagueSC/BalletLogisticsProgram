package SwingCards;

import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;

public final class ScheduleLayout {
	
	public static final int WIDTH = 1000;
	public static final int HEIGHT = 700;
	
	public static final int TITLE_ROW = 1;
	public static final int CALENDAR_ROW = 2;
	public static final int BUTTON_ROW = 9;
	
	private ScheduleLayout () { }
	
	public static View create () {
		
		View content = new View(null, new int[]{ 1, 10, 10, 1 }, new int[]{ 2, 7, 1, 2, 1, 2, 1, 2, 2 });
		
		content.setPadding(2, 1.5);
		
		return content;
		
	}
	
	public static void place ( View content, String label, UIComponent<?> input, int column, int pair )
		   throws AppWarning {
		
		Label fieldLabel = new Label(content, label, TextRole.LABEL);
		fieldLabel.setAlignment(SwingConstants.LEFT);
		
		int labelRow = 3 + (pair - 1) * 2;
		
		content.add(fieldLabel, column + 1, labelRow);
		content.add(input, column + 1, labelRow + 1);
		
	}
	
	public static String[] splitTimes ( String text ) {
		
		String[] times = text.strip().split("-");
		
		if ( times.length != 2 ) return null;
		
		return new String[]{ times[0].strip(), times[1].strip() };
		
	}
	
}
