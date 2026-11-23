package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;

public class ShowPerformances extends View {
	
	private final String showName;
	
	private final ShowPerformancesLeft leftPanel;
	
	private final ShowPerformancesRight rightPanel;
	
	public ShowPerformances ( UIComponent<?> parent, String name ) {
		
		super(parent, new int[]{ 1, 1 }, new int[]{ 1 });
		
		this.setPadding(0, 2);
		
		showName = name;
		
		leftPanel = new ShowPerformancesLeft(this);
		rightPanel = new ShowPerformancesRight(this);
		
		try {
			
			this.add(leftPanel, 1, 1);
			this.add(rightPanel, 2, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		leftPanel.Update(name);
		
	}
	
	public void Update ( String performanceName ) {
		
		leftPanel.Update(showName, performanceName);
		rightPanel.Update(showName, performanceName);
		
	}
	
}
