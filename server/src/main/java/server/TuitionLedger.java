package server;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static Core.Utilities.DataConstants.*;

/**
 * On the server, the studio's tuition entries (the desktop's tuition file) live only in the ledger. The shared code
 * still reads and saves "the tuition file"; for a studio in the database that file is this view of the ledger:
 * reading it lists the ledger's tuition entries in the desktop's format, and saving it posts each new entry to the
 * ledger, on the student's family account and the matching account (cash, card, bank, tuition, rental, discounts,
 * other income, opening balance). Saved entries can't be changed. A studio's tuition file from before (imported, or
 * saved before the ledger existed) is replayed into the ledger the first time it's read, then removed.
 * Entries of $0 move no money and aren't kept.
 */
final class TuitionLedger {

	static final String PATH = "Data/.AdminDetails/tuition";
	static final String ACH = "ACH"; // a bank payment through Stripe: lands with card payments, at Stripe
	private static final ObjectMapper JSON = new ObjectMapper();
	private static final String HEADER = "TYPE:COMPJSON\n";

	private final PostgresStore store;
	private Map<String, Map<String, String>> entries; // by tuition entry ID, as the desktop's file has them

	TuitionLedger ( PostgresStore store ) { this.store = store; }

	synchronized String read () throws IOException {

		load();
		return HEADER + JSON.writeValueAsString(entries);

	}

	/** The registry saving its whole file: posts the entries the ledger doesn't have yet; refuses changes to those it has. */
	synchronized void write ( String text ) throws IOException {

		load();
		Map<String, Map<String, String>> sent = parse(text);
		for ( var e : sent.entrySet() ) {
			Map<String, String> known = entries.get(e.getKey());
			if ( known == null ) post(e.getKey(), e.getValue());
			else if ( !same(known, e.getValue()) ) throw new IOException("Tuition entry " + e.getKey() + " can't be changed; add a void or an adjustment instead.");
		}

	}

	private static Map<String, Map<String, String>> parse ( String text ) throws IOException {

		String json = text.startsWith("TYPE:") ? text.substring(text.indexOf('\n') + 1) : text;
		return json.isBlank() ? new TreeMap<>() : new TreeMap<>(JSON.readValue(json, new TypeReference<Map<String, Map<String, String>>>() { }));

	}

	private static boolean same ( Map<String, String> a, Map<String, String> b ) {

		return cents(a) == cents(b) && String.valueOf(a.get(STUDENT.getName())).equals(String.valueOf(b.get(STUDENT.getName())))
			   && String.valueOf(a.get(ENTRY_KIND.getName())).equals(String.valueOf(b.get(ENTRY_KIND.getName())))
			   && String.valueOf(a.get(DATE.getName())).equals(String.valueOf(b.get(DATE.getName())));

	}

	private static long cents ( Map<String, String> entry ) { return Ledger.cents(String.valueOf(new java.math.BigDecimal(entry.get(AMOUNT.getName())).toPlainString())); }

	private void load () throws IOException {

		if ( entries != null ) return;
		try {
			entries = new TreeMap<>(); // posting below adds to it
			String stored = store.storedText(PATH);
			if ( stored != null ) { // from before the ledger: replay it (each post counts once, so a crash part-way is finished next time)
				for ( var e : parse(stored).entrySet() ) post(e.getKey(), e.getValue());
				store.removeStored(PATH);
			}
			entries = project();
		} catch ( SQLException e ) {
			entries = null;
			throw new IOException("Couldn't read the studio's tuition from the ledger", e);
		}

	}

	/** The ledger's tuition entries, as the desktop's file lists them. */
	private Map<String, Map<String, String>> project () throws SQLException, IOException {

		Map<String, Map<String, String>> found = new TreeMap<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
			   select e.id, e.happened_on, e.memo, e.recorded_by, l.cents, l.student_id from ledger_entries e
			   join ledger_lines l on l.entry_id = e.id join ledger_accounts a on a.id = l.account_id
			   where e.studio_id = ? and a.family_id is not null and l.student_id is not null""") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					String text = new String(store.open(r.getBytes(3), "ledger:" + r.getObject(1)), StandardCharsets.UTF_8);
					JsonNode memo = text.startsWith("{") ? JSON.readTree(text) : null;
					if ( memo == null || !memo.hasNonNull("tuition") ) continue; // a family move or another entry, not a tuition entry
					Map<String, String> entry = new LinkedHashMap<>();
					entry.put(STUDENT.getName(), r.getString(6));
					entry.put(DATE.getName(), r.getObject(2, LocalDate.class).toString());
					entry.put(ENTRY_KIND.getName(), memo.path("kind").asText());
					entry.put(AMOUNT.getName(), String.valueOf(-r.getLong(5) / 100.0));
					entry.put(DECIDED_BY.getName(), r.getString(4));
					for ( String field : List.of(METHOD.getName(), NOTES.getName(), LINK.getName()) )
						entry.put(field, memo.hasNonNull(field) ? memo.path(field).asText() : null);
					found.put(memo.path("tuition").asText(), entry);
				}
			}
		}
		return found;

	}

	/** One tuition entry into the ledger: the student's family account against the account its kind belongs to. */
	private void post ( String id, Map<String, String> entry ) throws IOException {

		long cents = cents(entry); // positive: the student's credit grows (a payment); negative: they owe more (a charge)
		if ( cents == 0 ) return;
		String student = entry.get(STUDENT.getName()), kind = entry.get(ENTRY_KIND.getName());
		try {
			long family = Ledger.familyAccount(store, Families.key(Families.of(store, student)));
			long other = Ledger.account(store, counter(kind, entry.get(METHOD.getName()), entry.get(LINK.getName()), cents));
			Map<String, String> memo = new LinkedHashMap<>();
			memo.put("tuition", id);
			memo.put("kind", kind);
			for ( String field : List.of(METHOD.getName(), NOTES.getName(), LINK.getName()) ) if ( entry.get(field) != null ) memo.put(field, entry.get(field));
			String by = entry.get(DECIDED_BY.getName());
			Ledger.post(store, new Ledger.Entry(Ledger.idFor(store.studio() + ":tuition:" + id), LocalDate.parse(entry.get(DATE.getName())), JSON.writeValueAsString(memo),
				   by == null || by.isBlank() ? "unknown" : by, null, List.of(new Ledger.Line(family, -cents, student), new Ledger.Line(other, cents, student))));
			entries.put(id, entry);
		} catch ( SQLException e ) {
			throw new IOException("Couldn't record tuition entry " + id + " in the ledger", e);
		}

	}

	/** The account on the other side of a tuition entry. */
	private String counter ( String kind, String method, String link, long cents ) {

		if ( VOID.equals(kind) ) { // back out of the account the voided payment went into
			Map<String, String> payment = link == null ? null : entries.get(link);
			return counter(PAYMENT, payment == null ? null : payment.get(METHOD.getName()), null, -cents);
		}
		if ( PAYMENT.equals(kind) ) return "Cash".equalsIgnoreCase(method) ? "cash" : "Card".equalsIgnoreCase(method) || ACH.equalsIgnoreCase(method) ? "card" : "bank";
		if ( CLASS_CHARGE.equals(kind) ) return "tuition";
		if ( STUDIO_CHARGE.equals(kind) || REFUND.equals(kind) ) return "rental";
		if ( STARTING.equals(kind) ) return "opening";
		if ( ADJUSTMENT.equals(kind) ) return link != null && link.startsWith("scholarship:") ? "scholarships" : cents > 0 ? "discounts" : "other_income";
		return "other_income";

	}

}
