package SwingCards;

import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Core.Databases.EntityMapper;
import Core.Utilities.AppError;

import Core.Swing.Icons;
import Core.ComposedObjects.ItemList;
import Core.Swing.Button;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import control.FormDialogs;
import Core.Swing.UIComponent;

import java.util.function.BiConsumer;

public class ShowRolesAndCastingLeft extends View {
	
	private static final int ROW_HEIGHT = 70;
	private static final int ROW_GAP = 20;
	
	private final BiConsumer<String, String> onSelect;
	
	private final ItemList roles;
	
	private final Button newRole;
	
	/** onSelect gets (production name, role) when a role is clicked. */
	public ShowRolesAndCastingLeft ( UIComponent<?> parent, BiConsumer<String, String> onSelect ) {
		
		super(parent, new int[]{ 1, 1 }, new int[]{ 6, 1 });
		
		this.onSelect = onSelect;
		this.setPadding(1, 2);
		
		roles = new ItemList(this);
		roles.setRowHeight(ROW_HEIGHT, ROW_GAP);
		
		newRole = new Button(this, "Add Role\u2026", ButtonStyle.NAVIGATION);
		newRole.setIcon(Icons.PLUS);
		
		try {
			
			this.add(roles, 1, 1, 2, 1);
			this.add(newRole, 1, 2);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
	public void Update ( String name, String selectedRole ) {
		
		newRole.onClick(() -> FormDialogs.newRole(name));
		
		String[] allRoles = EntityMapper.get(ProductionsRegistryEntity.class).read(name, p -> p.getAllRoles().toArray(String[]::new), new String[0]);
		
		roles.setRows(allRoles.length, ( row, index ) -> {
			
			String role = allRoles[index];
			
			return ItemList.selectableButton(row, role, role.equals(selectedRole), () -> onSelect.accept(name, role));
			
		});
		
	}
	
}
