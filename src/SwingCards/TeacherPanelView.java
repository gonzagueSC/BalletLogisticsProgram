package SwingCards;

import Core.ComposedObjects.Screen;
import Core.Swing.LegacyComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import databaseAccess.StudentsModule;
import swingConstants.ViewConstants;
import systemSwing.AuditLog;

public class TeacherPanelView extends Screen {
	
	private final AuditLog auditLog;
	
	public TeacherPanelView () {
		
		super(null, "");
		
		setLeftButton("Back", ButtonStyle.NAVIGATION,
			   () -> Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		
		auditLog = new AuditLog(this);
		auditLog.setSize(1140, 550);
		
		View body = createBody(new int[]{ 1 }, new int[]{ 1 });
		
		try {
			
			body.add(new LegacyComponent<>(body, auditLog), 1, 1);
			
		} catch ( AppWarning e ) {
			
			e.printStackTrace();
			
		}
		
	}
	
	public void Update ( String name ) {
		
		String studentFullName = FieldRules.fullName(name);
		
		setTitle(studentFullName);
		
		auditLog.setStudent(StudentsModule.getStudentID(studentFullName, FieldRules.birthDate(name)));
		auditLog.repaint();
		
	}
	
}
