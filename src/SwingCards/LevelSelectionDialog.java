package SwingCards;

import Core.ComposedObjects.ChoiceDialog;

import java.awt.*;
import java.util.function.Consumer;

public class LevelSelectionDialog {
	
	public LevelSelectionDialog ( Window owner, String[] levels, Consumer<String[]> onSave ) {
		
		ChoiceDialog.multiple(owner, "Select Levels", EnrollmentDetailsView.levelNames(), levels, onSave).show();
		
	}
	
}
