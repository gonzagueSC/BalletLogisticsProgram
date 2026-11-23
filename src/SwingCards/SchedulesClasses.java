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
import databaseAccess.SchedulesModule;

public class SchedulesClasses extends View {
	
	private final ActionList classes;
	
	public SchedulesClasses ( UIComponent<?> parent ) {
		
		super(parent, new int[]{ 3, 1 }, new int[]{ 6, 1 });
		
		this.setPadding(0, 2);
		
		classes = new ActionList(this, SchedulesModule::getAllClasses);
		classes.setNameRole(TextRole.BODY);
		classes.setDisplayName(entry -> entry.split(", ")[0] + ": " + entry.split(", ")[1]);
		classes.onItemClick(entry -> DialogGenerator.newClassEditor(this, entry));
		
		classes.addRowAction("Pause\u2026", ButtonStyle.NEUTRAL, entry -> DialogGenerator.createPauseClassDialog(this, entry));
		classes.addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, SchedulesModule::removeClass);
		
		Button addClasses = new Button(this, "Add Classes\u2026", ButtonStyle.NAVIGATION);
		addClasses.setIcon(Icons.PLUS);
		addClasses.onClick(() -> DialogGenerator.newClassDialog(this));
		
		try {
			
			this.add(classes, 1, 1, 2, 1);
			this.add(addClasses, 2, 2);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update () {
		
		classes.refresh();
		
	}
	
}
