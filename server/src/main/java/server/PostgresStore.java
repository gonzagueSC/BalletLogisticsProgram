package server;

import Core.Databases.Store;

import javax.sql.DataSource;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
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
 * refused before any query. Writes for one studio go one at a time.
 * shortcut: no version check between writers, safe while one server instance holds each studio's registries in memory;
 * add a version check (the column exists) before running more than one instance.
 */
public final class PostgresStore implements Store {

	private final DataSource database;
	private final long studio;
	private final Path root;

	/** The store for studio (its id in studios), whose files are laid out under root (a path that never exists on disk). */
	public PostgresStore ( DataSource database, long studio, File root ) {

		this.database = database;
		this.studio = studio;
		this.root = root.toPath().toAbsolutePath().normalize();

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
		return ask("select exists (select 1 from documents where studio_id = ? and (path = ? or path like ? escape '\\'))", path, inside(path));

	}

	public boolean isFolder ( File file ) {

		String path = path(file);
		return path.isEmpty() || ask("select exists (select 1 from documents where studio_id = ? and path like ? escape '\\')", inside(path));

	}

	public Reader reader ( File file ) throws IOException {

		String path = path(file);
		try ( Connection c = database.getConnection();
		      PreparedStatement q = c.prepareStatement("select content from documents where studio_id = ? and path = ?") ) {
			q.setLong(1, studio);
			q.setString(2, path);
			try ( ResultSet r = q.executeQuery() ) {
				if ( !r.next() ) throw new FileNotFoundException(path);
				return new StringReader(r.getString(1));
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

		String sql = "insert into documents (studio_id, path, content) values (?, ?, ?) on conflict (studio_id, path) do update set "
			   + (append ? "content = documents.content || excluded.content" : "content = excluded.content")
			   + ", version = documents.version + 1, updated = now()";
		synchronized ( this ) {
			try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement(sql) ) {
				q.setLong(1, studio);
				q.setString(2, path);
				q.setString(3, content);
				q.executeUpdate();
			} catch ( SQLException e ) {
				throw new IOException("Couldn't save " + path, e);
			}
		}

	}

	public synchronized void delete ( File file ) throws IOException {

		String path = path(file);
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
