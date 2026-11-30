package Core.Databases;

import Core.Utilities.FilePaths;

import java.io.File;

/**
 * One studio: where its data lives and its registries. The server makes a studio current for each request (run); when
 * none is, as in the desktop app, the one studio on this computer is used. That's why EntityMapper.get(...) and the
 * FilePaths locations work unchanged everywhere: they ask for the current studio.
 */
public final class Studio {

	private static final ScopedValue<Studio> CURRENT = ScopedValue.newInstance();
	private static Studio local;

	private final File folder;
	private EntityMapper registries;

	/** A studio whose data lives in folder (the same layout as the desktop's data folder). */
	public Studio ( File folder ) { this.folder = folder; }

	public File folder () { return folder; }

	/** The studio this request (or this desktop app) works with. */
	public static Studio current () { return CURRENT.isBound() ? CURRENT.get() : local(); }

	private static synchronized Studio local () {

		if ( local == null ) local = new Studio(FilePaths.localDataFolder());
		return local;

	}

	/** Runs work with this studio as the current one; another studio's data can't be reached from inside it. */
	public <T, X extends Throwable> T run ( ScopedValue.CallableOp<T, X> work ) throws X {

		return ScopedValue.where(CURRENT, this).call(work);

	}

	/** This studio's registries, built the first time they're asked for. */
	synchronized EntityMapper registries () throws NoSuchMethodException {

		if ( registries == null ) registries = run(EntityMapper::new); // built inside the studio so they read its folder
		return registries;

	}

}
