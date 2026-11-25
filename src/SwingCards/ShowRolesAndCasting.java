package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;

public class ShowRolesAndCasting extends View {
	
	private final ShowRolesAndCastingLeft leftPanel;
	
	private final ShowRolesAndCastingRight rightPanel;
	
	public ShowRolesAndCasting ( UIComponent<?> parent, String name ) {
		
		super(parent, new int[]{ 1, 1 }, new int[]{ 1 });
		
		this.setPadding(0, 2);
		
		leftPanel = new ShowRolesAndCastingLeft(this, this::Update);
		rightPanel = new ShowRolesAndCastingRight(this);
		
		try {
			
			this.add(leftPanel, 1, 1);
			this.add(rightPanel, 2, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		leftPanel.Update(name, "N/A");
		
	}
	
	public void Update ( String showName, String roleName ) {
		
		leftPanel.Update(showName, roleName);
		rightPanel.Update(showName, roleName);
		
	}
	
}
