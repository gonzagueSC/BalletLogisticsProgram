package server;

import com.fasterxml.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Email from a studio to its people. queue() seals the message with the studio's key and stores it in mail_outbox; a
 * background job (flush, every 30 seconds) sends what's due through Resend as "<Studio> via PointeHQ", replies going to
 * the studio. A failed send waits and tries again (5 tries over about 15 hours); a refusal (a bad address) stops at
 * once. Without RESEND_API_KEY nothing is sent: messages are marked "skipped" and stay readable on /ops, so the whole
 * flow can be tried locally. once makes a scheduled email safe to queue twice: the second is ignored.
 */
final class Mail {

	private Mail () { }

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private static final Duration[] WAITS = { Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(12) };
	private static final Pattern ADDRESS = Pattern.compile("[^\\s@<>\",;]+@[^\\s@<>\",;]+\\.[^\\s@<>\",;]+");

	/** An email; attachment and content (base64) are an optional file, like an acceptance letter. */
	record Message( String to, String replyTo, String subject, String text, String attachment, String content ) {

		Message ( String to, String replyTo, String subject, String text ) { this(to, replyTo, subject, text, null, null); }

	}

	/** Where messages go: Resend's API at base, sent from an address on our domain. */
	record Sender( URI base, String apiKey, String from ) {

		/** Null without RESEND_API_KEY (messages are then recorded, not sent). MAIL_FROM defaults to notices@ the base domain. */
		static Sender fromEnvironment ( String baseDomain ) {

			String key = System.getenv("RESEND_API_KEY"), from = System.getenv("MAIL_FROM");
			if ( key == null || key.isBlank() ) return null;
			from = from == null || from.isBlank() ? "notices@" + baseDomain : from.strip();
			if ( !ADDRESS.matcher(from).matches() ) throw new IllegalStateException("MAIL_FROM must be an email address.");
			return new Sender(URI.create("https://api.resend.com/"), key.strip(), from);

		}

	}

	static boolean isAddress ( String address ) { return address != null && address.length() <= 254 && ADDRESS.matcher(address).matches(); }

	/** Queues an email from the studio (studioName is shown as "<name> via PointeHQ"); false when once was already queued. */
	static boolean queue ( PostgresStore store, String studioName, Message m, String once ) throws Exception {

		if ( !isAddress(m.to()) || m.replyTo() != null && !isAddress(m.replyTo()) ) throw new IllegalArgumentException("Not an email address.");
		String subject = m.subject().replaceAll("[\\r\\n]+", " ").strip(), text = m.text();
		if ( "es".equals(Words.of(store, m.to())) ) { // a family that chose Spanish
			subject = Words.mail(subject);
			text = Words.mail(text);
		}
		Message clean = new Message(m.to(), m.replyTo(), subject.length() > 200 ? subject.substring(0, 200) : subject, text, m.attachment(), m.content());
		if ( clean.text().length() > 100_000 || clean.content() != null && clean.content().length() > 2_000_000 ) throw new IllegalArgumentException("That email is too long.");
		try ( Connection c = store.database().getConnection(); PreparedStatement q = c.prepareStatement(
			   "insert into mail_outbox (studio_id, once, from_name, message) values (?, ?, ?, ?) on conflict (studio_id, once) do nothing") ) {
			q.setLong(1, store.studio());
			q.setString(2, once);
			q.setString(3, name(studioName));
			q.setBytes(4, store.seal(JSON.writeValueAsBytes(clean), "mail"));
			return q.executeUpdate() > 0;
		}

	}

	/** "Riverside Ballet": no quotes, brackets or line breaks, so it can't break the From line. */
	private static String name ( String studioName ) {

		String name = studioName == null ? "" : studioName.replaceAll("[\"\\\\<>\\r\\n]", "").strip();
		return name.isEmpty() ? "Your studio" : name.length() > 60 ? name.substring(0, 60) : name;

	}

	/** Sends what's due, at most 20 at a time; rows are locked while they're sent, so two servers never send one twice. */
	static int flush ( DataSource database, Keys keys, Sender sender ) throws SQLException {

		int sent = 0;
		try ( Connection c = database.getConnection() ) {
			c.setAutoCommit(false);
			try {
				List<Object[]> due = new ArrayList<>();
				try ( PreparedStatement q = c.prepareStatement(
					   "select id, studio_id, from_name, message, tries from mail_outbox where status = 'queued' and next_try <= now() order by id limit 20 for update skip locked");
				      ResultSet r = q.executeQuery() ) {
					while ( r.next() ) due.add(new Object[]{ r.getLong(1), r.getLong(2), r.getString(3), r.getBytes(4), r.getInt(5) });
				}
				for ( Object[] row : due ) {
					long id = (long) row[0], studio = (long) row[1];
					int tries = (int) row[4] + 1;
					if ( sender == null ) {
						update(c, id, "update mail_outbox set status = 'skipped', error = 'No email service set up' where id = ?");
						continue;
					}
					Message m;
					try {
						m = JSON.readValue(Keys.open(keys.of(studio), (byte[]) row[3], studio + ":mail"), Message.class);
					} catch ( IOException | RuntimeException unreadable ) {
						update(c, id, "update mail_outbox set status = 'failed', message = null, error = 'Can''t be read' where id = ?");
						ServerMain.LOG.severe("An email couldn't be read: studio=" + studio);
						continue;
					}
					int code = send(sender, id, (String) row[2], m);
					if ( code >= 200 && code < 300 ) {
						update(c, id, "update mail_outbox set status = 'sent', sent = now(), message = null, error = null, tries = tries + 1 where id = ?");
						sent++;
					} else if ( code >= 400 && code < 500 && code != 408 && code != 429 ) { // refused: trying again won't help
						try ( PreparedStatement q = c.prepareStatement("update mail_outbox set status = 'failed', message = null, tries = tries + 1, error = ? where id = ?") ) {
							q.setString(1, "Refused (" + code + ")");
							q.setLong(2, id);
							q.executeUpdate();
						}
						ServerMain.LOG.severe("An email was refused: studio=" + studio + " status=" + code);
					} else {
						boolean last = tries >= WAITS.length;
						try ( PreparedStatement q = c.prepareStatement(last ? "update mail_outbox set status = 'failed', message = null, tries = ?, error = ? where id = ?"
							   : "update mail_outbox set tries = ?, error = ?, next_try = ? where id = ?") ) {
							q.setInt(1, tries);
							q.setString(2, (code < 0 ? "Couldn't reach the email service" : "Email service error (" + code + ")") + ", try " + tries);
							if ( last ) q.setLong(3, id);
							else {
								q.setTimestamp(3, Timestamp.from(Instant.now().plus(WAITS[tries - 1])));
								q.setLong(4, id);
							}
							q.executeUpdate();
						}
						if ( last ) ServerMain.LOG.severe("An email gave up after " + tries + " tries: studio=" + studio + " status=" + code);
						else ServerMain.LOG.warning("An email will be tried again: studio=" + studio + " status=" + code);
					}
				}
				c.commit();
			} catch ( SQLException | RuntimeException e ) {
				c.rollback();
				throw e;
			}
		}
		return sent;

	}

	private static void update ( Connection c, long id, String sql ) throws SQLException {

		try ( PreparedStatement q = c.prepareStatement(sql) ) {
			q.setLong(1, id);
			q.executeUpdate();
		}

	}

	/** The HTTP status Resend answered, or -1 when it couldn't be reached. The row id makes a resend after a lost answer harmless. */
	private static int send ( Sender sender, long id, String fromName, Message m ) {

		Map<String, Object> body = new LinkedHashMap<>();
		body.put("from", "\"" + name(fromName) + " via PointeHQ\" <" + sender.from() + ">");
		body.put("to", List.of(m.to()));
		body.put("subject", m.subject());
		body.put("text", m.text());
		if ( m.replyTo() != null ) body.put("reply_to", m.replyTo());
		if ( m.attachment() != null && m.content() != null ) body.put("attachments", List.of(Map.of("filename", m.attachment(), "content", m.content())));
		try {
			HttpRequest request = HttpRequest.newBuilder(sender.base().resolve("emails")).timeout(Duration.ofSeconds(20))
				   .header("Authorization", "Bearer " + sender.apiKey()).header("Content-Type", "application/json").header("Idempotency-Key", "pointehq-mail-" + id)
				   .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build();
			return HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
		} catch ( IOException e ) {
			return -1;
		} catch ( InterruptedException e ) {
			Thread.currentThread().interrupt();
			return -1;
		}

	}

	/** The latest emails for the operator's page: when, studio, status, tries, why it failed; and, for ones recorded but never sent (no email service), to whom and the subject. */
	static List<String[]> recent ( DataSource database, Keys keys, int limit ) throws SQLException {

		List<String[]> rows = new ArrayList<>();
		try ( Connection c = database.getConnection(); PreparedStatement q = c.prepareStatement("""
			   select o.queued, s.subdomain, o.status, o.tries, o.error, o.studio_id, o.message from mail_outbox o join studios s on s.id = o.studio_id order by o.id desc limit ?""") ) {
			q.setInt(1, limit);
			try ( ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					String what = "";
					if ( "skipped".equals(r.getString(3)) && r.getBytes(7) != null ) {
						try {
							Message m = JSON.readValue(Keys.open(keys.of(r.getLong(6)), r.getBytes(7), r.getLong(6) + ":mail"), Message.class);
							what = m.to() + " · " + m.subject();
						} catch ( IOException | RuntimeException unreadable ) {
							what = "(can't be read)";
						}
					}
					rows.add(new String[]{ r.getTimestamp(1).toInstant().toString(), r.getString(2), r.getString(3), String.valueOf(r.getInt(4)),
						   r.getString(5) == null ? "" : r.getString(5), what });
				}
			}
		}
		return rows;

	}

}
