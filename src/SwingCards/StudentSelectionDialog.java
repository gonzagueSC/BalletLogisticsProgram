package SwingCards;

import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.ComposedObjects.ChoiceDialog;

import java.awt.*;
import java.util.function.Consumer;

public class StudentSelectionDialog {
	
	public StudentSelectionDialog ( Window owner, Consumer<String> onSelect ) {
		
		ChoiceDialog.single(owner, "Select Students", EntityMapper.get(StudentsRegistryEntity.class)::getRowsStartingWith,
			   student -> FieldRules.fullName(student) + " | " + FieldRules.birthDate(student), student -> {
				   
				   onSelect.accept(student == null ? null :
					      EntityMapper.get(StudentsRegistryEntity.class).findID(FieldRules.fullName(student), FieldRules.birthDate(student)));
				   
				   return true;
				   
			   }).show();
		
	}
	
}
