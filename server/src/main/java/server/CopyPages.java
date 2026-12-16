package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Utilities.ConflictChecker;
import Entities.ObjectEntities.PerformanceRegistry;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.AuditionsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Core.Utilities.EntityField;
import io.javalin.http.Context;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Copying, within the studio: a production (its roles, the show's running order and its rehearsal plan, moved by weeks
 * before the new opening and keeping each rehearsal's weekday and time; no cast, no costumes, no performances), an
 * audition (its judges and rubric), a show audition for another show (rubric, judges, details and the roles that show
 * has, with their weights), and the class schedule into a new season (every running class continues from the new
 * season's first day, ending on this season's last).
 */
final class CopyPages {

	private CopyPages () { }

	static void register ( Web.Site site ) {

		site.get("/productions/{name}/copy", ctx -> {
			if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
			String name = ctx.pathParam("name");
			if ( !productions().productionExists(name) ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Copy " + name, back(name)).add(View.Block.form("Copy to a new production",
				   "Copies the roles, the show's running order and the rehearsal plan. Rehearsals keep their weekday and time and move to the same number of weeks before the new "
				   + "opening. Roles start uncast; costumes and performances aren't copied.", new View.Inline("/productions/" + ProductionPages.seg(name) + "/copy",
				   List.of(new View.Filter("name", "New production's name", "", null), new View.Filter("opening", "Its first performance (MM/DD/YYYY)", "", null)), "Copy"))));
		});
		site.post("/productions/{name}/copy", ctx -> {
			if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
			String from = ctx.pathParam("name"), to = form(ctx, "name");
			LocalDate opening = date(form(ctx, "opening"));
			if ( !productions().productionExists(from) ) {
				Web.notFound(ctx);
				return;
			}
			if ( to.isEmpty() || to.length() > 100 || to.contains(",") || to.contains("/") || productions().productionExists(to) || opening == null ) {
				refuse(ctx, back(from) + "/copy", "Enter a new name (not one already used, without commas or slashes) and the first performance's date as MM/DD/YYYY.");
				return;
			}
			List<String> clashes = copyProduction(from, to, opening);
			ServerMain.LOG.info("Production copied: studio=" + ServerMain.studioKey(ctx) + " admin=" + SignedIn.adminID());
			if ( clashes.isEmpty() ) ctx.redirect(back(to));
			else Web.render(ctx, new View("Copied: " + to, back(to)).add(View.Block.note("Check these rehearsals", "They were copied, but clash with something already booked: "
				   + String.join("; ", clashes) + ".", List.of(View.Action.link("Open " + to, back(to))))));
		});

		site.get("/auditions/{id}/copy", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			String id = ctx.pathParam("id");
			if ( !auditions().getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Copy " + auditions().label(id), "/auditions/" + id).add(View.Block.form("Copy to a new audition", "The judges and the rubric (categories and bands) are copied; no dancers or scores.",
				   new View.Inline("/auditions/" + id + "/copy", List.of(new View.Filter("name", "New audition's name", auditions().name(id), null), new View.Filter("date", "Date (MM/DD/YYYY)", "", null)), "Copy"))));
		});
		site.post("/auditions/{id}/copy", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			String id = ctx.pathParam("id");
			if ( !auditions().getOrderedIDs().contains(id) ) {
				Web.notFound(ctx);
				return;
			}
			if ( form(ctx, "name").isEmpty() || form(ctx, "name").length() > 100 || date(form(ctx, "date")) == null ) {
				refuse(ctx, "/auditions/" + id + "/copy", "Enter a name and the date as MM/DD/YYYY.");
				return;
			}
			ctx.redirect("/auditions/" + auditions().copyAudition(id, form(ctx, "name"), form(ctx, "date")));
		});

		site.get("/auditions/shows/{a}/copy", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			PostgresStore store = Uploads.store();
			ShowAuditions.Audition a = store == null || !ctx.pathParam("a").matches("\\d{1,18}") ? null : ShowAuditions.audition(store, Long.parseLong(ctx.pathParam("a")));
			List<String> shows = productions().getAllProductions();
			if ( a == null || a.production() == null || shows.isEmpty() ) {
				Web.notFound(ctx);
				return;
			}
			Web.render(ctx, new View("Copy " + a.name(), "/auditions/shows/" + a.id()).add(View.Block.form("Copy for a show",
				   "The rubric, judges, details and outside sign-ups and fee are copied, with each role the chosen show also has (and its weights). No dancers, marks or casting.",
				   new View.Inline("/auditions/shows/" + a.id() + "/copy", List.of(new View.Filter("name", "New audition's name", a.name(), null), new View.Filter("production", "Show", shows.getFirst(), shows),
					   new View.Filter("date", "Date (MM/DD/YYYY, optional)", "", null)), "Copy"))));
		});
		site.post("/auditions/shows/{a}/copy", ctx -> {
			if ( !Web.allowed(ctx, PERM_AUDITIONS) ) return;
			PostgresStore store = Uploads.store();
			ShowAuditions.Audition a = store == null || !ctx.pathParam("a").matches("\\d{1,18}") ? null : ShowAuditions.audition(store, Long.parseLong(ctx.pathParam("a")));
			String name = form(ctx, "name"), production = form(ctx, "production"), typed = form(ctx, "date");
			LocalDate held = typed.isEmpty() ? null : date(typed);
			if ( a == null || a.production() == null ) {
				Web.notFound(ctx);
				return;
			}
			if ( name.isEmpty() || name.length() > 100 || !productions().productionExists(production) || !typed.isEmpty() && held == null ) {
				refuse(ctx, "/auditions/shows/" + a.id() + "/copy", "Enter a name, choose one of the studio's shows, and type the date as MM/DD/YYYY (or leave it empty).");
				return;
			}
			long copy = ShowAuditions.create(store, name, production, held, a.details());
			Sql.update(store, "update show_auditions set rubric = (select rubric from show_auditions where studio_id = {studio} and id = ?), judges = (select judges from show_auditions where studio_id = {studio} and id = ?), "
				   + "outside = ?, fee = ? where studio_id = {studio} and id = ?", a.id(), a.id(), a.outside(), a.fee(), copy);
			List<String> roles = productions().getProduction(production).getAllRoles();
			for ( ShowAuditions.Role r : ShowAuditions.roles(store, a.id()) ) if ( roles.contains(r.role()) ) ShowAuditions.role(store, copy, r.role(), r.spots(), r.weights());
			ctx.redirect("/auditions/shows/" + copy);
		});

		site.get("/schedules/new-season", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			Web.render(ctx, new View("Copy the schedule into a new season", "/schedules").add(View.Block.form(null,
				   "Every running class (" + schedules().getActiveClassIDs().size() + ") ends on this season's last day and continues, the same, from the new season's first day, so the break "
				   + "between has no classes. Change any class for the new season afterwards; rosters follow the class names.", new View.Inline("/schedules/new-season",
				   List.of(new View.Filter("last", "This season's last day (MM/DD/YYYY)", "", null), new View.Filter("first", "The new season's first day (MM/DD/YYYY)", "", null),
					   new View.Filter("term", "Also add it as a term: its name (optional)", "", null), new View.Filter("term_last", "The new term's last day (if naming it)", "", null)), "Copy the schedule"))));
		});
		site.post("/schedules/new-season", ctx -> {
			if ( !Web.allowed(ctx, PERM_SCHEDULES) ) return;
			LocalDate last = date(form(ctx, "last")), first = date(form(ctx, "first"));
			if ( last == null || first == null || !first.isAfter(last) || last.isBefore(Core.Utilities.Chronos.today()) ) {
				refuse(ctx, "/schedules/new-season", "Enter this season's last day (today or later) and a first day for the new season after it, as MM/DD/YYYY.");
				return;
			}
			PostgresStore store = Uploads.store();
			if ( !form(ctx, "term").isEmpty() ) { // the matching term, checked before anything moves
				String problem = store == null ? "Terms need the studio's database." : Terms.add(store, form(ctx, "term"), first, StudentPages.date(form(ctx, "term_last"), null));
				if ( problem != null ) {
					refuse(ctx, "/schedules/new-season", problem + " Nothing was copied.");
					return;
				}
			}
			int n = 0;
			for ( String id : List.copyOf(schedules().getActiveClassIDs()) ) {
				schedules().pauseClass(id, last, first);
				n++;
			}
			ServerMain.LOG.info("New season: studio=" + ServerMain.studioKey(ctx) + " classes=" + n + " admin=" + SignedIn.adminID());
			ctx.redirect("/schedules");
		});

	}

	/** Makes production to from from (see the class comment); the rehearsals that clash with something already booked, described. */
	static List<String> copyProduction ( String from, String to, LocalDate opening ) throws Exception {

		ProductionEntity old = productions().getProduction(from);
		LocalDate oldOpening = firstPerformance(old), oldDate = productionDate(from);
		if ( oldOpening == null ) oldOpening = oldDate;
		LocalDate newDate = oldOpening != null && oldDate != null ? opening.plusDays(ChronoUnit.DAYS.between(oldOpening, oldDate)) : opening;
		productions().createProduction(to, newDate.format(StudentPages.DAY));
		ProductionEntity copy = productions().getProduction(to);
		for ( String role : old.getAllRoles() ) copy.addRole(role);

		List<String> clashes = new ArrayList<>();
		var rehearsals = old.getRehearsalsRegistry();
		for ( String id : rehearsals.getOrderedIDs() ) {
			Map<EntityField, String> r = rehearsals.getMapForID(id);
			LocalDate day = LocalDate.parse(r.get(DATE));
			LocalDate moved = oldOpening == null ? day : moved(day, oldOpening, opening);
			String[] roles = r.get(CAST) == null || r.get(CAST).isBlank() ? new String[0] : r.get(CAST).split("\\|");
			String studio = r.get(LOCATION) == null ? "" : r.get(LOCATION), teacher = r.get(TEACHER) == null ? "" : r.get(TEACHER);
			try {
				ConflictChecker.hasConflict(moved.toString(), r.get(START_TIME), r.get(END_TIME), studio, teacher, roles);
			} catch ( Core.Utilities.AppWarning clash ) {
				clashes.add(r.get(NAME) + " on " + moved.format(StudentPages.DAY) + " (" + clash.getMessage() + ")");
			}
			copy.addRehearsal(r.get(NAME), moved.toString(), r.get(START_TIME), r.get(END_TIME), studio, teacher, roles);
		}

		PostgresStore store = Uploads.store();
		if ( store != null ) {
			List<Object[]> pieces = Sql.rows(store, "select id, position, name, intermission, long_enough, pinned from show_pieces where studio_id = {studio} and production = ? order by position", from);
			for ( Object[] p : pieces ) {
				Long piece = Sql.one(store, "insert into show_pieces (studio_id, production, position, name, intermission, long_enough, pinned) values ({studio}, ?, ?, ?, ?, ?, ?) returning id",
					   to, p[1], p[2], p[3], p[4], p[5]);
				Sql.update(store, "insert into piece_roles (studio_id, piece_id, role) select studio_id, ?, role from piece_roles where studio_id = {studio} and piece_id = ?", piece, p[0]);
			}
			Sql.update(store, "insert into show_settings (studio_id, production, gap) select studio_id, ?, gap from show_settings where studio_id = {studio} and production = ?", to, from);
		}
		return clashes;

	}

	/**
	 * The rehearsal day for the new production: as many weeks before the new opening (counted Monday to Sunday) as day was
	 * before the old one, on the same weekday.
	 */
	static LocalDate moved ( LocalDate day, LocalDate oldOpening, LocalDate newOpening ) {

		long weeks = ChronoUnit.WEEKS.between(day.with(DayOfWeek.MONDAY), oldOpening.with(DayOfWeek.MONDAY));
		return newOpening.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(weeks).with(ChronoField.DAY_OF_WEEK, day.getDayOfWeek().getValue());

	}

	private static LocalDate firstPerformance ( ProductionEntity p ) throws Exception {

		PerformanceRegistry r = p.getPerformancesRegistry();
		LocalDate first = null;
		for ( String name : p.getAllPerformances() ) {
			LocalDate d = r.getFieldValue(r.getPerformanceID(name), DATE);
			if ( d != null && (first == null || d.isBefore(first)) ) first = d;
		}
		return first;

	}

	private static LocalDate productionDate ( String name ) {

		ProductionsRegistryEntity all = productions();
		for ( String id : all.getOrderedIDs() )
			if ( name.equals(all.getFieldValue(id, NAME)) ) {
				Object d = all.getFieldValue(id, END_DATE);
				return d == null ? null : d instanceof LocalDate day ? day : LocalDate.parse(String.valueOf(d));
			}
		return null;

	}

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static AuditionsRegistry auditions () { return EntityMapper.get(AuditionsRegistry.class); }

	private static SchedulesRegistry schedules () { return EntityMapper.get(SchedulesRegistry.class); }

	private static String back ( String production ) { return "/productions/" + ProductionPages.seg(production); }

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static LocalDate date ( String text ) {

		try {
			return text == null || text.isBlank() ? null : LocalDate.parse(text.strip(), StudentPages.DAY);
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static void refuse ( Context ctx, String back, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not copied", back).add(View.Block.note(null, why, List.of(View.Action.link("Back", back)))));

	}

}
