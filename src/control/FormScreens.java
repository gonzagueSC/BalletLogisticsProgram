package control;

import java.util.Map;
import java.util.function.Function;

import Core.ComposedObjects.Form;
import Core.ComposedObjects.Screen;
import Core.Databases.EntityMapper;
import Core.Swing.Icons;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.DataConstants;
import Core.Utilities.EntityField;
import Core.Utilities.Globals;
import Core.Utilities.InputValidator;
import Core.Utilities.Theme.ButtonStyle;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Core.Utilities.FieldRules;

import static Core.Utilities.DataConstants.TOP_ROLE;
import static Core.Utilities.SwingConstants.FORM_MAX_AUTO_COLUMNS;
import static control.FormDialogs.form;
import static control.Payload.*;
import static control.ViewConstants.*;

/** Full-page forms. They take the same Spec as FormDialogs, plus a header (back, menu, corner button). */
public final class FormScreens {

	private FormScreens () { }

	/** A full-page form. refresh(params) rebuilds it from a fresh spec, so it always shows current values. */
	public static final class Page extends Screen {

		private final Function<String[], FormDialogs.Spec> spec;
		private String[] params = new String[0];

		private Page ( String title, Function<String[], FormDialogs.Spec> spec ) {

			super(null, title);
			this.spec = spec;
			refresh();

		}

		public void refresh ( String... params ) {

			this.params = params;
			FormDialogs.Spec s = spec.apply(params);

			// leaving or saving rebuilds the form, so nothing typed (a password, a half-filled student) stays behind
			if ( s.back != null ) setBackButton(() -> refresh(this.params), () -> Main.Router.go(s.back));
			if ( s.menu != null ) setMenuButton(() -> { refresh(this.params); Main.Router.go(s.menu); });
			if ( s.corner != null ) setRightButton(s.cornerText, s.cornerStyle, s.corner);

			try {

				int count = s.fields.size();
				Form form = new Form(this, "", count, count <= 3 ? 1 : FORM_MAX_AUTO_COLUMNS);
				Map<String, EntityField> inputs = FormDialogs.fill(form, s);
				// a form that saves and moves on is replaced by where it goes, so Back skips the finished form
				form.onSubmit(entered -> { if ( Main.Router.replacing(() -> FormDialogs.save(s, form, inputs, entered)) ) refresh(this.params); });
				setBody(form);

			} catch ( AppWarning e ) {

				AppError.log(e);

			}

		}

	}

	public static Page build ( String title, Function<String[], FormDialogs.Spec> spec ) {

		return new Page(title, spec);

	}

	// ---- variants ----

	/** Wrong admin passwords in a row, and when the login form opens again; kept while the app runs (the kiosk computer). */
	private static int failedLogins;
	private static java.time.Instant lockedUntil = java.time.Instant.EPOCH;

	public static Page logIn () {

		return build("Log In", p -> form("Log In")
			   .menu(show(MAIN_MENU))
			   .noRequiredMarks().button("Log In", Icons.NEXT)
			   .optional("Username", null).optional("Password", null)
			   .save(v -> {
				   AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
				   long wait = java.time.Duration.between(java.time.Instant.now(), lockedUntil).toSeconds();
				   if ( wait > 0 ) throw new AppWarning("Too many wrong attempts. Try again in " + (wait + 1) + " seconds.");
				   if ( !admins.isValidAdmin(v.get("Username").strip(), v.get("Password")) ) {
					   // after 5 misses, each further one locks the form longer: 30 s, 1 min, 2 min… up to 15 min
					   if ( ++failedLogins >= 5 ) lockedUntil = java.time.Instant.now().plusSeconds(Math.min(900, 30L << Math.min(5, failedLogins - 5)));
					   throw new AppWarning("The username or password is incorrect.");
				   }
				   failedLogins = 0;
				   Session.logIn(admins.getAdminID(v.get("Username").strip()));
			   })
			   .then(show(ADMIN_VIEW)));

	}

	/** The kiosk: a student logs in with their name and birth date. */
	public static Page studentLogIn () {

		return build("Student Log In", p -> form("Student Log In")
			   .menu(show(MAIN_MENU))
			   .corner("Admin", ButtonStyle.DANGER, Router.to(show(LOGIN_VIEW)))
			   .button("Log in", Icons.NEXT)
			   .field("Full Name").field("Birth Date")
			   .save(v -> {
				   String birthDate = Chronos.getStandardizedDate(v.get("Birth Date").strip()).toString();
				   String id = EntityMapper.get(StudentsRegistryEntity.class).findID(v.get("Full Name").strip(), birthDate);
				   if ( id == null ) throw new AppWarning("No student matches that name and birth date.");
				   Main.Router.showDynamicView(STUDENT_VIEW, id);
			   }));

	}

	/**
	 * A new admin. The very first admin (on a fresh install) gets the top role and is logged in; later ones get a
	 * chosen role, and only an admin with the top role can hand that role out.
	 */
	public static Page newAdmin () {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);

		return build("New Admin", p -> {

			boolean firstRun = admins.getOrderedIDs().isEmpty();
			FormDialogs.Spec spec = form("New Admin")
				   .back(load(ADMIN_MANAGER_VIEW))
				   .noRequiredMarks().button("Create Account", Icons.USER)
				   .field("Username").field("Password");
			if ( !firstRun ) spec.choice("Role", roles.getAllRoles().toArray(String[]::new));
			spec.optional("First Name", null).optional("Last Name", null);

			return spec
				   .unique("Username", name -> admins.checkForAdmin(name.strip()), "An admin with that username already exists.")
				   .save(v -> {
					   if ( v.get("Username").strip().contains(" ") ) throw new AppWarning("Usernames can’t contain spaces.");
					   String role = firstRun ? roles.topRoleID() : roles.getRoleID(v.get("Role"));
					   if ( !firstRun && roles.isTopRole(role) && !Session.allows(TOP_ROLE) )
						   throw new AppWarning("Only an admin with the " + v.get("Role") + " role can give that role.");
					   if ( roles.countsAsTeacher(role) && (v.get("First Name").isBlank() || v.get("Last Name").isBlank()) )
						   throw new AppWarning("This role counts as a teacher, so enter a first and last name.");
					   String id = admins.createAdmin(v.get("Username").strip(), v.get("Password"));
					   admins.update(id, role, true, v.get("First Name"), v.get("Last Name"));
					   if ( firstRun ) Session.logIn(id);
				   })
				   .then(firstRun ? run(() -> { Main.Router.showDynamicView(ADMIN_VIEW, "Settings"); javax.swing.SwingUtilities.invokeLater(FormDialogs::studioInfo); })
						  : load(ADMIN_MANAGER_VIEW));

		});

	}

	public static Page newStudent () {

		return build("New Student", FormScreens::newStudentForm);

	}

	/** The Add Students form; the web shows the same form. */
	public static FormDialogs.Spec newStudentForm ( String... p ) {

		return form("New Student")
			   .back(show(ADMIN_VIEW))
			   .button("Save", Icons.CHECK)
			   .field("First Name").field("Last Name")
			   .choice("Level", levelNames())
			   .field("Email").field("Phone No.")
			   .optional("Medical Conditions", null)
			   .field("Date Of Birth", "MM/DD/YYYY")
			   .choice("Gender", GENDERS)
			   .save(v -> {
				   if ( v.get("Level").isBlank() ) throw new AppWarning("Add a level in System Settings before adding students.");
				   if ( v.get("First Name").strip().contains(" ") || v.get("Last Name").strip().contains(" ") )
					   throw new AppWarning("First and last names can’t contain spaces.");
				   check(() -> InputValidator.isValidEmail(v.get("Email")), "Enter an email address like name@example.com.");
				   check(() -> InputValidator.isValidPhoneNumber(v.get("Phone No.")), "Enter a US or Mexican phone number, like 801-555-1234, or N/A.");
				   String birthDate = Chronos.getStandardizedDate(v.get("Date Of Birth")).toString();
				   String name = v.get("First Name").strip() + " " + v.get("Last Name").strip();

				   StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
				   if ( students.findID(name, birthDate) != null ) throw new AppWarning("This student is already registered.");

				   Map<EntityField, String> student = new java.util.HashMap<>();
				   student.put(DataConstants.FIRST_NAME, v.get("First Name").strip());
				   student.put(DataConstants.LAST_NAME, v.get("Last Name").strip());
				   student.put(DataConstants.LEVEL, v.get("Level"));
				   student.put(DataConstants.EMAIL, v.get("Email"));
				   student.put(DataConstants.PHONE_NUMBER, v.get("Phone No."));
				   student.put(DataConstants.MEDICAL_CONDITIONS, v.get("Medical Conditions").isBlank() ? "none" : v.get("Medical Conditions"));
				   student.put(DataConstants.DATE_OF_BIRTH, birthDate);
				   student.put(DataConstants.GENDER, v.get("Gender"));
				   students.addStudent(student);
				   PromptsService.SuccessPrompt("Student added to the directory.");
			   })
			   .then(show(ADMIN_VIEW));

	}

	public static Page studentProfile () {

		return build("Student Profile", FormScreens::studentProfileForm);

	}

	/** The student profile form for a student key ("First Last BirthDate ID"); the web shows the same form. */
	private static final String[] GENDERS = { "Female", "Male", "Other" };

	/** The usual choices, plus whatever an older record says (so saving the form never changes it unasked). */
	private static String[] genders ( String saved ) {
		if ( saved == null || saved.isBlank() || saved.equals("-1") || java.util.Arrays.asList(GENDERS).contains(saved) ) return GENDERS;
		return new String[]{ GENDERS[0], GENDERS[1], GENDERS[2], saved };
	}

	/** A saved date shown the way it's typed here, 03/14/2012; anything unreadable is shown as saved. */
	private static String usDate ( String saved ) {
		try {
			return Chronos.getStandardizedDate(saved).format(java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy"));
		} catch ( Exception e ) {
			return saved;
		}
	}

	public static FormDialogs.Spec studentProfileForm ( String... p ) {

			FormDialogs.Spec spec = form("Student Profile").back(show(INDIVIDUAL_STUDENT_VIEW)).button("Save", Icons.CHECK);
			Student s = Student.of(p);
			if ( s == null ) return spec;

			return spec
				   .field("First Name").value("First Name", s.get(0))
				   .field("Last Name").value("Last Name", s.get(1))
				   .field("Email").value("Email", s.get(3))
				   .field("Phone No.").value("Phone No.", s.get(4))
				   .field("Date Of Birth", "MM/DD/YYYY").value("Date Of Birth", usDate(s.get(6)))
				   .choice("Gender", genders(s.get(7))).value("Gender", s.get(7))
				   .optional("Address", null).value("Address", s.get(9))
				   .save(v -> {
					   if ( v.get("First Name").strip().contains(" ") || v.get("Last Name").strip().contains(" ") )
						   throw new AppWarning("First and last names can’t contain spaces.");
					   check(() -> InputValidator.isValidEmail(v.get("Email")), "Enter an email address like name@example.com.");
					   check(() -> InputValidator.isValidPhoneNumber(v.get("Phone No.")), "Enter a US or Mexican phone number, like 801-555-1234, or N/A.");
					   String birthDate = Chronos.getStandardizedDate(v.get("Date Of Birth")).toString();
					   s.info[0] = v.get("First Name").strip();
					   s.info[1] = v.get("Last Name").strip();
					   s.info[3] = v.get("Email");
					   s.info[4] = v.get("Phone No.").strip();
					   s.info[6] = birthDate; // saved the way a new student's is (2012-03-14), whatever way it was typed
					   s.info[7] = v.get("Gender").strip();
					   s.info[9] = v.get("Address").isBlank() ? "-1" : v.get("Address").strip();
					   s.save();
					   String[] key = p[0].split(" ");
					   if ( Main.Router != null ) Main.Router.showDynamicView(INDIVIDUAL_STUDENT_VIEW, s.info[0] + " " + s.info[1] + " " + key[2] + " " + key[3]); // desktop only
				   });


	}

	public static Page enrollmentDetails () {

		return build("Enrollment Details", FormScreens::enrollmentDetailsForm);

	}

	/** The enrollment details form for a student key ("First Last BirthDate ID"); the web shows the same form. */
	public static FormDialogs.Spec enrollmentDetailsForm ( String... p ) {

			FormDialogs.Spec spec = form("Enrollment Details").back(show(INDIVIDUAL_STUDENT_VIEW)).button("Save", Icons.CHECK);
			Student s = Student.of(p);
			if ( s == null ) return spec;

			return spec
				   .field("Date Joined").value("Date Joined", s.get(8))
				   .field("Activity Status").value("Activity Status", s.get(10))
				   .choice("Level", levelNames()).value("Level", s.get(2))
				   .save(v -> {
					   if ( v.get("Level").isBlank() ) throw new AppWarning("Add a level in System Settings before adding students.");
					   Chronos.getStandardizedDate(v.get("Date Joined"));
					   s.info[2] = v.get("Level");
					   s.info[8] = v.get("Date Joined");
					   s.info[10] = v.get("Activity Status");
					   s.save();
				   })
				   .then(show(INDIVIDUAL_STUDENT_VIEW));


	}

	public static Page medicalConditions () {

		return build("Medical Conditions", FormScreens::medicalConditionsForm);

	}

	/** The medical conditions form for a student key ("First Last BirthDate ID"); the web shows the same form. */
	public static FormDialogs.Spec medicalConditionsForm ( String... p ) {

			FormDialogs.Spec spec = form("Medical Conditions").back(show(INDIVIDUAL_STUDENT_VIEW)).button("Save", Icons.CHECK);
			Student s = Student.of(p);
			if ( s == null ) return spec;

			return spec
				   .field("Medical Conditions").value("Medical Conditions", s.get(5))
				   .save(v -> { s.info[5] = v.get("Medical Conditions"); s.save(); })
				   .then(show(INDIVIDUAL_STUDENT_VIEW));


	}

	public static Page costumeMeasurements () {

		return build("Costume Measurements", FormScreens::costumeMeasurementsForm);

	}

	/** The costume measurements form for a student key ("First Last BirthDate ID"); the web shows the same form. */
	public static FormDialogs.Spec costumeMeasurementsForm ( String... p ) {

			FormDialogs.Spec spec = form("Costume Measurements").back(show(INDIVIDUAL_STUDENT_VIEW)).button("Save", Icons.CHECK);
			Student s = Student.of(p);
			if ( s == null ) return spec;

			for ( int i = FIRST_MEASUREMENT; i <= LAST_MEASUREMENT; i++ )
				spec.optional(Globals.StudentInfo[i], null).value(Globals.StudentInfo[i], s.get(i));

			return spec
				   .corner("Mark as Current", () -> AppError.attempt(() -> {
					   EntityMapper.get(StudentsRegistryEntity.class).getStudent(s.full, s.birth).markMeasurementsCurrent();
					   PromptsService.SuccessPrompt("Measurements marked as current.");
				   }))
				   .save(v -> {
					   for ( int i = FIRST_MEASUREMENT; i <= LAST_MEASUREMENT; i++ ) {
						   String value = v.get(Globals.StudentInfo[i]).strip();
						   if ( !value.isEmpty() ) check(() -> Double.parseDouble(value), "Enter measurements as numbers.");
						   s.info[i] = value.isEmpty() ? "-1" : value;
					   }
					   s.save();
				   })
				   .then(show(INDIVIDUAL_STUDENT_VIEW));


	}

	// ---- helpers ----

	/** Where the costume measurements sit in a student's info array (Height to Shoe Size). */
	private static final int FIRST_MEASUREMENT = 13, LAST_MEASUREMENT = 22;

	/** A student's info array, read when the page opens and written back on save. */
	private record Student( String full, String birth, String[] info ) {

		static Student of ( String[] params ) {

			if ( params.length == 0 || params[0] == null ) return null;
			String full = FieldRules.fullName(params[0]), birth = FieldRules.birthDate(params[0]);
			return new Student(full, birth, EntityMapper.get(StudentsRegistryEntity.class).getInfo(full, birth));

		}

		/** A slot's value, with the old "-1" (not set) shown as blank. */
		String get ( int slot ) { return "-1".equals(info[slot]) ? "" : info[slot]; }

		void save () { EntityMapper.get(StudentsRegistryEntity.class).saveInfo(full, birth, info); }

	}

	private interface Attempt { void run () throws Exception; }

	/** Runs a check that throws on bad input, turning any failure into a message for the user. */
	private static void check ( Attempt attempt, String message ) throws AppWarning {

		try {
			attempt.run();
		} catch ( Exception e ) {
			throw new AppWarning(message);
		}

	}

	private static String[] levelNames () {

		return EntityMapper.get(LevelsRegistry.class).getAllLevelNames().toArray(String[]::new);

	}

}
