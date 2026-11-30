package Core.Databases;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/** A studio's data as files in one folder: the desktop app's storage. */
public final class FileStore implements Store {

	private final File root;

	public FileStore ( File root ) { this.root = root; }

	/** The file, if it's inside this studio's folder; anything else (.., another folder) is refused. */
	private File inside ( File file ) {

		try {
			String base = root.getCanonicalPath(), path = file.getCanonicalPath();
			if ( path.equals(base) || path.startsWith(base + File.separator) ) return file;
		} catch ( IOException ignored ) { }
		throw new SecurityException("That file is outside this studio's data.");

	}

	public boolean exists ( File file ) { return inside(file).exists(); }

	public boolean isFolder ( File file ) { return inside(file).isDirectory(); }

	public Reader reader ( File file ) throws IOException { return new FileReader(inside(file)); }

	public Writer writer ( File file, boolean append ) throws IOException {

		File parent = inside(file).getParentFile();
		if ( parent != null ) Files.createDirectories(parent.toPath());
		return new FileWriter(file, append);

	}

	public void delete ( File file ) throws IOException { Files.deleteIfExists(inside(file).toPath()); }

	public List<File> children ( File folder ) {

		File[] files = inside(folder).listFiles();
		return files == null ? List.of() : Arrays.asList(files);

	}

}
