package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Reports.Report;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Each admin's private report presets: which report, the preset's name, and the choices (columns, filters, sort,
 * grouping, language) as JSON. Presets hold choices, never data, so every print reads the data fresh.
 */
public class ReportPresetsRegistry extends SimpleRegistry {

	public static final String DEFAULT_PRESET = "My default";

	private static final ObjectMapper JSON = new ObjectMapper();

	public ReportPresetsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.reportPresets(), new EntityField[]{ OWNER, REPORT, NAME, SETTINGS }, "PRESET-%05d");

	}

	/** This admin's preset names for a report, "My default" first even before it's saved. */
	public List<String> names ( String owner, String report ) {

		List<String> names = new java.util.ArrayList<>(List.of(DEFAULT_PRESET));
		for ( String id : mine(owner, report) ) if ( !DEFAULT_PRESET.equals(getFieldValue(id, NAME)) ) names.add(getFieldValue(id, NAME));
		return names;

	}

	/** The saved choices, or null when this admin hasn't saved that preset yet. */
	public Report.Settings load ( String owner, String report, String name ) {

		String id = find(owner, report, name);
		if ( id == null ) return null;
		try {
			return JSON.readValue((String) getFieldValue(id, SETTINGS), Report.Settings.class);
		} catch ( IOException e ) {
			return null; // an unreadable preset falls back to the report's defaults
		}

	}

	public void save ( String owner, String report, String name, Report.Settings settings ) throws AppWarning, IOException {

		String json = JSON.writeValueAsString(settings);
		String id = find(owner, report, name);
		if ( id != null ) {
			changeRegisterValue(id, SETTINGS, json, false);
			return;
		}
		Map<EntityField, String> preset = new HashMap<>();
		preset.put(OWNER, owner);
		preset.put(REPORT, report);
		preset.put(NAME, name);
		preset.put(SETTINGS, json);
		createNewEntry(preset);

	}

	public void delete ( String owner, String report, String name ) throws AppWarning, IOException {

		String id = find(owner, report, name);
		if ( id != null ) deleteRegister(id);

	}

	private List<String> mine ( String owner, String report ) {

		return getOrderedIDs().stream().filter(id -> owner.equals(getFieldValue(id, OWNER)) && report.equals(getFieldValue(id, REPORT))).toList();

	}

	private String find ( String owner, String report, String name ) {

		return mine(owner, report).stream().filter(id -> name.equals(getFieldValue(id, NAME))).findFirst().orElse(null);

	}

}
