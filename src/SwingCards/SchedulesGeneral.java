package SwingCards;

import Core.ComposedObjects.WeekCalendar;
import Core.Utilities.AppError;

import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;

public class SchedulesGeneral extends View {
	
	public SchedulesGeneral ( UIComponent<?> parent ) {
		
		super(parent, new int[]{ 1 }, new int[]{ 1 });
		
		try {
			
			WeekCalendar calendar = new WeekCalendar(this, WeekCalendar.Mode.BROWSE_WEEK);
			calendar.setEvents(ScheduleLayout::eventsOn);
			this.add(calendar, 1, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
}
