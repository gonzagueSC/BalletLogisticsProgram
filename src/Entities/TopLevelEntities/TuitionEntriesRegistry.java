package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FieldWarning;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.StudentEntity;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Every payment, charge and correction for every student, as dated entries signed so positive is credit and
 * negative is owed. A balance is always the sum of a student's entries; it is never typed in or stored. Entries are
 * never edited or deleted: a mistake is fixed by a new entry (a void or an adjustment) with a reason.
 */
public class TuitionEntriesRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { STUDENT, DATE, ENTRY_KIND, AMOUNT, DECIDED_BY, METHOD, NOTES, LINK };

	public TuitionEntriesRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.tuitionEntries(), ENTITY_FIELDS, "ENTRY-%06d");

	}

	/** How amounts are written: the web server sets the studio's currency; unset (the desktop), US dollars. */
	public interface Formatter { String format ( double amount ); }

	public static volatile Formatter formatter;

	public static String money ( double amount ) {

		Formatter f = formatter;
		return f == null ? NumberFormat.getCurrencyInstance(Locale.US).format(amount) : f.format(amount);

	}

	/** "$45.00 credit", "owes $20.00" or "$0.00". */
	public static String balanceText ( double balance ) {

		if ( Math.abs(balance) < 0.005 ) return money(0);
		return balance > 0 ? money(balance) + " credit" : "owes " + money(-balance);

	}

	// ---- reading ----

	public double amount ( String id ) { return Double.parseDouble(String.valueOf((Object) getFieldValue(id, AMOUNT))); }

	public LocalDate date ( String id ) { return LocalDate.parse(String.valueOf((Object) getFieldValue(id, DATE))); }

	public String kind ( String id ) { return getFieldValue(id, ENTRY_KIND); }

	/** A student's entries in the order they count: by date, then the order they were entered. */
	public List<String> forStudent ( String studentID ) {

		return getOrderedIDs().stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT)))
			   .sorted(Comparator.comparing(this::date)).toList(); // stable sort keeps entry order within a day

	}

	public double balance ( String studentID ) { return forStudent(studentID).stream().mapToDouble(this::amount).sum(); }

	/** Every student's balance in one pass, for the directory's Owes Money filter. */
	public Map<String, Double> balances () {

		Map<String, Double> all = new HashMap<>();
		for ( String id : getOrderedIDs() ) all.merge(getFieldValue(id, STUDENT), amount(id), Double::sum);
		return all;

	}

	/** The void entry that reverses this payment, or null. */
	public String voidOf ( String paymentID ) {

		return getOrderedIDs().stream().filter(id -> VOID.equals(kind(id)) && paymentID.equals(getFieldValue(id, LINK))).findFirst().orElse(null);

	}

	// ---- admin entries ----

	public String recordPayment ( String studentID, String amountText, String dateText, String method, String note, String admin ) throws Exception {

		double amount = positive(amountText);
		LocalDate date;
		try {
			date = dateText == null || dateText.isBlank() ? Core.Utilities.Chronos.today() : Core.Utilities.Chronos.getStandardizedDate(dateText);
		} catch ( AppWarning e ) {
			throw new FieldWarning("Date", e.getMessage());
		}
		String id = add(studentID, date, PAYMENT, amount, admin, blankToNull(method), blankToNull(note), null);
		log(studentID, admin, "Recorded payment of " + money(amount) + (blankToNull(method) == null ? "" : " (" + method.toLowerCase() + ")"), note);
		return id;

	}

	/** Reverses a payment with a new entry; the payment stays in the history. */
	public String voidPayment ( String paymentID, String reason, String admin ) throws Exception {

		if ( !PAYMENT.equals(kind(paymentID)) ) throw new AppWarning("Only payments can be voided.");
		if ( voidOf(paymentID) != null ) throw new AppWarning("This payment was already voided.");
		if ( reason == null || reason.isBlank() ) throw new FieldWarning("Reason", "Enter why the payment is being voided.");
		String studentID = getFieldValue(paymentID, STUDENT);
		String id = add(studentID, Core.Utilities.Chronos.today(), VOID, -amount(paymentID), admin, null, reason.strip(), paymentID);
		log(studentID, admin, "Voided the " + money(amount(paymentID)) + " payment of " + date(paymentID).format(DateFormat), reason);
		return id;

	}

	/** credit true adds to the balance, false charges it. */
	public String adjust ( String studentID, boolean credit, String amountText, String reason, String admin ) throws Exception {

		double amount = positive(amountText);
		if ( reason == null || reason.isBlank() ) throw new FieldWarning("Reason", "Enter why the balance is being adjusted.");
		String id = add(studentID, Core.Utilities.Chronos.today(), ADJUSTMENT, credit ? amount : -amount, admin, null, reason.strip(), null);
		log(studentID, admin, "Adjusted the balance by " + (credit ? "+" : "-") + money(amount), reason);
		return id;

	}

	// ---- automatic charges ----

	/** A check-in to a class costs the class price less the student's discount; Open Practice never reaches here. */
	public void chargeClass ( String studentID, String className ) throws Exception { chargeClass(studentID, className, Core.Utilities.Chronos.today()); }

	/**
	 * What a check-in costs before the student's discount, when the web service prices it (tuition by classes a week:
	 * nothing while the plan covers it, the drop-in price beyond); null everywhere else, where every check-in costs the
	 * studio's class price. A function with no data of its own: it reads the current studio when asked.
	 */
	public interface CheckInPrice { double price ( String studentID, String className, LocalDate day ) throws Exception; }

	public static volatile CheckInPrice checkInPrice;

	/** On the day of the check-in: one a kiosk saved offline is charged on the day it happened, not the day it arrived. */
	public void chargeClass ( String studentID, String className, LocalDate day ) throws Exception {

		CheckInPrice priced = checkInPrice;
		double price = priced == null ? EntityMapper.get(ConfigEntity.class).classPrice() : priced.price(studentID, className, day);
		if ( price <= 0 ) return;
		double discount = EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID).discount();
		add(studentID, day, CLASS_CHARGE, -round(price * (1 - discount / 100)), "check-in", null, className, null);

	}

	/** A check-in's class charge, not tuition charged by staff. */
	public boolean isCheckInCharge ( String id ) { return CLASS_CHARGE.equals(kind(id)) && "check-in".equals(getFieldValue(id, DECIDED_BY)); }

	/** Gives back the check-in charges for that class that day (a roll call marked by mistake), each one once. */
	public void unchargeClass ( String studentID, String className, LocalDate day, String admin ) throws Exception {

		Set<String> back = takenBack(studentID);
		for ( String id : forStudent(studentID) )
			if ( isCheckInCharge(id) && day.equals(date(id)) && className.equals(getFieldValue(id, NOTES)) && !back.contains(id) )
				add(studentID, Core.Utilities.Chronos.today(), ADJUSTMENT, -amount(id), admin, null, "Taken back: " + className + " on " + day.format(DateFormat), id);

	}

	/** The student's charges that were given back: an adjustment names the charge it gives back in LINK. */
	public Set<String> takenBack ( String studentID ) {

		Set<String> back = new HashSet<>();
		for ( String id : forStudent(studentID) ) if ( ADJUSTMENT.equals(kind(id)) && getFieldValue(id, LINK) != null ) back.add(getFieldValue(id, LINK));
		return back;

	}

	/** A cycle's tuition (a month or a quarter of classes), charged by staff; link names the cycle so it reads back. */
	public String chargeTuition ( String studentID, LocalDate day, double amount, String note, String admin, String link ) throws Exception {

		String id = add(studentID, day, CLASS_CHARGE, -round(amount), admin, null, note, link);
		log(studentID, admin, "Charged tuition of " + money(amount), note);
		return id;

	}

	/** A scholarship taken off a tuition charge (the web service's): a credit, linked to the award and cycle it's for. */
	public String scholarship ( String studentID, LocalDate day, double amount, String note, String admin, String link ) throws Exception {

		return add(studentID, day, ADJUSTMENT, round(amount), admin, null, note, link);

	}

	/** An approved booking costs its hours at the studio's hourly rate. */
	public void chargeBooking ( String bookingID, String admin ) throws Exception {

		BookingsRegistry bookings = EntityMapper.get(BookingsRegistry.class);
		StudiosRegistry studios = EntityMapper.get(StudiosRegistry.class);
		String studio = bookings.getFieldValue(bookingID, LOCATION);
		Object rate = studios.checkForStudio(studio) ? studios.getFieldValue(studios.getStudioID(studio), PRICE) : null;
		double cost = rate == null ? 0 : round(bookings.hours(bookingID) * Double.parseDouble(String.valueOf(rate)));
		if ( cost <= 0 ) return;
		add(bookings.getFieldValue(bookingID, STUDENT), Core.Utilities.Chronos.today(), STUDIO_CHARGE, -cost, admin, null, bookings.describe(bookingID), bookingID);

	}

	/** Gives back a booking's studio charge, once. Returns the amount refunded (0 when it was never charged). */
	public double refundBooking ( String bookingID, String by ) throws Exception {

		String charge = getOrderedIDs().stream().filter(id -> STUDIO_CHARGE.equals(kind(id)) && bookingID.equals(getFieldValue(id, LINK))).findFirst().orElse(null);
		boolean refunded = getOrderedIDs().stream().anyMatch(id -> REFUND.equals(kind(id)) && bookingID.equals(getFieldValue(id, LINK)));
		if ( charge == null || refunded ) return 0;
		add(getFieldValue(charge, STUDENT), Core.Utilities.Chronos.today(), REFUND, -amount(charge), by, null, getFieldValue(charge, NOTES), bookingID);
		return -amount(charge);

	}

	// ---- the monthly suggestion ----

	public record Suggestion( YearMonth month, double classes, double classCost, double studioHours, double studioCost, double balance, double amount ) { }

	/**
	 * What to ask for next month: the last three full months' average classes (priced at today's price and
	 * discount) and studio charges, minus any credit or plus any debt. Never below zero, never sent anywhere.
	 */
	public Suggestion suggestion ( String studentID ) throws Exception {

		YearMonth now = YearMonth.now(), first = now.minusMonths(3);
		LocalDate from = first.atDay(1), to = now.minusMonths(1).atEndOfMonth();
		List<String> recent = forStudent(studentID).stream().filter(id -> !date(id).isBefore(from) && !date(id).isAfter(to)).toList();

		double classes = recent.stream().filter(id -> CLASS_CHARGE.equals(kind(id))).count() / 3.0;
		double price = EntityMapper.get(ConfigEntity.class).classPrice();
		double discount = EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID).discount();
		double classCost = round(classes * price * (1 - discount / 100));

		BookingsRegistry bookings = EntityMapper.get(BookingsRegistry.class);
		double studioHours = bookings.forStudent(studentID).stream()
			   .filter(id -> APPROVED.equals(bookings.status(id)) && !bookings.date(id).isBefore(from) && !bookings.date(id).isAfter(to))
			   .mapToDouble(bookings::hours).sum() / 3.0;
		double studioCost = round(-recent.stream().filter(id -> STUDIO_CHARGE.equals(kind(id)) || REFUND.equals(kind(id))).mapToDouble(this::amount).sum() / 3.0);

		double balance = balance(studentID);
		return new Suggestion(now.plusMonths(1), classes, classCost, studioHours, studioCost, balance, Math.max(0, round(classCost + studioCost - balance)));

	}

	// ---- the update that replaced the typed balance ----

	/** Each student with a typed balance and no entries yet gets it as a starting entry, so nothing is lost. */
	public void migrateTypedBalances () throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		Map<String, Double> existing = balances();
		for ( String studentID : students.getOrderedIDs() ) {
			if ( existing.containsKey(studentID) ) continue;
			Object typed = students.getStudent(studentID).getFieldValue(BALANCE);
			double balance = typed == null ? 0 : Double.parseDouble(String.valueOf(typed));
			if ( balance != 0 && balance != -1 ) // -1 was the old "not set"
				add(studentID, Core.Utilities.Chronos.today(), STARTING, balance, "update", null, "Balance typed before entries existed", null);
		}

	}

	// ---- helpers ----

	private String add ( String studentID, LocalDate date, String kind, double amount, String by, String method, String note, String link ) throws AppWarning, IOException {

		Map<EntityField, String> entry = new HashMap<>();
		entry.put(STUDENT, studentID);
		entry.put(DATE, date.toString());
		entry.put(ENTRY_KIND, kind);
		entry.put(AMOUNT, String.valueOf(amount));
		entry.put(DECIDED_BY, by);
		if ( method != null ) entry.put(METHOD, method);
		if ( note != null ) entry.put(NOTES, note);
		if ( link != null ) entry.put(LINK, link);
		return createNewEntry(entry);

	}

	private static void log ( String studentID, String admin, String action, String reason ) throws Exception {

		EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID).logDecision(StudentEntity.FINANCIAL, admin, action, reason);

	}

	private static double positive ( String text ) throws FieldWarning {

		String plain = text.strip().replace("$", "").replace(",", "");
		if ( !plain.matches("\\d{1,6}(\\.\\d{1,2})?") ) // never "1e9" or "12.345"; up to $999,999.99
			throw new FieldWarning("Amount", "Enter the amount in dollars and cents, like 120.50.");
		try {
			double amount = Double.parseDouble(plain);
			if ( amount <= 0 ) throw new FieldWarning("Amount", "Enter an amount above zero.");
			return round(amount);
		} catch ( NumberFormatException e ) {
			throw new FieldWarning("Amount", "Enter the amount as a number, like 120.50.");
		}

	}

	private static double round ( double amount ) { return Math.round(amount * 100) / 100.0; }

	private static String blankToNull ( String text ) { return text == null || text.isBlank() ? null : text.strip(); }

}
