package SwingCards;

import Core.ComposedObjects.ChoiceDialog;
import databaseAccess.StudentsModule;

import java.awt.*;
import java.util.function.Consumer;

public class StudentSelectionDialog {
	
	public StudentSelectionDialog ( Window owner, Consumer<String> onSelect ) {
		
		ChoiceDialog.single(owner, "Select Students", StudentsModule::getAllStudentNames,
			   student -> FieldRules.fullName(student) + " | " + FieldRules.birthDate(student), student -> {
				   
				   onSelect.accept(student == null ? null :
					      StudentsModule.getStudentID(FieldRules.fullName(student), FieldRules.birthDate(student)));
				   
				   return true;
				   
			   }).show();
		
	}
	
}
