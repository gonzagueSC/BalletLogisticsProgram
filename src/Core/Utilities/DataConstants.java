package Core.Utilities;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public class DataConstants {
	
	public static final String DELIMITER = "\\u001F";
	
	public static final String IDENTIFIER = "TYPE:";

	public static final String JSON_TYPE = "JSON";
	public static final String TEXT_TYPE = "RAW";
	public static final String COMPLEX_JSON = "COMPJSON";
	
	public static final int BEFORE = 1;
	public static final int AFTER = 2;
	
	public static final String[] Months = { "January", "February", "March", "April", "May", "June", "July", "August",
		   "September", "October", "November", "December" };
	
	public static final String nullValue = null;
	
	public static final DateTimeFormatter DateFormat = DateTimeFormatter.ofPattern("MM/dd/yyyy");
	
	public static final EntityField FIRST_NAME = new EntityField("first_name", true, String.class, true);
	public static final EntityField LAST_NAME = new EntityField("last_name", true, String.class, true);
	public static final EntityField LAST_STUDENT_ID = new EntityField("last_student_id", true, Integer.class);
	public static final EntityField ATTENDANCE_HOURS = new EntityField("attendance_hours", true, Double.class
		   , true);
	public static final EntityField REQUIRED_CLASSES = new EntityField("required_classes", true, Double.class,
		   true);
	public static final EntityField COLOR = new EntityField("color", true, String.class, true);
	public static final EntityField PRICE = new EntityField("price", true, Double.class, true);
	public static final EntityField LOCATION = new EntityField("location", true, String.class, false);
	public static final EntityField START_TIME = new EntityField("start_time", LocalTime.class, true);
	public static final EntityField DATE = new EntityField("date", LocalDate.class, true);
	public static final EntityField NAME = new EntityField("name", true, String.class);
	public static final EntityField START_DATE = new EntityField("start_date", true, LocalDate.class);
	public static final EntityField END_DATE = new EntityField("end_date", true, LocalDate.class);
	public static final EntityField END_TIME = new EntityField("end_time", true, LocalTime.class,
		   true);
	/** Roll call marks on a visit, empty when not marked: late and left early hold the time tapped, or "yes" when marked outside the class. */
	public static final EntityField LATE = new EntityField("late", true, String.class);
	public static final EntityField LEFT_EARLY = new EntityField("left_early", true, String.class);
	public static final EntityField OBSERVED = new EntityField("observed", true, String.class);
	public static final EntityField MISC = new EntityField("notes", false, String.class);
	public static final EntityField CAST = new EntityField("cast", true, String.class);
	public static final EntityField ROLE = new EntityField("role", true, String.class);
	public static final EntityField ID = new EntityField("id", true, String.class);
	public static final EntityField TEACHER = new EntityField("teacher", true, String.class);
	public static final EntityField DAYS_OF_THE_WEEK = new EntityField("days_of_the_week", false,
		   String.class, true);
	public static final EntityField DATE_OF_BIRTH = new EntityField("date_of_birth", true, LocalDate.class);
	public static final EntityField LEVEL = new EntityField("level", true, String.class);
	public static final EntityField EMAIL = new EntityField("email", true, String.class);
	public static final EntityField PHONE_NUMBER = new EntityField("phone_number", true, String.class);
	public static final EntityField MEDICAL_CONDITIONS = new EntityField("medical_conditions", true, String.class);
	public static final EntityField GENDER = new EntityField("gender", true, String.class);
	public static final EntityField DATE_JOINED = new EntityField("date_joined", true, LocalDate.class);
	public static final EntityField ADDRESS = new EntityField("address", true, String.class);
	public static final EntityField ACTIVITY_STATUS = new EntityField("activity_status", true, String.class);
	public static final EntityField TUITION_PLAN = new EntityField("tuition_plan", true, String.class);
	public static final EntityField BALANCE = new EntityField("balance", true, Double.class);
	public static final EntityField HEIGHT = new EntityField("height", true, Double.class);
	public static final EntityField GIRTH = new EntityField("girth", true, Double.class);
	public static final EntityField WAIST = new EntityField("waist", true, Double.class);
	public static final EntityField HIPS = new EntityField("hips", true, Double.class);
	public static final EntityField BUST_CHEST = new EntityField("bust_chest", true, Double.class);
	public static final EntityField INSEAM = new EntityField("inseam", true, Double.class);
	public static final EntityField SLEEVE_LENGTH = new EntityField("sleeve_length", true, Double.class);
	public static final EntityField NECK = new EntityField("neck", true, Double.class);
	public static final EntityField BACK_LENGTH = new EntityField("back_length", true, Double.class);
	public static final EntityField SHOE_SIZE = new EntityField("shoe_size", true, Double.class);
	public static final EntityField CLASSES_PER_WEEK = new EntityField("classes_per_week", true, Integer.class);
	public static final EntityField AUDIT_LOG = new EntityField("audit_log", true, String.class);
	public static final EntityField IS_ACTIVE = new EntityField("is_active", true, Boolean.class
		   , true);
	public static final EntityField USERNAME = new EntityField("username", true, String.class, true);
	public static final EntityField PASSWORD = new EntityField("hashed_password", true, String.class,
		   false);
	public static final EntityField ADMIN_ROLE = new EntityField("admin_role", true, String.class, true);
	public static final EntityField TYPE = new EntityField("object_type", true, String.class);
	public static final EntityField NOTES = new EntityField("notes", true, String.class);
	public static final EntityField MEASUREMENTS = new EntityField("measurements", true, String.class);
	public static final EntityField STUDENT = new EntityField("student", true, String.class);
	public static final EntityField COSTUME = new EntityField("costume", true, String.class);
	public static final EntityField COSTUME_STATUS = new EntityField("costume_status", true, String.class);
	
	/** A student's body measurements, in the order the student's measurement screen shows them. */
	public static final EntityField[] MEASUREMENT_FIELDS = { HEIGHT, GIRTH, WAIST, HIPS, BUST_CHEST, INSEAM,
		   SLEEVE_LENGTH, NECK, BACK_LENGTH, SHOE_SIZE };
	public static final String[] MEASUREMENT_LABELS = { "Height", "Girth", "Waist", "Hips", "Bust/Chest", "Inseam",
		   "Sleeve Length", "Neck", "Back Length", "Shoe Size" };
	
	public static final String ASSIGNED = "Assigned";
	public static final String NEEDS_ALTERATIONS = "Needs alterations";
	public static final String READY_FOR_SHOW = "Ready for show";
	public static final String[] COSTUME_STATUSES = { ASSIGNED, NEEDS_ALTERATIONS, READY_FOR_SHOW };
	
	/** The studio's name and address, printed at the top of every report. */
	public static final EntityField STUDIO_NAME = new EntityField("studio_name", true, String.class);
	public static final EntityField STUDIO_ADDRESS = new EntityField("studio_address", true, String.class);
	public static final EntityField STUDIO_COLOR = new EntityField("studio_color", true, String.class);
	public static final EntityField STUDIO_LOGO = new EntityField("studio_logo", true, String.class);
	/** Which shape of saved data the folder holds (see Migrations); missing means data from before stamping. */
	public static final EntityField DATA_VERSION = new EntityField("data_version", true, String.class);
	/** The studio colors a report can use, by name; the first is the default. */
	public static final String[][] STUDIO_COLORS = { { "Plum", "#7A4F69" }, { "Navy", "#1B2A41" }, { "Deep Teal", "#0B3B3C" }, { "Forest", "#2F4F3A" },
		   { "Burgundy", "#7B2D3B" }, { "Petrol Blue", "#163F4D" }, { "Charcoal", "#333842" }, { "Rose", "#8C3B5A" } };
	/** Report presets: which report, whose, and the chosen settings as JSON. */
	public static final EntityField REPORT = new EntityField("report", true, String.class);
	public static final EntityField OWNER = new EntityField("owner", true, String.class);
	public static final EntityField SETTINGS = new EntityField("settings", true, String.class);

	/** Auditions: each keeps its own rubric (JSON text) and judges, so past auditions keep their scale. */
	public static final EntityField RUBRIC = new EntityField("rubric", true, String.class);
	public static final EntityField JUDGES = new EntityField("judges", true, String.class);
	public static final EntityField AUDITION = new EntityField("audition", true, String.class);
	public static final EntityField SCORES = new EntityField("scores", true, String.class);
	public static final EntityField COMMENTS = new EntityField("comments", true, String.class);
	/** On a student: the name of their company rank (names, because reordering ranks changes their IDs). */
	public static final EntityField COMPANY_RANK = new EntityField("company_rank", true, String.class);

	/** Tuition entries: every payment, charge and correction, signed so that positive is credit and negative is owed. */
	public static final EntityField ENTRY_KIND = new EntityField("entry_kind", true, String.class);
	public static final EntityField AMOUNT = new EntityField("amount", true, Double.class);
	public static final EntityField METHOD = new EntityField("method", true, String.class);
	public static final EntityField LINK = new EntityField("link", true, String.class);
	public static final EntityField CLASS_PRICE = new EntityField("class_price", true, Double.class);
	public static final EntityField DISCOUNT = new EntityField("discount_percent", true, Double.class);
	public static final String STARTING = "Starting balance", PAYMENT = "Payment", CLASS_CHARGE = "Class", STUDIO_CHARGE = "Studio booking",
		   VOID = "Void", ADJUSTMENT = "Adjustment", REFUND = "Studio refund";
	public static final String[] PAYMENT_METHODS = { "", "Cash", "Check", "Card", "Other" };

	/** Studio booking requests: their state, who decided, when, and why. */
	public static final EntityField BOOKING_STATUS = new EntityField("booking_status", true, String.class);
	public static final EntityField REQUESTED_ON = new EntityField("requested_on", true, String.class);
	public static final EntityField DECIDED_BY = new EntityField("decided_by", true, String.class);
	public static final EntityField DECIDED_ON = new EntityField("decided_on", true, String.class);
	public static final EntityField REASON = new EntityField("reason", true, String.class);
	public static final String PENDING = "Pending", APPROVED = "Approved", DENIED = "Denied", CANCELLED = "Cancelled";
	public static final String ALREADY_BOOKED = "Studio already booked for this time.";

	/** Inbox messages: what kind of news, the text, and whether the student has opened it. */
	public static final EntityField INBOX_KIND = new EntityField("kind", true, String.class);
	public static final EntityField MESSAGE = new EntityField("message", true, String.class);
	public static final EntityField SEEN = new EntityField("seen", true, Boolean.class);
	public static final String INBOX_BOOKING = "Booking";
	public static final String INBOX_CLASS = "Class Change";
	/** One-day class changes and one-off classes: which kind, and (only while reading a day's classes) what changed. */
	public static final EntityField CHANGE_KIND = new EntityField("change_kind", true, String.class);
	public static final EntityField CHANGE_NOTE = new EntityField("change_note", true, String.class);
	/** Kiosks paired with the studio (key and pairing code kept only as hashes), and students' kiosk PINs (hashed). */
	public static final EntityField KEY_HASH = new EntityField("key_hash", true, String.class);
	public static final EntityField KIOSK_STATUS = new EntityField("kiosk_status", true, String.class);
	public static final EntityField CODE_HASH = new EntityField("code_hash", true, String.class);
	public static final EntityField CODE_EXPIRES = new EntityField("code_expires", true, String.class);
	public static final EntityField LAST_SEEN = new EntityField("last_seen", true, String.class);
	public static final EntityField PIN_HASH = new EntityField("pin_hash", true, String.class);
	/** "true" while a PIN is the studio's starting one, which the student replaces with their own at the kiosk. Data version 3. */
	public static final EntityField PIN_STARTER = new EntityField("pin_starter", true, String.class);
	/** Which website embeds the studio turned on ("schedule", "trial", comma-separated; missing: none), and trial-class requests sent through one. */
	public static final EntityField EMBEDS = new EntityField("embeds", true, String.class);
	public static final EntityField TRIAL_STATUS = new EntityField("trial_status", true, String.class);
	/** Parent accounts: their children (student IDs, comma-separated) and a one-time invitation (kept only as a hash). */
	public static final EntityField CHILDREN = new EntityField("children", true, String.class);
	public static final EntityField INVITE_HASH = new EntityField("invite_hash", true, String.class);
	public static final EntityField INVITE_EXPIRES = new EntityField("invite_expires", true, String.class);
	/** A parent account that is the adult student themself: that student's ID ("" for a parent). Data version 2. */
	public static final EntityField SELF = new EntityField("self", true, String.class);
	public static final EntityField STUDENT_LOGIN = new EntityField("student_login", true, String.class); // "true": a login a parent made for their teen
	/** The age from which a student signs their own forms and uploads their own medical documents. Data version 2. */
	public static final EntityField ADULT_AGE = new EntityField("adult_age", true, String.class);
	public static final EntityField TAX_ID = new EntityField("tax_id", true, String.class); // the studio's EIN or tax number, for year-end statements
	/** Forms to sign: the current PDF (an uploaded file's ID on the server), its version, and who must sign it. */
	public static final EntityField FORM_FILE = new EntityField("form_file", true, String.class);
	public static final EntityField FORM_VERSION = new EntityField("form_version", true, String.class);
	public static final EntityField NEEDED_BY = new EntityField("needed_by", true, String.class);
	public static final EntityField SIGNERS = new EntityField("signers", true, String.class); // a form's signatures: parent (missing), both, student
	public static final String INBOX_AUDITION = "Audition Results";
	public static final String INBOX_RANK = "Company Rank";

	/** What an admin role allows; each is a true/false column on AdminRolesRegistry. */
	public static final EntityField PERM_STUDENTS = new EntityField("perm_students", true, Boolean.class);
	public static final EntityField PERM_ATTENDANCE = new EntityField("perm_attendance", true, Boolean.class);
	public static final EntityField PERM_FINANCES = new EntityField("perm_finances", true, Boolean.class);
	public static final EntityField PERM_BOOKINGS = new EntityField("perm_bookings", true, Boolean.class);
	public static final EntityField PERM_SCHEDULES = new EntityField("perm_schedules_studios", true, Boolean.class);
	public static final EntityField PERM_PRODUCTIONS = new EntityField("perm_productions_costumes", true, Boolean.class);
	public static final EntityField PERM_AUDITIONS = new EntityField("perm_auditions_company", true, Boolean.class);
	public static final EntityField PERM_ADMINS = new EntityField("perm_admins_settings", true, Boolean.class);
	public static final EntityField PERM_MEDICAL = new EntityField("perm_medical_documents", true, Boolean.class); // data version 2
	// web only: messaging parents; missing in older data, so off for every role but the top one until given
	public static final EntityField PERM_MESSAGES = new EntityField("perm_messages", true, Boolean.class);
	// web only: injuries and modifications (for PTs and chosen teachers); off for all but the top role until given
	public static final EntityField PERM_INJURIES = new EntityField("perm_injuries", true, Boolean.class);
	// web only: costumes and fittings without the rest of the shows (a seamstress); Productions & Costumes includes it
	public static final EntityField PERM_COSTUMES = new EntityField("perm_costumes", true, Boolean.class);
	// web only: the front-desk register, items and stock; off for all but the top role until given
	public static final EntityField PERM_SALES = new EntityField("perm_sales", true, Boolean.class);
	public static final EntityField[] Permissions = { PERM_STUDENTS, PERM_ATTENDANCE, PERM_FINANCES, PERM_BOOKINGS,
		   PERM_SCHEDULES, PERM_PRODUCTIONS, PERM_AUDITIONS, PERM_ADMINS, PERM_MEDICAL, PERM_MESSAGES, PERM_INJURIES, PERM_COSTUMES, PERM_SALES };
	public static final String[] PERMISSION_LABELS = { "Students", "Attendance", "Finances", "Bookings",
		   "Schedules & Studios", "Productions & Costumes", "Auditions & Company", "Admins & Settings", "Medical documents", "Messages", "Injuries", "Costumes", "Sales" };
	/** Marks the one role that always has every permission and can't be deleted. Used as a "permission" for role editing. */
	public static final EntityField TOP_ROLE = new EntityField("top_role", true, Boolean.class);
	public static final String TOP_ROLE_NAME = "Admin";
	/** A role whose admins also get a teacher entry, so they can be put on classes. */
	public static final EntityField COUNTS_AS_TEACHER = new EntityField("counts_as_teacher", true, Boolean.class);
	/** On a teacher: the admin it was made for, if any. */
	public static final EntityField LINKED_ADMIN = new EntityField("linked_admin", true, String.class);
	
	
	
	//All permissions shall be added here as they are created.

}
