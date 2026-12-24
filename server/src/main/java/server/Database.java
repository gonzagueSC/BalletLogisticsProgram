package server;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;

/** The server's database: a connection pool, with the schema brought up to date (Flyway) before anything uses it. */
final class Database {

	private Database () { }

	/** Connects with the settings from the environment: DATABASE_URL (jdbc:postgresql://… or postgresql://…), DATABASE_USER, DATABASE_PASSWORD. */
	static DataSource fromEnvironment () {

		return connect(System.getenv("DATABASE_URL"), System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"), null);

	}

	/** The migrations of the studios' database, and of the separate one holding their keys (Keys). */
	static final String STUDIOS = "classpath:db/migration", KEYS = "classpath:db/keys";

	/** The studios' database; schema null uses the database's default, the checks pass their own throwaway schema. */
	static DataSource connect ( String url, String user, String password, String schema ) { return connect(url, user, password, schema, STUDIOS); }

	static DataSource connect ( String url, String user, String password, String schema, String migrations ) {

		String[] login = jdbc(url, user, password);
		HikariConfig config = new HikariConfig();
		config.setJdbcUrl(login[0]);
		config.setUsername(login[1]);
		config.setPassword(login[2]); // never logged
		config.setMaximumPoolSize(KEYS.equals(migrations) ? 2 : 10); // keys are read once per studio opened, so the smallest database plan fits
		if ( schema != null ) config.setSchema(schema);
		HikariDataSource pool = new HikariDataSource(config);
		var flyway = Flyway.configure().dataSource(pool).locations(migrations);
		if ( schema != null ) flyway.schemas(schema).defaultSchema(schema);
		flyway.load().migrate();
		return pool;

	}

	/**
	 * {JDBC address, user, password}. Also takes the address as Render shows it (postgresql://user:password@host:port/db);
	 * its login is used only when no user is set separately. The login never stays in the address, which errors print.
	 */
	static String[] jdbc ( String url, String user, String password ) {

		if ( url == null || !url.matches("postgres(ql)?://.*") ) return new String[] { url, user, password };
		java.net.URI u;
		try {
			u = new java.net.URI(url);
		} catch ( java.net.URISyntaxException e ) {
			throw new IllegalStateException("The database address isn't a valid postgresql:// address"); // not e: it holds the password
		}
		String[] login = u.getUserInfo() == null ? new String[0] : u.getUserInfo().split(":", 2);
		if ( (user == null || user.isBlank()) && login.length > 0 ) {
			user = login[0];
			password = login.length > 1 ? login[1] : password;
		}
		String address = "jdbc:postgresql://" + u.getHost() + (u.getPort() < 0 ? "" : ":" + u.getPort()) + u.getRawPath() + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
		return new String[] { address, user, password };

	}

}
