package server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Signed forms, kept for good. Each signature records exactly what was signed (the PDF's fingerprint and version), for
 * which student, by whom (the typed name, a parent or the adult student), when, and from which IP address and device.
 * Its own fingerprint covers all of that and the previous signature's fingerprint: a changed record no longer matches
 * its fingerprint, and giving it a new one breaks the next record's link, so hiding a change means rewriting every later
 * record (while signers keep receipts with the originals). verify() finds both. The database refuses changes and removals.
 */
final class Signatures {

	private Signatures () { }

	private static final ObjectMapper JSON = new ObjectMapper();
	static final String FIRST = "0".repeat(64), PARENT = "parent", STUDENT = "student";

	record Signature( long id, String form, int version, long file, String formSha256, String student, String signerKind, String signer, String typedName,
	                  String ip, String device, Instant at, String previous, String hash ) {

		/** What the fingerprint covers, in a fixed order. */
		String recorded ( long studio ) {

			return String.join("\n", String.valueOf(studio), previous, form, String.valueOf(version), String.valueOf(file), formSha256, student, signerKind, signer,
				   typedName, ip, device, at.toString());

		}

	}

	/** Records a signature for the form's version (its PDF is file, fingerprint formSha256); returns it. Run inside the studio's turn. */
	static Signature sign ( PostgresStore store, String form, int version, Uploads.File file, String student, String signerKind, String signer,
	                        String typedName, String ip, String device ) throws Exception {

		String previous;
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select hash from signatures where studio_id = ? order by id desc limit 1") ) {
			q.setLong(1, store.studio());
			try ( ResultSet r = q.executeQuery() ) {
				previous = r.next() ? r.getString(1) : FIRST;
			}
		}
		Instant at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
		String cleanDevice = device == null ? "" : device.substring(0, Math.min(device.length(), 300));
		Signature draft = new Signature(0, form, version, file.id(), file.sha256(), student, signerKind, signer, typedName, ip, cleanDevice, at, previous, null);
		String hash = Uploads.sha256(draft.recorded(store.studio()).getBytes(StandardCharsets.UTF_8));
		byte[] details = JSON.writeValueAsBytes(Map.of("name", typedName, "ip", ip, "device", cleanDevice));
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
			   insert into signatures (studio_id, form_id, form_version, file_id, form_sha256, student_id, signer_kind, signer_id, details, signed_at, previous_hash, hash)
			   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""") ) {
			q.setLong(1, store.studio());
			q.setString(2, form);
			q.setInt(3, version);
			q.setLong(4, file.id());
			q.setString(5, file.sha256());
			q.setString(6, student);
			q.setString(7, signerKind);
			q.setString(8, signer);
			q.setBytes(9, store.seal(details, "signature:" + previous));
			q.setTimestamp(10, Timestamp.from(at));
			q.setString(11, previous);
			q.setString(12, hash);
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				return new Signature(r.getLong(1), form, version, file.id(), file.sha256(), student, signerKind, signer, typedName, ip, cleanDevice, at, previous, hash);
			}
		}

	}

	private static final String COLUMNS = "select id, form_id, form_version, file_id, form_sha256, student_id, signer_kind, signer_id, details, signed_at, previous_hash, hash from signatures ";

	static List<Signature> forForm ( PostgresStore store, String form ) throws Exception { return query(store, COLUMNS + "where studio_id = ? and form_id = ? order by id", form); }

	static List<Signature> forStudent ( PostgresStore store, String student ) throws Exception { return query(store, COLUMNS + "where studio_id = ? and student_id = ? order by id", student); }

	static Signature find ( PostgresStore store, long id ) throws Exception {

		List<Signature> found = query(store, COLUMNS + "where studio_id = ? and id = ?", id);
		return found.isEmpty() ? null : found.getFirst();

	}

	/** How many of the studio's signatures don't match their fingerprint or their place in the chain (0 when all is intact), and how many there are. */
	static int[] verify ( PostgresStore store ) throws Exception {

		List<Signature> all = query(store, COLUMNS + "where studio_id = ? order by id", null);
		int broken = 0;
		String previous = FIRST;
		for ( Signature s : all ) {
			boolean ok = s.previous().equals(previous) && s.hash().equals(Uploads.sha256(s.recorded(store.studio()).getBytes(StandardCharsets.UTF_8)));
			if ( !ok ) broken++;
			previous = s.hash();
		}
		return new int[]{ broken, all.size() };

	}

	/** Every signature as CSV, for the studio's own download. */
	static String csv ( PostgresStore store ) throws Exception {

		StringBuilder out = new StringBuilder("id,form,version,file,form_sha256,student,signer_kind,signer,typed_name,signed_at,ip,device,previous_hash,hash\n");
		for ( Signature s : query(store, COLUMNS + "where studio_id = ? order by id", null) )
			out.append(String.join(",", java.util.stream.Stream.of(String.valueOf(s.id()), s.form(), String.valueOf(s.version()), String.valueOf(s.file()), s.formSha256(), s.student(),
				   s.signerKind(), s.signer(), s.typedName(), s.at().toString(), s.ip(), s.device(), s.previous(), s.hash()).map(v -> "\"" + v.replace("\"", "\"\"") + "\"").toList())).append('\n');
		return out.toString();

	}

	private static List<Signature> query ( PostgresStore store, String sql, Object value ) throws Exception {

		List<Signature> found = new ArrayList<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			q.setLong(1, store.studio());
			if ( value != null ) q.setObject(2, value);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					JsonNode details;
					try {
						details = JSON.readTree(store.open(r.getBytes(9), "signature:" + r.getString(11)));
					} catch ( IllegalStateException unreadable ) { // a record moved or altered: shown as broken, never as someone's signature
						details = JSON.createObjectNode();
					}
					found.add(new Signature(r.getLong(1), r.getString(2), r.getInt(3), r.getLong(4), r.getString(5), r.getString(6), r.getString(7), r.getString(8),
						   details.path("name").asText(""), details.path("ip").asText(""), details.path("device").asText(""), r.getTimestamp(10).toInstant(),
						   r.getString(11), r.getString(12)));
				}
			}
		}
		return found;

	}

}
