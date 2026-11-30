package server;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;

/** The server's database: a connection pool, with the schema brought up to date (Flyway) before anything uses it. */
final class Database {

	private Database () { }

	/** Connects with the settings from the environment: DATABASE_URL (jdbc:postgresql://…), DATABASE_USER, DATABASE_PASSWORD. */
	static DataSource fromEnvironment () {

		return connect(System.getenv("DATABASE_URL"), System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"), null);

	}

	/** schema null uses the database's default; the checks pass their own throwaway schema. */
	static DataSource connect ( String url, String user, String password, String schema ) {

		HikariConfig config = new HikariConfig();
		config.setJdbcUrl(url);
		config.setUsername(user);
		config.setPassword(password); // never logged
		config.setMaximumPoolSize(10);
		if ( schema != null ) config.setSchema(schema);
		HikariDataSource pool = new HikariDataSource(config);
		var flyway = Flyway.configure().dataSource(pool);
		if ( schema != null ) flyway.schemas(schema).defaultSchema(schema);
		flyway.load().migrate();
		return pool;

	}

}
