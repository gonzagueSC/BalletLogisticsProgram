package SwingCards;

import Core.ComposedObjects.ChoiceDialog;
import databaseAccess.ProductionsModule;

import java.awt.*;
import java.util.function.Consumer;

public class CastSelectionDialog {
	
	public CastSelectionDialog ( Window owner, String productionName, String[] casts, Consumer<String[]> onSave ) {
		
		ChoiceDialog.multiple(owner, "Select Casts", ProductionsModule.getAllCastsByProduction(productionName), casts,
			   onSave).show();
		
	}
	
}
