package SwingCards;

import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.ItemList;
import Core.Swing.Button;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.DialogGenerator;

public class ShowPerformancesLeft extends View {
	
	private static final int ROW_HEIGHT = 70;
	private static final int ROW_GAP = 20;
	
	private final ShowPerformances parent;
	
	private final ItemList performances;
	
	private final Button newPerformance;
	
	public ShowPerformancesLeft ( ShowPerformances parent ) {
		
		super(parent, new int[]{ 1, 1 }, new int[]{ 6, 1 });
		
		this.parent = parent;
		this.setPadding(1, 2);
		
		performances = new ItemList(this);
		performances.setRowHeight(ROW_HEIGHT, ROW_GAP);
		
		newPerformance = new Button(this, "Add Performance\u2026", ButtonStyle.NAVIGATION);
		newPerformance.setIcon(Icons.PLUS);
		
		try {
			
			this.add(performances, 1, 1, 2, 1);
			this.add(newPerformance, 1, 2);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name ) {
		
		Update(name, null);
		
	}
	
	public void Update ( String name, String selected ) {
		
		newPerformance.onClick(() -> DialogGenerator.newPerformanceDialog(name, this));
		
		String[] allPerformances = EntityMapper.get(ProductionsRegistryEntity.class).read(name, ProductionEntity::getPerformanceLines, new String[0]);
		
		performances.setRows(allPerformances.length, ( row, index ) -> {
			
			String performance = allPerformances[index];
			
			return ItemList.selectableButton(row, performance.split(", ")[0], performance.equals(selected),
				   () -> parent.Update(performance));
			
		});
		
	}
	
}
