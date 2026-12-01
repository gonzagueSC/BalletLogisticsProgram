package server;

import Core.Databases.Studio;
import io.javalin.http.Context;
import io.javalin.http.UploadedFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Uploaded files (form PDFs and medical documents) in the files table, sealed with the studio's key. The type is taken
 * from the file's first bytes, never from its name or the browser. Files are only ever sent as downloads, so nothing
 * uploaded runs in the site's pages. Only with a database; studios kept as folders (development) have no uploads.
 */
final class Uploads {

	private Uploads () { }

	static final int MAX_BYTES = 10 * 1024 * 1024;
	static final String FORM = "form", MEDICAL = "medical";
	static final String PDF = ".pdf,application/pdf", MEDICAL_TYPES = ".pdf,.jpg,.jpeg,.png,.heic,application/pdf,image/jpeg,image/png,image/heic";

	record File( long id, String kind, String student, String type, int size, String sha256, String name, String by, Instant at ) { }

	/** The current studio's database store, or null when uploads aren't available (studios as folders). */
	static PostgresStore store () { return Studio.current().store() instanceof PostgresStore store ? store : null; }

	/** The bytes of an upload, or null when it's missing, empty or over 10 MB. */
	static byte[] bytes ( UploadedFile upload ) throws IOException {

		if ( upload == null || upload.size() < 1 || upload.size() > MAX_BYTES ) return null;
		try ( InputStream in = upload.content() ) {
			byte[] read = in.readNBytes(MAX_BYTES + 1);
			return read.length < 1 || read.length > MAX_BYTES ? null : read;
		}

	}

	/** The type from the file's first bytes: a PDF, or (when images are allowed) a JPEG, PNG or HEIC photo; null otherwise. */
	static String type ( byte[] file, boolean images ) {

		if ( starts(file, 0, "%PDF-".getBytes(StandardCharsets.US_ASCII)) ) return "application/pdf";
		if ( !images ) return null;
		if ( starts(file, 0, new byte[]{ (byte) 0xFF, (byte) 0xD8, (byte) 0xFF }) ) return "image/jpeg";
		if ( starts(file, 0, new byte[]{ (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A }) ) return "image/png";
		for ( String brand : List.of("ftypheic", "ftypheix", "ftyphevc", "ftypmif1") )
			if ( starts(file, 4, brand.getBytes(StandardCharsets.US_ASCII)) ) return "image/heic";
		return null;

	}

	private static boolean starts ( byte[] file, int at, byte[] magic ) {

		if ( file.length < at + magic.length ) return false;
		for ( int i = 0; i < magic.length; i++ ) if ( file[at + i] != magic[i] ) return false;
		return true;

	}

	static String sha256 ( byte[] bytes ) {

		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch ( java.security.GeneralSecurityException e ) {
			throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
		}

	}

	private static String about ( String kind, String student, String sha256 ) { return "file:" + kind + ":" + (student == null ? "" : student) + ":" + sha256; }

	/** A cleaned-up file name for showing and downloading: letters, digits, spaces and . _ - only. */
	static String cleanName ( String name ) {

		String clean = name == null ? "" : name.replaceAll(".*[/\\\\]", "").replaceAll("[^A-Za-z0-9 ._-]", "_").strip();
		return clean.isEmpty() ? "file" : clean.substring(0, Math.min(clean.length(), 100));

	}

	/** Keeps a checked file (type from type()); returns its ID. */
	static long save ( PostgresStore store, String kind, String student, String name, byte[] file, String type, String by ) throws SQLException {

		String sha = sha256(file);
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("""
			   insert into files (studio_id, kind, student_id, content_type, size, sha256, name, sealed, uploaded_by) values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""") ) {
			q.setLong(1, store.studio());
			q.setString(2, kind);
			q.setString(3, student);
			q.setString(4, type);
			q.setInt(5, file.length);
			q.setString(6, sha);
			q.setBytes(7, store.seal(cleanName(name).getBytes(StandardCharsets.UTF_8), "name:" + about(kind, student, sha)));
			q.setBytes(8, store.seal(file, about(kind, student, sha)));
			q.setString(9, by);
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				return r.getLong(1);
			}
		}

	}

	private static final String COLUMNS = "select id, kind, student_id, content_type, size, sha256, name, uploaded_by, uploaded_at from files ";

	/** The file with this ID in this studio, or null. */
	static File find ( PostgresStore store, long id ) throws SQLException {

		List<File> found = query(store, COLUMNS + "where studio_id = ? and id = ?", id);
		return found.isEmpty() ? null : found.getFirst();

	}

	/** A student's medical documents, newest first. */
	static List<File> medical ( PostgresStore store, String student ) throws SQLException {

		return query(store, COLUMNS + "where studio_id = ? and kind = 'medical' and student_id = ? order by id desc", student);

	}

	private static List<File> query ( PostgresStore store, String sql, Object value ) throws SQLException {

		List<File> files = new ArrayList<>();
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			q.setLong(1, store.studio());
			q.setObject(2, value);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					String kind = r.getString(2), student = r.getString(3), sha = r.getString(6);
					files.add(new File(r.getLong(1), kind, student, r.getString(4), r.getInt(5), sha,
						   new String(store.open(r.getBytes(7), "name:" + about(kind, student, sha)), StandardCharsets.UTF_8), r.getString(8), r.getTimestamp(9).toInstant()));
				}
			}
		}
		return files;

	}

	/** Sends the file as a download (never shown inside the site), checked against its fingerprint. */
	static void send ( Context ctx, PostgresStore store, File file ) throws SQLException {

		ctx.contentType(file.type()).header("Content-Disposition", "attachment; filename=\"" + file.name() + "\"")
			   .header("Content-Security-Policy", "sandbox").result(content(store, file));

	}

	/** Every file of the studio into zip under folder ("form/12-waiver.pdf", "medical/13-note.jpg"), for the studio's own download. */
	static void export ( PostgresStore store, java.util.zip.ZipOutputStream zip, String folder ) throws Exception {

		for ( File file : query(store, COLUMNS + "where studio_id = ? and id > ? order by id", 0L) ) {
			zip.putNextEntry(new java.util.zip.ZipEntry(folder + file.kind() + "/" + file.id() + "-" + file.name()));
			zip.write(content(store, file));
			zip.closeEntry();
		}

	}

	private static byte[] content ( PostgresStore store, File file ) throws SQLException {

		byte[] content;
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("select sealed from files where studio_id = ? and id = ?") ) {
			q.setLong(1, store.studio());
			q.setLong(2, file.id());
			try ( ResultSet r = q.executeQuery() ) {
				r.next();
				content = store.open(r.getBytes(1), about(file.kind(), file.student(), file.sha256()));
			}
		}
		if ( !sha256(content).equals(file.sha256()) ) throw new IllegalStateException("File " + file.id() + " doesn't match its fingerprint.");
		return content;

	}

	/** Removes a medical document (form PDFs are kept for good: signatures point at them). */
	static void removeMedical ( PostgresStore store, long id ) throws SQLException {

		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement("delete from files where studio_id = ? and id = ? and kind = 'medical'") ) {
			q.setLong(1, store.studio());
			q.setLong(2, id);
			q.executeUpdate();
		}

	}

}
