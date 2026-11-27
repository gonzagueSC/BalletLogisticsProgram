package Entities.TopLevelEntities;

import Core.Databases.JSONObjectEntity;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import static Core.Utilities.DataConstants.*;

public class ConfigEntity extends JSONObjectEntity {
	
	private static final EntityField[] FIELDS = { LAST_STUDENT_ID, CLASS_PRICE, STUDIO_NAME, STUDIO_ADDRESS };
	
	@Override
	protected EntityField[] fields () { return FIELDS; }
	
	public static final String filePath = "config";
	public static final File folder = FilePaths.configFolder;
	
	public ConfigEntity () throws IOException, IllegalClassFormatException, AppWarning {
		
		super(filePath, folder);
		
		
		initializeComponents();
		
	}
	
	/** The price of one class before a student's discount; 0 until an admin sets it. */
	public double classPrice () {
		Object price = getFieldValue(CLASS_PRICE);
		return price == null ? 0 : Double.parseDouble(String.valueOf(price));
	}

	public void setClassPrice ( double price ) throws IOException, AppWarning {
		saveField(CLASS_PRICE, String.valueOf(price), false);
	}

	public String studioName () { String name = getFieldValue(STUDIO_NAME); return name == null ? "" : name; }

	public String studioAddress () { String address = getFieldValue(STUDIO_ADDRESS); return address == null ? "" : address; }

	public void setStudio ( String name, String address ) throws IOException, AppWarning {
		saveField(STUDIO_NAME, name.strip(), true);
		saveField(STUDIO_ADDRESS, address == null ? "" : address.strip(), true);
		save();
	}

	public String returnNextStudentID () throws IOException, AppWarning {
		
		int lastID = getFieldValue(LAST_STUDENT_ID);
		int nextID = lastID + 1;
		this.saveField(LAST_STUDENT_ID, String.valueOf(nextID), false);
		
		this.save();
		
		return String.format("STUDENT-%05d", lastID);
		
	}
	
	@Override
	protected void initializeComponents () throws IllegalClassFormatException, IOException, AppWarning {
		super.initializeComponents();
		
		if (this.getFieldValue(LAST_STUDENT_ID) == null) {
			
			this.saveField(LAST_STUDENT_ID, "0", false);
			
		}
	}
	
}
