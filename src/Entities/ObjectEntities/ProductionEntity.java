package Entities.ObjectEntities;

import Core.Databases.JSONObjectEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Core.Utilities.Globals;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.LocalDate;
import java.util.*;
import static Core.Utilities.DataConstants.*;

public class ProductionEntity extends JSONObjectEntity {
	
	private static final EntityField[] FIELDS = { NAME, START_DATE, END_DATE };
	
	@Override
	protected EntityField[] fields () { return FIELDS; }
	
	private final CastRegistry castsRegistry;
	private final PerformanceRegistry performancesRegistry;
	private final RolesEntity rolesEntity;
	private final RehearsalsRegistry rehearsalsEntity;
	private final ProductionCostumesRegistry costumesRegistry;
	
	@SuppressWarnings("All")
	private final File productionsFolder;
	
	public ProductionEntity ( String ID, File productionsRoot ) throws IOException, IllegalClassFormatException, AppWarning {
		
		// each production gets its own folder, named by ID so user-typed names never become paths
		super("Production", new File(productionsRoot, ID));
		productionsFolder = new File(productionsRoot, ID);
		
		castsRegistry = new CastRegistry(productionsFolder);
		rolesEntity = new RolesEntity(productionsFolder);
		performancesRegistry = new PerformanceRegistry(productionsFolder);
		rehearsalsEntity = new RehearsalsRegistry(productionsFolder);
		costumesRegistry = new ProductionCostumesRegistry(productionsFolder);
		
	}
	
	@SuppressWarnings("unused")
	public List<String> getAllCasts () {
		
		return this.castsRegistry.getAllCastNames();
		
	}
	
	@SuppressWarnings("unused")
	public List<String> getAllPerformances () {
		
		return this.performancesRegistry.getAllPerformanceNames();
		
	}
	
	@SuppressWarnings("unused")
	public List<String> getAllRoles () throws IOException, AppWarning {
		
		return rolesEntity.getAllRoles();
		
	}
	
	@SuppressWarnings("unused")
	public Map<String, Map<String, String>> getAllRehearsals () {
		
		return this.rehearsalsEntity.getRehearsals();
		
	}
	
	@SuppressWarnings("unused")
	public CastRegistry getCastsRegistry () {
		
		return this.castsRegistry;
		
	}
	
	@SuppressWarnings("unused")
	public PerformanceRegistry getPerformancesRegistry () {
		
		return this.performancesRegistry;
		
	}
	
	@SuppressWarnings("unused")
	public RehearsalsRegistry getRehearsalsRegistry () {
		
		return this.rehearsalsEntity;
	}
	
	@SuppressWarnings("unused")
	public void addPerformance ( String performanceName ) throws IOException, AppWarning {
		
		String ID = this.performancesRegistry.addPerformance(performanceName);
		this.performancesRegistry.loadRoles(ID, this.rolesEntity.getAllRoles());
		
	}
	
	@SuppressWarnings("unused")
	public void addRole ( String roleName ) throws IllegalClassFormatException, IOException, AppWarning {
		
		this.rolesEntity.addRole(roleName);
		this.performancesRegistry.addRoles(roleName);
		castsRegistry.addRole(roleName);
		
	}
	
	@SuppressWarnings("unused")
	public void addCast ( String castName ) throws IOException, AppWarning {
		
		castsRegistry.addCast(castName);
		
	}
	
	@SuppressWarnings("unused")
	public void addRehearsal ( String rehearsalName, String timeStart, String timeEnd, String date ) throws IOException, AppWarning {
		
		this.rehearsalsEntity.setUpRehearsal(rehearsalName, timeStart, timeEnd, date);
		
	}
	
	@SuppressWarnings("unused")
	public void addPerformance(String performanceName, String date) throws Exception {
	
		String ID = this.performancesRegistry.addPerformance(performanceName, date);
		
		this.performancesRegistry.loadRoles(ID, this.rolesEntity.getAllRoles());
		
		this.checkForChange(date, true);
	
	}
	
	@SuppressWarnings("unused")
	public void removePerformance ( String performanceName ) throws Exception {
		
		LocalDate performanceDate = this.performancesRegistry.getFieldValue(this.performancesRegistry.getPerformanceID(performanceName), DATE);
		
		this.performancesRegistry.removePerformance(performanceName);
		
		this.checkForChange(performanceDate.toString(), false);
		
	}
	
	@SuppressWarnings("unused")
	public void removeRehearsal ( String rehearsalName, String timeStart, String timeEnd, String date ) throws AppWarning, IOException {
		
		this.rehearsalsEntity.removeRehearsal(this.rehearsalsEntity.getRehearsal(rehearsalName, timeStart, timeEnd,
			   date));
		
	}
	
	@SuppressWarnings("unused")
	public void removeCast ( String castName ) throws IOException, AppWarning {
		
		this.castsRegistry.removeCast(castName);
		
		this.performancesRegistry.removeCasts(castName);
		
	}
	
	@SuppressWarnings("unused")
	public Map<EntityField, String> getRehearsal ( String name, String timeStart, String timeEnd, String date ) throws AppWarning {
		
		return this.rehearsalsEntity.getRehearsal(name, timeStart, timeEnd, date);
		
	}
	
	@SuppressWarnings("unused")
	public Map<String, String> getCast ( String castName ) throws AppWarning {
		
		return this.castsRegistry.getCast(castName);
		
	}
	
	@SuppressWarnings("unused")
	public String getPerformanceID ( String performanceName ) throws AppWarning {
		
		return this.performancesRegistry.getPerformanceID(performanceName);
		
	}
	
	@SuppressWarnings("unused")
	public void changeRoleName ( String oldRole, String newRole ) throws AppError, AppWarning, IOException {
		
		this.rolesEntity.changeRole(oldRole, newRole);
		
		this.castsRegistry.editRoleName(oldRole, newRole);
		
		this.performancesRegistry.editRole(oldRole, newRole);
		
		this.rehearsalsEntity.changeRole(oldRole, newRole);
		
		this.costumesRegistry.renameRole(oldRole, newRole);
		
	}
	
	@SuppressWarnings("unused")
	public void removeRole ( String roleName ) throws IllegalClassFormatException, IOException, AppError, AppWarning {
		
		this.rolesEntity.removeRole(roleName);
		
		this.castsRegistry.removeRole(roleName);
		
		this.performancesRegistry.removeRole(roleName);
		
		this.rehearsalsEntity.removeRole(roleName);
		
		this.costumesRegistry.removeRole(roleName);
		
	}
	
	public void checkForChange(String date, boolean adding) throws Exception {
		
		LocalDate startDate = this.getFieldValue(START_DATE);
		LocalDate endDate = this.getFieldValue(END_DATE);
		LocalDate providedDate = Chronos.getStandardizedDate(date);
		if ( startDate == null || endDate == null ) { // a production made without its date range (on the web): start one, or there's nothing to shrink
			if ( adding ) {
				if ( startDate == null ) this.saveField(START_DATE, date, false);
				if ( endDate == null ) this.saveField(END_DATE, date, false);
			}
			return;
		}
		
		boolean dateIsBefore = !providedDate.isAfter(startDate);
		boolean dateIsAfter = !providedDate.isBefore(endDate);
		
		boolean requiresChange = (dateIsAfter || dateIsBefore);
		
		if (requiresChange) {
			
			if (adding) {
				
				if (dateIsBefore) {
					
					this.saveField(START_DATE, date, false);
					return;
					
				} else {
					
					this.saveField(END_DATE, date, false);
					return;
					
				}
				
			} else {
			
				List<String> performanceDates = this.performancesRegistry.getAllOfField(DATE);
				
				LocalDate target = Chronos.getStandardizedDate(this.getFieldValue((dateIsBefore)?END_DATE:START_DATE));
				
				int currentDistance = Chronos.unitsBetween(target.toString(), providedDate.toString(), Globals.MINUTES);
				
				for (String performanceDate: performanceDates) {
				
					int newDistance = Chronos.unitsBetween(performanceDate, providedDate.toString(), Globals.MINUTES);
					
					if (currentDistance > newDistance) {
						
						currentDistance = newDistance;
						
						target = Chronos.getStandardizedDate(performanceDate);
						
					}
				
				}
				
				this.saveField((dateIsBefore)?START_DATE:END_DATE, Chronos.standardizeDate(target), false);
			
			}
			
		}
		
	}
	
	
	private static final java.time.format.DateTimeFormatter PERFORMANCE_TIME =
		   java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a", Locale.ENGLISH);
	
	public boolean castExists ( String castName ) { return getAllCasts().contains(castName); }
	
	public boolean roleExists ( String roleName ) throws IOException, AppWarning { return getAllRoles().contains(roleName); }
	
	public boolean performanceExists ( String performanceName ) { return getAllPerformances().contains(performanceName); }
	
	/** Adds a performance at a date and time, with every role uncast ("None"). */
	public void addPerformance ( String performanceName, java.time.LocalDateTime when ) throws IOException, AppWarning {
		
		String ID = this.performancesRegistry.addPerformance(performanceName);
		this.performancesRegistry.changeRegisterValue(ID, DATE, when.toLocalDate().toString(), true);
		this.performancesRegistry.changeRegisterValue(ID, START_TIME, when.toLocalTime().toString(), false);
		this.performancesRegistry.loadRoles(ID, this.rolesEntity.getAllRoles());
		
	}
	
	/** "name, MM/dd/yyyy hh:mm a" per performance, in the order they were added. */
	public String[] getPerformanceLines () {
		
		List<String> lines = new ArrayList<>();
		for ( String ID : performancesRegistry.getOrderedIDs() ) {
			Map<String, String> p = performancesRegistry.getDataMap().get(ID);
			String when = p.get(DATE.getName()) == null ? "" : ", " + java.time.LocalDate.parse(p.get(DATE.getName()))
				   .atTime(Chronos.getStandardizedTimeOrNull(p.get(START_TIME.getName()))).format(PERFORMANCE_TIME);
			lines.add(p.get(Core.Databases.ListRegistry.ENTRY_NAME.getName()) + when);
		}
		return lines.toArray(String[]::new);
		
	}
	
	/** The cast playing a role in a performance, or "None". */
	public String getCastFor ( String performanceName, String role ) throws AppWarning {
		
		String cast = performancesRegistry.getEntryValue(performancesRegistry.getPerformanceID(performanceName), role);
		return cast == null ? "None" : cast;
		
	}
	
	public void setCastFor ( String performanceName, String role, String cast ) throws AppWarning, IOException {
		
		performancesRegistry.assignCast(performancesRegistry.getPerformanceID(performanceName), role, "None".equals(cast) ? null : cast);
		
	}
	
	public ProductionCostumesRegistry getCostumeAssignments () {
		
		return costumesRegistry;
		
	}
	
	/** Who already wears this costume in a cast the student dances this role in, or null when it is free for them. */
	public String costumeClash ( String costumeID, String role, String studentID ) {
		
		return clashIn(costumeID, studentID, new HashSet<>(List.of(getCastsByStudentRole(studentID, role))));
		
	}
	
	/** Who else wears this costume in one of these casts, or null. */
	private String clashIn ( String costumeID, String studentID, Set<String> mine ) {
		
		for ( String assignment : costumesRegistry.forCostume(costumeID) ) {
			
			String other = costumesRegistry.getFieldValue(assignment, STUDENT);
			String otherRole = costumesRegistry.getFieldValue(assignment, ROLE);
			
			if ( other.equals(studentID) ) continue;
			
			for ( String cast : getCastsByStudentRole(other, otherRole) ) {
				
				if ( mine.contains(cast) )
					return Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getDisplay(other)
						   + " (" + otherRole + ", " + cast + ")";
				
			}
			
		}
		
		return null;
		
	}
	
	/** Gives a student a costume piece for a role, unless someone in one of their casts already wears it. */
	public String assignCostume ( String role, String studentID, String costumeID, String notes ) throws AppWarning, IOException {
		
		for ( String assignment : costumesRegistry.forStudent(role, studentID) )
			if ( costumeID.equals(costumesRegistry.getFieldValue(assignment, COSTUME)) )
				throw new AppWarning(costumeID + " is already assigned to this student for " + role + ".");
		
		String clash = costumeClash(costumeID, role, studentID);
		
		if ( clash != null ) throw new AppWarning(costumeID + " is already worn by " + clash + ".");
		
		return costumesRegistry.assign(role, studentID, costumeID, notes);
		
	}
	
	/** Every student cast in a role, across all casts. */
	public String[] getStudentsByRole ( String role ) {
		
		Set<String> students = new LinkedHashSet<>();
		for ( String castID : castsRegistry.getOrderedIDs() ) students.addAll(castsRegistry.getStudents(castID, role));
		return students.toArray(String[]::new);
		
	}
	
	public String[] getCastsByStudentRole ( String studentID, String role ) {
		
		List<String> casts = new ArrayList<>();
		for ( String castID : castsRegistry.getOrderedIDs() ) {
			if ( castsRegistry.getStudents(castID, role).contains(studentID) ) casts.add(castsRegistry.getEntryValue(castID, Core.Databases.ListRegistry.ENTRY_NAME.getName()));
		}
		return casts.toArray(String[]::new);
		
	}
	
	public void addStudentToRole ( String studentID, String role, String[] casts ) throws AppWarning, IOException {
		
		checkCostumesFit(studentID, role, casts);
		
		for ( String cast : casts ) castsRegistry.castStudent(castsRegistry.getCastID(cast), role, studentID);
		
	}
	
	/** Refuses casts where one of the student's costume pieces for this role is already worn by someone else. */
	public void checkCostumesFit ( String studentID, String role, String[] casts ) throws AppWarning {
		
		Set<String> wanted = new HashSet<>(List.of(casts));
		
		for ( String assignment : costumesRegistry.forStudent(role, studentID) ) {
			
			String costumeID = costumesRegistry.getFieldValue(assignment, COSTUME);
			String clash = clashIn(costumeID, studentID, wanted);
			
			if ( clash != null )
				throw new AppWarning(Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class)
					   .getDisplay(studentID) + " can't be cast there: their costume " + costumeID + " is already worn by "
					   + clash + ". Unassign it from one of them first.");
			
		}
		
	}
	
	/** Replaces the student's casts for a role, refusing (with nothing changed) if it would double-book a costume. */
	public void setCasts ( String studentID, String role, String[] casts ) throws Exception {
		
		checkCostumesFit(studentID, role, casts);
		String[] before = getCastsByStudentRole(studentID, role);
		removeStudentFromRole(studentID, role, getAllCasts().toArray(String[]::new));
		addStudentToRole(studentID, role, casts);
		logCastChange(studentID, role, before, getCastsByStudentRole(studentID, role));
		
	}
	
	/** Takes the student out of the role in every cast; their costume pieces for it go back to storage. */
	public void takeOffRole ( String studentID, String role ) throws Exception {
		
		String[] before = getCastsByStudentRole(studentID, role);
		removeStudentFromRole(studentID, role, getAllCasts().toArray(String[]::new));
		for ( String assignment : costumesRegistry.forStudent(role, studentID) ) costumesRegistry.unassign(assignment);
		logCastChange(studentID, role, before, new String[0]);
		
	}
	
	/** Writes the switch or removal on the student's log, which the Teacher Panel shows. */
	private void logCastChange ( String studentID, String role, String[] before, String[] after ) throws Exception {
		
		String line = StudentEntity.castChangeLog(role, before, after);
		if ( line != null )
			Core.Databases.EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent(studentID).addLog(line);
		
	}
	
	/** Takes a student off a role in the given casts; casts or roles they aren't in are skipped. */
	public void removeStudentFromRole ( String studentID, String role, String[] casts ) throws AppWarning, IOException {
		
		for ( String cast : casts ) {
			String castID = castsRegistry.getCastID(cast);
			if ( castID != null ) castsRegistry.uncastStudent(castID, role, studentID);
		}
		
	}
	
	public void addRehearsal ( String name, String date, String startTime, String endTime, String studio, String teacher,
	                           String[] roles ) throws IOException, AppWarning {
		
		Map<EntityField, String> fields = new HashMap<>();
		fields.put(NAME, name);
		fields.put(DATE, date);
		fields.put(START_TIME, startTime);
		fields.put(END_TIME, endTime);
		fields.put(LOCATION, studio);
		fields.put(TEACHER, teacher);
		fields.put(CAST, String.join("|", roles));
		rehearsalsEntity.createNewEntry(fields);
		
	}
	
	/** "name, date, start, end, studio, teacher, roles joined with |" per rehearsal. */
	public List<String> getRehearsalLines () {
		
		List<String> lines = new ArrayList<>();
		for ( String ID : rehearsalsEntity.getOrderedIDs() ) lines.add(rehearsalLine(ID));
		return lines;
		
	}
	
	private String rehearsalLine ( String ID ) {
		
		Map<EntityField, String> r = rehearsalsEntity.getMapForID(ID);
		return String.join(", ", r.get(NAME), r.get(DATE), SchedulesRegistry.displayTime(r.get(START_TIME)),
			   SchedulesRegistry.displayTime(r.get(END_TIME)), r.get(LOCATION), r.get(TEACHER), Objects.toString(r.get(CAST), ""));
		
	}
	
	public void removeRehearsalLine ( String line ) throws AppWarning, IOException {
		
		for ( String ID : rehearsalsEntity.getOrderedIDs() ) {
			if ( rehearsalLine(ID).equals(line) ) {
				rehearsalsEntity.removeRehearsal(ID);
				return;
			}
		}
		
	}
	
}
