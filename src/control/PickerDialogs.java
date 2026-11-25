package control;

import java.awt.Window;
import java.util.function.Consumer;

import Core.ComposedObjects.ChoiceDialog;
import Core.Databases.EntityMapper;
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

}
