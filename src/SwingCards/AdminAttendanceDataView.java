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
import systemSwing.AttendanceGraph;
import systemSwing.DataWindow;

public class AdminAttendanceDataView extends Screen {
	
	private final View body;
	
	private AttendanceGraph attendanceGraph;
	
	private DataWindow statsWindow;
	
	public AdminAttendanceDataView () {
		
		super(null, "");
		
		setBackButton(() -> Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		
		body = createBody(new int[]{ 770, 300 }, new int[]{ 1 });
		body.setPadding(0, 1);
		
	}
	
	public void Update ( String ID ) {
		
		setTitle(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(ID));
		
		if ( attendanceGraph == null ) {
			
			attendanceGraph = new AttendanceGraph(this);
			attendanceGraph.setSize(740, 520);
			
			attendanceGraph.swapData(ID);
			
			place(attendanceGraph, 1);
			
		} else {
			
			attendanceGraph.swapData(ID);
			attendanceGraph.repaint();
			
		}
		
		UpdateData();
		
	}
	
	public void UpdateData () {
		
		if ( attendanceGraph == null ) return;
		
		String hours = Integer.toString((int) Math.round(attendanceGraph.getTotalHoursOverRange()));
		String compliance = Double.toString(attendanceGraph.getComplianceScoreOverRange());
		
		if ( statsWindow == null ) {
			
			statsWindow = new DataWindow("Hours", hours, "Compliance Score", compliance);
			statsWindow.setSize(300, 520);
			
			place(statsWindow, 2);
			
		} else {
			
			statsWindow.swapData("Hours", hours, "Compliance Score", compliance);
			statsWindow.repaint();
			
		}
		
	}
	
	private void place ( javax.swing.JComponent legacy, int column ) {
		
		try {
			
			body.add(new LegacyComponent<>(body, legacy), column, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
}
