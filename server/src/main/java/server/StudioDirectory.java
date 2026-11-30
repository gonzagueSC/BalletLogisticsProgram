package server;

import Core.Databases.Studio;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Finds a studio by its subdomain. For now each studio is a folder under one data root (today's file store); the
 * database version replaces this once PostgreSQL is set up. A studio is opened once and reused, so its registries
 * load once.
 */
public final class StudioDirectory {

	/** A subdomain label: lowercase letters, digits and inner hyphens, at most 40 characters. */
	private static final Pattern KEY = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?");

	private final File root;
	private final Map<String, Studio> open = new ConcurrentHashMap<>();

	public StudioDirectory ( File root ) { this.root = root; }

	/** The studio for this key, or null when there's no such studio (or the key isn't a valid subdomain). */
	public Studio find ( String key ) {

		if ( key == null || !KEY.matcher(key).matches() ) return null;
		File folder = new File(root, key);
		if ( !folder.isDirectory() ) return null;
		return open.computeIfAbsent(key, k -> new Studio(folder));

	}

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
