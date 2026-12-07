package control;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import Core.ComposedObjects.Alert;
import Core.ComposedObjects.Form;
import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Databases.EntityMapper;
import Core.Swing.Dialog;
import Core.Swing.TextField;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Entities.ObjectEntities.ProductionEntity;
import Entities.ObjectEntities.StudentEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.PieceTypesRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;

import static Core.Utilities.DataConstants.*;
import static control.Payload.*;
import static control.ViewConstants.*;

/** "New X" dialogs: text fields, a duplicate check, a save, and where to go after saving. */
public final class FormDialogs {

	private static final String DATE_HINT = "MM/dd/yyyy";

	/** The save itself; values are keyed by field label. An AppWarning's message is shown to the user. */
	public interface Save { void run ( Map<String, String> values ) throws Exception; }

	record Field( String label, String placeholder, boolean required, String[] options, boolean toggle ) { }

	/** Says whether a value is already taken. */
	public interface Check { boolean test ( String value ) throws Exception; }
	
	private record Unique( String label, Check exists, String message ) { }

	/** Everything a form can vary, as a dialog here or as a page in FormScreens; unset parts are left out. */
	public static final class Spec {

		final String title;
		final List<Field> fields = new ArrayList<>();
		private final List<Unique> uniques = new ArrayList<>();
		private final Map<String, String> values = new HashMap<>();
		private Save save;
		private String failLabel, failMessage;
		private Payload then;
		String buttonText;
		Core.Swing.Icons buttonIcon;
		boolean requiredMarks = true;
		Payload back, menu;
		String cornerText;
		Runnable corner;
		Core.Utilities.Theme.ButtonStyle cornerStyle = Core.Utilities.Theme.ButtonStyle.NAVIGATION;

		private Spec ( String title ) { this.title = title; }

		/** A required field; left blank it shows "Enter a <label>." */
		public Spec field ( String label ) { return field(label, null); }

		public Spec field ( String label, String placeholder ) { fields.add(new Field(label, placeholder, true, null, false)); return this; }

		public Spec optional ( String label, String placeholder ) { fields.add(new Field(label, placeholder, false, null, false)); return this; }
		
		/** A dropdown of options. */
		public Spec choice ( String label, String... options ) { fields.add(new Field(label, null, true, options, false)); return this; }

		/** A dropdown that may be left on its blank first option. */
		public Spec optionalChoice ( String label, String... options ) { fields.add(new Field(label, null, false, options, false)); return this; }
		
		/** An on/off switch; its value is "true" or "false". */
		public Spec toggle ( String label ) { fields.add(new Field(label, null, false, null, true)); return this; }

		/** Fills a field in when the dialog opens. */
		public Spec value ( String label, String value ) { values.put(label, value); return this; }

		/** Refuses the save when exists says the value is taken. */
		public Spec unique ( String label, Check exists, String message ) {

			uniques.add(new Unique(label, exists, message));
			return this;

		}

		public Spec save ( Save save ) { this.save = save; return this; }

		/** What a failed save shows: under a field, or as a popup when label is null. With a label and no message, an AppWarning's own message goes under that field. */
		public Spec onFail ( String label, String message ) { this.failLabel = label; this.failMessage = message; return this; }

		public Spec then ( Payload then ) { this.then = then; return this; }

		/** The save button's text and icon. */
		public Spec button ( String text, Core.Swing.Icons icon ) { this.buttonText = text; this.buttonIcon = icon; return this; }

		/** Hides the required-field marks (for short forms like logging in). */
		public Spec noRequiredMarks () { this.requiredMarks = false; return this; }

		/** Pages only: the header's back button, or its menu button. */
		public Spec back ( Payload back ) { this.back = back; return this; }

		public Spec menu ( Payload menu ) { this.menu = menu; return this; }

		/** Pages only: a button in the header's right corner. */
		public Spec corner ( String text, Runnable action ) { this.cornerText = text; this.corner = action; return this; }

		public Spec corner ( String text, Core.Utilities.Theme.ButtonStyle style, Runnable action ) { this.cornerStyle = style; return corner(text, action); }

	}

	public static Spec form ( String title ) {

		return new Spec(title);

	}

	// ---- the same forms on the web ----

	private static final ScopedValue<Spec[]> CAPTURE = ScopedValue.newInstance();

	/**
	 * Runs a form method (newStudio, recordPayment…) and returns its form instead of opening a window, so the web server
	 * shows and saves the very same form; null when the method didn't build one.
	 */
	public static Spec capture ( Runnable opener ) {

		Spec[] box = new Spec[1];
		ScopedValue.where(CAPTURE, box).run(opener);
		return box[0];

	}

	/** A field as the web shows it. */
	public record WebField( String label, String placeholder, boolean required, List<String> options, boolean toggle, String value ) {

		public boolean password () { return label.toLowerCase().contains("password"); }

	}

	/** The form's title, save button text and fields, with the values it starts with. */
	public static List<WebField> fields ( Spec spec ) {

		List<WebField> out = new ArrayList<>();
		for ( Field f : spec.fields )
			out.add(new WebField(f.label(), f.placeholder(), f.required(), f.options() == null ? null : List.of(f.options()), f.toggle(), spec.values.get(f.label())));
		return out;

	}

	public static String title ( Spec spec ) { return spec.title; }

	public static String buttonText ( Spec spec ) { return spec.buttonText == null ? "Save" : spec.buttonText; }

	/**
	 * What a save came to: nothing wrong, errors under fields (by label), or one message for the whole form. refused is
	 * true when the save itself turned the values down (not just a blank or duplicate field).
	 */
	public record Outcome( Map<String, String> fieldErrors, String error, boolean refused ) {

		public boolean saved () { return fieldErrors.isEmpty() && error == null; }

	}

	/** Checks required fields and duplicates, then saves; the desktop and the web both go through this. */
	public static Outcome submit ( Spec spec, Map<String, String> values ) {

		Map<String, String> errors = new LinkedHashMap<>();
		for ( Field field : spec.fields ) {
			String value = values.get(field.label());
			if ( field.required() && (value == null || value.isBlank()) ) {
				errors.put(field.label(), "Enter a " + field.label().toLowerCase() + ".");
				return new Outcome(errors, null, false);
			}
		}
		try {
			for ( Unique unique : spec.uniques ) {
				if ( unique.exists().test(values.get(unique.label())) ) {
					errors.put(unique.label(), unique.message());
					return new Outcome(errors, null, false);
				}
			}
			spec.save.run(values);
			return new Outcome(errors, null, false);
		} catch ( Exception e ) {
			if ( e instanceof Core.Utilities.FieldWarning field && spec.fields.stream().anyMatch(f -> f.label().equals(field.field)) )
				errors.put(field.field, field.getMessage());
			else if ( spec.failMessage != null && spec.failLabel != null ) errors.put(spec.failLabel, spec.failMessage);
			else if ( spec.failLabel != null && e instanceof AppWarning ) errors.put(spec.failLabel, e.getMessage());
			else if ( spec.failMessage != null ) return new Outcome(errors, spec.failMessage, true);
			else if ( e instanceof AppWarning ) return new Outcome(errors, e.getMessage(), true);
			else {
				AppError.log(e);
				return new Outcome(errors, "Something went wrong while saving. Try again.", true);
			}
			return new Outcome(errors, null, true);
		}

	}

	public static FormDialog build ( Spec spec ) {

		if ( CAPTURE.isBound() ) { // the web server asked for the form itself
			CAPTURE.get()[0] = spec;
			return null;
		}

		int height = spec.fields.size() > 2 ? Dialog.DEFAULT_HEIGHT : FormDialog.SMALL_HEIGHT;
		int columns = spec.fields.size() > 5 ? 2 : 1;
		FormDialog dialog = new FormDialog(Main.frame, spec.title, spec.fields.size(), columns, Dialog.DEFAULT_WIDTH, height);

		Map<String, EntityField> inputs = fill(dialog.getForm(), spec);
		dialog.onSave(entered -> save(spec, dialog.getForm(), inputs, entered));
		dialog.show();

		return dialog;

	}

	/** Adds the spec's fields to an empty form, keyed by label. */
	static Map<String, EntityField> fill ( Form form, Spec spec ) {

		Map<String, EntityField> inputs = new LinkedHashMap<>();
		form.setRequireFields(spec.requiredMarks);
		if ( spec.buttonText != null ) form.changeSaveButtonText(spec.buttonText);
		if ( spec.buttonIcon != null ) form.changeSaveButtonIcon(spec.buttonIcon);

		try {

			for ( Field field : spec.fields ) {

				EntityField input = field.toggle() ? new EntityField(field.label(), Boolean.class) : new EntityField(field.label(), String.class);
				inputs.put(field.label(), input);
				if ( field.options() != null ) form.setOptions(input, field.options());
				form.addField(input);

				if ( field.placeholder() != null && form.getInput(input) instanceof TextField text ) text.setPlaceholder(field.placeholder());
				if ( form.getInput(input) instanceof Core.Swing.PasswordBox password ) password.onEnter(form::submit);
				if ( spec.values.get(field.label()) != null ) form.getInput(input).setValue(spec.values.get(field.label()));

			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		return inputs;

	}

	/** Checks required fields and duplicates, saves, then goes where the spec says. False keeps the form open. */
	static boolean save ( Spec spec, Form form, Map<String, EntityField> inputs, Map<EntityField, String> entered ) {

		Map<String, String> values = new HashMap<>();
		inputs.forEach(( label, input ) -> values.put(label, entered.get(input)));

		Outcome outcome = submit(spec, values);
		if ( !outcome.saved() ) {
			if ( outcome.refused() )
				for ( EntityField input : inputs.values() )
					if ( form.getInput(input) instanceof Core.Swing.PasswordBox password ) password.setValue(""); // never leave a refused password typed in
			outcome.fieldErrors().forEach(( label, message ) -> form.showError(inputs.get(label), message));
			if ( outcome.error() != null ) Prompt.error(form, outcome.error());
			return false;
		}

		if ( spec.then != null ) Main.Router.go(spec.then);

		return true;

	}

	/** A number typed in a field; a bad one is reported under that field. */
	private static double numberIn ( String label, String value, String message ) throws Core.Utilities.FieldWarning {

		try {
			return Double.parseDouble(value.strip().replace("$", ""));
		} catch ( NumberFormatException e ) {
			throw new Core.Utilities.FieldWarning(label, message);
		}

	}

	private static double number ( String value, String message ) throws AppWarning {

		try {

			return Double.parseDouble(value);

		} catch ( NumberFormatException e ) {

			throw new AppWarning(message);

		}

	}

	/** A duplicate check that counts a failed lookup as taken, so nothing is saved over it. */
	private static boolean taken ( java.util.concurrent.Callable<Boolean> check ) {
		
		try {
			
			return check.call();
			
		} catch ( Exception e ) {
			
			return true;
			
		}
		
	}
	
	private static ProductionEntity production ( String name ) throws Exception {

		return EntityMapper.get(ProductionsRegistryEntity.class).getProduction(name);

	}

	// The dialogs. A new one is a spec here.

	public static void newLevel () {

		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		String numbers = "Enter the hours and classes per week as numbers.";

		build(form("New Level")
			   .field("Level Name")
			   .field("Recommended Hours to be Promoted")
			   .field("Required Classes Per Week")
			   .unique("Level Name", levels::checkForLevel, "A level with that name already exists.")
			   .save(v -> levels.createLevel(v.get("Level Name"),
				   number(v.get("Recommended Hours to be Promoted"), numbers),
				   number(v.get("Required Classes Per Week"), numbers)))
			   .then(load(LEVEL_MANAGER_VIEW)));

	}

	public static void newStudio () {

		StudiosRegistry studios = EntityMapper.get(StudiosRegistry.class);

		build(form("New Studio")
			   .field("Studio Name")
			   .unique("Studio Name", studios::checkForStudio, "A studio with that name already exists.")
			   .field("Hourly Rate", "e.g. 25")
			   .save(v -> {
				   double rate = numberIn("Hourly Rate", v.get("Hourly Rate"), "Enter the hourly rate as a number.");
				   if ( rate < 0 ) throw new Core.Utilities.FieldWarning("Hourly Rate", "The hourly rate can’t be negative.");
				   studios.editStudioData(studios.createStudio(v.get("Studio Name")), PRICE, String.valueOf(rate));
			   })
			   .then(load(STUDIO_MANAGER_VIEW)));

	}

	public static void newTeacher () {

		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);

		build(form("New Teacher")
			   .field("Teacher Name")
			   .unique("Teacher Name", name -> teachers.checkForTeacher(TeachersRegistry.splitName(name)[0],
				   TeachersRegistry.splitName(name)[1]), "A teacher with that name already exists.")
			   .save(v -> teachers.createTeacher(TeachersRegistry.splitName(v.get("Teacher Name"))[0],
				   TeachersRegistry.splitName(v.get("Teacher Name"))[1]))
			   .then(load(TEACHER_MANAGER_VIEW)));

	}

	public static void newProduction () {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);

		build(form("New Production")
			   .field("Production Name")
			   .field("Production End", DATE_HINT)
			   .unique("Production Name", productions::productionExists, "A production with that name already exists.")
			   .save(v -> productions.createProduction(v.get("Production Name"), v.get("Production End")))
			   .onFail("Production End", "Enter a date, like 11/26/2026.")
			   .then(load(SHOW_DIRECTORY_VIEW)));

	}

	public static void newCast ( String productionName ) {

		build(form("New Cast")
			   .field("Cast Name")
			   .unique("Cast Name", name -> taken(() -> production(productionName).castExists(name)),
				   "A cast with that name already exists.")
			   .save(v -> production(productionName).addCast(v.get("Cast Name")))
			   .then(load(SHOW_VIEW, productionName)));

	}

	public static void newRole ( String productionName ) {

		build(form("New Role")
			   .field("Role Name")
			   .unique("Role Name", name -> taken(() -> production(productionName).roleExists(name)),
				   "A role with that name already exists.")
			   .save(v -> production(productionName).addRole(v.get("Role Name")))
			   .then(load(SHOW_VIEW, productionName)));

	}

	public static void pauseClass ( String classID, Runnable afterSave ) {

		build(form("Pause Class")
			   .optional("Start Date", DATE_HINT)
			   .optional("End Date", DATE_HINT)
			   .save(v -> {
				   String start = v.get("Start Date");
				   LocalDate startDate = start.isBlank() ? LocalDate.now() : Chronos.isValidDate(start);
				   EntityMapper.get(SchedulesRegistry.class).pauseClass(classID, startDate, Chronos.isValidDate(v.get("End Date")));
			   })
			   .onFail(null, "Enter the date as MM/DD/YYYY.")
			   .then(run(afterSave)));

	}

	// Costumes
	
	/** Asks for the piece type first, since it decides which measurements the costume form shows. */
	public static void newCostume () {
		
		String[] types = EntityMapper.get(PieceTypesRegistry.class).getTypeNames().toArray(String[]::new);
		
		Core.ComposedObjects.ChoiceDialog.single(Main.frame, "What kind of piece is it?", types, type -> type, type -> {
			if ( type == null ) return false;
			javax.swing.SwingUtilities.invokeLater(() -> costumeForm(type, null));
			return true;
		}).show();
		
	}
	
	public static void editCostume ( String costumeID ) {
		
		costumeForm(EntityMapper.get(CostumesRegistry.class).getFieldValue(costumeID, TYPE), costumeID);
		
	}
	
	/** New costume when editID is null; otherwise edits that costume (its ID and type stay). */
	/** The costume form for a piece type; the web opens it directly with the type picked. */
	public static void costumeForm ( String type, String editID ) {
		
		CostumesRegistry costumes = EntityMapper.get(CostumesRegistry.class);
		EntityField[] measured = EntityMapper.get(PieceTypesRegistry.class).measurementsOf(type);
		List<EntityField> all = Arrays.asList(MEASUREMENT_FIELDS);
		
		Spec spec = form(editID == null ? "New " + type : "Edit " + editID);
		
		if ( editID == null )
			spec.field("ID").value("ID", costumes.suggestID())
				   .unique("ID", costumes::idTaken, "A costume with that ID already exists.");
		
		spec.field("Name").value("Name", editID == null ? null : costumes.getFieldValue(editID, NAME));
		
		for ( EntityField field : measured ) {
			
			String label = MEASUREMENT_LABELS[all.indexOf(field)];
			Object current = editID == null ? null : costumes.getFieldValue(editID, field);
			spec.optional(label, null).value(label, current == null ? null : current.toString());
			
		}
		
		spec.optional("Notes", null).value("Notes", editID == null ? null : costumes.getFieldValue(editID, NOTES));
		
		spec.save(v -> {
			
			java.util.Map<EntityField, String> fields = new HashMap<>();
			fields.put(NAME, v.get("Name"));
			fields.put(NOTES, v.get("Notes"));
			
			for ( EntityField field : measured ) {
				
				String value = v.get(MEASUREMENT_LABELS[all.indexOf(field)]);
				if ( !value.isBlank() ) number(value, "Enter measurements as numbers.");
				fields.put(field, value);
				
			}
			
			if ( editID == null ) {
				
				fields.put(TYPE, type);
				costumes.createCostume(v.get("ID"), fields);
				
			} else costumes.updateCostume(editID, fields);
			
		}).then(load(COSTUMES_VIEW));
		
		build(spec);
		
	}
	
	/** Name first, then which measurements the new type is fitted by. */
	public static void newPieceType () {
		
		PieceTypesRegistry types = EntityMapper.get(PieceTypesRegistry.class);
		
		build(form("New Piece Type")
			   .field("Piece Type Name")
			   .unique("Piece Type Name", types::checkForType, "A piece type with that name already exists.")
			   .save(v -> PickerDialogs.pickMany(Main.frame, "Measurements for " + v.get("Piece Type Name"), MEASUREMENT_LABELS,
				   new String[0], chosen -> AppError.attempt(() -> types.createType(v.get("Piece Type Name"),
					   Arrays.stream(chosen).map(label -> MEASUREMENT_FIELDS[Arrays.asList(MEASUREMENT_LABELS).indexOf(label)])
						   .toArray(EntityField[]::new))), null))
			   .then(load(PIECE_TYPES_VIEW)));
		
	}
	
	/** The last step of assigning: optional fitting notes, then the assignment (refused if the cast rule is broken). */
	/** Warns first when the measurements this piece is fitted by are missing or over a year old; the admin can go on. */
	public static void assignCostume ( String productionName, String role, String studentID, String costumeID, Runnable afterSave ) throws Exception {
		
		Runnable assign = () -> build(form("Assign " + costumeID)
			   .optional("Fitting Notes", null)
			   .save(v -> production(productionName).assignCostume(role, studentID, costumeID, v.get("Fitting Notes")))
			   .then(run(afterSave)));
		
		StudentEntity student = EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID);
		String type = EntityMapper.get(CostumesRegistry.class).getFieldValue(costumeID, TYPE);
		List<EntityField> outdated = student.outdatedMeasurements(EntityMapper.get(PieceTypesRegistry.class).measurementsOf(type));
		
		if ( outdated.isEmpty() ) { assign.run(); return; }
		
		String names = outdated.stream().map(f -> MEASUREMENT_LABELS[Arrays.asList(MEASUREMENT_FIELDS).indexOf(f)].toLowerCase())
			   .collect(java.util.stream.Collectors.joining(", "));
		Alert.confirm(Main.frame, "Measurements out of date",
			   EntityMapper.get(StudentsRegistryEntity.class).getDisplay(studentID) + "'s " + names + " need retaking.",
			   "Assign Anyway", false, assign).show();
		
	}
	
	public static void editFitting ( String productionName, String assignmentID, Runnable afterSave ) throws Exception {
		
		var assignments = production(productionName).getCostumeAssignments();
		
		build(form("Fitting for " + assignments.getFieldValue(assignmentID, COSTUME))
			   .choice("Status", COSTUME_STATUSES)
			   .value("Status", assignments.getFieldValue(assignmentID, COSTUME_STATUS))
			   .optional("Fitting Notes", null)
			   .value("Fitting Notes", assignments.getFieldValue(assignmentID, NOTES))
			   .save(v -> assignments.update(assignmentID, v.get("Status"), v.get("Fitting Notes")))
			   .then(run(afterSave)));
		
	}
	
	public static void newPerformance ( String productionName, Runnable after ) {

		build(form("New Performance")
			   .field("Performance Name")
			   .field("Performance Date", "e.g. 11/26/2026 7:30 PM")
			   .unique("Performance Name", name -> taken(() -> production(productionName).performanceExists(name)),
					  "A performance with that name already exists.")
			   .save(v -> {
				   var when = Chronos.getStandardizedDateTime(v.get("Performance Date"));
				   production(productionName).addPerformance(v.get("Performance Name"), when);
				   after.run();
			   })
			   .onFail("Performance Date", null)
			   .then(load(SHOW_VIEW, productionName)));

	}

	/** The student directory's filters; applying them reopens the directory at page 1. Sort choices are kept. */
	public static void filters ( String[] filters ) {

		// slots in Globals.filters
		int first = 0, last = 1, medical = 4, age = 6, gender = 8, level = 9, status = 10, owes = 11;
		EntityField firstName = new EntityField("First Name", String.class), lastName = new EntityField("Last Name", String.class),
			   ageField = new EntityField("Age", String.class), genderField = new EntityField("Gender", String.class),
			   levelField = new EntityField("Level", String.class), statusField = new EntityField("Activity Status", String.class),
			   medicalField = new EntityField("Medical Conditions", Boolean.class), owesField = new EntityField("Money Owed", Boolean.class);

		Map<EntityField, String> current = new HashMap<>();
		current.put(firstName, filters[first]);
		current.put(lastName, filters[last]);
		current.put(ageField, filters[age]);
		current.put(genderField, filters[gender]);
		current.put(levelField, filters[level]);
		current.put(statusField, filters[status]);
		current.put(medicalField, String.valueOf(filters[medical] != null));
		current.put(owesField, String.valueOf(filters[owes] != null));

		try {

			new Core.ComposedObjects.Filter(Main.frame, "Filters", new EntityField[]{ firstName, lastName, ageField, genderField, levelField,
				   statusField, medicalField, owesField }, current, values -> {

				String[] chosen = new String[filters.length];
				for ( int sort : new int[]{ 2, 3, 5, 7 } ) chosen[sort] = filters[sort]; // the sort choices
				if ( Boolean.parseBoolean(values.get(medicalField)) ) chosen[medical] = "Yes";
				if ( Boolean.parseBoolean(values.get(owesField)) ) chosen[owes] = "Yes";
				chosen[first] = blankAsNull(values.get(firstName), false);
				chosen[last] = blankAsNull(values.get(lastName), false);
				chosen[age] = blankAsNull(values.get(ageField), false);
				chosen[gender] = blankAsNull(values.get(genderField), true);
				chosen[level] = blankAsNull(values.get(levelField), true);
				chosen[status] = blankAsNull(values.get(statusField), true);
				Main.Router.showStudentDirectoryView(0, chosen);

			}).show();

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	private static String blankAsNull ( String value, boolean lowerCase ) {

		return value == null || value.isEmpty() ? null : lowerCase ? value.toLowerCase() : value;

	}

	// ---- admins and roles ----

	public static void newAdminRole () {

		build(form("New Role")
			   .field("Role Name")
			   .save(v -> EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class).createRole(v.get("Role Name")))
			   .then(load(ADMIN_ROLES_VIEW)));

	}

	/** A role's name, permissions and "counts as teacher". The top role shows no permission switches: it has them all. */
	public static void editAdminRole ( String roleID ) {

		var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
		boolean top = roles.isTopRole(roleID);

		Spec spec = form("Edit Role").field("Role Name").value("Role Name", roles.getFieldValue(roleID, NAME));
		if ( !top )
			for ( int i = 0; i < Permissions.length; i++ )
				spec.toggle(PERMISSION_LABELS[i]).value(PERMISSION_LABELS[i], String.valueOf(roles.allows(roleID, Permissions[i])));
		spec.toggle("Counts as Teacher").value("Counts as Teacher", String.valueOf(roles.countsAsTeacher(roleID)));

		build(spec
			   .save(v -> {
				   Map<EntityField, Boolean> permissions = new HashMap<>();
				   if ( !top ) for ( int i = 0; i < Permissions.length; i++ ) permissions.put(Permissions[i], Boolean.parseBoolean(v.get(PERMISSION_LABELS[i])));
				   roles.editRole(roleID, v.get("Role Name"), permissions, Boolean.parseBoolean(v.get("Counts as Teacher")));
				   var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
				   for ( String admin : admins.getOrderedIDs() ) if ( roleID.equals(admins.roleOf(admin)) ) admins.syncTeacher(admin);
			   })
			   .then(load(ADMIN_ROLES_VIEW)));

	}

	/** A new admin account from the web's Settings, with the rules of the desktop's New Admin screen. */
	public static void newAdmin () {

		var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
		var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
		build(form("Add an admin")
			   .field("Username", "One word: they sign in with it")
			   .field("Password", "At least 10 characters")
			   .choice("Role", roles.getAllRoles().toArray(String[]::new))
			   .optional("First Name", null).optional("Last Name", null)
			   .unique("Username", name -> admins.checkForAdmin(name.strip()), "An admin with that username already exists.")
			   .save(v -> {
				   String name = v.get("Username").strip(), password = v.get("Password"), role = roles.getRoleID(v.get("Role"));
				   if ( name.contains(" ") || name.length() > 60 ) throw new Core.Utilities.FieldWarning("Username", "Use one word with no spaces.");
				   if ( password.length() < 10 || password.length() > 200 ) throw new Core.Utilities.FieldWarning("Password", "Choose a password of at least 10 characters.");
				   if ( roles.isTopRole(role) && !Session.allows(TOP_ROLE) ) throw new AppWarning("Only an admin with the " + v.get("Role") + " role can give that role.");
				   if ( roles.countsAsTeacher(role) && (v.get("First Name").isBlank() || v.get("Last Name").isBlank()) )
					   throw new AppWarning("This role counts as a teacher, so enter a first and last name.");
				   String id = admins.createAdmin(name, password);
				   admins.update(id, role, true, v.get("First Name"), v.get("Last Name"));
			   })
			   .then(load(ADMIN_MANAGER_VIEW)));

	}

	/** An admin's role, whether they're active, and the name their teacher entry uses. */
	public static void editAdmin ( String adminID ) {

		var admins = EntityMapper.get(Entities.TopLevelEntities.AdminRegistry.class);
		var roles = EntityMapper.get(Entities.TopLevelEntities.AdminRolesRegistry.class);
		String currentRole = admins.roleOf(adminID);

		build(form("Edit " + admins.getFieldValue(adminID, USERNAME))
			   .choice("Role", roles.getAllRoles().toArray(String[]::new)).value("Role", roles.getFieldValue(currentRole, NAME))
			   .choice("Status", "Active", "Inactive").value("Status", admins.isActive(adminID) ? "Active" : "Inactive")
			   .optional("First Name", null).value("First Name", admins.getFieldValue(adminID, FIRST_NAME))
			   .optional("Last Name", null).value("Last Name", admins.getFieldValue(adminID, LAST_NAME))
			   .save(v -> {
				   String role = roles.getRoleID(v.get("Role"));
				   boolean active = "Active".equals(v.get("Status"));
				   boolean touchesTop = roles.isTopRole(role) != roles.isTopRole(currentRole) || roles.isTopRole(currentRole) && !active;
				   if ( touchesTop && !Session.allows(TOP_ROLE) )
					   throw new AppWarning("Only an admin with the " + roles.getFieldValue(roles.topRoleID(), NAME) + " role can give or take away that role.");
				   if ( adminID.equals(Session.adminID()) && !active ) throw new AppWarning("You can’t deactivate your own account.");
				   admins.update(adminID, role, active, v.get("First Name"), v.get("Last Name"));
			   })
			   .then(load(ADMIN_MANAGER_VIEW)));

	}

	// ---- studio bookings ----

	/** A student's request from the kiosk; clashes and bad times show under their field. */
	public static void newBooking ( String studentID, Runnable after ) {

		build(form("Request a Studio")
			   .choice("Studio", EntityMapper.get(StudiosRegistry.class).getAllStudioNames().toArray(String[]::new))
			   .field("Date", "e.g. 12/02/2026")
			   .field("Time", "e.g. 4:30 - 6 PM")
			   .save(v -> {
				   EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class).request(studentID, v.get("Studio"), v.get("Date"), v.get("Time"));
				   PromptsService.SuccessPrompt("Request sent. The answer will come to your Inbox.");
			   })
			   .then(run(after)));

	}

	public static void denyBooking ( String bookingID, Runnable after ) {

		var bookings = EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class);
		build(form("Deny " + bookings.describe(bookingID))
			   .optional("Reason", "Optional; the student will see it")
			   .save(v -> bookings.deny(bookingID, Session.adminName(), v.get("Reason")))
			   .then(run(after)));

	}

	public static void cancelBooking ( String bookingID, Runnable after ) {

		var bookings = EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class);
		build(form("Cancel " + bookings.describe(bookingID))
			   .field("Reason", "The student will see it")
			   .toggle("Refund the studio charge").value("Refund the studio charge", "true")
			   .save(v -> bookings.cancelByAdmin(bookingID, Session.adminName(), v.get("Reason"), Boolean.parseBoolean(v.get("Refund the studio charge"))))
			   .then(run(after)));

	}

	public static void studioRate ( String studioID ) {

		StudiosRegistry studios = EntityMapper.get(StudiosRegistry.class);
		Object rate = studios.getFieldValue(studioID, PRICE);
		build(form("Hourly Rate for " + studios.getFieldValue(studioID, NAME))
			   .field("Hourly Rate", "e.g. 25").value("Hourly Rate", rate == null ? null : String.valueOf(rate))
			   .save(v -> {
				   double value = numberIn("Hourly Rate", v.get("Hourly Rate"), "Enter the hourly rate as a number.");
				   if ( value < 0 ) throw new Core.Utilities.FieldWarning("Hourly Rate", "The hourly rate can’t be negative.");
				   studios.editStudioData(studioID, PRICE, String.valueOf(value));
			   })
			   .then(load(STUDIO_MANAGER_VIEW)));

	}

	/** For the Teacher Panel: how many approved bookings a student has in a date range, and their hours. */
	public static void bookingUsage ( String studentID ) {

		LocalDate today = LocalDate.now();
		build(form("Studio Bookings")
			   .field("From", "e.g. 11/01/2026").value("From", today.withDayOfMonth(1).format(Core.Utilities.DataConstants.DateFormat))
			   .field("To", "e.g. 11/30/2026").value("To", today.withDayOfMonth(today.lengthOfMonth()).format(Core.Utilities.DataConstants.DateFormat))
			   .save(v -> {
				   LocalDate from = Chronos.getStandardizedDate(v.get("From")), to = Chronos.getStandardizedDate(v.get("To"));
				   if ( to.isBefore(from) ) throw new Core.Utilities.FieldWarning("To", "The end date must be on or after the start date.");
				   var usage = EntityMapper.get(Entities.TopLevelEntities.BookingsRegistry.class).approvedUsage(studentID, from, to);
				   Core.ComposedObjects.Alert.message(Main.frame, Core.ComposedObjects.Alert.Kind.INFO, "Studio Bookings",
						  usage.bookings() + " approved booking" + (usage.bookings() == 1 ? "" : "s") + ", " + hours(usage.hours())
								 + " from " + from.format(Core.Utilities.DataConstants.DateFormat) + " to " + to.format(Core.Utilities.DataConstants.DateFormat) + ".").show();
			   }));

	}

	private static String hours ( double hours ) {

		return (hours == Math.rint(hours) ? String.valueOf((long) hours) : String.format("%.1f", hours)) + (hours == 1 ? " hour" : " hours");

	}

	// ---- tuition ----

	private static Entities.TopLevelEntities.TuitionEntriesRegistry tuition () { return EntityMapper.get(Entities.TopLevelEntities.TuitionEntriesRegistry.class); }

	public static void recordPayment ( String studentID, Runnable after ) {

		build(form("Record Payment")
			   .field("Amount", "e.g. 120.50")
			   .optional("Date", "Today if left blank").value("Date", LocalDate.now().format(Core.Utilities.DataConstants.DateFormat))
			   .optionalChoice("Method", PAYMENT_METHODS)
			   .optional("Note", null)
			   .save(v -> {
				   tuition().recordPayment(studentID, v.get("Amount"), v.get("Date"), v.get("Method"), v.get("Note"), Session.adminName());
				   PromptsService.SuccessPrompt("Payment recorded.");
			   })
			   .then(run(after)));

	}

	public static void voidPayment ( String paymentID, Runnable after ) {

		var entries = tuition();
		build(form("Void " + Entities.TopLevelEntities.TuitionEntriesRegistry.money(entries.amount(paymentID)) + " Payment")
			   .field("Reason", "e.g. Entered twice")
			   .save(v -> {
				   entries.voidPayment(paymentID, v.get("Reason"), Session.adminName());
				   PromptsService.SuccessPrompt("Payment voided.");
			   })
			   .then(run(after)));

	}

	/** Replaces typing a balance: a credit or a charge, always with a reason. */
	public static void adjustBalance ( String studentID, Runnable after ) {

		build(form("Adjust Balance")
			   .choice("Direction", "Add credit", "Add a charge")
			   .field("Amount", "e.g. 20")
			   .field("Reason", "e.g. Sibling discount for October")
			   .save(v -> {
				   tuition().adjust(studentID, "Add credit".equals(v.get("Direction")), v.get("Amount"), v.get("Reason"), Session.adminName());
				   PromptsService.SuccessPrompt("Balance adjusted.");
			   })
			   .then(run(after)));

	}

	public static void planAndDiscount ( String studentID, Runnable after ) throws Exception {

		var student = EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID);
		String plan = student.getFieldValue(TUITION_PLAN);
		build(form("Plan & Discount")
			   .optional("Tuition Plan", "e.g. Monthly").value("Tuition Plan", plan == null || "-1".equals(plan) ? "" : plan)
			   .field("Discount (%)", "0 to 100").value("Discount (%)", trim(student.discount()))
			   .save(v -> {
				   double discount = numberIn("Discount (%)", v.get("Discount (%)"), "Enter the discount as a number from 0 to 100.");
				   if ( discount < 0 || discount > 100 ) throw new Core.Utilities.FieldWarning("Discount (%)", "Enter a number from 0 to 100.");
				   String newPlan = v.get("Tuition Plan").strip();
				   if ( !newPlan.equals(plan == null || "-1".equals(plan) ? "" : plan) ) {
					   student.saveField(TUITION_PLAN, newPlan.isEmpty() ? "-1" : newPlan, false);
					   Session.logDecision(studentID, Entities.ObjectEntities.StudentEntity.FINANCIAL, "Set the tuition plan to " + (newPlan.isEmpty() ? "none" : newPlan), null);
				   }
				   if ( discount != student.discount() ) {
					   student.saveField(DISCOUNT, String.valueOf(discount), false);
					   Session.logDecision(studentID, Entities.ObjectEntities.StudentEntity.FINANCIAL, "Set the discount to " + trim(discount) + "%", null);
				   }
			   })
			   .then(run(after)));

	}

	/** Next month's suggested amount, with how it was worked out. Only shown: saving just closes it. */
	public static void suggestion ( String studentID ) throws Exception {

		var s = tuition().suggestion(studentID);
		String month = s.month().getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH);
		build(form("Suggested for " + month)
			   .noRequiredMarks().button("Done", Core.Swing.Icons.CHECK)
			   .optional("Classes (3-month average)", null).value("Classes (3-month average)",
					  String.format("%.1f a month \u2192 %s", s.classes(), Entities.TopLevelEntities.TuitionEntriesRegistry.money(s.classCost())))
			   .optional("Studio (3-month average)", null).value("Studio (3-month average)",
					  String.format("%.1f hours a month \u2192 %s", s.studioHours(), Entities.TopLevelEntities.TuitionEntriesRegistry.money(s.studioCost())))
			   .optional("Current Balance", null).value("Current Balance", Entities.TopLevelEntities.TuitionEntriesRegistry.balanceText(s.balance()))
			   .optional("Suggested Amount", null).value("Suggested Amount", String.format("%.2f", s.amount()))
			   .save(v -> { }));

	}

	public static void pricing () {

		var config = EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class);
		build(form("Pricing")
			   .field("Class Price", "e.g. 18").value("Class Price", config.classPrice() == 0 ? null : trim(config.classPrice()))
			   .save(v -> {
				   double price = numberIn("Class Price", v.get("Class Price"), "Enter the class price as a number.");
				   if ( price < 0 ) throw new Core.Utilities.FieldWarning("Class Price", "The price can’t be negative.");
				   config.setClassPrice(price);
				   PromptsService.SuccessPrompt("Class price saved. It applies to check-ins from now on.");
			   }));

	}

	private static String trim ( double value ) { return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value); }

	// ---- auditions ----

	private static Entities.TopLevelEntities.AuditionsRegistry auditions () { return EntityMapper.get(Entities.TopLevelEntities.AuditionsRegistry.class); }

	public static void newAudition ( Runnable after ) {

		build(form("New Audition")
			   .field("Audition Name", "e.g. Spring Company Audition")
			   .field("Date", "e.g. 03/14/2027")
			   .field("Judges", "Names, separated by commas")
			   .save(v -> auditions().createAudition(v.get("Audition Name"), v.get("Date"), v.get("Judges")))
			   .then(run(after)));

	}

	public static void editJudges ( String auditionID ) {

		build(form("Judges")
			   .field("Judges", "Names, separated by commas").value("Judges", String.join(", ", auditions().judges(auditionID)))
			   .save(v -> auditions().setJudges(auditionID, v.get("Judges"))));

	}

	/** A rubric category: its name and top score. name is null for a new one; bands are added from the category's page. */
	public static void editCategory ( String auditionID, String name, Runnable after ) {

		var existing = name == null ? null : auditions().rubric(auditionID).stream().filter(c -> c.name().equals(name)).findFirst().orElse(null);
		build(form(name == null ? "Add Category" : "Edit " + name)
			   .field("Category", "e.g. Technique").value("Category", name)
			   .field("Max Score", "e.g. 10").value("Max Score", existing == null ? null : String.valueOf(existing.max()))
			   .save(v -> auditions().saveCategory(auditionID, name, v.get("Category"), v.get("Max Score")))
			   .then(run(after)));

	}

	/** One band of a category: a score range and what it means. index -1 adds a new one. */
	public static void editBand ( String auditionID, String category, int index, Runnable after ) {

		var c = auditions().rubric(auditionID).stream().filter(x -> x.name().equals(category)).findFirst().orElseThrow();
		var band = index < 0 ? null : c.bands().get(index);
		build(form(index < 0 ? "Add a Band to " + category : "Edit Band")
			   .field("From", "0 to " + c.max()).value("From", band == null ? null : String.valueOf(band.from()))
			   .field("To", "0 to " + c.max()).value("To", band == null ? null : String.valueOf(band.to()))
			   .field("Description", "e.g. Clean, controlled turns").value("Description", band == null ? null : band.text())
			   .save(v -> auditions().saveBand(auditionID, category, index, v.get("From"), v.get("To"), v.get("Description")))
			   .then(run(after)));

	}

	/**
	 * The secretary's entry for one student: first each category's averaged score (from paper), then one page per
	 * judge for their notes, so each note can be read in full while it's typed.
	 */
	public static void enterScores ( String scoreRow, Runnable after ) {

		var scores = EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class);
		String auditionID = scores.getFieldValue(scoreRow, AUDITION);
		var rubric = auditions().rubric(auditionID);
		if ( rubric.isEmpty() ) {
			Prompt.error(null, "Add the rubric's categories first.");
			return;
		}
		Map<String, Double> current = scores.scores(scoreRow);

		Spec spec = form(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(scores.getFieldValue(scoreRow, STUDENT)));
		for ( var c : rubric )
			spec.optional(c.name(), "0 to " + c.max()).value(c.name(), current.containsKey(c.name()) ? TabScreens.trim(current.get(c.name())) : null);
		if ( !auditions().judges(auditionID).isEmpty() ) spec.button("Next", Core.Swing.Icons.NEXT);

		build(spec
			   .save(v -> scores.setScores(scoreRow, v, scores.comments(scoreRow)))
			   .then(run(() -> {
				   if ( auditions().judges(auditionID).isEmpty() ) after.run();
				   else javax.swing.SwingUtilities.invokeLater(() -> judgeNotes(scoreRow, 0, after));
			   })));

	}

	/** One judge's notes on one student, in a large wrapping text area; Next saves it and moves on, Back returns. */
	public static void judgeNotes ( String scoreRow, int index, Runnable after ) {

		var scores = EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class);
		List<String> judges = auditions().judges(scores.getFieldValue(scoreRow, AUDITION));
		String judge = judges.get(index);
		boolean last = index == judges.size() - 1;
		String student = EntityMapper.get(StudentsRegistryEntity.class).getDisplay(scores.getFieldValue(scoreRow, STUDENT));

		Core.Swing.View content = new Core.Swing.View(null, new int[]{ 1, 3, 3, 1 }, new int[]{ 2, 1, 9, 2 });
		content.setPadding(2, 1.5);
		Dialog dialog = new Dialog(Main.frame, judge + "'s notes", content, Dialog.DEFAULT_WIDTH, Dialog.DEFAULT_HEIGHT);

		Core.Swing.TextArea notes = new Core.Swing.TextArea(content);
		notes.setText(scores.comments(scoreRow).getOrDefault(judge, ""));

		Runnable keep = () -> AppError.attempt(() -> scores.setComment(scoreRow, judge, notes.getText()));
		Core.Swing.Button back = new Core.Swing.Button(content, index == 0 ? "Cancel" : "Back", Core.Utilities.Theme.ButtonStyle.NAVIGATION);
		back.setRole(Core.Swing.Button.Role.CANCEL);
		back.onClick(() -> {
			if ( index > 0 ) keep.run(); // Back keeps what was typed here too
			dialog.close();
			if ( index > 0 ) javax.swing.SwingUtilities.invokeLater(() -> judgeNotes(scoreRow, index - 1, after));
			else after.run();
		});
		Core.Swing.Button next = new Core.Swing.Button(content, last ? "Save" : "Next", Core.Utilities.Theme.ButtonStyle.NAVIGATION);
		next.setIcon(last ? Core.Swing.Icons.CHECK : Core.Swing.Icons.NEXT);
		next.setRole(Core.Swing.Button.Role.PRIMARY);
		next.onClick(() -> {
			keep.run();
			dialog.close();
			if ( last ) {
				PromptsService.SuccessPrompt("Scores and notes saved for " + student + ".");
				after.run();
			} else javax.swing.SwingUtilities.invokeLater(() -> judgeNotes(scoreRow, index + 1, after));
		});

		try {
			content.add(new Core.Swing.Label(content, judge + "'s notes (" + (index + 1) + " of " + judges.size() + ")", Core.Utilities.Theme.TextRole.HEADING), 1, 1, 4, 1);
			content.add(new Core.Swing.Label(content, "For " + student, Core.Utilities.Theme.TextRole.BODY), 1, 2, 4, 1);
			content.add(notes, 1, 3, 4, 1);
			content.add(back, 2, 4);
			content.add(next, 3, 4);
		} catch ( AppWarning e ) {
			AppError.log(e);
		}
		dialog.show();

	}

	public static void newRank () {

		build(form("New Rank")
			   .field("Rank Name", "e.g. Apprentice")
			   .save(v -> EntityMapper.get(Entities.TopLevelEntities.CompanyRanksRegistry.class).createRank(v.get("Rank Name")))
			   .then(load(COMPANY_RANKS_VIEW)));

	}

	public static void placementReason ( String scoreRow, String newRank, Runnable after ) {

		build(form("Why place them " + (newRank == null ? "out of the company" : "in " + newRank) + "?")
			   .field("Reason", "Saved with the decision")
			   .save(v -> EntityMapper.get(Entities.TopLevelEntities.AuditionScoresRegistry.class).place(scoreRow, newRank, Session.adminName(), v.get("Reason")))
			   .then(run(after)));

	}

	public interface Range { void set ( LocalDate from, LocalDate to ); }

	public static void attendanceRange ( String from, String to, Range onSave ) {

		build(form("Attendance Range")
			   .field("From", "e.g. 09/01/2026").value("From", from)
			   .field("To", "e.g. 11/30/2026").value("To", to)
			   .save(v -> {
				   LocalDate start = Chronos.getStandardizedDate(v.get("From")), end = Chronos.getStandardizedDate(v.get("To"));
				   if ( end.isBefore(start) ) throw new Core.Utilities.FieldWarning("To", "The end date must be on or after the start date.");
				   onSave.set(start, end);
			   }));

	}

	/** The studio's name, address, color and logo, at the top of every report; asked for after the first admin is made. */
	public static void studioInfo () {

		var config = EntityMapper.get(Entities.TopLevelEntities.ConfigEntity.class);
		String[] colors = java.util.Arrays.stream(STUDIO_COLORS).map(c -> c[0]).toArray(String[]::new);
		boolean hasLogo = config.studioLogo() != null;
		String[] logo = hasLogo ? new String[]{ "Keep current logo", "Choose a file\u2026", "No logo" } : new String[]{ "No logo", "Choose a file\u2026" };

		build(form("Studio Info")
			   .field("Studio Name", "e.g. Elite Ballet Academy").value("Studio Name", config.studioName())
			   .optional("Address", "e.g. 120 Main St, Provo, UT 84601").value("Address", config.studioAddress())
			   .choice("Report Color", colors).value("Report Color", config.studioColor())
			   .choice("Logo", logo)
			   .save(v -> {
				   config.setStudio(v.get("Studio Name"), v.get("Address"));
				   java.io.File kept = config.studioLogo();
				   if ( "No logo".equals(v.get("Logo")) ) kept = null;
				   config.setStudioLook(v.get("Report Color"), kept);
				   if ( v.get("Logo").startsWith("Choose") ) javax.swing.SwingUtilities.invokeLater(() -> AppError.attempt(() -> {
					   java.io.File picked = Printing.openImageDialog("Choose the studio logo");
					   if ( picked == null ) return;
					   String name = picked.getName(), ext = name.substring(name.lastIndexOf('.'));
					   java.io.File copy = new java.io.File(Core.Utilities.FilePaths.adminFolder(), "studio-logo" + ext.toLowerCase()); // kept with the app's data
					   java.nio.file.Files.copy(picked.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					   config.setStudioLook(v.get("Report Color"), copy);
					   PromptsService.SuccessPrompt("Logo saved.");
				   }));
			   }));

	}

	public static void newPreset ( String report, Runnable after ) {

		build(form("New Preset")
			   .field("Preset Name", "e.g. Front desk")
			   .save(v -> {
				   String name = v.get("Preset Name").strip();
				   var presets = EntityMapper.get(Entities.TopLevelEntities.ReportPresetsRegistry.class);
				   if ( presets.names(Session.adminID(), report).stream().anyMatch(name::equalsIgnoreCase) )
					   throw new Core.Utilities.FieldWarning("Preset Name", "You already have a preset with that name.");
				   presets.save(Session.adminID(), report, name, Printing.settings(report)); // starts as a copy of the open one
				   Printing.usePreset(report, name);
			   })
			   .then(run(after)));

	}

	/** A typed report filter: a date (checked, blank means the default) or words printed as typed. */
	public static void reportValue ( String label, String current, boolean date, java.util.function.Consumer<String> onSave, Runnable after ) {

		build(form(label)
			   .optional(label, date ? "e.g. 11/01/2026, or blank for the default" : "Printed as typed; blank for none").value(label, current)
			   .save(v -> {
				   String value = v.get(label).strip();
				   if ( date && !value.isEmpty() ) {
					   try {
						   value = Chronos.getStandardizedDate(value).format(Core.Utilities.DataConstants.DateFormat);
					   } catch ( AppWarning e ) {
						   throw new Core.Utilities.FieldWarning(label, e.getMessage());
					   }
				   }
				   onSave.accept(value);
			   })
			   .then(run(after)));

	}

}
