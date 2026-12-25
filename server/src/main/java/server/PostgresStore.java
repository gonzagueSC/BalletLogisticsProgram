package server;

import Core.Databases.Store;

import javax.crypto.SecretKey;
import javax.sql.DataSource;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * One studio's data in PostgreSQL: each file of the desktop layout is a row in documents, found by its path inside the
 * studio. Every query names this studio's id, so it can only ever see its own rows; paths outside its folder are
 * refused before any query. Writes for one studio go one at a time. Every document is encrypted with the studio's own
 * key (Keys), bound to the studio and its path.
 * shortcut: no version check between writers, safe while one server instance holds each studio's registries in memory;
 * add a version check (the column exists) before running more than one instance.
 */
public final class PostgresStore implements Store {

	private final DataSource database;
	private final long studio;
	private final SecretKey key;
	private final Path root;
	private final TuitionLedger tuition = new TuitionLedger(this); // the tuition file is a view of the ledger

	/** The store for studio (its id in studios), whose files are laid out under root (a path that never exists on disk). */
	public PostgresStore ( DataSource database, Keys keys, long studio, File root ) {

		this.database = database;
		this.studio = studio;
		this.key = keys.of(studio);
		this.root = root.toPath().toAbsolutePath().normalize();

	}

	private static String about ( long studio, String path ) { return studio + ":" + path; }

	/** A stored document's text, or null when there's none (the tuition view uses it to replay a tuition file from before the ledger). */
	String storedText ( String path ) throws java.sql.SQLException {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select sealed from documents where studio_id = ? and path = ?") ) {
			q.setLong(1, studio);
			q.setString(2, path);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? open(key, studio, path, r.getBytes(1)) : null;
			}
		}

	}

	@Override
	public byte[] logo () {

		try {
			Long id = Logo.id(this);
			return id == null ? null : Uploads.content(this, Uploads.find(this, id));
		} catch ( java.sql.SQLException e ) {
			throw new IllegalStateException("Couldn't read the studio's logo", e);
		}

	}

	void removeStored ( String path ) throws java.sql.SQLException {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("delete from documents where studio_id = ? and path = ?") ) {
			q.setLong(1, studio);
			q.setString(2, path);
			q.executeUpdate();
		}

	}

	/** This studio's ID in the database, and the database: for its other rows (uploaded files, signatures). */
	long studio () { return studio; }

	DataSource database () { return database; }

	/** Seals bytes kept outside the documents with the studio's key; about says what they are, so they can't be swapped. */
	byte[] seal ( byte[] plain, String about ) { return Keys.seal(key, plain, studio + ":" + about); }

	byte[] open ( byte[] sealed, String about ) { return Keys.open(key, sealed, studio + ":" + about); }

	/**
	 * A keyed fingerprint of text (hex HMAC-SHA256), to find matching sealed details without opening them: the same
	 * text gives the same fingerprint in this studio only, and it can't be reversed or guessed without the studio's key.
	 * The HMAC key is derived from the studio's key, so the encryption key itself is never used for two jobs.
	 */
	String fingerprint ( String text ) {

		try {
			javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
			mac.init(new javax.crypto.spec.SecretKeySpec(key.getEncoded(), "HmacSHA256"));
			byte[] derived = mac.doFinal(("fingerprint:" + studio).getBytes(StandardCharsets.UTF_8));
			mac.init(new javax.crypto.spec.SecretKeySpec(derived, "HmacSHA256"));
			return java.util.HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
		} catch ( java.security.GeneralSecurityException e ) {
			throw new IllegalStateException("HMAC-SHA256 isn't available", e);
		}

	}

	static byte[] seal ( SecretKey key, long studio, String path, String text ) { return Keys.seal(key, text.getBytes(StandardCharsets.UTF_8), about(studio, path)); }

	static String open ( SecretKey key, long studio, String path, byte[] sealed ) { return new String(Keys.open(key, sealed, about(studio, path)), StandardCharsets.UTF_8); }

	/**
	 * Gives a key to each studio with documents saved before encryption existed and encrypts them; run before serving.
	 * Once done, a start costs one query. Safe to run again after a crash: what's done stays done.
	 */
	static void sealPlainDocuments ( DataSource database, Keys keys ) throws SQLException {

		List<Long> studios = new ArrayList<>();
		try ( Connection c = database.getConnection(); ResultSet r = c.createStatement().executeQuery("select distinct studio_id from documents where content is not null") ) {
			while ( r.next() ) studios.add(r.getLong(1));
		}
		for ( long id : studios ) {
			SecretKey key = keys.find(id);
			if ( key == null ) key = keys.create(id);
			try ( Connection c = database.getConnection();
			      PreparedStatement q = c.prepareStatement("select path, content from documents where studio_id = ? and content is not null");
			      PreparedStatement u = c.prepareStatement("update documents set sealed = ?, content = null where studio_id = ? and path = ?") ) {
				c.setAutoCommit(false);
				q.setLong(1, id);
				try ( ResultSet r = q.executeQuery() ) {
					while ( r.next() ) {
						u.setBytes(1, seal(key, id, r.getString(1), r.getString(2)));
						u.setLong(2, id);
						u.setString(3, r.getString(1));
						u.executeUpdate();
					}
				}
				c.commit();
			}
		}

	}

	/** "Data/.AdminDetails/bookings" for a file under root; anything outside the studio is refused. */
	private String path ( File file ) {

		Path full = file.toPath().toAbsolutePath().normalize();
		if ( !full.startsWith(root) ) throw new SecurityException("That file is outside this studio's data.");
		return root.relativize(full).toString().replace(File.separatorChar, '/');

	}

	/** The same path as a LIKE prefix for what's inside it ("Data/Attendance/%"), with LIKE's wildcards escaped. */
	private static String inside ( String path ) {

		String escaped = path.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
		return path.isEmpty() ? "%" : escaped + "/%";

	}

	public boolean exists ( File file ) {

		String path = path(file);
		if ( path.equals(TuitionLedger.PATH) ) return true;
		return ask("select exists (select 1 from documents where studio_id = ? and (path = ? or path like ? escape '\\'))", path, inside(path));

	}

	public boolean isFolder ( File file ) {

		String path = path(file);
		return path.isEmpty() || ask("select exists (select 1 from documents where studio_id = ? and path like ? escape '\\')", inside(path));

	}

	public Reader reader ( File file ) throws IOException {

		String path = path(file);
		if ( path.equals(TuitionLedger.PATH) ) return new StringReader(tuition.read());
		try ( Connection c = database.getConnection();
		      PreparedStatement q = c.prepareStatement("select sealed from documents where studio_id = ? and path = ?") ) {
			q.setLong(1, studio);
			q.setString(2, path);
			try ( ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) throw new FileNotFoundException(path);
				return new StringReader(open(key, studio, path, r.getBytes(1)));
			}
		} catch ( SQLException e ) {
			throw new IOException("Couldn't read " + path, e);
		}

	}

	/** Collects what's written and saves it when closed: appended to the document, or replacing it. */
	public Writer writer ( File file, boolean append ) {

		String path = path(file);
		return new StringWriter() {
			private boolean saved;

			@Override
			public void close () throws IOException {
				if ( saved ) return;
				saved = true;
				save(path, toString(), append);
			}
		};

	}

	private void save ( String path, String content, boolean append ) throws IOException {

		if ( path.equals(TuitionLedger.PATH) ) {
			tuition.write(append ? tuition.read() + content : content);
			return;
		}
		synchronized ( this ) {
			try ( Connection c = database.getConnection() ) {
				c.setAutoCommit(false);
				try { // shortcut: an append sends the whole document both ways (about 5 ms at 1 MB, 30 ms at 5 MB); store appends as separate rows if documents outgrow that
					String whole = content;
					if ( append ) // the database can't add to encrypted text, so the old text is opened, added to and sealed again
						try ( PreparedStatement q = c.prepareStatement("select sealed from documents where studio_id = ? and path = ? for update") ) {
							q.setLong(1, studio);
							q.setString(2, path);
							try ( ResultSet r = q.executeQuery() ) {
								if ( r.next() ) whole = open(key, studio, path, r.getBytes(1)) + content;
							}
						}
					try ( PreparedStatement q = c.prepareStatement("insert into documents (studio_id, path, sealed) values (?, ?, ?) on conflict (studio_id, path) do update set "
						   + "sealed = excluded.sealed, content = null, version = documents.version + 1, updated = now()") ) {
						q.setLong(1, studio);
						q.setString(2, path);
						q.setBytes(3, seal(key, studio, path, whole));
						q.executeUpdate();
					}
					c.commit();
				} catch ( SQLException | RuntimeException e ) {
					c.rollback();
					throw e;
				}
			} catch ( SQLException e ) {
				throw new IOException("Couldn't save " + path, e);
			}
		}

	}

	public synchronized void delete ( File file ) throws IOException {

		String path = path(file);
		if ( path.equals(TuitionLedger.PATH) ) throw new IOException("Tuition lives in the ledger and is never deleted.");
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("delete from documents where studio_id = ? and path = ?") ) {
			q.setLong(1, studio);
			q.setString(2, path);
			q.executeUpdate();
		} catch ( SQLException e ) {
			throw new IOException("Couldn't delete " + path, e);
		}

	}

	public List<File> children ( File folder ) {

		String path = path(folder), prefix = path.isEmpty() ? "" : path + "/";
		List<File> found = new ArrayList<>();
		try ( Connection c = database.getConnection();
		      PreparedStatement q = c.prepareStatement("select distinct split_part(substr(path, ?), '/', 1) from documents where studio_id = ? and path like ? escape '\\'") ) {
			q.setInt(1, prefix.length() + 1);
			q.setLong(2, studio);
			q.setString(3, inside(path));
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) found.add(new File(folder, r.getString(1)));
			}
		} catch ( SQLException e ) {
			throw new UncheckedIOException(new IOException("Couldn't list " + path, e));
		}
		return found;

	}

	private boolean ask ( String sql, String... values ) {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
			q.setLong(1, studio);
			for ( int i = 0; i < values.length; i++ ) q.setString(i + 2, values[i]);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() && r.getBoolean(1);
			}
		} catch ( SQLException e ) {
			throw new UncheckedIOException(new IOException("Couldn't check the studio's data", e));
		}

	}

}
