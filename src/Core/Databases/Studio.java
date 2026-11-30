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
	private final Store store;
	private EntityMapper registries;

	/** A studio whose data lives as files in folder (the desktop's data folder layout). */
	public Studio ( File folder ) { this(folder, new FileStore(folder)); }

	/** A studio whose data is kept in store, under folder's layout (the server passes its database store). */
	public Studio ( File folder, Store store ) {
		this.folder = folder;
		this.store = store;
	}

	public File folder () { return folder; }

	public Store store () { return store; }

	/** The current studio's store. */
	public static Store data () { return current().store(); }

	/**
	 * The studio this request (or this desktop app) works with. On the server there's no default: code reaching for
	 * studio data outside a request fails instead of touching another studio (fail closed).
	 */
	public static Studio current () {

		if ( CURRENT.isBound() ) return CURRENT.get();
		if ( SERVER ) throw new IllegalStateException("No studio is current: studio data is only reachable inside a request.");
		return local();

	}

	/** True in the web server, which sets -Dpointehq.server=true (or the property) before anything reads studio data. */
	static final boolean SERVER = Boolean.getBoolean("pointehq.server");

	public static boolean onServer () { return SERVER; }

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
