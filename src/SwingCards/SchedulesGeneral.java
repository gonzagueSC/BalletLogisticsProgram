package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.LegacyComponent;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import systemSwing.MovableCalendarPanel;

public class SchedulesGeneral extends View {
	
	public SchedulesGeneral ( UIComponent<?> parent ) {
		
		super(parent, new int[]{ 1 }, new int[]{ 1 });
		
		try {
			
			this.add(new LegacyComponent<>(this, new MovableCalendarPanel(1060, 450)), 1, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
}
