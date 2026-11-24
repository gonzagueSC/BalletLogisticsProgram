package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.ComposedObjects.ItemList;
import Core.Swing.Button;
import Core.Swing.DropdownMenu;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;

public class ShowPerformancesRight extends View {
	
	private static final int ROW_HEIGHT = 70;
	private static final int ROW_GAP = 20;
	
	private final ItemList roles;
	
	public ShowPerformancesRight ( ShowPerformances parent ) {
		
		super(parent, new int[]{ 1 }, new int[]{ 1 });
		
		this.setPadding(1, 2);
		
		roles = new ItemList(this);
		roles.setRowHeight(ROW_HEIGHT, ROW_GAP);
		
		try {
			
			this.add(roles, 1, 1);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String showName, String performance ) {
		
		String performanceName = performance.split(", ")[0];
		
		String[] allRoles = EntityMapper.get(ProductionsRegistryEntity.class).read(showName, p -> p.getAllRoles().toArray(String[]::new), new String[0]);
		String[] allCasts = EntityMapper.get(ProductionsRegistryEntity.class).read(showName, p -> java.util.stream.Stream.concat(java.util.stream.Stream.of("None"), p.getAllCasts().stream()).toArray(String[]::new), new String[]{ "None" });
		
		roles.setRows(allRoles.length, ( list, index ) -> {
			
			String role = allRoles[index];
			
			View row = new View(list, new int[]{ 1, 1 }, new int[]{ 1 });
			row.setFill(ButtonStyle.ADD::background);
			row.setCornerRadius(40);
			row.setPadding(1, 2);
			
			Button roleName = new Button(row, role, ButtonStyle.ADD);
			roleName.setAlignment(SwingConstants.LEFT);
			roleName.setTextRole(TextRole.HEADING);
			roleName.setInteractive(false);
			roleName.setRaised(false);
			
			DropdownMenu casts = new DropdownMenu(row, allCasts);
			casts.setSelected(EntityMapper.get(ProductionsRegistryEntity.class).read(showName, p -> p.getCastFor(performanceName, role), "None"));
			casts.onChange(() -> AppError.attempt(() -> EntityMapper.get(ProductionsRegistryEntity.class).getProduction(showName).setCastFor(performanceName, role,
				   casts.getSelected())));
			
			try {
				
				row.add(roleName, 1, 1);
				row.add(casts, 2, 1);
				
			} catch ( AppWarning e ) {
				
				AppError.log(e);
				
			}
			
			return row;
			
		});
		
	}
	
}
