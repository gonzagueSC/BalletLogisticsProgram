package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.HashMap;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/** Company ranks (Trainee, Apprentice, Company…), separate from class levels; list order is lowest first, highest last. */
public class CompanyRanksRegistry extends SimpleRegistry {

	private static final String format = "RANK-%04d";

	public CompanyRanksRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.companyRanks(), new EntityField[]{ NAME }, format);

	}

	public List<String> names () { return getAllOfField(NAME); }

	/** Position from the bottom: -1 for no rank, 0 for the lowest, and so on. */
	public int order ( String rankName ) { return rankName == null ? -1 : names().indexOf(rankName); }

	public String createRank ( String name ) throws AppWarning, IOException {

		if ( name.isBlank() ) throw new AppWarning("Enter a rank name.");
		if ( names().stream().anyMatch(name.strip()::equalsIgnoreCase) ) throw new AppWarning("A rank with that name already exists.");
		HashMap<EntityField, String> rank = new HashMap<>();
		rank.put(NAME, name.strip());
		List<String> IDs = getOrderedIDs();
		return createNewEntry(String.format(format, IDs.isEmpty() ? 1 : getNumberFromID(IDs.getLast()) + 1), rank);

	}

	/** Refuses while students hold the rank; otherwise removes it and closes the gap so the order stays intact. */
	public void deleteRank ( String rankID ) throws Exception {

		String name = getFieldValue(rankID, NAME);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		long holding = 0;
		for ( String id : students.getOrderedIDs() ) if ( name.equals(students.getStudent(id).getFieldValue(COMPANY_RANK)) ) holding++;
		if ( holding > 0 ) throw new AppWarning(holding + (holding == 1 ? " student holds" : " students hold") + " this rank. Place them elsewhere first.");
		int n = getNumberFromID(rankID);
		while ( complexEntityData.containsKey(getIDFromNumber(n + 1)) ) {
			swapRegisters(getIDFromNumber(n), getIDFromNumber(n + 1));
			n++;
		}
		deleteRegister(getIDFromNumber(n));

	}

}
