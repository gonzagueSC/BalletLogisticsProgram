package SwingCards;

import Core.ComposedObjects.Alert;
import Core.ComposedObjects.ItemList;
import Core.Databases.EntityMapper;
import Core.Swing.Button;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;
import Entities.ObjectEntities.ProductionCostumesRegistry;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.FormDialogs;
import control.Main;
import control.PickerDialogs;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/** A production's Costumes tab: roles on the left; on the right each dancer in the role with their costume pieces. */
public class ShowCostumesManager extends View {

	private static final int ROW_HEIGHT = 90;
	private static final int ROW_GAP = 12;

	private final ShowRolesAndCastingLeft roles;
	private final ItemList dancers;
	private final Label hint;

	private String name = "";
	private String role = "N/A";

	public ShowCostumesManager ( UIComponent<?> parent, String name ) {

		super(parent, new int[]{ 1, 1 }, new int[]{ 1 });
		this.setPadding(0, 2);

		roles = new ShowRolesAndCastingLeft(this, this::Update);

		View right = new View(this, new int[]{ 1 }, new int[]{ 6, 1 });
		right.setPadding(1, 2);

		dancers = new ItemList(right);
		dancers.setRowHeight(ROW_HEIGHT, ROW_GAP);

		hint = new Label(right, "", TextRole.BODY);

		try {

			this.add(roles, 1, 1);
			this.add(right, 2, 1);
			right.add(dancers, 1, 1);
			right.add(hint, 1, 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		Update(name, role);

	}

	/** The selected role, or none when the screen now shows a different production. */
	public String selectedRole ( String production ) {
		
		return production.equals(name) ? role : "N/A";
		
	}
	
	/** A row is a dancer (studentID only) or one of their pieces (with its assignment ID). */
	private record Row( String studentID, String assignmentID ) { }

	public void Update ( String name, String role ) {

		this.name = name;
		this.role = role;

		roles.Update(name, role);

		boolean roleSelected = !role.equals("N/A");
		hint.setText(roleSelected ? "★ marks the closest fits when you assign." : "Select a role to see its dancers’ costumes.");

		ProductionCostumesRegistry assignments = EntityMapper.get(ProductionsRegistryEntity.class)
			   .read(name, p -> p.getCostumeAssignments(), null);
		String[] studentIDs = roleSelected ? EntityMapper.get(ProductionsRegistryEntity.class)
			   .read(name, p -> p.getStudentsByRole(role), new String[0]) : new String[0];

		List<Row> rows = new ArrayList<>();

		for ( String studentID : studentIDs ) {

			rows.add(new Row(studentID, null));
			if ( assignments != null )
				for ( String a : assignments.forStudent(role, studentID) ) rows.add(new Row(studentID, a));

		}

		dancers.setRows(rows.size(), ( list, index ) -> {

			Row row = rows.get(index);
			return row.assignmentID() == null ? dancerRow(list, row.studentID()) : pieceRow(list, assignments, row.assignmentID());

		});

	}

	private View dancerRow ( View list, String studentID ) {

		String[] casts = EntityMapper.get(ProductionsRegistryEntity.class).read(name, p -> p.getCastsByStudentRole(studentID, role), new String[0]);

		View row = new View(list, new int[]{ 3, 2 }, new int[]{ 3, 2 });
		row.setFill(ButtonStyle.ADD::background);
		row.setCornerRadius(40);
		row.setPadding(2, 0);

		Label dancer = new Label(row, EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID), TextRole.HEADING);
		dancer.setAlignment(SwingConstants.LEFT);
		dancer.setColor(ButtonStyle.ADD.foreground());

		Label castList = new Label(row, Arrays.toString(casts), TextRole.BODY);
		castList.setAlignment(SwingConstants.LEFT);
		castList.setColor(ButtonStyle.ADD.foreground());

		Button assign = new Button(row, "Assign Costume…", ButtonStyle.NAVIGATION);
		assign.onClick(() -> PickerDialogs.costume(Main.frame, name, role, studentID,
			   costumeID -> AppError.attempt(() -> FormDialogs.assignCostume(name, role, studentID, costumeID, () -> Update(name, role)))));

		try {

			row.add(dancer, 1, 1);
			row.add(castList, 1, 2);
			row.add(assign, 2, 1, 1, 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		return row;

	}

	private View pieceRow ( View list, ProductionCostumesRegistry assignments, String assignmentID ) {

		String costumeID = assignments.getFieldValue(assignmentID, COSTUME);
		String status = assignments.getFieldValue(assignmentID, COSTUME_STATUS);
		String notes = assignments.getFieldValue(assignmentID, NOTES);
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);

		View row = new View(list, new int[]{ 1, 6, 2, 2 }, new int[]{ 1, 1 });
		row.setPadding(2, 0);

		Label piece = new Label(row, costumes.idTaken(costumeID) ? costumes.label(costumeID) : costumeID, TextRole.BODY);
		piece.setAlignment(SwingConstants.LEFT);

		Label fitting = new Label(row, status + (notes == null ? "" : " · " + notes), TextRole.PROMPT);
		fitting.setAlignment(SwingConstants.LEFT);

		Button edit = new Button(row, "Fitting…", ButtonStyle.NAVIGATION);
		edit.onClick(() -> AppError.attempt(() -> FormDialogs.editFitting(name, assignmentID, () -> Update(name, role))));

		Button unassign = new Button(row, "Unassign", ButtonStyle.DANGER);
		unassign.onClick(() -> Alert.confirm(this, "Unassign " + costumeID + "?", "It goes back to storage.", "Unassign", true,
			   () -> AppError.attempt(() -> {
				   assignments.unassign(assignmentID);
				   Update(name, role);
			   })).show());

		try {

			row.add(piece, 2, 1);
			row.add(fitting, 2, 2);
			row.add(edit, 3, 1, 1, 2);
			row.add(unassign, 4, 1, 1, 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		return row;

	}

}
