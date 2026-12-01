package server;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

/**
 * Tells the operator when something goes wrong or someone reports a problem: every severe log line becomes a row in
 * server_errors (repeats within 15 minutes add to one row's count) and, the first time in that window, a message in a
 * Google Chat space (CHAT_WEBHOOK_URL, an incoming webhook). Nothing personal is sent or kept: only what kind of error,
 * where in the code, and the log line we wrote (our log lines never carry personal data), with IDs and numbers blanked.
 * Sending never holds up a request; a failed send is logged as a warning, never as severe, so it can't loop.
 */
final class Alerts extends Handler {

	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
	private static final String CHAT = "https://chat.googleapis.com/";

	private final DataSource database;
	private final URI webhook;
	// one worker, so repeats of an error are counted in order (two at once would each think they're first); a flood
	// beyond 1,000 waiting is dropped rather than held in memory
	private final java.util.concurrent.ExecutorService worker = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.SECONDS,
		   new java.util.concurrent.ArrayBlockingQueue<>(1000), Thread.ofVirtual().factory(), new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());

	/** The server's alerts once installed (null without a database). */
	static volatile Alerts current;

	private Alerts ( DataSource database, URI webhook ) {

		this.database = database;
		this.webhook = webhook;
		setLevel(Level.SEVERE);

	}

	/** Starts listening to the server's log; webhook may be null (no Chat). Refuses a webhook that isn't Google Chat's. */
	static Alerts install ( DataSource database, String webhook ) {

		if ( webhook != null && !webhook.isBlank() && !webhook.startsWith(CHAT) ) throw new IllegalStateException("CHAT_WEBHOOK_URL must be a Google Chat incoming webhook (" + CHAT + "...).");
		return listen(new Alerts(database, webhook == null || webhook.isBlank() ? null : URI.create(webhook)));

	}

	/** The checks: a stand-in for Google Chat. */
	static Alerts installForCheck ( DataSource database, URI webhook ) { return listen(new Alerts(database, webhook)); }

	private static Alerts listen ( Alerts alerts ) {

		if ( current != null ) current.close();
		current = alerts;
		ServerMain.LOG.addHandler(alerts);
		return alerts;

	}

	@Override
	public void publish ( LogRecord record ) {

		if ( record == null || record.getLevel().intValue() < Level.SEVERE.intValue() ) return;
		String what = what(record);
		worker.execute(() -> {
			try {
				if ( count(what) ) chat("⚠️ PointeHQ error: " + what);
			} catch ( Exception e ) {
				ServerMain.LOG.warning("Couldn't record an error: " + e.getClass().getSimpleName());
			}
		});

	}

	/** "IOException at server.BooksPages.movements:131 · Request failed: studio=alpha GET /students/ID", IDs and numbers blanked. */
	static String what ( LogRecord record ) {

		StringBuilder what = new StringBuilder();
		Throwable thrown = record.getThrown();
		if ( thrown != null ) {
			Throwable root = thrown;
			while ( root.getCause() != null && root.getCause() != root ) root = root.getCause();
			what.append(root.getClass().getSimpleName());
			for ( StackTraceElement frame : thrown.getStackTrace() )
				if ( frame.getClassName().startsWith("server.") ) {
					what.append(" at ").append(frame.getClassName()).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
					break;
				}
			what.append(" · ");
		}
		String message = record.getMessage() == null ? "" : record.getMessage();
		what.append(message.replaceAll("\\b[A-Z]+-\\d+\\b", "ID").replaceAll("\\b[0-9a-f]{8}-[0-9a-f-]{27}\\b", "ID").replaceAll("(?<![:\\w])\\d+", "N"));
		return what.length() > 300 ? what.substring(0, 300) : what.toString();

	}

	/** Records one more of this error; true when it's the first in 15 minutes (so it's worth a message). */
	private boolean count ( String what ) throws Exception {

		try ( Connection c = database.getConnection() ) {
			try ( PreparedStatement q = c.prepareStatement(
				   "update server_errors set count = count + 1, last_at = now() where id = (select id from server_errors where what = ? and last_at > now() - interval '15 minutes' order by last_at desc limit 1)") ) {
				q.setString(1, what);
				if ( q.executeUpdate() > 0 ) return false;
			}
			try ( PreparedStatement q = c.prepareStatement("insert into server_errors (what) values (?)") ) {
				q.setString(1, what);
				q.executeUpdate();
			}
		}
		return true;

	}

	/** Posts text to the Chat space, if there is one (in the background; failures become warnings). */
	void chat ( String text ) {

		if ( webhook == null ) return;
		Thread.ofVirtual().start(() -> {
			try {
				String body = "{\"text\":" + com.fasterxml.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(text) + "}";
				HttpResponse<Void> reply = HTTP.send(HttpRequest.newBuilder(webhook).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json; charset=UTF-8")
					   .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding());
				if ( reply.statusCode() >= 300 ) ServerMain.LOG.warning("Google Chat refused an alert: " + reply.statusCode());
			} catch ( Exception e ) {
				ServerMain.LOG.warning("Couldn't reach Google Chat: " + e.getClass().getSimpleName());
			}
		});

	}

	/** The latest errors for the operator's page: what, how many, first and last time. */
	static java.util.List<String[]> recent ( DataSource database, int limit ) throws Exception {

		java.util.List<String[]> rows = new java.util.ArrayList<>();
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("select what, count, first_at, last_at from server_errors order by last_at desc limit ?") ) {
			q.setInt(1, limit);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) rows.add(new String[]{ r.getString(1), String.valueOf(r.getInt(2)), r.getTimestamp(3).toInstant().toString(), r.getTimestamp(4).toInstant().toString() });
			}
		}
		return rows;

	}

	@Override
	public void flush () { }

	@Override
	public void close () {

		ServerMain.LOG.removeHandler(this);
		worker.shutdown();

	}

}
