package SwingCards;

import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.Screen;
import Core.Swing.LegacyComponent;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import swingConstants.ViewConstants;
import systemSwing.AuditLog;

public class TeacherPanelView extends Screen {
	
	private final AuditLog auditLog;
	
	public TeacherPanelView () {
		
		super(null, "");
		
		setBackButton(() -> Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		
		auditLog = new AuditLog(this);
		auditLog.setSize(1070, 510);
		
		View body = createBody(new int[]{ 1 }, new int[]{ 1 });
		
		try {
			
			body.add(new LegacyComponent<>(body, auditLog), 1, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name ) {
		
		String studentFullName = FieldRules.fullName(name);
		
		setTitle(studentFullName);
		
		auditLog.setStudent(EntityMapper.get(StudentsRegistryEntity.class).findID(studentFullName, FieldRules.birthDate(name)));
		auditLog.repaint();
		
	}
	
}
