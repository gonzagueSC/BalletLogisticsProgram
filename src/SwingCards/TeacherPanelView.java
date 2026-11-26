package SwingCards;

import Core.Utilities.FieldRules;
import Entities.ObjectEntities.StudentEntity;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TeachersRegistry;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;
import Core.ComposedObjects.ActionList;
import Core.ComposedObjects.Prompt;
import Core.ComposedObjects.Screen;
import Core.Swing.Button;
import Core.Swing.DropdownMenu;
import Core.Swing.TextArea;
import Core.Swing.TextField;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import control.ViewConstants;

import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * A student's audit log: every record (profile, production, admin and attendance), filterable by type
 * and by search text, plus a box for teachers to add a note.
 */
public class TeacherPanelView extends Screen {
	
	public enum Filter { ALL, ADMIN, PRODUCTION, PROFILE }
	
	private final TextField search;
	private final Button[] filterButtons = new Button[3];
	private final ActionList log;
	private final TextArea note;
	private final DropdownMenu teacher;
	private Filter filter = Filter.ALL;
	private String query = "";
	private String ID;
	
	public TeacherPanelView () {
		
		super(null, "");
		setBackButton(() -> Main.Router.showDynamicView(ViewConstants.INDIVIDUAL_STUDENT_VIEW));
		setRightButton("Bookings\u2026", ButtonStyle.NAVIGATION, () -> control.FormDialogs.bookingUsage(ID));
		
		View body = createBody(new int[]{ 2, 1 }, new int[]{ 1 });
		View left = new View(body, new int[]{ 4, 1, 1, 1 }, new int[]{ 2, 16 });
		View right = new View(body, new int[]{ 1 }, new int[]{ 2, 11, 2, 2 });
		left.setPadding(0, 1);
		right.setPadding(0, 1);
		
		search = new TextField(left);
		search.setPlaceholder("Search");
		search.getComponent().getDocument().addDocumentListener(new DocumentListener() {
			public void insertUpdate ( DocumentEvent e ) { onSearch(); }
			public void removeUpdate ( DocumentEvent e ) { onSearch(); }
			public void changedUpdate ( DocumentEvent e ) { onSearch(); }
		});
		
		String[] names = { "Admin", "Production", "Profile" };
		for ( int i = 0; i < 3; i++ ) {
			Filter mine = Filter.values()[i + 1];
			filterButtons[i] = new Button(left, names[i], ButtonStyle.ADD);
			filterButtons[i].onClick(() -> setFilter(filter == mine ? Filter.ALL : mine));
		}
		
		log = new ActionList(left, this::visibleRecords);
		log.setRowHeight(52, 8);
		log.onItemClick(record -> Prompt.info(this, record.contains(": ") ? record.split(":\\s", 2)[1] : record));
		
		note = new TextArea(right);
		teacher = new DropdownMenu(right, EntityMapper.get(TeachersRegistry.class).getAllTeacherNames().toArray(String[]::new));
		Button submit = new Button(right, "Submit", ButtonStyle.CONFIRM);
		Button pastAuditions = new Button(right, "Past Auditions\u2026", ButtonStyle.NAVIGATION);
		pastAuditions.onClick(() -> control.PickerDialogs.pastAuditions(ID));
		submit.onClick(this::addNote);
		
		try {
			
			left.add(search, 1, 1);
			for ( int i = 0; i < 3; i++ ) left.add(filterButtons[i], i + 2, 1);
			left.add(log, 1, 2, 4, 1);
			right.add(pastAuditions, 1, 1);
			right.add(note, 1, 2);
			right.add(teacher, 1, 3);
			right.add(submit, 1, 4);
			body.add(left, 1, 1);
			body.add(right, 2, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name ) {
		
		String studentFullName = FieldRules.fullName(name);
		setTitle(studentFullName);
		setStudent(EntityMapper.get(StudentsRegistryEntity.class).findID(studentFullName, FieldRules.birthDate(name)));
		
	}
	
	public void setStudent ( String studentID ) {
		
		this.ID = studentID;
		log.refresh();
		
	}
	
	/** Admin, Production or Profile shows only that type; clicking the active one again goes back to all records. */
	public void setFilter ( Filter newFilter ) {
		
		filter = newFilter;
		for ( int i = 0; i < 3; i++ ) {
			filterButtons[i].setStyle(filter == Filter.values()[i + 1] ? ButtonStyle.FEATURED : ButtonStyle.ADD);
		}
		log.refresh();
		
	}
	
	/** Like the old log: searching starts at 3 characters, and clearing the box shows everything again. */
	private void onSearch () {
		
		String text = search.getText();
		if ( text.isBlank() ) query = "";
		else if ( text.length() >= 3 ) query = text;
		else return;
		log.refresh();
		
	}
	
	public String[] visibleRecords () {
		
		if ( ID == null ) return new String[0];
		
		try {
			
			StudentEntity student = EntityMapper.get(StudentsRegistryEntity.class).getStudent(ID);
			String[] records = switch ( filter ) {
				case ADMIN -> student.getAllAdminRecords();
				case PRODUCTION -> student.getAllProductionRecords();
				case PROFILE -> student.getAllProfileRecords();
				case ALL -> Stream.concat(Arrays.stream(student.getAllRecords()), Arrays.stream(AttendanceRegistry.getAttendanceRecords(ID)))
					   .sorted(Comparator.comparing(line -> line.split(" ", 3).length > 1 ? line.split(" ", 3)[1] : ""))
					   .toArray(String[]::new);
			};
			String lower = query.toLowerCase();
			return Arrays.stream(records).filter(record -> record.toLowerCase().contains(lower)).toArray(String[]::new);
			
		} catch ( Exception e ) {
			
			AppError.log(e);
			return new String[0];
			
		}
		
	}
	
	private void addNote () {
		
		AppError.attempt(() -> EntityMapper.get(StudentsRegistryEntity.class).getStudent(ID).addTeachersNote(teacher.getSelected(), note.getText()));
		note.setText("");
		Prompt.success(this, "Note added.");
		log.refresh();
		
	}
	
	public TextField getSearch () { return search; }
	
	public TextArea getNote () { return note; }
	
}
