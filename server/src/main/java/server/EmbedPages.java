package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.TrialRequestsRegistry;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Embeds for the studio's own website (Wix, Squarespace, WordPress): the week's class schedule and a trial-class request
 * form, each shown in an iframe from this server, only when the studio turns it on. They carry no session and show no
 * student data. Trial requests land in Students > Trial requests.
 */
final class EmbedPages {

	private EmbedPages () { }

	static final String SCHEDULE = "schedule", TRIAL = "trial";
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.ENGLISH);

	static void register ( Web.Site site ) {

		LoginLimiter requests = new LoginLimiter();
		site.config().routes.get("/embed/schedule", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !turnedOn(ctx, SCHEDULE) ) return;
			List<Map<String, Object>> days = new ArrayList<>();
			Map<String, Rosters.SchoolClass> named = Rosters.classes(); // to mark full classes
			Map<String, String> levels = Rosters.activeLevels();
			Map<String, Map<String, Boolean>> changed = Rosters.changes(Uploads.store());
			Rosters.Limits limits = Rosters.limits(Uploads.store());
			for ( int i = 0; i < 7; i++ ) {
				LocalDate date = LocalDate.now().plusDays(i);
				List<String[]> classes = new ArrayList<>();
				List<Map<Core.Utilities.EntityField, String>> held = new ArrayList<>(EntityMapper.get(SchedulesRegistry.class).getClassesOn(date));
				held.sort(Comparator.comparing(c -> time(c.get(START_TIME)), Comparator.nullsLast(Comparator.naturalOrder())));
				for ( var c : held ) {
					Rosters.SchoolClass sc = named.get(c.get(NAME));
					boolean full = sc != null && Rosters.count(sc, Rosters.roster(sc, levels, changed).size(), limits).full();
					String note = c.get(CHANGE_NOTE) == null ? "" : c.get(CHANGE_NOTE);
					classes.add(new String[]{ SchedulesRegistry.displayTime(c.get(START_TIME)) + " – " + SchedulesRegistry.displayTime(c.get(END_TIME)), c.get(NAME),
						   c.get(LEVEL) == null ? "" : c.get(LEVEL).replace("|", ", "), full ? (note.isEmpty() ? "Full" : note + " · Full") : note });
				}
				days.add(Map.of("day", date.format(DAY), "classes", classes));
			}
			page(ctx, SCHEDULE, days, Map.of(), null, false);
		}));
		site.config().routes.get("/embed/trial", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( turnedOn(ctx, TRIAL) ) page(ctx, TRIAL, List.of(), Map.of(), null, false);
		}));
		// No form token: it's a public form with nothing signed in to protect; a hidden field and a per-address limit keep bots out.
		site.config().routes.post("/embed/trial", ServerMain.inStudio(site.studios(), site.baseDomain(), ctx -> {
			if ( !turnedOn(ctx, TRIAL) ) return;
			Map<String, String> sent = new HashMap<>();
			for ( String name : new String[]{ "name", "email", "phone", "student", "message" } ) {
				String value = ctx.formParam(name);
				sent.put(name, value == null ? "" : value.strip());
			}
			String address = ServerMain.studioKey(ctx) + "@" + ctx.ip(), trap = ctx.formParam("website");
			String problem = requests.waitSeconds(address) > 0 ? "Too many requests from here. Please try again later."
				   : EntityMapper.get(TrialRequestsRegistry.class).newCount() >= 500 ? "The studio can't take more requests online right now. Please call or email them."
				   : sent.get("name").isEmpty() || sent.get("name").length() > 80 ? "Enter your name."
				   : !sent.get("email").matches("[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+") || sent.get("email").length() > 200 ? "Enter a valid email address."
				   : sent.get("phone").length() > 30 ? "That phone number is too long."
				   : sent.get("student").isEmpty() || sent.get("student").length() > 120 ? "Enter the dancer's name and age."
				   : sent.get("message").length() > 1000 ? "Please keep the message under 1,000 characters."
				   : null;
			if ( problem != null ) {
				ctx.status(HttpStatus.UNPROCESSABLE_CONTENT);
				page(ctx, TRIAL, List.of(), sent, problem, false);
				return;
			}
			requests.failed(address); // each request counts toward this address's limit
			if ( trap == null || trap.isEmpty() ) { // a bot that fills every field is thanked and ignored
				String details = "Dancer: " + sent.get("student") + (sent.get("message").isEmpty() ? "" : ". " + sent.get("message"));
				EntityMapper.get(TrialRequestsRegistry.class).add(sent.get("name"), sent.get("email"), sent.get("phone"), details);
				ServerMain.LOG.info("Trial request: studio=" + ServerMain.studioKey(ctx));
			}
			page(ctx, TRIAL, List.of(), Map.of(), null, true);
		}));

		site.get("/settings/embeds", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			List<String> on = EntityMapper.get(ConfigEntity.class).embeds();
			String origin = site.origin(ctx);
			View view = new View("Website Embeds", "/settings");
			for ( String[] embed : new String[][]{ { SCHEDULE, "Class schedule", "This week's classes, with one-day changes. No student details.", "700" },
				   { TRIAL, "Trial-class form", "Families ask for a trial class; requests appear under Students > Trial requests.", "640" } } ) {
				boolean shown = on.contains(embed[0]);
				String code = "<iframe src=\"" + origin + "/embed/" + embed[0] + "\" title=\"" + embed[1] + "\" style=\"width:100%;height:" + embed[3] + "px;border:0\"></iframe>";
				view.add(new View.Block(embed[1], embed[2], shown ? List.of(new View.Fact("Status", "On"), new View.Fact("Paste into your website", code)) : List.of(new View.Fact("Status", "Off")),
					   List.of(View.Action.post(shown ? "Turn off" : "Turn on", "/settings/embeds/" + embed[0])), List.of(), null, null));
			}
			Web.render(ctx, view);
		});
		site.post("/settings/embeds/{embed}", ctx -> {
			if ( !Web.allowed(ctx, PERM_ADMINS) ) return;
			String embed = ctx.pathParam("embed");
			if ( !embed.equals(SCHEDULE) && !embed.equals(TRIAL) ) {
				Web.notFound(ctx);
				return;
			}
			ConfigEntity config = EntityMapper.get(ConfigEntity.class);
			List<String> on = new ArrayList<>(config.embeds());
			if ( !on.remove(embed) ) on.add(embed);
			config.setEmbeds(on);
			ServerMain.LOG.info("Embed " + embed + (on.contains(embed) ? " on" : " off") + ": studio=" + ServerMain.studioKey(ctx) + " admin=" + Session.adminName());
			ctx.redirect("/settings/embeds");
		});

		site.get("/students/trials", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			TrialRequestsRegistry trials = EntityMapper.get(TrialRequestsRegistry.class);
			List<View.Row> rows = new ArrayList<>();
			for ( String id : trials.newestFirst() ) {
				boolean open = TrialRequestsRegistry.NEW.equals(trials.getFieldValue(id, TRIAL_STATUS));
				rows.add(new View.Row(List.of(View.Cell.of(String.valueOf((Object) trials.getFieldValue(id, DATE))), View.Cell.of(trials.getFieldValue(id, NAME)),
					   View.Cell.of(trials.getFieldValue(id, EMAIL) + (blank(trials.getFieldValue(id, PHONE_NUMBER)) ? "" : " · " + trials.getFieldValue(id, PHONE_NUMBER))),
					   View.Cell.of(trials.getFieldValue(id, NOTES)), new View.Cell(trials.getFieldValue(id, TRIAL_STATUS), null, open)),
					   open ? List.of(View.Action.post("Mark handled", "/students/trials/" + id + "/handled")) : List.of()));
			}
			Web.render(ctx, new View("Trial Requests", "/students").add(View.Block.table(null, new View.Table(List.of("Date", "Name", "Contact", "Details", "Status"), rows,
				   "No trial requests yet. Turn on the trial-class form under Settings > Website embeds."), List.of())));
		});
		site.post("/students/trials/{id}/handled", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			String id = Web.id(ctx.pathParam("id"));
			TrialRequestsRegistry trials = EntityMapper.get(TrialRequestsRegistry.class);
			if ( id == null || !trials.getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			trials.markHandled(id);
			ctx.redirect("/students/trials");
		});

	}

	/** True when the studio turned this embed on, with headers that let any website frame it; a plain 404 otherwise. */
	private static boolean turnedOn ( Context ctx, String embed ) {

		if ( !EntityMapper.get(ConfigEntity.class).embeds().contains(embed) ) {
			ServerMain.notFound(ctx);
			return false;
		}
		ctx.header("Content-Security-Policy", "default-src 'self'; frame-ancestors *; base-uri 'self'; form-action 'self'; object-src 'none'");
		ctx.res().setHeader("X-Frame-Options", null);
		return true;

	}

	private static void page ( Context ctx, String page, List<Map<String, Object>> days, Map<String, String> sent, String error, boolean thanks ) {

		Map<String, Object> values = new HashMap<>();
		values.put("studioName", EntityMapper.get(ConfigEntity.class).studioName());
		values.put("page", page);
		values.put("days", days);
		values.put("sent", sent);
		values.put("error", error);
		values.put("thanks", thanks);
		Web.html(ctx, "embed.jte", values);

	}

	private static java.time.LocalTime time ( String stored ) {

		try {
			return Core.Utilities.Chronos.getStandardizedTime(stored);
		} catch ( Exception e ) {
			return null;
		}

	}

	private static boolean blank ( String s ) { return s == null || s.isBlank(); }

}
