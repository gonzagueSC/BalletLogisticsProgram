package SwingCards;

import Core.ComposedObjects.Screen;
import Core.ComposedObjects.TabBar;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;

public class ShowMainView extends Screen {
	
	private static final int ROLES_AND_CASTING = 1;
	private static final int PERFORMANCES = 2;
	private static final int COSTUMES = 3;
	
	private final View body;
	
	private final TabBar tabs;
	
	private final View costumesPanel;
	
	private ShowRolesAndCasting rolesCastingPanel;
	
	private ShowPerformances showPerformancesPanel;
	
	private String name = "";
	
	private String role = "N/A";
	
	private int currentTab = ROLES_AND_CASTING;
	
	public ShowMainView () {
		
		super(null, "");
		
		setLeftButton("Back", ButtonStyle.NAVIGATION, () -> Main.Router.showView(ViewConstants.SHOW_DIRECTORY_VIEW));
		
		body = createBody(new int[]{ 3, 2 }, new int[]{ 1, 6 });
		body.setPadding(0, 2);
		
		tabs = new TabBar(body, new String[]{ "Roles & Casting", "Performances", "Costumes" },
			   index -> Update(name, index + 1));
		
		costumesPanel = new View(body, new int[]{ 1 }, new int[]{ 1 });
		
		try {
			
			body.add(tabs, 1, 1);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	public void Update ( String name, int tab ) {
		
		currentTab = tab;
		
		Update(name);
		
	}
	
	public void Update ( String name ) {
		
		this.name = name;
		
		setTitle(name);
		
		tabs.setSelected(currentTab - 1);
		
		if ( rolesCastingPanel == null ) rolesCastingPanel = new ShowRolesAndCasting(body, name);
		
		rolesCastingPanel.Update(name, role);
		
		View panel = switch ( currentTab ) {
			
			case PERFORMANCES -> {
				
				if ( showPerformancesPanel == null ) showPerformancesPanel = new ShowPerformances(body, name);
				
				yield showPerformancesPanel;
				
			}
			
			case COSTUMES -> costumesPanel;
			
			default -> rolesCastingPanel;
			
		};
		
		try {
			
			body.add(panel, 1, 2, 2, 1);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	public void setRoles ( String role ) {
		
		this.role = role;
		
	}
	
}
