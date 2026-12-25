package server;

import Core.Databases.Migrations;
import Core.Databases.Studio;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Finds a studio by its subdomain: in the database (production), or as a folder under a data root (development).
 * A studio is opened once and reused, so its registries load once.
 */
public final class StudioDirectory {

	/** A subdomain label: lowercase letters, digits and inner hyphens, at most 40 characters. */
	private static final Pattern KEY = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?");

	private final Function<String, Studio> open;
	private final DataSource database;
	private final Keys keys;
	private final Map<String, Studio> opened = new ConcurrentHashMap<>();

	private StudioDirectory ( Function<String, Studio> open, DataSource database, Keys keys ) {
		this.open = open;
		this.database = database;
		this.keys = keys;
	}

	/** The database holding the studios, or null when they're folders (development). */
	DataSource database () { return database; }

	/** The studios' encryption keys, or null when they're folders. */
	Keys keys () { return keys; }

	/** Studios as data folders under root, one per subdomain. */
	public static StudioDirectory inFolder ( File root ) {

		return new StudioDirectory(key -> {
			File folder = new File(root, key);
			return folder.isDirectory() ? upgraded(key, new Studio(folder)) : null;
		}, null, null);

	}

	/** The studios in the database that are open, or being set up before their first payment (Setup says what works then). */
	static StudioDirectory inDatabase ( DataSource database, Keys keys ) {

		return new StudioDirectory(key -> {
			Long id = activeStudio(database, key);
			File root = new File("/pointehq-studios", key); // only a name for paths: nothing is read from or written to disk
			return id == null ? null : upgraded(key, new Studio(root, new PostgresStore(database, keys, id, root)));
		}, database, keys);

	}

	/** The studio with its data brought up to this version (Migrations), or null when it was saved by a newer version. */
	private static Studio upgraded ( String key, Studio studio ) {

		try {
			if ( studio.run(Migrations::run) ) return studio;
		} catch ( Exception e ) {
			throw new IllegalStateException("Couldn't upgrade studio " + key + "'s data", e);
		}
		ServerMain.LOG.severe("Studio " + key + " was saved by a newer version of PointeHQ than this server; it isn't served until the server is updated.");
		return null;

	}

	private static Long activeStudio ( DataSource database, String key ) {

		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select id from studios s where subdomain = ? and (status = 'active' or status = 'pending' and exists (select 1 from studio_setup t where t.studio_id = s.id))") ) {
			q.setString(1, key);
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? r.getLong(1) : null;
			}
		} catch ( SQLException e ) {
			throw new IllegalStateException("Couldn't look up the studio", e);
		}

	}

	/**
	 * The studio for this key, or null when there's no such active studio (or the key isn't a valid subdomain).
	 * shortcut: an opened studio stays open until forget(key) or a restart, so suspending one must also call forget.
	 */
	public Studio find ( String key ) {

		if ( !validKey(key) ) return null;
		Studio found = opened.get(key);
		if ( found != null ) return found;
		Studio fresh = open.apply(key);
		if ( fresh == null ) return null;
		Studio first = opened.putIfAbsent(key, fresh); // two requests at once: both use whichever was stored first
		return first != null ? first : fresh;

	}

	/** A background job's work inside one studio, as nobody signed in. */
	interface Job { void run ( PostgresStore store, String key ) throws Exception; }

	/** Runs job inside each studio in turn; one studio failing is logged and the rest still run. */
	void each ( String what, Job job ) throws SQLException {

		if ( database == null ) return;
		java.util.List<String> keys = new java.util.ArrayList<>();
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select subdomain from studios where status = 'active'"); ResultSet r = q.executeQuery() ) {
			while ( r.next() ) keys.add(r.getString(1));
		}
		for ( String key : keys ) {
			try {
				Studio studio = find(key);
				if ( studio == null ) continue;
				synchronized ( studio ) {
					studio.run(() -> Core.Databases.SignedIn.run(null, () -> {
						job.run((PostgresStore) studio.store(), key);
						return null;
					}));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.log(java.util.logging.Level.SEVERE, what + " failed for a studio: studio=" + key, e);
			}
		}

	}

	/** Stops serving an opened studio (after suspending it), so the next request looks it up again. */
	public void forget ( String key ) { opened.remove(key); }

	/** True for a usable studio subdomain. */
	public static boolean validKey ( String key ) { return key != null && KEY.matcher(key).matches(); }

	/** "elite" from "elite.pointehq.com" (any port dropped); null for the bare domain, other domains or nested names. */
	public static String keyFromHost ( String host, String baseDomain ) {

		if ( host == null ) return null;
		String name = host.toLowerCase().replaceFirst(":\\d+$", "");
		String suffix = "." + baseDomain.toLowerCase();
		if ( !name.endsWith(suffix) ) return null;
		String key = name.substring(0, name.length() - suffix.length());
		return KEY.matcher(key).matches() ? key : null;

	}

}
