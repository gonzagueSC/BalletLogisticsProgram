package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.ItemList;
import Core.Swing.Button;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import control.FormDialogs;

import javax.swing.*;
import java.util.Arrays;

public class ShowRolesAndCastingRight extends View {
	
	private static final int ROW_HEIGHT = 90;
	private static final int ROW_GAP = 20;
	
	private final ItemList students;
	
	private final Button newCast;
	
	private final Button assignStudent;
	
	public ShowRolesAndCastingRight ( ShowRolesAndCasting parent ) {
		
		super(parent, new int[]{ 1, 1 }, new int[]{ 6, 1 });
		
		this.setPadding(1, 2);
		
		students = new ItemList(this);
		students.setRowHeight(ROW_HEIGHT, ROW_GAP);
		
		newCast = new Button(this, "Add Cast\u2026", ButtonStyle.NAVIGATION);
		newCast.setIcon(Icons.PLUS);
		assignStudent = new Button(this, "Assign Student\u2026", ButtonStyle.NAVIGATION);
		
		try {
			
			this.add(students, 1, 1, 2, 1);
			this.add(newCast, 1, 2);
			this.add(assignStudent, 2, 2);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name, String selectedRole ) {
		
		newCast.onClick(() -> FormDialogs.newCast(name));
		
		boolean roleSelected = !selectedRole.equals("N/A");
		
		assignStudent.setVisible(roleSelected);
		assignStudent.onClick(() -> control.PickerDialogs.assignStudent(name, selectedRole, () -> Update(name, selectedRole)));
		
		String[] studentIDs = EntityMapper.get(ProductionsRegistryEntity.class).read(name, p -> p.getStudentsByRole(selectedRole), new String[0]);
		
		students.setRows(studentIDs.length, ( list, index ) -> {
			
			String studentID = studentIDs[index];
			String[] casts = EntityMapper.get(ProductionsRegistryEntity.class).read(name, p -> p.getCastsByStudentRole(studentID, selectedRole), new String[0]);
			
			View row = new View(list, new int[]{ 1 }, new int[]{ 3, 2 });
			row.setFill(ButtonStyle.ADD::background);
			row.setCornerRadius(40);
			row.setPadding(2, 0);
			
			Button student = new Button(row, EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID), ButtonStyle.ADD);
			student.setAlignment(SwingConstants.LEFT);
			student.setTextRole(TextRole.HEADING);
			student.setRaised(false);
			student.onClick(() -> control.PickerDialogs.editCasting(name, selectedRole, studentID,
				   EntityMapper.get(ProductionsRegistryEntity.class).read(name, p -> p.getCastsByStudentRole(studentID, selectedRole), new String[0]),
				   () -> Update(name, selectedRole)));
			
			Label castList = new Label(row, Arrays.toString(casts), TextRole.BODY);
			castList.setAlignment(SwingConstants.RIGHT);
			castList.setColor(ButtonStyle.ADD.foreground());
			
			try {
				
				row.add(student, 1, 1);
				row.add(castList, 1, 2);
				
			} catch ( AppWarning e ) {
				
				AppError.log(e);
				
			}
			
			return row;
			
		});
		
	}
	
}
