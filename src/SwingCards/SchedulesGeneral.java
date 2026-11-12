package SwingCards;

import Core.Swing.LegacyComponent;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import systemSwing.MovableCalendarPanel;

public class SchedulesGeneral extends View {
	
	public SchedulesGeneral ( UIComponent<?> parent ) {
		
		super(parent, new int[]{ 1 }, new int[]{ 1 });
		
		try {
			
			this.add(new LegacyComponent<>(this, new MovableCalendarPanel(1190, 520)), 1, 1);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
}
