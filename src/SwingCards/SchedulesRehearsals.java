package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.ActionList;
import Core.Swing.Button;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import control.DialogGenerator;
import databaseAccess.ProductionsModule;
import databaseAccess.SchedulesModule;

public class SchedulesRehearsals extends View {
	
	private final ActionList rehearsals;
	
	public SchedulesRehearsals ( UIComponent<?> parent ) {
		
		super(parent, new int[]{ 3, 1 }, new int[]{ 6, 1 });
		
		this.setPadding(0, 2);
		
		rehearsals = new ActionList(this, SchedulesModule::getAllUpcomingRehearsals);
		rehearsals.setNameRole(TextRole.BODY);
		rehearsals.setDisplayName(entry -> entry.split(", ")[1] + ": " + entry.split(", ")[2]);
		rehearsals.onItemClick(DialogGenerator::newRehearsalDataDialog);
		
		rehearsals.addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ProductionsModule::removeRehearsal);
		
		Button addRehearsal = new Button(this, "Add Rehearsal\u2026", ButtonStyle.NAVIGATION);
		addRehearsal.setIcon(Icons.PLUS);
		addRehearsal.onClick(() -> DialogGenerator.newRehearsalDialog(this));
		
		try {
			
			this.add(rehearsals, 1, 1, 2, 1);
			this.add(addRehearsal, 2, 2);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update () {
		
		rehearsals.refresh();
		
	}
	
}
