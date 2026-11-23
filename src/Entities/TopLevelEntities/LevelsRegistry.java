package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static Core.Utilities.DataConstants.*;

public class LevelsRegistry extends SimpleRegistry {
	
	protected static final String format = "NAME-%04d";
	
	public static final EntityField[] ENTITY_FIELDS = {
		   NAME, ATTENDANCE_HOURS, REQUIRED_CLASSES, COLOR, PRICE, LOCATION
	};
	
	private static final File LEVELS_REGISTRY = FilePaths.Levels;
	
	public LevelsRegistry () throws AppWarning, IllegalClassFormatException, IOException {
		
		super(LEVELS_REGISTRY, ENTITY_FIELDS, format);
		
	}
	
	/** Adds a level at the end of the list (the most advanced). Color, price and studio are optional for now. */
	public String createLevel ( String newLevelName, double recommendedHours, double requiredClasses ) throws AppWarning, IOException {
		
		HashMap<EntityField, String> levelData = new HashMap<EntityField, String>();
		levelData.put(NAME, newLevelName);
		levelData.put(ATTENDANCE_HOURS, String.valueOf(recommendedHours));
		levelData.put(REQUIRED_CLASSES, String.valueOf(requiredClasses));
		
		List<String> IDs = getOrderedIDs();
		String ID = String.format(format, IDs.isEmpty() ? 1 : getNumberFromID(IDs.getLast()) + 1);
		return this.createNewEntry(ID, levelData);
		
	}
	
	public boolean checkForLevel ( String levelSearchName ) { return checkForRegister(NAME, levelSearchName); }
	
	public Map<String, Map<String, String>> getAllLevels () { return this.getDataMap(); }
	
	public List<String> getAllLevelNames () { return this.getAllOfField(NAME); }
	
	public String getLevelID ( String levelSearchName ) throws AppWarning { return this.getID(NAME,
		   levelSearchName); }
	
	public Map<EntityField, String> getLevelData ( String levelSearchName ) throws AppWarning { return getMapForID(getLevelID(levelSearchName)); }
	
	/** Removes a level and closes the gap, so the order (which level is more advanced) stays intact. */
	public void deleteLevel ( String levelID ) throws AppWarning, IOException {
		
		int n = this.getNumberFromID(levelID);
		while ( this.complexEntityData.containsKey(getIDFromNumber(n + 1)) ) {
			this.swapRegisters(getIDFromNumber(n), getIDFromNumber(n + 1));
			n++;
		}
		this.deleteRegister(getIDFromNumber(n));
		
	}
	
	public double getRequiredClasses ( String levelName ) throws AppWarning {
		
		Double classes = this.getFieldValue(getLevelID(levelName), REQUIRED_CLASSES);
		return classes == null ? 0 : classes;
		
	}
	
	/** True when level1 comes before level2 in the list. */
	public boolean isBefore ( String level1, String level2 ) throws AppWarning {
		
		return this.hasPriority(getLevelID(level1), getLevelID(level2));
		
	}
	
	public void editLevelData(String ID, EntityField field, String newValue) throws AppWarning, IOException {
		
		this.changeRegisterValue(ID, field, newValue, false);
		
	}
	
}
