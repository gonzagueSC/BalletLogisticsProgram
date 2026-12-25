package server;

import io.javalin.http.Context;
import io.javalin.http.Cookie;
import io.javalin.http.SameSite;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spanish for families: the parent portal, the kiosk and the emails families get. Pages stay written in English; while
 * a family's request is answered, the templates pass what they show through say(), which swaps a phrase for its Spanish
 * when PointeHQ's phrase book has it approved. What the studio typed (names, notes, class names) isn't in the book, so it
 * stays as written. A phrase may hold values, {1} {2}: "Balance {1}" matches "Balance $40.00".
 * The book starts from words-es.tsv (drafts) and lives in the database: the operator reads it side by side (/ops/spanish),
 * corrects what's off and approves. Only approved phrases are used.
 * A family's language: the lang cookie (they switch it on the sign-in page or the kiosk), saved per email once signed
 * in so emails follow it too.
 */
public final class Words {

	private Words () { }

	static final String PANEL = "/ops/spanish", COOKIE = "lang";
	private static final ThreadLocal<Boolean> SPANISH = new ThreadLocal<>();
	private static final Pattern VALUE = Pattern.compile("\\{(\\d)}");
	private static volatile DataSource platform;
	private static volatile Book book = new Book(Map.of(), List.of(), 0);

	/** A phrase with values; literal: its length without them. */
	private record Rule( String english, String prefix, Pattern pattern, String spanish, int literal, boolean safe ) { }

	private record Book( Map<String, String> exact, List<Rule> rules, long loaded ) { }

	// ---- saying things ----

	/** The Spanish for this text while answering a Spanish-speaking family, else the text itself. */
	public static String say ( String english ) { return Boolean.TRUE.equals(SPANISH.get()) && english != null && !english.isBlank() ? spanish(english, true) : english; }

	/** The page's language, for <html lang>. */
	public static String lang () { return Boolean.TRUE.equals(SPANISH.get()) ? "es" : "en"; }

	/** The kiosk's words as JSON (English to Spanish), only while it's in Spanish: kiosk.js translates its own text with them. */
	public static String kiosk () {

		if ( !Boolean.TRUE.equals(SPANISH.get()) ) return "{}";
		Map<String, String> words = new LinkedHashMap<>();
		book().exact().forEach(( en, es ) -> { if ( KIOSK_JS.contains("\"" + en + "\"") ) words.put(en, es); });
		book().rules().forEach(r -> { if ( KIOSK_JS.contains("\"" + r.english() + "\"") ) words.put(r.english(), r.spanish()); });
		try {
			return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(words);
		} catch ( Exception e ) {
			return "{}";
		}

	}

	private static final String KIOSK_JS = resource("/static/kiosk.js");

	/** An email's subject and text in Spanish, line by line (each line is a phrase); lines the book doesn't know stay. */
	static String mail ( String text ) {

		StringBuilder out = new StringBuilder();
		for ( String line : text.split("\n", -1) ) out.append(line.isBlank() ? line : spanish(line.strip(), true)).append('\n');
		return out.substring(0, out.length() - 1);

	}

	private static String spanish ( String english, boolean deep ) {

		Book b = book();
		String exact = b.exact().get(english);
		if ( exact != null ) return exact;
		if ( !deep ) return english;
		for ( Rule r : b.rules() ) {
			if ( !english.startsWith(r.prefix()) ) continue;
			Matcher m = r.pattern().matcher(english);
			if ( !m.matches() || !r.safe() && !values(m).allMatch(v -> v.matches(".*\\d.*")) ) continue; // "Level {1}" for "Level 2", never the class "Level Up Jazz"
			StringBuilder out = new StringBuilder();
			Matcher at = VALUE.matcher(r.spanish());
			while ( at.find() ) {
				int n = at.group(1).charAt(0) - '0';
				at.appendReplacement(out, Matcher.quoteReplacement(n >= 1 && n <= m.groupCount() ? value(m.group(n)) : at.group()));
			}
			return at.appendTail(out).toString();
		}
		return dates(english);

	}

	private static java.util.stream.Stream<String> values ( Matcher m ) { return java.util.stream.IntStream.rangeClosed(1, m.groupCount()).mapToObj(m::group); }

	/** A value inside a phrase: a phrase of its own ("Saturday"), or a date with English day and month names. */
	private static String value ( String v ) {

		String known = spanish(v, false);
		return known != v ? known : v.matches(".*\\d.*") ? DATE_WORD.matcher(v).replaceAll(w -> DATE_WORDS.get(w.group())) : v;

	}

	/** A date on its own ("Sat 12/26", "Dec 23, 1:11 AM") in Spanish; anything else stays as it is. */
	private static String dates ( String text ) {

		return text.matches(".*\\d.*") && DATE_WORD.matcher(text).replaceAll("").replaceAll("\\b(AM|PM|at)\\b", "").matches("[^A-Za-z]*") ? DATE_WORD.matcher(text).replaceAll(w -> DATE_WORDS.get(w.group())) : text;

	}

	private static final Map<String, String> DATE_WORDS = Map.ofEntries(Map.entry("Monday", "lunes"), Map.entry("Tuesday", "martes"), Map.entry("Wednesday", "miércoles"),
		   Map.entry("Thursday", "jueves"), Map.entry("Friday", "viernes"), Map.entry("Saturday", "sábado"), Map.entry("Sunday", "domingo"), Map.entry("Mon", "lun"), Map.entry("Tue", "mar"),
		   Map.entry("Wed", "mié"), Map.entry("Thu", "jue"), Map.entry("Fri", "vie"), Map.entry("Sat", "sáb"), Map.entry("Sun", "dom"), Map.entry("January", "enero"), Map.entry("February", "febrero"),
		   Map.entry("March", "marzo"), Map.entry("April", "abril"), Map.entry("May", "mayo"), Map.entry("June", "junio"), Map.entry("July", "julio"), Map.entry("August", "agosto"),
		   Map.entry("September", "septiembre"), Map.entry("October", "octubre"), Map.entry("November", "noviembre"), Map.entry("December", "diciembre"), Map.entry("Jan", "ene"), Map.entry("Feb", "feb"),
		   Map.entry("Mar", "mar"), Map.entry("Apr", "abr"), Map.entry("Jun", "jun"), Map.entry("Jul", "jul"), Map.entry("Aug", "ago"), Map.entry("Sep", "sep"), Map.entry("Oct", "oct"),
		   Map.entry("Nov", "nov"), Map.entry("Dec", "dic"), Map.entry("at", "a las"));
	private static final Pattern DATE_WORD = Pattern.compile("\\b(" + String.join("|", DATE_WORDS.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed()).toList()) + ")\\b");

	// ---- the phrase book ----

	/** Approved phrases, reread every minute so a correction reaches every server. */
	private static Book book () {

		Book b = book;
		if ( System.currentTimeMillis() - b.loaded() < 60_000 || platform == null ) return b;
		synchronized ( Words.class ) {
			if ( System.currentTimeMillis() - book.loaded() < 60_000 ) return book;
			Map<String, String> exact = new HashMap<>();
			List<Rule> rules = new ArrayList<>();
			try ( Connection c = platform.getConnection(); PreparedStatement q = c.prepareStatement("select english, spanish from words where approved and spanish <> ''"); ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					String en = r.getString(1), es = r.getString(2);
					if ( !VALUE.matcher(en).find() ) exact.put(en, es);
					else rules.add(rule(en, es));
				}
			} catch ( Exception e ) {
				ServerMain.LOG.warning("Couldn't read the phrase book: " + e.getMessage());
				return book = new Book(b.exact(), b.rules(), System.currentTimeMillis()); // try again in a minute
			}
			rules.sort(Comparator.comparingInt(( Rule r ) -> r.prefix().length()).thenComparingInt(Rule::literal).reversed()); // the most specific first
			return book = new Book(Map.copyOf(exact), List.copyOf(rules), System.currentTimeMillis());
		}

	}

	private static Rule rule ( String english, String spanish ) {

		StringBuilder regex = new StringBuilder();
		Matcher m = VALUE.matcher(english);
		int last = 0;
		while ( m.find() ) {
			if ( m.start() > last ) regex.append(Pattern.quote(english.substring(last, m.start())));
			regex.append("(.+?)");
			last = m.end();
		}
		if ( last < english.length() ) regex.append(Pattern.quote(english.substring(last)));
		int first = english.indexOf('{');
		int literal = VALUE.matcher(english).replaceAll("").length();
		// specific enough to match studio text only by intent: long, or with text after the last value, or a "Label: " start
		boolean safe = literal >= 12 || last < english.length() && literal >= 6 || english.substring(0, first).endsWith(": ");
		return new Rule(english, english.substring(0, first), Pattern.compile(regex.toString(), Pattern.DOTALL), spanish, literal, safe);

	}

	/** Adds the drafts from words-es.tsv that the database doesn't have yet; a draft nobody changed is refreshed. */
	private static void seed ( DataSource db ) throws Exception {

		try ( Connection c = db.getConnection(); PreparedStatement q = c.prepareStatement("""
			   insert into words (english, spanish) values (?, ?)
			   on conflict (english) do update set spanish = excluded.spanish where not words.approved and words.changed_by is null""") ) {
			for ( String line : resource("/words-es.tsv").split("\n") ) {
				String[] two = line.split("\t");
				if ( line.startsWith("#") || two.length != 2 || two[0].isBlank() ) continue;
				q.setString(1, two[0].strip());
				q.setString(2, two[1].strip());
				q.addBatch();
			}
			q.executeBatch();
		}

	}

	private static String resource ( String path ) {

		try ( var in = Words.class.getResourceAsStream(path) ) {
			return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch ( Exception e ) {
			return "";
		}

	}

	/** The values a phrase holds ({1} {2}...), so a correction can't drop or invent one. */
	static java.util.Set<String> values ( String text ) {

		java.util.Set<String> found = new java.util.TreeSet<>();
		Matcher m = VALUE.matcher(text);
		while ( m.find() ) found.add(m.group());
		return found;

	}

	// ---- a family's language ----

	/** Every request: Spanish when a family's page or the kiosk has the lang cookie set to es. */
	private static void pick ( Context ctx ) {

		String path = ctx.path();
		SPANISH.set((path.startsWith("/parent") || path.startsWith("/kiosk")) && "es".equals(ctx.cookie(COOKIE)) ? Boolean.TRUE : null);

	}

	private static void remember ( Context ctx, String lang ) {

		Cookie c = new Cookie(COOKIE, lang);
		c.setMaxAge(400 * 24 * 3600);
		c.setPath("/");
		c.setHttpOnly(true);
		c.setSecure("https".equals(ctx.scheme()));
		c.setSameSite(SameSite.LAX);
		ctx.cookie(c);
		SPANISH.set("es".equals(lang) ? Boolean.TRUE : null);

	}

	/** After a parent signs in: their saved language, if any, becomes the page's. */
	static void signedIn ( Context ctx, String email ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null || email == null ) return;
		List<Object[]> r = Sql.rows(store, "select lang from languages where studio_id = {studio} and who = ?", email.strip().toLowerCase(java.util.Locale.ROOT));
		if ( !r.isEmpty() ) remember(ctx, (String) r.getFirst()[0]);
		else if ( "es".equals(ctx.cookie(COOKIE)) ) // chose Spanish on the sign-in page: their emails follow
			Sql.update(store, "insert into languages (studio_id, who, lang) values ({studio}, ?, 'es') on conflict (studio_id, who) do nothing", email.strip().toLowerCase(java.util.Locale.ROOT));

	}

	/** The language saved for an email address: "es" or "en". */
	static String of ( PostgresStore store, String email ) throws Exception {

		List<Object[]> r = Sql.rows(store, "select lang from languages where studio_id = {studio} and who = ?", email.strip().toLowerCase(java.util.Locale.ROOT));
		return r.isEmpty() ? "en" : (String) r.getFirst()[0];

	}

	/** Saves the language ("es" or "en") for an email address: its emails follow. */
	static void choose ( PostgresStore store, String email, String lang ) throws Exception {

		Sql.update(store, "insert into languages (studio_id, who, lang) values ({studio}, ?, ?) on conflict (studio_id, who) do update set lang = excluded.lang",
			   email.strip().toLowerCase(java.util.Locale.ROOT), lang);

	}

	static void register ( Web.Site site ) {

		platform = site.studios().database();
		try {
			seed(platform);
		} catch ( Exception e ) {
			ServerMain.LOG.warning("Couldn't add the Spanish drafts: " + e.getMessage()); // the approved phrases still work
		}
		site.config().routes.before(Words::pick);

		// the switch on the sign-in page and the kiosk: this browser only
		for ( String place : List.of("/parent", "/kiosk") )
			site.config().routes.get(place + "/language", ctx -> {
				String to = ctx.queryParam("to");
				remember(ctx, "es".equals(to) ? "es" : "en");
				ctx.redirect(place.equals("/kiosk") ? "/kiosk" : "/parent/login");
			});
		// a signed-in parent's choice, kept for their emails too
		site.config().routes.post("/parent/language", ParentPages.parentPage(site, true, ctx -> {
			String lang = "Español".equals(ctx.formParam("language")) ? "es" : "en", email = ParentPages.parents().<String>getFieldValue(ParentPages.signedIn(ctx), Core.Utilities.DataConstants.EMAIL);
			PostgresStore store = Uploads.store();
			if ( store != null && email != null ) choose(store, email, lang);
			remember(ctx, lang);
			ctx.redirect("/parent");
		}));

		// the operator's side-by-side review
		site.config().routes.get(PANEL, ctx -> {
			if ( !ReportPages.operator(site, ctx) ) return;
			boolean all = "All".equals(ctx.queryParam("show"));
			List<View.Row> rows = new ArrayList<>();
			long waiting = 0, total = 0;
			try ( Connection c = platform.getConnection(); PreparedStatement q = c.prepareStatement("select id, english, spanish, approved, changed_by from words order by approved, lower(english)");
			      ResultSet r = q.executeQuery() ) {
				while ( r.next() ) {
					total++;
					if ( !r.getBoolean(4) ) waiting++;
					else if ( !all ) continue;
					rows.add(new View.Row(List.of(View.Cell.of(r.getString(2)), new View.Cell(r.getString(3).isEmpty() ? "No Spanish yet" : r.getString(3), null, r.getString(3).isEmpty()),
						   View.Cell.of(r.getBoolean(4) ? r.getString(5) == null ? "Approved" : "Approved, corrected" : "Draft, waiting")), List.of(View.Action.link("Change", PANEL + "/" + r.getLong(1)))));
				}
			}
			ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
			Web.render(ctx, new View("Spanish", "/ops").add(new View.Block(null, "What families see in Spanish (parent portal, kiosk, their emails). Drafts aren't used until approved; "
				   + "a correction you save counts as approved. Values like {1} stand for a name, an amount or a date and must stay in the Spanish.", List.of(new View.Fact("Phrases", String.valueOf(total), null),
				   new View.Fact("Waiting for review", String.valueOf(waiting), null)), waiting == 0 ? List.of() : List.of(new View.Action("Approve all " + waiting + " drafts", PANEL + "/approve-all", true, false,
				   "Approve all " + waiting + " drafts as they are? Families who chose Spanish see them right away; you can still correct any later.")),
				   List.of(new View.Filter("show", "Show", all ? "All" : "Waiting for review", List.of("Waiting for review", "All"))),
				   new View.Table(List.of("English", "Spanish", "Status"), rows, all ? "No phrases." : "Nothing waiting: every phrase is approved."), null)));
		});
		site.config().routes.post(PANEL + "/approve-all", ctx -> {
			if ( !ReportPages.operator(site, ctx) || !ServerMain.csrfMatches(ctx) ) return;
			try ( Connection c = platform.getConnection(); PreparedStatement q = c.prepareStatement("update words set approved = true, changed = now() where not approved and spanish <> ''") ) {
				ServerMain.LOG.info("Spanish drafts approved: " + q.executeUpdate());
			}
			book = new Book(book.exact(), book.rules(), 0);
			ctx.redirect(PANEL);
		});
		site.config().routes.get(PANEL + "/{id}", ctx -> {
			if ( !ReportPages.operator(site, ctx) ) return;
			String[] w = phrase(ctx.pathParam("id"));
			if ( w == null ) {
				ServerMain.notFound(ctx);
				return;
			}
			ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
			Web.render(ctx, new View("Change a phrase", PANEL).add(View.Block.form(null, "English: " + w[1], new View.Inline(PANEL + "/" + w[0],
				   List.of(View.Filter.textarea("spanish", "Spanish", w[2])), "Save and approve"))));
		});
		site.config().routes.post(PANEL + "/{id}", ctx -> {
			if ( !ReportPages.operator(site, ctx) || !ServerMain.csrfMatches(ctx) ) return;
			String[] w = phrase(ctx.pathParam("id"));
			String es = ctx.formParam("spanish") == null ? "" : ctx.formParam("spanish").strip().replaceAll("\\s*\\n\\s*", " ");
			if ( w == null ) {
				ServerMain.notFound(ctx);
				return;
			}
			if ( es.isEmpty() || es.length() > 4000 || !values(es).equals(values(w[1])) ) {
				ctx.status(400);
				ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
				Web.render(ctx, new View("Not saved", PANEL + "/" + w[0]).add(View.Block.note(null, "Write the Spanish (up to 4000 characters) and keep every value the English has, "
					   + String.join(" ", values(w[1])) + (values(w[1]).isEmpty() ? "(this one has none)" : "") + ", and no others.", List.of(View.Action.link("Back", PANEL + "/" + w[0])))));
				return;
			}
			try ( Connection c = platform.getConnection(); PreparedStatement q = c.prepareStatement("update words set spanish = ?, approved = true, changed_by = 'operator', changed = now() where id = ?") ) {
				q.setString(1, es);
				q.setLong(2, Long.parseLong(w[0]));
				q.executeUpdate();
			}
			book = new Book(book.exact(), book.rules(), 0);
			ctx.redirect(PANEL);
		});

	}

	/** id, English, Spanish of a phrase, or null. */
	private static String[] phrase ( String id ) throws Exception {

		if ( id == null || !id.matches("\\d{1,18}") ) return null;
		try ( Connection c = platform.getConnection(); PreparedStatement q = c.prepareStatement("select id, english, spanish from words where id = ?") ) {
			q.setLong(1, Long.parseLong(id));
			try ( ResultSet r = q.executeQuery() ) {
				return r.next() ? new String[]{ r.getString(1), r.getString(2), r.getString(3) } : null;
			}
		}

	}

}
