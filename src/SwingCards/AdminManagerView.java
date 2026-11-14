package SwingCards;

import Core.Swing.Icons;
import Core.ComposedObjects.RegistryManagerView;
import Core.Utilities.Theme.ButtonStyle;
import control.Main;
import databaseAccess.SystemSettingsModule;
import swingConstants.ViewConstants;

public class AdminManagerView extends RegistryManagerView {
	
	public AdminManagerView () {
		
		super(null, "All Admins", () -> SystemSettingsModule.getAllOfSystemDetail("Admins"));
		
		setBackButton(() -> Main.Router.showView(ViewConstants.SYSTEM_SETTINGS_VIEW));
		setAddButton("Add New Admin\u2026", () -> Main.Router.showView(ViewConstants.ADMIN_CREATION_VIEW));
		
		setDisplayName(admin -> admin.split(" ")[0]);
		
		addRowAction("Remove", ButtonStyle.DANGER, Icons.TRASH,
			   admin -> SystemSettingsModule.removeSystemDetail(SystemSettingsModule.ADMINS, admin));
		
	}
	
	public void Update () {
		
		refresh();
		
	}
	
}
