package control;

import java.awt.Window;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import Core.ComposedObjects.ChoiceDialog;
import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;

import static SwingCards.FieldRules.birthDate;
import static SwingCards.FieldRules.fullName;

/** Dialogs that pick from a list: several items with checkboxes, or one item by search. */
public final class PickerDialogs {

	/** Pick several of options; emptyMessage (if set) replaces the list when there is nothing to pick. */
	public static void pickMany ( Window owner, String title, String[] options, String[] selected,
	                              Consumer<String[]> onSave, String emptyMessage ) {

		boolean empty = options.length == 0 || options.length == 1 && options[0].isBlank();

		ChoiceDialog dialog = ChoiceDialog.multiple(owner, title, empty && emptyMessage != null ? new String[0] : options,
			   selected, onSave);

		if ( empty && emptyMessage != null ) dialog.showEmptyMessage(emptyMessage);

		dialog.show();

	}

	// The pickers. A new one is a call here.

	public static void levels ( Window owner, String[] selected, Consumer<String[]> onSave ) {

		pickMany(owner, "Select Levels", EntityMapper.get(LevelsRegistry.class).getAllLevelNames().toArray(String[]::new),
			   selected, onSave, null);

	}

	public static void roles ( Window owner, String productionName, String[] selected, Consumer<String[]> onSave ) {

		pickMany(owner, "Select Roles", EntityMapper.get(ProductionsRegistryEntity.class)
			   .read(productionName, p -> p.getAllRoles().toArray(String[]::new), new String[0]),
			   selected, onSave, "No roles available");

	}

	public static void casts ( Window owner, String productionName, String[] selected, Consumer<String[]> onSave ) {

		pickMany(owner, "Select Casts", EntityMapper.get(ProductionsRegistryEntity.class)
			   .read(productionName, p -> p.getAllCasts().toArray(String[]::new), new String[0]),
			   selected, onSave, null);

	}

	/** Search students by name; onSelect gets the student's ID, or null for none. */
	public static void student ( Window owner, Consumer<String> onSelect ) {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);

		ChoiceDialog.single(owner, "Select Students", students::getRowsStartingWith,
			   row -> fullName(row) + " | " + birthDate(row), row -> {
				   onSelect.accept(row == null ? null : students.findID(fullName(row), birthDate(row)));
				   return true;
			   }).show();

	}

	public static final int RECOMMENDED = 5;
	
	/**
	 * Costumes free for this student in this role (nobody in one of their casts wears them, and they don't already
	 * have it), closest fit first; the closest few are starred. onPick gets the costume ID after the picker closes.
	 */
	public static void costume ( Window owner, String productionName, String role, String studentID, Consumer<String> onPick ) {
		
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
		List<String> ranked = freeCostumesByFit(productionName, role, studentID);
		Map<EntityField, Double> size = studentSize(studentID);
		Set<String> starred = new HashSet<>();
		
		for ( String id : ranked.subList(0, Math.min(RECOMMENDED, ranked.size())) )
			if ( costumes.fitDistance(id, size) != null ) starred.add(id);
		
		ChoiceDialog dialog = ChoiceDialog.single(owner, "Assign a Costume",
			   query -> ranked.stream().filter(id -> costumes.label(id).toLowerCase().contains(query.toLowerCase().trim()))
				   .toArray(String[]::new),
			   id -> (starred.contains(id) ? "\u2605 " : "") + costumes.label(id)
				   + (starred.contains(id) ? String.format("  \u00B7 about %.1f off", costumes.fitDistance(id, size)) : ""),
			   id -> {
				   if ( id == null ) return false;
				   javax.swing.SwingUtilities.invokeLater(() -> onPick.accept(id));
				   return true;
			   });
		
		if ( ranked.isEmpty() ) dialog.showEmptyMessage("No free costumes for this dancer");
		
		dialog.show();
		
	}
	
	/** The costume IDs the picker offers, in the order it offers them. */
	public static List<String> freeCostumesByFit ( String productionName, String role, String studentID ) {
		
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
		ProductionEntity production = EntityMapper.get(ProductionsRegistryEntity.class).read(productionName, p -> p, null);
		if ( production == null ) return List.of();
		
		Set<String> theirs = new HashSet<>();
		for ( String a : production.getCostumeAssignments().forStudent(role, studentID) )
			theirs.add(production.getCostumeAssignments().getFieldValue(a, Core.Utilities.DataConstants.COSTUME));
		
		List<String> free = costumes.getOrderedIDs().stream()
			   .filter(id -> !theirs.contains(id) && production.costumeClash(id, role, studentID) == null).toList();
		
		return costumes.rankByFit(free, studentSize(studentID));
		
	}
	
	private static Map<EntityField, Double> studentSize ( String studentID ) {
		
		try {
			
			return CostumesRegistry.measurementsOf(EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID));
			
		} catch ( Exception e ) {
			
			return Map.of();
			
		}
		
	}
	
}
