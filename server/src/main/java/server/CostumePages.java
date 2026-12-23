package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.PieceTypesRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import Reports.ReportCatalog;
import control.Session;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static Core.Utilities.DataConstants.*;

/**
 * Costume pieces in detail: the inventory with filters, and each piece's page with its description, condition,
 * original ballet, color + material pairs, tags, sets, alterations, check-outs and rentals. Staff with Costumes make
 * changes; anyone signed in can look, as before. Duplicating makes copies under new IDs (suggested in sequence).
 */
final class CostumePages {

	private CostumePages () { }

	static final List<String> CONDITIONS = List.of("New", "Good", "Worn", "Needs repair", "Retired");
	private static final String NEW = "(add a new one below)";

	interface Change { String run ( PostgresStore store, String piece ) throws Exception; }

	static void register ( Web.Site site ) {

		site.get("/costumes", CostumePages::inventory);
		site.get("/costumes/sets", ctx -> sets(ctx));
		site.post("/costumes/sets", ctx -> change(ctx, null, ( store, none ) -> {
			String name = text(ctx, "name", 100);
			if ( name == null ) return "Name the set (up to 100 characters).";
			if ( Sql.one(store, "select count(*) from costume_sets where studio_id = {studio} and lower(name) = lower(?)", name) > 0 ) return "There's already a set called " + name + ".";
			Sql.update(store, "insert into costume_sets (studio_id, name) values ({studio}, ?)", name);
			return null;
		}, "/costumes/sets"));
		site.post("/costumes/sets/{set}/remove", ctx -> change(ctx, null, ( store, none ) -> {
			return Sql.update(store, "delete from costume_sets where studio_id = {studio} and id = ?", setId(ctx)) == 0 ? "" : null;
		}, "/costumes/sets"));
		site.get("/costumes/{id}", CostumePages::piecePage);
		site.post("/costumes/{id}/details", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			String description = blank(ctx.formParam("description")), condition = ctx.formParam("condition");
			Long damage = MasterclassPages.cents(blank(ctx.formParam("damage")));
			String ballet = listChoice(store, "ballet", ctx.formParam("ballet"), ctx.formParam("newBallet"));
			List<String> tags = Arrays.stream(blank(ctx.formParam("tags")).split(",")).map(String::strip).filter(t -> !t.isEmpty()).toList();
			if ( description.length() > 300 || !CONDITIONS.contains(condition) || damage == null || "".equals(ballet) || tags.stream().anyMatch(t -> t.length() > 40) || tags.size() > 20 )
				return "Check the description (up to 300 characters), the condition, the damage fee (like 25 or 25.50), the ballet and the tags (up to 20, 40 characters each).";
			Sql.update(store, "insert into costume_pieces (studio_id, piece, description, ballet, condition, damage_cents) values ({studio}, ?, ?, ?, ?, ?) "
				   + "on conflict (studio_id, piece) do update set description = excluded.description, ballet = excluded.ballet, condition = excluded.condition, damage_cents = excluded.damage_cents",
				   piece, description, ballet, condition, damage == 0 ? null : damage);
			Sql.update(store, "delete from costume_tags where studio_id = {studio} and piece = ?", piece);
			for ( String tag : tags ) Sql.update(store, "insert into costume_tags (studio_id, piece, tag) values ({studio}, ?, ?) on conflict do nothing", piece, tag);
			return null;
		}));
		site.post("/costumes/{id}/colors", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			String color = listChoice(store, "color", ctx.formParam("color"), ctx.formParam("newColor")), material = listChoice(store, "material", ctx.formParam("material"), ctx.formParam("newMaterial"));
			if ( color == null || color.isEmpty() || material == null || material.isEmpty() ) return "Choose or add a color and a material.";
			if ( Sql.update(store, "insert into costume_colors (studio_id, piece, color, material) values ({studio}, ?, ?, ?) on conflict do nothing", piece, color, material) == 0 )
				return "This piece already has " + color + " " + material + ".";
			return null;
		}));
		site.post("/costumes/{id}/colors/remove", ctx -> change(ctx, piece(ctx), ( store, piece ) ->
			   Sql.update(store, "delete from costume_colors where studio_id = {studio} and piece = ? and color = ? and material = ?", piece, blank(ctx.queryParam("color")), blank(ctx.queryParam("material"))) == 0 ? "" : null));
		site.post("/costumes/{id}/sets", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			Long set = sets(store).entrySet().stream().filter(e -> e.getValue().equals(ctx.formParam("set"))).map(Map.Entry::getKey).findFirst().orElse(null);
			if ( set == null ) return "Choose a set.";
			Sql.update(store, "insert into costume_set_pieces (studio_id, set_id, piece) values ({studio}, ?, ?) on conflict do nothing", set, piece);
			return null;
		}));
		site.post("/costumes/{id}/sets/{set}/remove", ctx -> change(ctx, piece(ctx), ( store, piece ) ->
			   Sql.update(store, "delete from costume_set_pieces where studio_id = {studio} and set_id = ? and piece = ?", setId(ctx), piece) == 0 ? "" : null));
		site.get("/costumes/{id}/duplicate", ctx -> {
			String piece = piece(ctx);
			if ( !Web.allowed(ctx, PERM_COSTUMES) || missing(ctx, piece) ) return;
			String count = blank(ctx.queryParam("count"));
			int n = count.matches("\\d{1,2}") ? Math.max(1, Math.min(50, Integer.parseInt(count))) : 1;
			Web.render(ctx, new View("Duplicate " + piece, at(piece)).add(new View.Block(null, "Copies get the same type, measurements, notes, description, colors, tags and sets, "
				   + "in Good condition. One ID per line, suggested in sequence; change any you like.", List.of(), List.of(), List.of(new View.Filter("count", "How many copies", String.valueOf(n), null)), null,
				   new View.Inline(at(piece) + "/duplicate", List.of(new View.Filter("ids", "New IDs", String.join("\n", nextIds(piece, n)), null, "textarea")), "Make the copies"))));
		});
		site.post("/costumes/{id}/duplicate", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			List<String> ids = Arrays.stream(blank(ctx.formParam("ids")).split("\n")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
			if ( ids.isEmpty() || ids.size() > 50 || ids.stream().anyMatch(i -> !i.matches("[A-Za-z0-9 ._-]{1,30}") || costumes().idTaken(i)) )
				return "Enter 1 to 50 new IDs, one per line (letters, numbers, dots, dashes; not already used).";
			Map<Core.Utilities.EntityField, String> fields = new LinkedHashMap<>(costumes().getMapForID(piece));
			for ( String id : ids ) {
				costumes().createCostume(id, fields);
				Sql.update(store, "insert into costume_pieces (studio_id, piece, description, ballet, condition, damage_cents) select studio_id, ?, description, ballet, 'Good', damage_cents "
					   + "from costume_pieces where studio_id = {studio} and piece = ?", id, piece);
				Sql.update(store, "insert into costume_colors (studio_id, piece, color, material) select studio_id, ?, color, material from costume_colors where studio_id = {studio} and piece = ?", id, piece);
				Sql.update(store, "insert into costume_tags (studio_id, piece, tag) select studio_id, ?, tag from costume_tags where studio_id = {studio} and piece = ?", id, piece);
				Sql.update(store, "insert into costume_set_pieces (studio_id, set_id, piece) select studio_id, set_id, ? from costume_set_pieces where studio_id = {studio} and piece = ?", id, piece);
			}
			ServerMain.LOG.info("Costume duplicated: studio=" + ServerMain.studioKey(ctx) + " piece=" + piece + " copies=" + ids.size() + " admin=" + Session.adminName());
			return null;
		}));
		site.post("/costumes/{id}/alterations", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			String what = text(ctx, "what", 300), by = text(ctx, "by", 100), label = blank(ctx.formParam("measurement")), value = blank(ctx.formParam("value"));
			LocalDate finished = StudentPages.date(ctx.formParam("finished"), null);
			int field = Arrays.asList(MEASUREMENT_LABELS).indexOf(label);
			Double number = number(value);
			if ( what == null || by == null || !label.isEmpty() && (field < 0 || number == null) || label.isEmpty() && !value.isEmpty() )
				return "Say what was done and who did it; for a changed measurement, choose it and give its new number.";
			String changes = "";
			if ( field >= 0 ) {
				Object old = costumes().getFieldValue(piece, MEASUREMENT_FIELDS[field]);
				changes = label + ": " + (old == null ? "—" : measure(old)) + " → " + measure(number);
				costumes().updateCostume(piece, Map.of(MEASUREMENT_FIELDS[field], value));
			}
			Sql.update(store, "insert into costume_alterations (studio_id, piece, what, changes, done_by, finished) values ({studio}, ?, ?, ?, ?, ?)", piece, what, changes, by, finished);
			return null;
		}));
		site.post("/costumes/{id}/alterations/{row}/finished", ctx -> change(ctx, piece(ctx), ( store, piece ) ->
			   Sql.update(store, "update costume_alterations set finished = ? where studio_id = {studio} and piece = ? and id = ? and finished is null", Core.Utilities.Chronos.today(), piece, rowId(ctx)) == 0 ? "" : null));
		site.post("/costumes/{id}/checkouts", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			String student = ReportCatalog.idOf(blank(ctx.formParam("dancer"))), name = text(ctx, "name", 100);
			LocalDate today = Core.Utilities.Chronos.today(), due = StudentPages.date(ctx.formParam("due"), null);
			boolean dancer = !student.isEmpty() && students().getOrderedIDs().contains(student);
			if ( !dancer && name == null || !student.isEmpty() && !dancer || due == null || due.isBefore(today) ) return "Choose a dancer or type who takes it, and a due date from today on.";
			if ( "Retired".equals(condition(store, piece)) ) return piece + " is retired.";
			String busy = busy(store, piece, today, due);
			if ( busy != null ) return piece + " is " + busy + ".";
			Sql.update(store, "insert into costume_checkouts (studio_id, piece, student_id, taken_by, out_on, due_on, created_by) values ({studio}, ?, ?, ?, ?, ?, ?)",
				   piece, dancer ? student : null, dancer ? students().getDisplay(student) : name, today, due, SignedIn.adminID());
			return null;
		}));
		site.post("/costumes/{id}/checkouts/{row}/return", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			String condition = ctx.formParam("condition");
			Long damage = MasterclassPages.cents(blank(ctx.formParam("damage")));
			List<Object[]> open = Sql.rows(store, "select student_id from costume_checkouts where studio_id = {studio} and piece = ? and id = ? and returned_on is null", piece, rowId(ctx));
			if ( open.isEmpty() ) return "";
			String student = (String) open.getFirst()[0];
			if ( !CONDITIONS.contains(condition) || damage == null ) return "Choose its condition, and any damage fee like 25 or 25.50.";
			if ( damage > 0 && student == null ) return "A damage fee goes on a dancer's family account; this check-out isn't a dancer's.";
			String entry = damage == 0 ? null : EntityMapper.get(TuitionEntriesRegistry.class).adjust(student, false, BigDecimal.valueOf(damage, 2).toPlainString(), "Costume damage: " + piece, "costumes");
			Sql.update(store, "update costume_checkouts set returned_on = ?, return_condition = ?, damage_cents = ?, damage_entry = ? where studio_id = {studio} and id = ?",
				   Core.Utilities.Chronos.today(), condition, damage == 0 ? null : damage, entry, rowId(ctx));
			setCondition(store, piece, condition);
			return null;
		}));
		site.post("/costumes/{id}/rentals", ctx -> change(ctx, piece(ctx), ( store, piece ) -> {
			String direction = "Rented out to".equals(ctx.formParam("direction")) ? "out" : "Rented in from".equals(ctx.formParam("direction")) ? "in" : null, party = text(ctx, "party", 100);
			LocalDate starts = StudentPages.date(ctx.formParam("starts"), null), due = StudentPages.date(ctx.formParam("due"), null);
			Long cost = MasterclassPages.cents(blank(ctx.formParam("cost")));
			if ( direction == null || party == null || starts == null || due == null || due.isBefore(starts) || cost == null ) return "Choose in or out, who, the dates (due on or after the start) and the cost.";
			String busy = "out".equals(direction) ? busy(store, piece, starts, due) : null;
			if ( busy != null ) return piece + " is " + busy + ".";
			Sql.update(store, "insert into costume_rentals (studio_id, piece, direction, party, cents, starts, due) values ({studio}, ?, ?, ?, ?, ?, ?)", piece, direction, party, cost, starts, due);
			return null;
		}));
		site.post("/costumes/{id}/rentals/{row}/returned", ctx -> change(ctx, piece(ctx), ( store, piece ) ->
			   Sql.update(store, "update costume_rentals set returned = ? where studio_id = {studio} and piece = ? and id = ? and returned is null", Core.Utilities.Chronos.today(), piece, rowId(ctx)) == 0 ? "" : null));

	}

	// ---- pages ----

	private static void inventory ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		Map<String, String> f = new LinkedHashMap<>();
		for ( String key : List.of("find", "type", "color", "material", "tag", "ballet", "condition", "set") ) f.put(key, blank(ctx.queryParam(key)));
		Map<String, Details> details = details(store);
		Map<Long, String> sets = store == null ? Map.of() : sets(store);
		List<View.Row> rows = new ArrayList<>();
		for ( String id : costumes().getOrderedIDs() ) {
			Details d = details.getOrDefault(id, Details.NONE);
			String name = String.valueOf((Object) costumes().getFieldValue(id, NAME)), type = String.valueOf((Object) costumes().getFieldValue(id, TYPE));
			if ( !f.get("find").isEmpty() && !(id + " " + name).toLowerCase().contains(f.get("find").toLowerCase()) || !f.get("type").isEmpty() && !f.get("type").equals(type)
				   || !f.get("color").isEmpty() && d.pairs().stream().noneMatch(p -> p[0].equals(f.get("color"))) || !f.get("material").isEmpty() && d.pairs().stream().noneMatch(p -> p[1].equals(f.get("material")))
				   || !f.get("tag").isEmpty() && d.tags().stream().noneMatch(f.get("tag")::equalsIgnoreCase) || !f.get("ballet").isEmpty() && !f.get("ballet").equals(d.ballet())
				   || !f.get("condition").isEmpty() && !f.get("condition").equals(d.condition()) || !f.get("set").isEmpty() && d.sets().stream().map(sets::get).noneMatch(f.get("set")::equals) ) continue;
			rows.add(new View.Row(List.of(View.Cell.link(id, at(id)), View.Cell.of(name), View.Cell.of(type), View.Cell.of(d.condition()),
				   View.Cell.of(d.pairs().stream().map(p -> p[0] + " " + p[1]).collect(Collectors.joining(", "))), View.Cell.of(String.join(", ", d.tags()))), List.of()));
		}
		List<View.Filter> filters = List.of(new View.Filter("find", "ID or name", f.get("find"), null), new View.Filter("type", "Type", f.get("type"), any(EntityMapper.get(PieceTypesRegistry.class).getTypeNames())),
			   new View.Filter("color", "Color", f.get("color"), any(list(store, "color"))), new View.Filter("material", "Material", f.get("material"), any(list(store, "material"))),
			   new View.Filter("tag", "Tag", f.get("tag"), any(details.values().stream().flatMap(d -> d.tags().stream()).distinct().sorted().toList())),
			   new View.Filter("ballet", "Original ballet", f.get("ballet"), any(list(store, "ballet"))), new View.Filter("condition", "Condition", f.get("condition"), any(CONDITIONS)),
			   new View.Filter("set", "Set", f.get("set"), any(sets.values().stream().sorted().toList())));
		List<View.Action> actions = new ArrayList<>();
		if ( Session.allows(PERM_COSTUMES) ) {
			actions.add(View.Action.link("Add a costume", "/costumes/add").asMain());
			actions.add(View.Action.link("Add a piece type", "/costumes/new-type"));
		}
		actions.add(View.Action.link("Sets", "/costumes/sets"));
		View view = new View("Costumes", null).add(View.Block.filtered(rows.size() + (rows.size() == 1 ? " piece" : " pieces"), filters, new View.Table(List.of("ID", "Name", "Type", "Condition", "Colors", "Tags"), rows, "No pieces match."), actions));
		List<View.Action> shows = Arrays.stream(EntityMapper.get(Entities.TopLevelEntities.ProductionsRegistryEntity.class).getProductionList(true, false))
			   .map(row -> row.substring(0, row.length() - 11)).map(name -> View.Action.link(name, ProductionCostumes.base(name))).toList();
		if ( !shows.isEmpty() ) view.add(View.Block.note("Who wears what", "Each coming production's costumes: assigning pieces or sets, best fits and measurements.", shows));
		if ( Session.allows(PERM_COSTUMES) ) view.add(ProductionEdits.manage().getLast());
		Web.render(ctx, view);

	}

	private static void piecePage ( Context ctx ) throws Exception {

		String piece = piece(ctx);
		if ( missing(ctx, piece) ) return;
		PostgresStore store = Uploads.store();
		boolean edit = Session.allows(PERM_COSTUMES) && store != null;
		Details d = details(store).getOrDefault(piece, Details.NONE);
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("Name", String.valueOf((Object) costumes().getFieldValue(piece, NAME)));
		fields.put("Type", String.valueOf((Object) costumes().getFieldValue(piece, TYPE)));
		for ( int i = 0; i < MEASUREMENT_FIELDS.length; i++ ) {
			Object v = costumes().getFieldValue(piece, MEASUREMENT_FIELDS[i]);
			if ( v != null && !String.valueOf(v).isBlank() ) fields.put(MEASUREMENT_LABELS[i], measure(v));
		}
		Object notes = costumes().getFieldValue(piece, NOTES);
		if ( notes != null && !String.valueOf(notes).isBlank() ) fields.put("Notes", String.valueOf(notes));
		fields.put("Condition", d.condition());
		if ( !d.description().isEmpty() ) fields.put("Description", d.description());
		if ( d.ballet() != null ) fields.put("Original ballet", d.ballet());
		if ( d.damage() != null ) fields.put("Suggested damage fee", Ledger.money(d.damage()));
		List<String> places = costumes().whereAssigned(piece);
		fields.put("Assigned", places.isEmpty() ? "Nowhere" : String.join("; ", places));
		String busy = store == null ? null : busy(store, piece, Core.Utilities.Chronos.today(), Core.Utilities.Chronos.today());
		if ( busy != null ) fields.put("Now", busy);
		String enc = SettingsEdits.enc(piece);
		View view = new View(piece, "/costumes").add(View.Block.facts(null, fields.entrySet().stream().map(e -> new View.Fact(e.getKey(), e.getValue())).toList(),
			   edit ? List.of(View.Action.link("Edit", "/costumes/" + enc + "/edit"), View.Action.link("Duplicate", at(piece) + "/duplicate"),
				   View.Action.danger("Remove", "/costumes/" + enc + "/remove", "Remove " + piece + "? It's refused while it's assigned to a dancer.")) : List.of()));
		if ( store == null ) {
			Web.render(ctx, view);
			return;
		}
		if ( edit ) {
			List<String> ballets = new ArrayList<>(List.of(""));
			ballets.addAll(list(store, "ballet"));
			view.add(View.Block.form("Details", null, new View.Inline(at(piece) + "/details", List.of(new View.Filter("description", "Description", d.description(), null, "textarea"),
				   new View.Filter("condition", "Condition", d.condition(), CONDITIONS), new View.Filter("ballet", "Original ballet", d.ballet() == null ? "" : d.ballet(), ballets),
				   new View.Filter("newBallet", "Or add a ballet", "", null), new View.Filter("damage", "Suggested damage fee (optional)", d.damage() == null ? "" : BigDecimal.valueOf(d.damage(), 2).toPlainString(), null),
				   new View.Filter("tags", "Tags, separated by commas" + suggestions(store), String.join(", ", d.tags()), null)), "Save")));
		}
		List<View.Row> pairs = d.pairs().stream().map(p -> new View.Row(List.of(View.Cell.of(p[0]), View.Cell.of(p[1])), edit ? List.of(View.Action.danger("Remove",
			   at(piece) + "/colors/remove?color=" + SettingsEdits.enc(p[0]) + "&material=" + SettingsEdits.enc(p[1]), "Remove " + p[0] + " " + p[1] + "?")) : List.<View.Action>of())).toList();
		view.add(View.Block.table("Colors and materials", new View.Table(List.of("Color", "Material"), pairs, "None yet."), List.of()));
		if ( edit ) view.add(View.Block.form("Add a color and material", "Each pair once per piece; the description says where it goes.", new View.Inline(at(piece) + "/colors",
			   List.of(new View.Filter("color", "Color", "", withNew(list(store, "color"))), new View.Filter("newColor", "Or add a color", "", null),
				   new View.Filter("material", "Material", "", withNew(list(store, "material"))), new View.Filter("newMaterial", "Or add a material", "", null)), "Add")));

		Map<Long, String> sets = sets(store);
		List<View.Row> setRows = d.sets().stream().map(s -> new View.Row(List.of(View.Cell.of(sets.get(s))), edit ? List.of(View.Action.danger("Take out", at(piece) + "/sets/" + s + "/remove",
			   "Take " + piece + " out of " + sets.get(s) + "?")) : List.<View.Action>of())).toList();
		List<String> joinable = sets.entrySet().stream().filter(e -> !d.sets().contains(e.getKey())).map(Map.Entry::getValue).sorted().toList();
		view.add(new View.Block("Sets", "A costume is a set of pieces; a piece can be in several.", List.of(), List.of(), List.of(), new View.Table(List.of("Set"), setRows, "In no set."),
			   edit && !joinable.isEmpty() ? new View.Inline(at(piece) + "/sets", List.of(new View.Filter("set", "Add to set", "", joinable)), "Add") : null));

		List<View.Row> alterations = new ArrayList<>();
		for ( Object[] a : Sql.rows(store, "select id, what, changes, done_by, finished, created from costume_alterations where studio_id = {studio} and piece = ? order by created desc", piece) )
			alterations.add(new View.Row(List.of(View.Cell.of((String) a[1]), View.Cell.of((String) a[2]), View.Cell.of((String) a[3]), View.Cell.of(a[4] == null ? "Not yet" : day(a[4]))),
				   edit && a[4] == null ? List.of(View.Action.post("Finished today", at(piece) + "/alterations/" + a[0] + "/finished")) : List.of()));
		view.add(View.Block.table("Alterations", new View.Table(List.of("What was done", "Measurement", "By", "Finished"), alterations, "None yet."), List.of()));
		if ( edit ) {
			List<String> labels = new ArrayList<>(List.of(""));
			labels.addAll(List.of(MEASUREMENT_LABELS));
			view.add(View.Block.form("Add an alteration", "A changed measurement updates the piece; the old number stays in this line.", new View.Inline(at(piece) + "/alterations",
				   List.of(new View.Filter("what", "What was done", "", null), new View.Filter("measurement", "Measurement changed (optional)", "", labels), new View.Filter("value", "New number", "", null),
					   new View.Filter("by", "Done by", Session.adminName(), null), new View.Filter("finished", "Finished on (blank: not yet)", "", null, "date")), "Add")));
		}

		List<View.Row> checkouts = new ArrayList<>();
		for ( Object[] c : Sql.rows(store, "select id, taken_by, out_on, due_on, returned_on, return_condition, damage_cents from costume_checkouts where studio_id = {studio} and piece = ? order by out_on desc, id desc", piece) )
			checkouts.add(new View.Row(List.of(View.Cell.of((String) c[1]), View.Cell.of(day(c[2])), View.Cell.of(day(c[3])),
				   View.Cell.of(c[4] == null ? "Out" : day(c[4]) + " · " + c[5] + (c[6] == null ? "" : " · damage " + Ledger.money(((Number) c[6]).longValue())))), List.of()));
		view.add(View.Block.table("Check-outs", new View.Table(List.of("Who", "Out", "Due", "Back"), checkouts, "Never checked out."), List.of()));
		Object[] open = Sql.rows(store, "select id from costume_checkouts where studio_id = {studio} and piece = ? and returned_on is null", piece).stream().findFirst().orElse(null);
		if ( edit && open != null )
			view.add(View.Block.form("Check it back in", d.damage() == null ? null : "Suggested damage fee: " + Ledger.money(d.damage()) + ".", new View.Inline(at(piece) + "/checkouts/" + open[0] + "/return",
				   List.of(new View.Filter("condition", "Condition now", d.condition(), CONDITIONS), new View.Filter("damage", "Damage fee for the family (optional)", "", null)), "Checked in")));
		else if ( edit ) {
			List<String> dancers = new ArrayList<>(List.of(""));
			students().getOrderedIDs().forEach(id -> dancers.add(students().getDisplay(id) + " · " + id));
			view.add(View.Block.form("Check it out", "To a dancer, or to anyone else by name (a weekend at home, a photo shoot).", new View.Inline(at(piece) + "/checkouts",
				   List.of(new View.Filter("dancer", "Dancer", "", dancers), new View.Filter("name", "Or who takes it", "", null), new View.Filter("due", "Due back", "", null, "date")), "Check out")));
		}

		List<View.Row> rentals = new ArrayList<>();
		for ( Object[] r : Sql.rows(store, "select id, direction, party, cents, starts, due, returned from costume_rentals where studio_id = {studio} and piece = ? order by starts desc", piece) )
			rentals.add(new View.Row(List.of(View.Cell.of(("in".equals(r[1]) ? "From " : "To ") + r[2]), View.Cell.of(Ledger.money(((Number) r[3]).longValue())),
				   View.Cell.of(day(r[4]) + " to " + day(r[5])), View.Cell.of(r[6] == null ? "Not yet" : day(r[6]))),
				   edit && r[6] == null ? List.of(View.Action.post("Returned today", at(piece) + "/rentals/" + r[0] + "/returned")) : List.of()));
		view.add(View.Block.table("Rentals", new View.Table(List.of("Rented", "Cost", "Dates", "Returned"), rentals, "Never rented."), List.of()));
		if ( edit ) view.add(View.Block.form("Add a rental", "Rented out: it can't be checked out or rented again for those dates.", new View.Inline(at(piece) + "/rentals",
			   List.of(new View.Filter("direction", "Rental", "Rented in from", List.of("Rented in from", "Rented out to")), new View.Filter("party", "Who", "", null),
				   new View.Filter("cost", "Cost", "", null), new View.Filter("starts", "From", "", null, "date"), new View.Filter("due", "Due back", "", null, "date")), "Add")));
		Web.render(ctx, view);

	}

	private static void sets ( Context ctx ) throws Exception {

		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		boolean edit = Session.allows(PERM_COSTUMES);
		Map<String, List<String>> pieces = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select s.name, p.piece from costume_sets s left join costume_set_pieces p on p.set_id = s.id where s.studio_id = {studio} order by s.name, p.piece") )
			pieces.computeIfAbsent((String) r[0], k -> new ArrayList<>()).add((String) r[1]);
		List<View.Row> rows = new ArrayList<>();
		for ( var s : sets(store).entrySet() ) {
			List<String> in = pieces.getOrDefault(s.getValue(), List.of()).stream().filter(java.util.Objects::nonNull).toList();
			rows.add(new View.Row(List.of(View.Cell.link(s.getValue(), "/costumes?set=" + SettingsEdits.enc(s.getValue())), View.Cell.of(String.join(", ", in))),
				   edit ? List.of(View.Action.danger("Remove", "/costumes/sets/" + s.getKey() + "/remove", "Remove the set " + s.getValue() + "? Its pieces stay.")) : List.of()));
		}
		View view = new View("Costume Sets", "/costumes").add(View.Block.table(null, new View.Table(List.of("Set", "Pieces"), rows, "No sets yet."), List.of()));
		if ( edit ) view.add(View.Block.form("New set", "Add pieces to a set from each piece's page.", new View.Inline("/costumes/sets", List.of(new View.Filter("name", "Name", "", null)), "Add")));
		Web.render(ctx, view);

	}

	// ---- data ----

	record Details( String description, String ballet, String condition, Long damage, List<String[]> pairs, List<String> tags, List<Long> sets ) {

		static final Details NONE = new Details("", null, "Good", null, List.of(), List.of(), List.of());

	}

	/** Every piece's details, by piece ID (pieces with none have Details.NONE). */
	static Map<String, Details> details ( PostgresStore store ) throws Exception {

		Map<String, Details> found = new LinkedHashMap<>();
		if ( store == null ) return found;
		java.util.function.Function<String, Details> of = p -> found.computeIfAbsent(p, k -> new Details("", null, "Good", null, new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
		for ( Object[] r : Sql.rows(store, "select piece, description, ballet, condition, damage_cents from costume_pieces where studio_id = {studio}") )
			found.put((String) r[0], new Details((String) r[1], (String) r[2], (String) r[3], r[4] == null ? null : ((Number) r[4]).longValue(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
		for ( Object[] r : Sql.rows(store, "select piece, color, material from costume_colors where studio_id = {studio} order by color, material") )
			of.apply((String) r[0]).pairs().add(new String[]{ (String) r[1], (String) r[2] });
		for ( Object[] r : Sql.rows(store, "select piece, tag from costume_tags where studio_id = {studio} order by lower(tag)") ) of.apply((String) r[0]).tags().add((String) r[1]);
		for ( Object[] r : Sql.rows(store, "select piece, set_id from costume_set_pieces where studio_id = {studio}") ) of.apply((String) r[0]).sets().add(((Number) r[1]).longValue());
		return found;

	}

	static String condition ( PostgresStore store, String piece ) throws Exception {

		List<Object[]> r = Sql.rows(store, "select condition from costume_pieces where studio_id = {studio} and piece = ?", piece);
		return r.isEmpty() ? "Good" : (String) r.getFirst()[0];

	}

	private static void setCondition ( PostgresStore store, String piece, String condition ) throws Exception {

		Sql.update(store, "insert into costume_pieces (studio_id, piece, condition) values ({studio}, ?, ?) on conflict (studio_id, piece) do update set condition = excluded.condition", piece, condition);

	}

	/** Why the piece can't be used between these days (checked out, rented out, or a rented-in piece gone back), or null. */
	static String busy ( PostgresStore store, String piece, LocalDate from, LocalDate to ) throws Exception {

		for ( Object[] c : Sql.rows(store, "select taken_by, due_on from costume_checkouts where studio_id = {studio} and piece = ? and returned_on is null and out_on <= ?", piece, to) )
			return "checked out to " + c[0] + " (due " + day(c[1]) + ")";
		for ( Object[] r : Sql.rows(store, "select party, starts, due from costume_rentals where studio_id = {studio} and piece = ? and direction = 'out' and returned is null and starts <= ? and due >= ?",
			   piece, to, from) )
			return "rented out to " + r[0] + " (" + day(r[1]) + " to " + day(r[2]) + ")";
		for ( Object[] r : Sql.rows(store, "select party from costume_rentals where studio_id = {studio} and piece = ? and direction = 'in' and returned is not null and returned <= ?", piece, to) )
			return "back with " + r[0] + ", who rented it to the studio";
		return null;

	}

	/** Forgets a removed piece's details and history. */
	static void forget ( PostgresStore store, String piece ) throws Exception {

		for ( String table : List.of("costume_pieces", "costume_colors", "costume_tags", "costume_set_pieces", "costume_alterations", "costume_checkouts", "costume_rentals") )
			Sql.update(store, "delete from " + table + " where studio_id = {studio} and piece = ?", piece);

	}

	static Map<Long, String> sets ( PostgresStore store ) throws Exception {

		Map<Long, String> found = new LinkedHashMap<>();
		for ( Object[] r : Sql.rows(store, "select id, name from costume_sets where studio_id = {studio} order by lower(name)") ) found.put(((Number) r[0]).longValue(), (String) r[1]);
		return found;

	}

	/** The pieces of the set named, or null when there's no such set. */
	static List<String> setPieces ( PostgresStore store, String name ) throws Exception {

		Long id = sets(store).entrySet().stream().filter(e -> e.getValue().equals(name)).map(Map.Entry::getKey).findFirst().orElse(null);
		if ( id == null ) return null;
		return Sql.rows(store, "select piece from costume_set_pieces where studio_id = {studio} and set_id = ? order by piece", id).stream().map(r -> (String) r[0])
			   .filter(costumes().getOrderedIDs()::contains).toList();

	}

	static List<String> list ( PostgresStore store, String kind ) throws Exception {

		if ( store == null ) return List.of();
		return Sql.rows(store, "select name from costume_lists where studio_id = {studio} and kind = ? order by lower(name)", kind).stream().map(r -> (String) r[0]).toList();

	}

	/** The chosen list entry, or the typed new one (added to the list); null when neither, "" when invalid. */
	private static String listChoice ( PostgresStore store, String kind, String chosen, String typed ) throws Exception {

		String add = blank(typed);
		if ( !add.isEmpty() ) {
			if ( add.length() > 60 ) return "";
			String same = list(store, kind).stream().filter(add::equalsIgnoreCase).findFirst().orElse(null);
			if ( same != null ) return same;
			Sql.update(store, "insert into costume_lists (studio_id, kind, name) values ({studio}, ?, ?)", kind, add);
			return add;
		}
		if ( chosen == null || chosen.isEmpty() || NEW.equals(chosen) ) return null;
		return list(store, kind).contains(chosen) ? chosen : "";

	}

	/** IDs for copies in sequence after the piece's own number (T-12: T-13, T-14...), skipping ones in use. */
	static List<String> nextIds ( String piece, int count ) {

		java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*?)(\\d+)$").matcher(piece);
		String prefix = m.matches() ? m.group(1) : piece + "-";
		int n = m.matches() ? Integer.parseInt(m.group(2)) : 1, width = m.matches() ? m.group(2).length() : 1;
		List<String> ids = new ArrayList<>();
		while ( ids.size() < count && n < 1_000_000 ) {
			String id = prefix + String.format("%0" + width + "d", ++n);
			if ( !costumes().idTaken(id) ) ids.add(id);
		}
		return ids;

	}

	// ---- helpers ----

	/** A change on a piece (or the sets): null is done (back to its page), "" not found, else what's wrong. */
	private static void change ( Context ctx, String piece, Change change ) throws Exception {

		change(ctx, piece, change, piece == null ? "/costumes" : at(piece));

	}

	private static void change ( Context ctx, String piece, Change change, String back ) throws Exception {

		if ( !Web.allowed(ctx, PERM_COSTUMES) ) return;
		PostgresStore store = Uploads.store();
		boolean pieceRoute = ctx.pathParamMap().containsKey("id");
		String problem = store == null || pieceRoute && piece == null ? "" : change.run(store, piece);
		if ( problem == null ) ctx.redirect(back);
		else if ( problem.isEmpty() ) Web.notFound(ctx);
		else {
			ctx.status(HttpStatus.BAD_REQUEST);
			Web.render(ctx, new View("Not saved", back).add(View.Block.note(null, problem, List.of(View.Action.link("Back", back)))));
		}

	}

	/** {id} when it's one of the studio's pieces, else null. */
	private static String piece ( Context ctx ) {

		String id = ctx.pathParam("id");
		return costumes().getOrderedIDs().contains(id) ? id : null;

	}

	private static boolean missing ( Context ctx, String piece ) {

		if ( piece != null ) return false;
		Web.notFound(ctx);
		return true;

	}

	private static long setId ( Context ctx ) { return ctx.pathParam("set").matches("\\d{1,18}") ? Long.parseLong(ctx.pathParam("set")) : -1; }

	private static long rowId ( Context ctx ) { return ctx.pathParam("row").matches("\\d{1,18}") ? Long.parseLong(ctx.pathParam("row")) : -1; }

	static String at ( String piece ) { return "/costumes/" + SettingsEdits.enc(piece); }

	private static String text ( Context ctx, String field, int max ) {

		String v = blank(ctx.formParam(field));
		return v.isEmpty() || v.length() > max ? null : v;

	}

	private static Double number ( String v ) {

		try {
			double d = Double.parseDouble(v);
			return d >= 0 && d <= 500 ? d : null;
		} catch ( RuntimeException e ) {
			return null;
		}

	}

	private static String suggestions ( PostgresStore store ) throws Exception {

		List<String> used = Sql.rows(store, "select distinct tag from costume_tags where studio_id = {studio} order by tag limit 12").stream().map(r -> (String) r[0]).toList();
		return used.isEmpty() ? "" : " (used: " + String.join(", ", used) + ")";

	}

	private static List<String> any ( List<String> values ) {

		List<String> all = new ArrayList<>(List.of(""));
		all.addAll(values);
		return all;

	}

	private static List<String> withNew ( List<String> values ) {

		List<String> all = new ArrayList<>(List.of(NEW));
		all.addAll(values);
		return all;

	}

	/** 24.0 as "24", 24.5 as it is. */
	static String measure ( Object v ) {

		return v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue()) ? String.valueOf(n.longValue()) : String.valueOf(v);

	}

	private static String day ( Object date ) { return ((java.sql.Date) date).toLocalDate().format(StudentPages.DAY); }

	private static String blank ( String value ) { return value == null ? "" : value.strip(); }

	static CostumesRegistry costumes () { return EntityMapper.get(CostumesRegistry.class); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

}
