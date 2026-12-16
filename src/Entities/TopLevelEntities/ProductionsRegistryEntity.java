package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.ConflictChecker;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.ProductionEntity;
import Entities.ObjectEntities.StudentEntity;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static Core.Utilities.DataConstants.*;

/**
 * All productions: name and date in Productions/AllProductions. Each production's casts, roles, performances and
 * rehearsals live in its own folder named by its ID, so user-typed names never become file names.
 */
public class ProductionsRegistryEntity extends SimpleRegistry {
	
	public static final String format = "PRODUCTION-%04d";
	public static final EntityField[] ENTITY_FIELDS = { NAME, END_DATE };
	private static final DateTimeFormatter LIST_DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy");
	
	private final Map<String, ProductionEntity> loaded = new HashMap<>();
	
	public ProductionsRegistryEntity () throws IOException, IllegalClassFormatException, AppWarning {
		
		super(prepareFolder(), ENTITY_FIELDS, format);
		
	}
	
	// The earlier registry wrote an empty header file where the Productions folder belongs; clear it so the folder can exist.
	private static File prepareFolder () throws IOException {
		
		File folder = FilePaths.productionsFolder();
		var data = Core.Databases.Studio.data();
		if ( data.exists(folder) && !data.isFolder(folder) ) {
			try ( var lines = new java.io.BufferedReader(data.reader(folder)) ) {
				if ( lines.lines().count() <= 1 ) data.delete(folder);
			}
		}
		return FilePaths.productionsFile();
		
	}
	
	public boolean productionExists ( String productionName ) {
		
		return checkForRegister(NAME, productionName);
		
	}
	
	public void createProduction ( String productionName, String date ) throws AppWarning, IOException {
		
		if ( productionExists(productionName) ) throw new AppWarning("A production with that name already exists.");
		LocalDate day = Chronos.getStandardizedDate(date);
		Map<EntityField, String> values = new HashMap<>();
		values.put(NAME, productionName);
		values.put(END_DATE, day.toString());
		createNewEntry(values);
		
	}
	
	public ProductionEntity getProduction ( String productionName ) throws AppWarning, IOException, IllegalClassFormatException {
		
		String ID = getID(NAME, productionName);
		if ( ID == null ) throw new AppWarning("Production does not exist: " + productionName);
		ProductionEntity production = loaded.get(ID);
		if ( production == null ) {
			production = new ProductionEntity(ID, FilePaths.productionsFolder());
			loaded.put(ID, production);
		}
		return production;
		
	}
	
	public interface ProductionRead<T> { T apply ( ProductionEntity production ) throws Exception; }
	
	/** For screens: reads from a production, reporting any failure and returning the fallback instead. */
	public <T> T read ( String productionName, ProductionRead<T> read, T fallback ) {
		
		if ( productionName == null || productionName.isBlank() ) return fallback;
		try {
			return read.apply(getProduction(productionName));
		} catch ( Exception e ) {
			AppError.report(e);
			return fallback;
		}
		
	}
	
	/** Re-casts a student in a role (off the given casts, then back on them) and logs it on the student. */
	public void updateStudentRoles ( String studentID, String productionName, String role, String[] casts ) throws Exception {
		
		ProductionEntity production = getProduction(productionName);
		production.checkCostumesFit(studentID, role, casts); // before removing, so a refusal changes nothing
		production.removeStudentFromRole(studentID, role, casts);
		production.addStudentToRole(studentID, role, casts);
		EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID)
			   .addLog(String.format(StudentEntity.CastingFormat, Core.Utilities.Chronos.today(), role, Arrays.toString(casts)));
		
	}
	
	public List<String> getAllProductions () {
		
		return getAllOfField(NAME);
		
	}
	
	/** "Name MM/dd/yyyy" rows sorted by date. upcoming keeps today and later, past keeps today and earlier. */
	public String[] getProductionList ( boolean upcoming, boolean past ) {
		
		LocalDate today = Core.Utilities.Chronos.today();
		return getOrderedIDs().stream()
			   .map(ID -> getMapForID(ID))
			   .map(m -> Map.entry(m.get(NAME), LocalDate.parse(m.get(END_DATE))))
			   .filter(e -> upcoming ? !e.getValue().isBefore(today) : !past || !e.getValue().isAfter(today))
			   .sorted(Map.Entry.comparingByValue())
			   .map(e -> e.getKey() + " " + e.getValue().format(LIST_DATE))
			   .toArray(String[]::new);
		
	}
	
	private List<String> upcomingProductionNames () {
		
		return Arrays.stream(getProductionList(true, false)).map(row -> row.substring(0, row.length() - 11)).toList();
		
	}
	
	/** Rehearsals of upcoming productions on a date, as "name, date, start, end, studio, teacher, roles". */
	public String[] getRehearsalsOn ( String date ) throws AppWarning, IOException, IllegalClassFormatException {
		
		List<String> rehearsals = new ArrayList<>();
		for ( String name : upcomingProductionNames() ) {
			for ( String rehearsal : getProduction(name).getRehearsalLines() ) {
				if ( rehearsal.split(", ")[1].equals(date) ) rehearsals.add(rehearsal);
			}
		}
		return rehearsals.toArray(String[]::new);
		
	}
	
	/** Rehearsals that haven't started yet, as "production, name, date, start, end, studio, teacher, roles". */
	public String[] getAllUpcomingRehearsals () throws AppWarning, IOException, IllegalClassFormatException {
		
		List<String> rehearsals = new ArrayList<>();
		LocalDateTime now = Core.Utilities.Chronos.now();
		for ( String name : upcomingProductionNames() ) {
			for ( String rehearsal : getProduction(name).getRehearsalLines() ) {
				String[] r = rehearsal.split(", ");
				if ( !LocalDate.parse(r[1]).atTime(Chronos.getStandardizedTime(r[2])).isBefore(now) ) {
					rehearsals.add(name + ", " + rehearsal);
				}
			}
		}
		return rehearsals.toArray(String[]::new);
		
	}
	
	public void addRehearsal ( String productionName, String rehearsalName, String date, String studio, String teacher,
	                           String[] roles, String startTime, String endTime ) throws Exception {
		
		ConflictChecker.hasConflict(date, startTime, endTime, studio, teacher, roles);
		getProduction(productionName).addRehearsal(rehearsalName, date, startTime, endTime, studio, teacher, roles);
		
	}
	
	/** Removes a rehearsal given a row from getAllUpcomingRehearsals. */
	public void removeRehearsal ( String row ) throws AppWarning, IOException, IllegalClassFormatException {
		
		String productionName = row.split(", ")[0];
		getProduction(productionName).removeRehearsalLine(row.substring(productionName.length() + 2));
		
	}
	
}
