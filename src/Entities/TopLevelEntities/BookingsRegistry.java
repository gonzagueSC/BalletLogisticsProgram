package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.ConflictChecker;
import Core.Utilities.EntityField;
import Core.Utilities.FieldRules;
import Core.Utilities.FieldWarning;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.StudentEntity;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Studio booking requests. Each request is one record whose status moves Pending -> Approved / Denied / Cancelled;
 * the pending count and a student's booked hours are counted from these records when asked, never stored.
 */
public class BookingsRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = {
		   STUDENT, LOCATION, DATE, START_TIME, END_TIME, BOOKING_STATUS, REQUESTED_ON, DECIDED_BY, DECIDED_ON, REASON
	};

	/** Students can't cancel an approved booking this close to its start; an admin still can. */
	public static final Duration STUDENT_CANCEL_NOTICE = Duration.ofHours(48);

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE MM/dd/yyyy", Locale.ENGLISH);

	public BookingsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.bookings(), ENTITY_FIELDS, "BOOKING-%05d");

	}

	// ---- reading ----

	public LocalDate date ( String id ) { return LocalDate.parse(String.valueOf((Object) getFieldValue(id, DATE))); }

	public LocalTime start ( String id ) { return time(getFieldValue(id, START_TIME)); }

	public LocalTime end ( String id ) { return time(getFieldValue(id, END_TIME)); }

	private static LocalTime time ( Object stored ) { return stored instanceof LocalTime t ? t : LocalTime.parse(String.valueOf(stored)); }

	public String status ( String id ) { return getFieldValue(id, BOOKING_STATUS); }

	public double hours ( String id ) { return Duration.between(start(id), end(id)).toMinutes() / 60.0; }

	/** "Studio A, Tue 12/02/2026, 4:30 PM - 6:00 PM" */
	public String describe ( String id ) {

		return getFieldValue(id, LOCATION) + ", " + date(id).format(DAY) + ", "
			   + start(id).format(SchedulesRegistry.DISPLAY_TIME) + " - " + end(id).format(SchedulesRegistry.DISPLAY_TIME);

	}

	/** A student's requests, newest request first. */
	public List<String> forStudent ( String studentID ) {

		List<String> mine = new ArrayList<>(getOrderedIDs().stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT))).toList());
		java.util.Collections.reverse(mine);
		return mine;

	}

	/** Requests with a status, soonest first. */
	public List<String> withStatus ( String status ) {

		return getOrderedIDs().stream().filter(id -> status.equals(status(id)))
			   .sorted(Comparator.comparing(this::date).thenComparing(this::start)).toList();

	}

	public long pendingCount () { return getOrderedIDs().stream().filter(id -> PENDING.equals(status(id))).count(); }

	public List<String> onDate ( LocalDate date, String studio, String status ) {

		return getOrderedIDs().stream().filter(id -> status.equals(status(id)) && studio.equals(getFieldValue(id, LOCATION)) && date.equals(date(id))).toList();

	}

	public record Usage( int bookings, double hours ) { }

	/** Approved bookings dated from..to (inclusive), and their hours. */
	public Usage approvedUsage ( String studentID, LocalDate from, LocalDate to ) {

		List<String> approved = forStudent(studentID).stream()
			   .filter(id -> APPROVED.equals(status(id)) && !date(id).isBefore(from) && !date(id).isAfter(to)).toList();
		return new Usage(approved.size(), approved.stream().mapToDouble(this::hours).sum());

	}

	// ---- requesting ----

	/** A student's request. Refused, with the form field to show it under, when it's unreadable, past, or the studio is taken. */
	public String request ( String studentID, String studio, String dateText, String timesText ) throws Exception {

		if ( studio == null || studio.isBlank() ) throw new FieldWarning("Studio", "There are no studios yet. Ask the front desk.");
		LocalDate date;
		try {
			date = Chronos.getStandardizedDate(dateText);
		} catch ( AppWarning e ) {
			throw new FieldWarning("Date", e.getMessage());
		}
		String[] times = FieldRules.timeRange(timesText);
		if ( times == null ) throw new FieldWarning("Time", "Enter the times like 4:30 - 6 PM or 16:30 - 18:00.");
		LocalTime start = Chronos.getStandardizedTime(times[0]), end = Chronos.getStandardizedTime(times[1]);
		if ( !end.isAfter(start) ) throw new FieldWarning("Time", "The end time must be after the start time.");
		if ( date.atTime(start).isBefore(Core.Utilities.Chronos.now()) ) throw new FieldWarning("Date", "Pick a time that hasn't passed yet.");

		String clash = ConflictChecker.studioClash(date, start, end, studio, null);
		if ( clash != null ) throw new FieldWarning("Time", "Taken then by " + clash + ".");

		Map<EntityField, String> booking = new HashMap<>();
		booking.put(STUDENT, studentID);
		booking.put(LOCATION, studio);
		booking.put(DATE, date.toString());
		booking.put(START_TIME, Chronos.standardizeTime(start));
		booking.put(END_TIME, Chronos.standardizeTime(end));
		booking.put(BOOKING_STATUS, PENDING);
		booking.put(REQUESTED_ON, Core.Utilities.Chronos.now().withNano(0).toString());
		return createNewEntry(booking);

	}

	// ---- deciding ----

	/**
	 * Approves a pending request, then denies every other pending request that overlaps it in the same studio
	 * (the one automatic decision in the app). Returns the ones denied that way.
	 */
	public List<String> approve ( String id, String admin ) throws Exception {

		mustBe(id, PENDING);
		String clash = ConflictChecker.studioClash(date(id), start(id), end(id), getFieldValue(id, LOCATION), id);
		if ( clash != null ) throw new AppWarning("Can't approve: " + getFieldValue(id, LOCATION) + " is now taken by " + clash + ". Deny it instead.");

		decide(id, APPROVED, admin, null, "Approved booking: " + describe(id), "Your booking for " + describe(id) + " was approved.");
		EntityMapper.get(TuitionEntriesRegistry.class).chargeBooking(id, admin);

		List<String> bumped = new ArrayList<>();
		for ( String other : onDate(date(id), getFieldValue(id, LOCATION), PENDING) )
			if ( start(other).isBefore(end(id)) && start(id).isBefore(end(other)) ) {
				deny(other, admin, ALREADY_BOOKED);
				bumped.add(other);
			}
		return bumped;

	}

	public void deny ( String id, String admin, String reason ) throws Exception {

		mustBe(id, PENDING);
		decide(id, DENIED, admin, reason, "Denied booking: " + describe(id),
			   "Your booking request for " + describe(id) + " was denied." + because(reason));

	}

	/** The student's own cancel: any time while pending, and until 48 hours before the start once approved. */
	public void cancelByStudent ( String id ) throws Exception {

		if ( APPROVED.equals(status(id)) && !canStudentCancel(id) )
			throw new AppWarning("Approved bookings can't be cancelled within 48 hours of the start. Ask the front desk.");
		if ( !PENDING.equals(status(id)) && !APPROVED.equals(status(id)) ) throw new AppWarning("This booking is already " + status(id).toLowerCase() + ".");
		decide(id, CANCELLED, "the student", null, "Cancelled booking: " + describe(id), null);
		EntityMapper.get(TuitionEntriesRegistry.class).refundBooking(id, "the student"); // they gave 48 hours' notice

	}

	public boolean canStudentCancel ( String id ) {

		return PENDING.equals(status(id))
			   || APPROVED.equals(status(id)) && Core.Utilities.Chronos.now().plus(STUDENT_CANCEL_NOTICE).isBefore(date(id).atTime(start(id)));

	}

	/** An admin's cancel (illness, emergencies): any time, with a reason; the student is told. */
	public void cancelByAdmin ( String id, String admin, String reason, boolean refund ) throws Exception {

		if ( reason == null || reason.isBlank() ) throw new FieldWarning("Reason", "Enter a reason; the student will see it.");
		if ( !PENDING.equals(status(id)) && !APPROVED.equals(status(id)) ) throw new AppWarning("This booking is already " + status(id).toLowerCase() + ".");
		decide(id, CANCELLED, admin, reason, "Cancelled booking: " + describe(id),
			   "Your booking for " + describe(id) + " was cancelled by the studio." + because(reason));
		if ( refund ) EntityMapper.get(TuitionEntriesRegistry.class).refundBooking(id, admin);

	}

	/** Saves the decision on the request, logs it on the student, and tells them (inboxText null: no message). */
	private void decide ( String id, String status, String admin, String reason, String logAction, String inboxText ) throws Exception {

		changeRegisterValue(id, BOOKING_STATUS, status, true);
		changeRegisterValue(id, DECIDED_BY, admin, true);
		changeRegisterValue(id, DECIDED_ON, Core.Utilities.Chronos.now().withNano(0).toString(), true);
		changeRegisterValue(id, REASON, reason == null || reason.isBlank() ? null : reason.strip(), true);
		save();

		String studentID = getFieldValue(id, STUDENT);
		EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID).logDecision(StudentEntity.BOOKING, admin, logAction, reason);
		if ( inboxText != null ) EntityMapper.get(InboxRegistry.class).send(studentID, INBOX_BOOKING, inboxText);

	}

	private void mustBe ( String id, String status ) throws AppWarning {

		if ( !status.equals(status(id)) ) throw new AppWarning("This request is already " + status(id).toLowerCase() + ".");

	}

	private static String because ( String reason ) {

		return reason == null || reason.isBlank() ? "" : " Reason: " + reason.strip();

	}

}
