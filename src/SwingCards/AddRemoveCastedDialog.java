package SwingCards;

import control.PickerDialogs;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Alert;
import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.util.Arrays;

public class AddRemoveCastedDialog extends Dialog {
	
	private String[] casts;
	
	private final String studentID;
	
	private final Label castsLabel;
	
	public AddRemoveCastedDialog ( JFrame parent, ShowRolesAndCastingRight panel, String productionName, String role,
	                               String studentID, String[] castList ) {
		
		View content = new View(null, new int[]{ 1, 2, 1 }, new int[]{ 2, 1, 2, 1, 2 });
		
		super(parent, "Edit Casting", content, DEFAULT_WIDTH, DEFAULT_HEIGHT);
		
		this.casts = castList;
		this.studentID = studentID;
		
		castsLabel = new Label(content, Arrays.toString(castList), TextRole.BODY);
		
		Button remove = new Button(content, "Remove", ButtonStyle.DANGER);
		remove.setIcon(Icons.TRASH);
		
		remove.onClick(() -> Alert.confirm(content, "Remove from \u201C" + role + "\u201D?",
			   "The student will be taken off every cast of this role.", "Remove", true, () -> {
			
			AppError.attempt(() -> {
				var production = EntityMapper.get(ProductionsRegistryEntity.class).getProduction(productionName);
				production.removeStudentFromRole(studentID, role, production.getAllCasts().toArray(String[]::new));
			});
			
			panel.Update(productionName, role);
			
			close();
			
		}).show());
		
		Button selectCasts = new Button(content, "Select Casts\u2026", ButtonStyle.MENU);
		selectCasts.onClick(() -> PickerDialogs.casts(dialog, productionName, casts, this::setCasts));
		
		Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(this::close);
		
		Button save = new Button(content, "Save", ButtonStyle.NAVIGATION);
		save.setRole(Button.Role.PRIMARY);
		
		save.onClick(() -> {
			
			if ( !this.studentID.isBlank() && casts.length != 0 ) {
				
				AppError.attempt(() -> {
					var production = EntityMapper.get(ProductionsRegistryEntity.class).getProduction(productionName);
					production.removeStudentFromRole(this.studentID, role, production.getAllCasts().toArray(String[]::new));
					production.addStudentToRole(this.studentID, role, casts);
				});
				
				panel.Update(productionName, role);
				
				close();
				
			} else {
				
				Prompt.error(content, "Choose at least one cast.");
				
			}
			
		});
		
		try {
			
			content.add(new Label(content, "Edit Casting", TextRole.HEADING), 1, 1, 2, 1);
			content.add(remove, 3, 1);
			content.add(studentLabel(content, studentID), 1, 2, 3, 1);
			content.add(selectCasts, 2, 3);
			content.add(castsLabel, 1, 4, 3, 1);
			content.add(cancel, 1, 5);
			content.add(save, 3, 5);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		show();
		
	}
	
	private static Label studentLabel ( View content, String studentID ) {
		
		return new Label(content, EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID), TextRole.BODY);
		
	}
	
	public void setCasts ( String[] arr ) {
		
		casts = arr;
		
		castsLabel.setText(Arrays.toString(arr));
		
	}
	
}
