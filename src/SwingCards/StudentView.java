package SwingCards;

import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Screen;
import Core.Swing.Button;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;
import control.Main;
import swingConstants.ViewConstants;

public class StudentView extends Screen {
	
	private String studentID = "";
	
	private Button checkInOut;
	
	public StudentView () {
		
		super(null, "Welcome!");
		
		setLeftButton("Log Out", ButtonStyle.NAVIGATION,
			   () -> Main.Router.showDynamicView(ViewConstants.ATTENDANCE_VIEW)).setIcon(Icons.LOG_OUT);
		
		MenuGrid menu = new MenuGrid(this, 1, 3);
		
		try {
			
			checkInOut = menu.addButton("Check In/Out", ButtonStyle.SUCCESS, () -> { });
			checkInOut.setIcon(Icons.CHECK);
			
			menu.addButton("Reservations", ButtonStyle.MENU, () -> { });
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
		setBody(menu);
		
	}
	
	public void Update ( String studentID ) {
		
		this.studentID = studentID;
		
		setTitle("Welcome, " + EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID).split(" ")[0] + "!");
		
		boolean checkedIn;
		try {
			checkedIn = AttendanceRegistry.isStudentIn(studentID);
		} catch ( Exception e ) {
			AppError.report(e);
			checkedIn = false;
		}
		
		checkInOut.setText(checkedIn ? "Check Out" : "Check In");
		
		if ( checkedIn ) {
			
			checkInOut.onClick(() -> {
				
				AppError.attempt(() -> AttendanceRegistry.checkOut(this.studentID));
				
				Update(this.studentID);
				
				Prompt.success(this, "Checked out.");
				
			});
			
		} else {
			
			checkInOut.onClick(() -> DialogGenerator.createCheckInDialog(this.studentID, this));
			
		}
		
	}
	
}
