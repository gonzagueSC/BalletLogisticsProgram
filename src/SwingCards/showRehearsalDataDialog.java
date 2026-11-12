package SwingCards;

import Core.ComposedObjects.DetailsDialog;

import javax.swing.*;
import java.util.Arrays;
import java.util.LinkedHashMap;

public class showRehearsalDataDialog extends DetailsDialog {
	
	public showRehearsalDataDialog ( JFrame parent, String rehearsal ) {
		
		super(parent, rehearsal.split(", ")[1], details(rehearsal));
		
		show();
		
	}
	
	private static LinkedHashMap<String, String> details ( String rehearsal ) {
		
		String[] parts = rehearsal.split(", ");
		
		LinkedHashMap<String, String> details = new LinkedHashMap<>();
		
		details.put("Production Name", parts[0]);
		details.put("Date", parts[2] + ": " + parts[3] + " - " + parts[4]);
		details.put("Studio - Teacher", parts[5] + " - " + parts[6]);
		details.put("Roles", Arrays.toString(parts[7].split("\\|")));
		
		return details;
		
	}
	
}
