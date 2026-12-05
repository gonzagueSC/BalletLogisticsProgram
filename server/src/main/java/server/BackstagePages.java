package server;

import Core.Databases.EntityMapper;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static Core.Utilities.DataConstants.*;

/**
 * Backstage for a show. The venue's dressing rooms (kept with the venue) and who's in them: dancers count toward a room's
 * recommended capacity, volunteers never do and can be in general backstage instead. The live page, per performance:
 * the piece on stage (moved along by whoever runs backstage), who's in the wings next and where they're dressing, the
 * quick changes coming up, the lineup, the rooms, the volunteers on shift with their phones, and emergency contacts
 * (medical notes only for staff with the Medical permission). Volunteers on shift see the same without phones,
 * contacts or medical notes.
 */
final class BackstagePages {

	private BackstagePages () { }

	record Room( long id, String name, Integer capacity ) { }

	static void register ( Web.Site site ) {

		site.get("/productions/{name}/backstage", ctx -> {
			String name = name(ctx);
			PostgresStore store = Uploads.store();
			if ( name == null || store == null ) {
				Web.notFound(ctx);
				return;
			}
			ProductionEntity p = production(name);
			List<String> occasions = occasions(p);
			String occasion = occasions.contains(ctx.queryParam("for")) ? ctx.queryParam("for") : occasions.isEmpty() ? null : occasions.getFirst();
			View view = new View(name + ": backstage", "/productions/" + ProductionPages.seg(name));
			if ( occasions.size() > 1 ) view.add(View.Block.filtered(null, List.of(new View.Filter("for", "Performance", occasion, occasions)), null, List.of()));
			blocks(store, p, name, occasion, true).forEach(view::add);
			Web.render(ctx, view);
		});
		site.post("/productions/{name}/backstage/now", ctx -> { // anyone signed in can run backstage
			String name = name(ctx), occasion = ctx.queryParam("for");
			PostgresStore store = Uploads.store();
			if ( name == null || store == null || occasion == null || !occasions(production(name)).contains(occasion) ) {
				Web.notFound(ctx);
				return;
			}
			int last = Math.max(0, ShowOrder.pieces(store, name).size() - 1), at = Math.min(now(store, name, occasion) + ("back".equals(ctx.queryParam("move")) ? -1 : 1), last);
			Volunteers.update(store, "insert into backstage_now (studio_id, production, performance, position) values ({studio}, ?, ?, ?) "
				   + "on conflict (studio_id, production, performance) do update set position = excluded.position", name, occasion, Math.max(0, at));
			ctx.redirect(base(name) + "?for=" + StudentPages.enc(occasion));
		});
		site.get("/productions/{name}/backstage/rooms", BackstagePages::rooms);
		site.post("/productions/{name}/backstage/rooms", ctx -> manage(ctx, ( store, name ) -> {
			Long venue = Volunteers.venue(store, name);
			String room = form(ctx, "room"), capacity = form(ctx, "capacity");
			if ( venue == null ) return refuse(ctx, name, "Set the show's venue first, on its Volunteers page; the rooms are kept with the venue.");
			if ( room.isEmpty() || room.length() > 60 || !capacity.matches("|[1-9]\\d{0,3}") ) return refuse(ctx, name, "A room needs a name and, if you like, a recommended capacity (a whole number).");
			Volunteers.update(store, "insert into dressing_rooms (studio_id, venue_id, name, capacity) values ({studio}, ?, ?, ?)", venue, room, capacity.isEmpty() ? null : Integer.parseInt(capacity));
			return rooms(name);
		}));
		site.post("/productions/{name}/backstage/rooms/{room}/remove", ctx -> manage(ctx, ( store, name ) -> {
			Room room = room(store, name, ctx.pathParam("room"));
			if ( room == null ) return null;
			Volunteers.update(store, "delete from dressing_rooms where studio_id = {studio} and id = ?", room.id());
			return rooms(name);
		}));
		site.post("/productions/{name}/backstage/assign", ctx -> manage(ctx, ( store, name ) -> {
			String kind = "volunteer".equals(ctx.queryParam("kind")) ? "volunteer" : "dancer", person = null;
			Map<String, String> people = kind.equals("dancer") ? dancerChoices(production(name)) : volunteerChoices(store, name);
			person = people.get(ctx.formParam("person"));
			Room room = null;
			for ( Room r : venueRooms(store, name) ) if ( r.name().equals(ctx.formParam("room")) ) room = r;
			if ( person == null || room == null && !(kind.equals("volunteer") && GENERAL.equals(ctx.formParam("room"))) ) return refuse(ctx, name, "Choose who and which room.");
			Volunteers.update(store, "insert into dressing_assignments (studio_id, production, kind, person, room_id) values ({studio}, ?, ?, ?, ?) "
				   + "on conflict (studio_id, production, kind, person) do update set room_id = excluded.room_id", name, kind, person, room == null ? null : room.id());
			return rooms(name);
		}));
		site.post("/productions/{name}/backstage/unassign", ctx -> manage(ctx, ( store, name ) -> {
			Volunteers.update(store, "delete from dressing_assignments where studio_id = {studio} and production = ? and kind = ? and person = ?", name, ctx.queryParam("kind"), ctx.queryParam("person"));
			return rooms(name);
		}));

		site.config().routes.get("/parent/volunteer/backstage", ParentPages.parentPage(site, false, ctx -> {
			String name = ctx.queryParam("production"), occasion = ctx.queryParam("performance"), account = ParentPages.signedIn(ctx);
			PostgresStore store = Uploads.store();
			boolean onShift = store != null && name != null && occasion != null && productions().productionExists(name)
				   && Volunteers.volunteer(store, account) != null && Volunteers.volunteer(store, account).approved()
				   && Volunteers.shifts(store, name).stream().anyMatch(s -> s.account().equals(account) && s.performance().equals(occasion));
			if ( !onShift ) {
				Web.notFound(ctx);
				return;
			}
			View view = new View(name + ": backstage · " + occasion, "/parent/volunteer");
			blocks(store, production(name), name, occasion, false).forEach(view::add);
			Web.render(ctx, view);
		}));

	}

	static final String GENERAL = "General backstage";

	interface Edit { String run ( PostgresStore store, String production ) throws Exception; }

	private static void manage ( Context ctx, Edit edit ) throws Exception {

		if ( !Web.allowed(ctx, PERM_PRODUCTIONS) ) return;
		String name = name(ctx);
		PostgresStore store = Uploads.store();
		if ( name == null || store == null ) {
			Web.notFound(ctx);
			return;
		}
		String next = edit.run(store, name);
		if ( next == null ) Web.notFound(ctx);
		else if ( !next.isEmpty() ) ctx.redirect(next);

	}

	private static String refuse ( Context ctx, String name, String why ) {

		ctx.status(400);
		Web.render(ctx, new View("Not saved", rooms(name)).add(View.Block.note(null, why, List.of(View.Action.link("Back", rooms(name))))));
		return "";

	}

	private static String form ( Context ctx, String name ) { return ctx.formParam(name) == null ? "" : ctx.formParam(name).strip(); }

	private static ProductionsRegistryEntity productions () { return EntityMapper.get(ProductionsRegistryEntity.class); }

	private static ProductionEntity production ( String name ) throws Exception { return productions().getProduction(name); }

	private static String name ( Context ctx ) {

		String name = ctx.pathParam("name");
		return name != null && name.length() <= 200 && productions().productionExists(name) ? name : null;

	}

	static String base ( String name ) { return "/productions/" + ProductionPages.seg(name) + "/backstage"; }

	private static String rooms ( String name ) { return base(name) + "/rooms"; }

	/** The performances, or the casts before there are any. */
	private static List<String> occasions ( ProductionEntity p ) { return p.getAllPerformances().isEmpty() ? p.getAllCasts() : p.getAllPerformances(); }

	private static int now ( PostgresStore store, String name, String occasion ) throws Exception {

		List<Object[]> rows = Volunteers.rows(store, "select position from backstage_now where studio_id = {studio} and production = ? and performance = ?", name, occasion);
		return rows.isEmpty() ? 0 : ((Number) rows.getFirst()[0]).intValue();

	}

	private static List<Room> venueRooms ( PostgresStore store, String name ) throws Exception {

		Long venue = Volunteers.venue(store, name);
		List<Room> rooms = new ArrayList<>();
		if ( venue == null ) return rooms;
		for ( Object[] r : Volunteers.rows(store, "select id, name, capacity from dressing_rooms where studio_id = {studio} and venue_id = ? order by name", venue) )
			rooms.add(new Room(((Number) r[0]).longValue(), (String) r[1], r[2] == null ? null : ((Number) r[2]).intValue()));
		return rooms;

	}

	private static Room room ( PostgresStore store, String name, String id ) throws Exception {

		return id == null || !id.matches("\\d{1,18}") ? null : venueRooms(store, name).stream().filter(r -> r.id() == Long.parseLong(id)).findFirst().orElse(null);

	}

	/** kind:person → room (null: general backstage). */
	private static Map<String, Long> assignments ( PostgresStore store, String name ) throws Exception {

		Map<String, Long> where = new HashMap<>();
		for ( Object[] r : Volunteers.rows(store, "select kind, person, room_id from dressing_assignments where studio_id = {studio} and production = ?", name) )
			where.put(r[0] + ":" + r[1], r[2] == null ? null : ((Number) r[2]).longValue());
		return where;

	}

	/** The show's dancers as "Name · ID" → ID. */
	private static Map<String, String> dancerChoices ( ProductionEntity p ) throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		Map<String, String> choices = new java.util.TreeMap<>();
		for ( String role : p.getAllRoles() ) for ( String s : p.getStudentsByRole(role) ) choices.put(students.getDisplay(s) + " · " + s, s);
		return choices;

	}

	/** The show's volunteers (anyone with a shift in it) as "Name · ID" → ID. */
	private static Map<String, String> volunteerChoices ( PostgresStore store, String name ) throws Exception {

		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		Map<String, String> choices = new java.util.TreeMap<>();
		for ( Volunteers.Shift s : Volunteers.shifts(store, name) ) choices.put((parents.getOrderedIDs().contains(s.account()) ? parents.name(s.account()) : s.account()) + " · " + s.account(), s.account());
		return choices;

	}

	// ---- the rooms page ----

	private static void rooms ( Context ctx ) throws Exception {

		String name = name(ctx);
		PostgresStore store = Uploads.store();
		if ( name == null || store == null ) {
			Web.notFound(ctx);
			return;
		}
		boolean edit = Session.allows(PERM_PRODUCTIONS);
		ProductionEntity p = production(name);
		Long venue = Volunteers.venue(store, name);
		View view = new View(name + ": dressing rooms", base(name));
		if ( venue == null ) {
			Web.render(ctx, view.add(View.Block.note(null, "Set the show's venue first, on its Volunteers page; its dressing rooms are kept with the venue for the next show there.",
				   List.of(View.Action.link("Volunteers page", "/productions/" + ProductionPages.seg(name) + "/volunteers")))));
			return;
		}
		roomsBlock(store, name, true).forEach(view::add);
		if ( edit ) {
			List<String> roomNames = venueRooms(store, name).stream().map(Room::name).toList();
			view.add(View.Block.form("Add a room", "A dressing room at " + Volunteers.venues(store).get(venue) + ", with how many dancers it holds comfortably.", new View.Inline(rooms(name),
				   List.of(new View.Filter("room", "Room", "", null), new View.Filter("capacity", "Recommended capacity", "", null)), "Add")));
			List<String> dancers = new ArrayList<>(dancerChoices(p).keySet()), volunteers = new ArrayList<>(volunteerChoices(store, name).keySet());
			if ( !roomNames.isEmpty() && !dancers.isEmpty() ) view.add(View.Block.form("Put a dancer in a room", null, new View.Inline(base(name) + "/assign?kind=dancer",
				   List.of(new View.Filter("person", "Dancer", dancers.getFirst(), dancers), new View.Filter("room", "Room", roomNames.getFirst(), roomNames)), "Save")));
			List<String> places = new ArrayList<>(roomNames);
			places.add(GENERAL);
			if ( !volunteers.isEmpty() ) view.add(View.Block.form("Put a volunteer in a room", "Volunteers don't count toward a room's capacity.", new View.Inline(base(name) + "/assign?kind=volunteer",
				   List.of(new View.Filter("person", "Volunteer", volunteers.getFirst(), volunteers), new View.Filter("room", "Where", GENERAL, places)), "Save")));
		}
		Web.render(ctx, view);

	}

	/** Each room with its dancers against its capacity (flagged when over) and its volunteers, then general backstage. */
	private static List<View.Block> roomsBlock ( PostgresStore store, String name, boolean edit ) throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		Map<String, Long> where = assignments(store, name);
		List<View.Row> rows = new ArrayList<>();
		List<String> over = new ArrayList<>();
		boolean manage = edit && Session.allows(PERM_PRODUCTIONS);
		List<Room> rooms = new ArrayList<>(venueRooms(store, name));
		rooms.add(new Room(-1, GENERAL, null));
		for ( Room r : rooms ) {
			List<String> dancers = new ArrayList<>(), volunteers = new ArrayList<>();
			for ( var a : where.entrySet() ) {
				boolean here = r.id() == -1 ? a.getValue() == null : a.getValue() != null && a.getValue() == r.id();
				if ( !here ) continue;
				String person = a.getKey().substring(a.getKey().indexOf(':') + 1);
				if ( a.getKey().startsWith("dancer:") ) dancers.add(students.getDisplay(person));
				else volunteers.add(parents.getOrderedIDs().contains(person) ? parents.name(person) : person);
			}
			if ( r.id() == -1 && volunteers.isEmpty() ) continue;
			boolean full = r.capacity() != null && dancers.size() > r.capacity();
			if ( full ) over.add(r.name() + " (" + dancers.size() + " dancers, room for " + r.capacity() + ")");
			rows.add(new View.Row(List.of(View.Cell.of(r.name()), new View.Cell(r.id() == -1 ? "" : dancers.size() + (r.capacity() == null ? "" : " of " + r.capacity()), null, full),
				   View.Cell.of(String.join(", ", dancers)), View.Cell.of(String.join(", ", volunteers))),
				   manage && r.id() != -1 ? List.of(View.Action.danger("Remove room", base(name) + "/rooms/" + r.id() + "/remove", "Remove " + r.name() + " from the venue? Who's in it is unassigned.")) : List.of()));
		}
		List<View.Block> blocks = new ArrayList<>();
		if ( !over.isEmpty() ) blocks.add(View.Block.note("Over capacity", "More dancers than recommended in: " + String.join("; ", over) + ".", List.of()));
		blocks.add(View.Block.table("Dressing rooms", new View.Table(List.of("Room", "Dancers", "Who's dressing there", "Volunteers"), rows, "No rooms yet."),
			   edit ? List.of(View.Action.link("Change rooms and who's where", rooms(name))) : List.of()));
		return blocks;

	}

	// ---- the live page ----

	/** The live blocks for one performance; staff also see phones, contacts and (with Medical) medical notes. */
	private static List<View.Block> blocks ( PostgresStore store, ProductionEntity p, String name, String occasion, boolean staff ) throws Exception {

		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		ParentsRegistry parents = EntityMapper.get(ParentsRegistry.class);
		List<ShowOrder.Piece> pieces = ShowOrder.pieces(store, name);
		List<View.Block> blocks = new ArrayList<>();
		if ( pieces.isEmpty() || occasion == null ) {
			blocks.add(View.Block.note(null, "Add the show's pieces and a performance (or a cast) first, in the recital wizard.", List.of(View.Action.link("Recital wizard", ShowPages.base(name)))));
			return blocks;
		}
		Map<String, List<String>> cast = ShowOrder.dancers(p, pieces.stream().flatMap(x -> x.roles().stream()).distinct().toList()).getOrDefault(occasion, Map.of());
		Map<String, Long> where = assignments(store, name);
		Map<Long, String> roomNames = new HashMap<>();
		for ( Room r : venueRooms(store, name) ) roomNames.put(r.id(), r.name());
		int at = Math.min(now(store, name, occasion), pieces.size() - 1);
		ShowOrder.Piece current = pieces.get(at), next = at + 1 < pieces.size() ? pieces.get(at + 1) : null;
		java.util.function.Function<ShowOrder.Piece, String> who = piece -> {
			Set<String> names = new LinkedHashSet<>();
			for ( String role : piece.roles() ) for ( String s : cast.getOrDefault(role, List.of()) ) {
				Long room = where.get("dancer:" + s);
				names.add(students.getDisplay(s) + (room == null ? "" : " (" + roomNames.getOrDefault(room, "?") + ")"));
			}
			return names.isEmpty() ? "No dancers" : String.join(", ", names);
		};
		String moving = "/productions/" + ProductionPages.seg(name) + "/backstage/now?for=" + StudentPages.enc(occasion);
		blocks.add(View.Block.facts(occasion, List.of(new View.Fact("On stage now", (at + 1) + ". " + current.name() + ": " + who.apply(current)),
			   new View.Fact("In the wings next", next == null ? "The end of the show" : (at + 2) + ". " + next.name() + ": " + who.apply(next))),
			   staff ? List.of(View.Action.post("◀ Previous piece", moving + "&move=back"), View.Action.post("Next piece ▶", moving + "&move=next")) : List.of()));
		List<String> changes = new ArrayList<>();
		for ( ShowOrder.Change c : ShowOrder.changes(store, name, p) )
			if ( c.occasions().contains(occasion) && c.from().position() >= at && c.from().position() <= at + 1 )
				changes.add(students.getDisplay(c.student()) + ": after " + c.from().name() + ", into " + ShowOrder.wearing(p, c.toRole(), c.student()) + " for " + c.to().name()
					   + " (" + c.between() + " between" + (c.conflict() ? ", help needed" : "") + ")");
		blocks.add(View.Block.note("Quick changes coming up", changes.isEmpty() ? "None after this piece or the next." : String.join(". ", changes) + ".", List.of()));
		List<View.Row> lineup = new ArrayList<>();
		for ( ShowOrder.Piece piece : pieces )
			lineup.add(new View.Row(List.of(View.Cell.of(String.valueOf(piece.position() + 1)), View.Cell.of(piece.name()), View.Cell.of(piece.intermission() ? "" : who.apply(piece)),
				   new View.Cell(piece.position() == at ? "On stage" : piece.position() == at + 1 ? "Next" : piece.position() < at ? "Done" : "", null, piece.position() == at)), List.of()));
		blocks.add(View.Block.table("Lineup", new View.Table(List.of("#", "Piece", "Dancers", ""), lineup, ""), List.of()));
		blocks.addAll(roomsBlock(store, name, staff));
		if ( !staff ) return blocks;

		List<View.Row> crew = new ArrayList<>();
		Map<Long, String> jobs = new HashMap<>();
		for ( Volunteers.Job j : Volunteers.jobs(store, name) ) jobs.put(j.id(), j.name());
		for ( Volunteers.Shift s : Volunteers.shifts(store, name) ) {
			if ( !s.performance().equals(occasion) ) continue;
			Volunteers.Volunteer v = Volunteers.volunteer(store, s.account());
			Long room = where.get("volunteer:" + s.account());
			crew.add(new View.Row(List.of(View.Cell.of(parents.getOrderedIDs().contains(s.account()) ? parents.name(s.account()) : s.account()), View.Cell.of(jobs.getOrDefault(s.job(), "")),
				   View.Cell.of(v == null ? "" : v.phone()), View.Cell.of(where.containsKey("volunteer:" + s.account()) ? room == null ? GENERAL : roomNames.getOrDefault(room, "?") : ""),
				   new View.Cell(s.checkedIn() ? "Checked in" : "Not yet", null, !s.checkedIn())), List.of()));
		}
		blocks.add(View.Block.table("Volunteers on shift", new View.Table(List.of("Volunteer", "Job", "Phone", "Where", "Here"), crew, "No volunteers signed up for this performance."),
			   List.of(View.Action.link("Check volunteers in", "/productions/" + ProductionPages.seg(name) + "/volunteers"))));

		boolean medical = Session.allows(PERM_MEDICAL);
		Set<String> dancers = new java.util.TreeSet<>();
		for ( List<String> list : cast.values() ) dancers.addAll(list);
		List<View.Row> contacts = new ArrayList<>();
		for ( String s : dancers ) {
			String[] info = StudentPages.info(s);
			List<String> family = parents.parentsOf(s).stream().map(id -> parents.name(id) + " · " + parents.getFieldValue(id, EMAIL)).toList();
			List<View.Cell> cells = new ArrayList<>(List.of(View.Cell.of(students.getDisplay(s)), View.Cell.of(String.join("; ", family)), View.Cell.of(StudentPages.blank(info[4]))));
			if ( medical ) cells.add(View.Cell.of(StudentPages.blank(info[5]).isEmpty() ? "None noted" : StudentPages.blank(info[5])));
			contacts.add(new View.Row(cells, List.of()));
		}
		blocks.add(View.Block.table("Emergency contacts", new View.Table(medical ? List.of("Dancer", "Parents", "Phone", "Medical notes") : List.of("Dancer", "Parents", "Phone"), contacts, "No dancers in this performance."), List.of()));
		return blocks;

	}

}
