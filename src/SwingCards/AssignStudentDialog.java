package SwingCards;

import control.PickerDialogs;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.Prompt;
import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import java.util.Arrays;

public class AssignStudentDialog extends Dialog {
	
	private String[] casts = new String[0];
	
	private String studentID;
	
	private final Label studentLabel;
	
	private final Label castsLabel;
	
	public AssignStudentDialog ( JFrame parent, ShowRolesAndCastingRight panel, String productionName, String role ) {
		
		View content = new View(null, new int[]{ 1, 2, 1 }, new int[]{ 2, 2, 1, 2, 1, 2 });
		
		super(parent, "Assign Student", content, DEFAULT_WIDTH, DEFAULT_HEIGHT);
		
		studentLabel = new Label(content, "No student selected", TextRole.BODY);
		castsLabel = new Label(content, "No casts selected", TextRole.BODY);
		
		Button selectStudents = new Button(content, "Select Students\u2026", ButtonStyle.MENU);
		selectStudents.onClick(() -> PickerDialogs.student(dialog, this::setStudent));
		
		Button selectCasts = new Button(content, "Select Casts\u2026", ButtonStyle.MENU);
		selectCasts.onClick(() -> PickerDialogs.casts(dialog, productionName, casts, this::setCasts));
		
		Button cancel = new Button(content, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(this::close);
		
		Button assign = new Button(content, "Assign", ButtonStyle.NAVIGATION);
		assign.setRole(Button.Role.PRIMARY);
		
		assign.onClick(() -> {
			
			if ( studentID != null && !studentID.isBlank() && casts.length != 0 ) {
				
				AppError.attempt(() -> EntityMapper.get(ProductionsRegistryEntity.class).updateStudentRoles(studentID, productionName, role, casts));
				
				panel.Update(productionName, role);
				
				close();
				
			} else {
				
				Prompt.error(content, "Choose at least one student and one cast.");
				
			}
			
		});
		
		try {
			
			content.add(new Label(content, "Assign Student", TextRole.HEADING), 1, 1, 3, 1);
			content.add(selectStudents, 2, 2);
			content.add(studentLabel, 1, 3, 3, 1);
			content.add(selectCasts, 2, 4);
			content.add(castsLabel, 1, 5, 3, 1);
			content.add(cancel, 1, 6);
			content.add(assign, 3, 6);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		show();
		
	}
	
	public void setCasts ( String[] arr ) {
		
		casts = arr;
		
		castsLabel.setText(arr.length == 0 ? "No casts selected" : Arrays.toString(arr));
		
	}
	
	public void setStudent ( String ID ) {
		
		studentID = ID;
		
		studentLabel.setText(ID == null ? "No student selected" : EntityMapper.get(StudentsRegistryEntity.class).getDisplay(ID));
		
	}
	
}
