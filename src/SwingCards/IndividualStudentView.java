package SwingCards;

import Core.ComposedObjects.MenuGrid;
import Core.ComposedObjects.Screen;
import Core.Swing.Button;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import control.Main;
import swingConstants.ViewConstants;

public class IndividualStudentView extends Screen {
	
	private final Label student;
	
	private final Button profile;
	private final Button enrollment;
	private final Button medical;
	private final Button costumes;
	private final Button teacher;
	private final Button attendanceLog;
	
	public IndividualStudentView () {
		
		super(null, "Student");
		
		setLeftButton("Back", ButtonStyle.NAVIGATION,
			   () -> Main.Router.showView(ViewConstants.STUDENT_DIRECTORY_VIEW));
		
		View body = createBody(new int[]{ 1 }, new int[]{ 1, 6 });
		body.setPadding(0, 1);
		
		student = new Label(body, "", TextRole.HEADING);
		
		MenuGrid menu = new MenuGrid(body, 2, 3);
		
		Button[] buttons = new Button[6];
		
		try {
			
			body.add(student, 1, 1);
			body.add(menu, 1, 2);
			
			buttons[0] = menu.addButton("Student Profile", ButtonStyle.MENU, () -> { });
			buttons[1] = menu.addButton("Enrollment Details", ButtonStyle.MENU, () -> { });
			buttons[2] = menu.addButton("Medical Information", ButtonStyle.MENU, () -> { });
			buttons[3] = menu.addButton("Costume Measurements", ButtonStyle.MENU, () -> { });
			buttons[4] = menu.addButton("Teacher Panel", ButtonStyle.FEATURED, () -> { });
			buttons[5] = menu.addButton("Attendance", ButtonStyle.FEATURED, () -> { });
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
		profile = buttons[0];
		enrollment = buttons[1];
		medical = buttons[2];
		costumes = buttons[3];
		teacher = buttons[4];
		attendanceLog = buttons[5];
		
	}
	
	public void Update ( String name ) {
		
		student.setText(FieldRules.fullName(name));
		
		profile.onClick(() -> Main.Router.showDynamicView(ViewConstants.STUDENT_PROFILE_VIEW, name));
		enrollment.onClick(() -> Main.Router.showDynamicView(ViewConstants.ENROLLMENT_DETAILS_VIEW, name));
		medical.onClick(() -> Main.Router.showDynamicView(ViewConstants.MEDICAL_CONDITIONS_VIEW, name));
		costumes.onClick(() -> Main.Router.showDynamicView(ViewConstants.COSTUME_MEASUREMENTS_VIEW, name));
		teacher.onClick(() -> Main.Router.showDynamicView(ViewConstants.TEACHER_VIEW, name));
		attendanceLog.onClick(() -> Main.Router.showDynamicView(ViewConstants.ADMIN_ATTENDANCE_VIEW,
			   name.split(" ")[name.split(" ").length - 1]));
		
	}
	
}
