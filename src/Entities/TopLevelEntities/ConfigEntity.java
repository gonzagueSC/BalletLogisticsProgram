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
	
	private static final EntityField[] FIELDS = { LAST_STUDENT_ID, CLASS_PRICE, STUDIO_NAME, STUDIO_ADDRESS, STUDIO_COLOR, STUDIO_LOGO, DATA_VERSION, EMBEDS, ADULT_AGE, TAX_ID };
	
	@Override
	protected EntityField[] fields () { return FIELDS; }
	
	public static final String filePath = "config";
	
	public ConfigEntity () throws IOException, IllegalClassFormatException, AppWarning {
		
		super(filePath, FilePaths.configFolder());
		
		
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

	/** 0 for data saved before versions were stamped. */
	public int dataVersion () {
		String version = getFieldValue(DATA_VERSION);
		return version == null || version.isBlank() ? 0 : Integer.parseInt(version.strip());
	}

	public void setDataVersion ( int version ) throws IOException, AppWarning {
		saveField(DATA_VERSION, String.valueOf(version), false);
	}

	public String studioName () { String name = getFieldValue(STUDIO_NAME); return name == null ? "" : name; }

	public String studioAddress () { String address = getFieldValue(STUDIO_ADDRESS); return address == null ? "" : address; }

	/** The studio's color name, Plum until one is picked. */
	public String studioColor () { String color = getFieldValue(STUDIO_COLOR); return color == null ? STUDIO_COLORS[0][0] : color; }

	public java.awt.Color studioAccent () {
		for ( String[] c : STUDIO_COLORS ) if ( c[0].equals(studioColor()) ) return java.awt.Color.decode(c[1]);
		return java.awt.Color.decode(STUDIO_COLORS[0][1]);
	}

	/** The logo copied into the app's data folder, or null. Never on the server: there a path could name any file on its disk. */
	public File studioLogo () {
		if ( Core.Databases.Studio.onServer() ) return null;
		String path = getFieldValue(STUDIO_LOGO);
		return path == null || path.isBlank() || !new File(path).exists() ? null : new File(path);
	}

	/** The logo's picture for printouts, or null: the desktop's file, or on the server the one the studio uploaded. */
	public byte[] logoImage () {
		if ( Core.Databases.Studio.onServer() ) return Core.Databases.Studio.current().store().logo();
		File logo = studioLogo();
		try {
			return logo == null ? null : java.nio.file.Files.readAllBytes(logo.toPath());
		} catch ( IOException e ) {
			return null; // a missing or unreadable logo shouldn't stop the report
		}
	}

	public void setStudioLook ( String color, File logo ) throws IOException, AppWarning {
		saveField(STUDIO_COLOR, color, true);
		saveField(STUDIO_LOGO, logo == null ? "" : logo.getPath(), true);
		save();
	}

	public void setStudio ( String name, String address ) throws IOException, AppWarning {
		saveField(STUDIO_NAME, name.strip(), true);
		saveField(STUDIO_ADDRESS, address == null ? "" : address.strip(), true);
		save();
	}

	/** The age from which students sign and upload for themselves (18 unless the studio changed it). */
	public int adultAge () {
		String age = getFieldValue(ADULT_AGE);
		return age == null || !age.matches("\\d{1,2}") ? 18 : Integer.parseInt(age);
	}

	/** The studio's tax ID for year-end statements; blank when not set. */
	public String taxID () { String id = getFieldValue(TAX_ID); return id == null ? "" : id; }

	public void setTaxID ( String id ) throws IOException, AppWarning {
		String clean = id == null ? "" : id.strip();
		if ( !clean.matches("[A-Za-z0-9 .-]{0,30}") ) throw new AppWarning("Enter the tax ID with letters, numbers and dashes only (up to 30).");
		saveField(TAX_ID, clean, false);
	}

	public void setAdultAge ( int age ) throws IOException, AppWarning {
		if ( age < 16 || age > 21 ) throw new AppWarning("Choose an age from 16 to 21.");
		saveField(ADULT_AGE, String.valueOf(age), false);
	}

	/** The website embeds turned on ("schedule", "trial"); none when never set. */
	public java.util.List<String> embeds () {
		String embeds = getFieldValue(EMBEDS);
		return embeds == null || embeds.isBlank() ? java.util.List.of() : java.util.List.of(embeds.split(","));
	}

	public void setEmbeds ( java.util.List<String> embeds ) throws IOException, AppWarning {
		saveField(EMBEDS, String.join(",", embeds), false);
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
