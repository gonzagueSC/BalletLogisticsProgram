package SwingCards;

import java.time.LocalDate;
import Core.Utilities.DataConstants;
import Entities.TopLevelEntities.SchedulesRegistry;
import Core.Databases.EntityMapper;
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
import control.FormDialogs;

public class SchedulesClasses extends View {
	
	private final ActionList classes;
	
	public SchedulesClasses ( UIComponent<?> parent ) {
		
		super(parent, new int[]{ 3, 1 }, new int[]{ 6, 1 });
		
		this.setPadding(0, 2);
		
		SchedulesRegistry schedules = EntityMapper.get(SchedulesRegistry.class);
		classes = new ActionList(this, () -> schedules.getActiveClassIDs().toArray(String[]::new));
		classes.setNameRole(TextRole.BODY);
		classes.setDisplayName(ID -> schedules.getMapForID(ID).get(DataConstants.NAME) + ": " + schedules.getMapForID(ID).get(DataConstants.DAYS_OF_THE_WEEK));
		classes.onItemClick(entry -> DialogGenerator.newClassEditor(this, entry));
		
		classes.addRowAction("Pause\u2026", ButtonStyle.NEUTRAL, entry -> FormDialogs.pauseClass(entry, this::Update));
		classes.addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH, ID -> AppError.attempt(() -> schedules.endClass(ID, LocalDate.now())));
		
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
