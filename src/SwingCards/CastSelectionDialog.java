package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.ComposedObjects.ChoiceDialog;

import java.awt.*;
import java.util.function.Consumer;

public class CastSelectionDialog {
	
	public CastSelectionDialog ( Window owner, String productionName, String[] casts, Consumer<String[]> onSave ) {
		
		ChoiceDialog.multiple(owner, "Select Casts", EntityMapper.get(ProductionsRegistryEntity.class).read(productionName, p -> p.getAllCasts().toArray(String[]::new), new String[0]), casts,
			   onSave).show();
		
	}
	
}
