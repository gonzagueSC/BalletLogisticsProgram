package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.ActionList;
import Core.ComposedObjects.Screen;
import Core.ComposedObjects.TabBar;
import Core.Swing.Button;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import swingConstants.ViewConstants;

public class ShowDirectoryView extends Screen {
	
	private static final int DATE_SUFFIX_LENGTH = 11;
	
	private final TabBar tabs;
	
	private final ActionList productions;
	
	private boolean onlyShowUpcoming = false;
	private boolean onlyShowPast = false;
	
	public ShowDirectoryView () {
		
		super(null, "All Productions");
		
		setBackButton(() -> Main.Router.showView(ViewConstants.ADMIN_VIEW));
		
		View body = createBody(new int[]{ 3, 1, 2 }, new int[]{ 1, 5 });
		body.setPadding(0, 2);
		
		tabs = new TabBar(body, new String[]{ "All", "Upcoming", "Past" }, index -> Update(index == 1, index == 2));
		
		Button addProduction = new Button(body, "Add New Production\u2026", ButtonStyle.ADD);
		addProduction.setIcon(Icons.PLUS);
		addProduction.onClick(DialogGenerator::createNewProductionFrame);
		
		productions = new ActionList(body, () -> EntityMapper.get(ProductionsRegistryEntity.class).getProductionList(onlyShowUpcoming, onlyShowPast));
		productions.setDisplayName(ShowDirectoryView::productionName);
		productions.onItemClick(entry -> Main.Router.showDynamicView(ViewConstants.SHOW_VIEW, productionName(entry)));
		
		try {
			
			body.add(tabs, 1, 1);
			body.add(addProduction, 3, 1);
			body.add(productions, 1, 2, 3, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	private static String productionName ( String entry ) {
		
		return entry.substring(0, entry.length() - DATE_SUFFIX_LENGTH);
		
	}
	
	public void Update ( boolean upcoming, boolean past ) {
		
		onlyShowUpcoming = upcoming;
		onlyShowPast = past;
		
		Update();
		
	}
	
	public void Update () {
		
		tabs.setSelected(onlyShowUpcoming ? 1 : onlyShowPast ? 2 : 0);
		
		productions.refresh();
		
	}
	
}
