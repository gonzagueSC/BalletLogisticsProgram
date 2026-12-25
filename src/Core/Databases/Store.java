package Core.Databases;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.List;

/**
 * Where a studio's data is kept. Every read and write of studio data goes through here, by the same paths as the
 * desktop's data folder, so the desktop (FileStore) and the server (a database, later) store the same documents.
 * A store refuses any path outside its own studio.
 */
public interface Store {

	boolean exists ( File file );

	boolean isFolder ( File file );

	Reader reader ( File file ) throws IOException;

	/** Creates the file and its folders when missing. */
	Writer writer ( File file, boolean append ) throws IOException;

	void delete ( File file ) throws IOException;

	/** What's directly inside a folder; empty when it doesn't exist. */
	List<File> children ( File folder );

	/** The studio's logo as a picture, where the store keeps it (the server); null otherwise. */
	default byte[] logo () { return null; }

}
