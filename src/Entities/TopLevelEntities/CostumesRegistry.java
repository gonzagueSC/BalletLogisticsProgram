package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.ProductionCostumesRegistry;
import Entities.ObjectEntities.ProductionEntity;
import Entities.ObjectEntities.StudentEntity;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.*;

import static Core.Utilities.DataConstants.*;

/** Every costume piece in storage: its ID (chosen by the admin), name, piece type, measurements and notes. */
public class CostumesRegistry extends SimpleRegistry {

	protected static final String format = "COSTUME-%04d";

	public static final EntityField[] ENTITY_FIELDS = {
		   NAME, TYPE, HEIGHT, GIRTH, WAIST, HIPS, BUST_CHEST, INSEAM, SLEEVE_LENGTH, NECK, BACK_LENGTH, SHOE_SIZE, NOTES
	};

	private static final File COSTUMES_REGISTRY = FilePaths.Costumes;

	public CostumesRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(COSTUMES_REGISTRY, ENTITY_FIELDS, format);

	}

	/** The ID the creation form suggests. */
	public String suggestID () {

		return getNextID(format);

	}

	public boolean idTaken ( String id ) {

		return getOrderedIDs().stream().anyMatch(id.trim()::equalsIgnoreCase);

	}

	/** fields holds the name, type, measurements and notes; blank measurements are left empty. */
	public String createCostume ( String id, Map<EntityField, String> fields ) throws AppWarning, IOException {

		String trimmed = id == null ? "" : id.trim();

		if ( trimmed.isEmpty() ) throw new AppWarning("Enter an ID for the costume.");
		if ( idTaken(trimmed) ) throw new AppWarning("A costume with the ID " + trimmed + " already exists.");

		return this.createNewEntry(trimmed, blanksAsEmpty(fields));

	}

	public void updateCostume ( String id, Map<EntityField, String> fields ) throws AppWarning, IOException {

		for ( Map.Entry<EntityField, String> field : blanksAsEmpty(fields).entrySet() )
			this.changeRegisterValue(id, field.getKey(), field.getValue(), false);

	}

	private static Map<EntityField, String> blanksAsEmpty ( Map<EntityField, String> fields ) {

		Map<EntityField, String> cleaned = new HashMap<>();
		fields.forEach(( field, value ) -> cleaned.put(field, value == null || value.isBlank() ? null : value.trim()));
		return cleaned;

	}

	/** "ID · Name (Type)" for lists. */
	public String label ( String id ) {

		return id + " · " + getFieldValue(id, NAME) + " (" + getFieldValue(id, TYPE) + ")";

	}

	public long countOfType ( String typeName ) {

		return getOrderedIDs().stream().filter(id -> typeName.equalsIgnoreCase(getFieldValue(id, TYPE))).count();

	}

	/** "Production: Student (Role)" for each place the costume is assigned. */
	public List<String> whereAssigned ( String costumeID ) {

		List<String> places = new ArrayList<>();
		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);

		for ( String productionName : productions.getAllProductions() ) {

			ProductionCostumesRegistry assignments = productions.read(productionName, ProductionEntity::getCostumeAssignments, null);
			if ( assignments == null ) continue;

			for ( String a : assignments.forCostume(costumeID) )
				places.add(productionName + ": " + students.getDisplay(assignments.getFieldValue(a, STUDENT))
					   + " (" + assignments.getFieldValue(a, ROLE) + ")");

		}

		return places;

	}

	/** Deletes the costume and takes it off everyone it was assigned to. */
	public void deleteCostume ( String costumeID ) throws Exception {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);

		for ( String productionName : productions.getAllProductions() ) {

			ProductionCostumesRegistry assignments = productions.getProduction(productionName).getCostumeAssignments();
			for ( String a : assignments.forCostume(costumeID) ) assignments.unassign(a);

		}

		this.deleteRegister(costumeID);

	}

	/** The student's measurements that are filled in. */
	public static Map<EntityField, Double> measurementsOf ( StudentEntity student ) {

		String[] info = student.getInfo();
		Map<EntityField, Double> found = new HashMap<>();

		for ( int i = 0; i < MEASUREMENT_FIELDS.length; i++ ) {

			int index = Arrays.asList(StudentEntity.INFO_ORDER).indexOf(MEASUREMENT_FIELDS[i]);

			try {

				double value = Double.parseDouble(info[index]);
				if ( value >= 0 ) found.put(MEASUREMENT_FIELDS[i], value);

			} catch ( RuntimeException e ) {

				// blank or unparseable: not measured

			}

		}

		return found;

	}

	/** How far a costume is from the student on the measurements its piece type uses; null when none can be compared. */
	public Double fitDistance ( String costumeID, Map<EntityField, Double> student ) {

		EntityField[] fitted = EntityMapper.get(PieceTypesRegistry.class).measurementsOf(getFieldValue(costumeID, TYPE));
		if ( fitted.length == 0 ) fitted = MEASUREMENT_FIELDS; // type deleted or never fitted: compare whatever both have

		double total = 0;
		int compared = 0;

		for ( EntityField field : fitted ) {

			Double costume = getFieldValue(costumeID, field);
			Double body = student.get(field);

			if ( costume != null && body != null ) {

				total += Math.abs(costume - body);
				compared++;

			}

		}

		return compared == 0 ? null : total / compared;

	}

	/** Candidates closest-fitting first; costumes that can't be compared keep their order after the ranked ones. */
	public List<String> rankByFit ( List<String> candidates, Map<EntityField, Double> student ) {

		Map<String, Double> distance = new HashMap<>();
		for ( String id : candidates ) distance.put(id, fitDistance(id, student));

		List<String> ranked = new ArrayList<>(candidates);
		ranked.sort(Comparator.comparing(distance::get, Comparator.nullsLast(Comparator.naturalOrder())));
		return ranked;

	}

}
