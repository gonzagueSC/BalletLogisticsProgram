package SwingCards;

import Core.ComposedObjects.Screen;
import Core.ComposedObjects.TabBar;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;

public class SchedulesMainView extends Screen {
	
	private static final int CLASSES = 1;
	private static final int REHEARSALS = 2;
	private static final int GENERAL = 3;
	
	private final View body;
	
	private final TabBar tabs;
	
	private SchedulesClasses classesPanel;
	private SchedulesRehearsals rehearsalsPanel;
	private SchedulesGeneral generalPanel;
	
	private int currentTab = CLASSES;
	
	public SchedulesMainView () {
		
		super(null, "Schedule Center");
		
		setLeftButton("Back", ButtonStyle.NAVIGATION, () -> Main.Router.showView(ViewConstants.ADMIN_VIEW));
		
		body = createBody(new int[]{ 3, 2 }, new int[]{ 1, 6 });
		body.setPadding(0, 2);
		
		tabs = new TabBar(body, new String[]{ "Classes", "Rehearsals", "General" }, index -> Update(index + 1));
		
		try {
			
			body.add(tabs, 1, 1);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	public void Update ( int tab ) {
		
		currentTab = tab;
		
		Update();
		
	}
	
	public void Update () {
		
		tabs.setSelected(currentTab - 1);
		
		View panel = switch ( currentTab ) {
			
			case REHEARSALS -> {
				
				if ( rehearsalsPanel == null ) rehearsalsPanel = new SchedulesRehearsals(body);
				
				rehearsalsPanel.Update();
				
				yield rehearsalsPanel;
				
			}
			
			case GENERAL -> {
				
				if ( generalPanel == null ) generalPanel = new SchedulesGeneral(body);
				
				yield generalPanel;
				
			}
			
			default -> {
				
				if ( classesPanel == null ) classesPanel = new SchedulesClasses(body);
				
				classesPanel.Update();
				
				yield classesPanel;
				
			}
			
		};
		
		try {
			
			body.add(panel, 1, 2, 2, 1);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
}
