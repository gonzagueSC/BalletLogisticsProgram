package control;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

import Core.ComposedObjects.RegistryManagerView;
import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Swing.Icons;
import Core.Utilities.AppError;
import Core.Utilities.EntityField;
import Core.Utilities.Theme.ButtonStyle;
import Core.ComposedObjects.Alert;
import Entities.TopLevelEntities.AdminRegistry;
import Core.Utilities.AppWarning;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.CostumesRegistry;
import Entities.TopLevelEntities.PieceTypesRegistry;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;

import static Core.Utilities.DataConstants.*;
import static control.Payload.*;
import static control.ViewConstants.*;

/** List screens over one registry: a row per record, an add button, and row buttons such as Remove. */
public final class ManagerScreens {

	/** Work a row button does on its record. */
	public interface RowAction<R> { void run ( R registry, String id ) throws Exception; }

	public record Row<R>( String text, ButtonStyle style, Icons icon, RowAction<R> action ) { }

	/** Everything a list screen can vary; unset parts are left out of the screen. */
	public static final class Spec<R extends SimpleRegistry> {

		private final String title;
		private final Class<R> registry;
		private BiFunction<R, String, String> label;
		private Payload back;
		private String hint;
		private String addText;
		private Payload add;
		private boolean movable;
		private String cornerText;
		private Payload corner;
		private final List<Row<R>> rows = new ArrayList<>();

		private Spec ( String title, Class<R> registry ) {

			this.title = title;
			this.registry = registry;
			this.label = ( r, id ) -> r.getFieldValue(id, NAME);

		}

		/** The field shown for each record (NAME unless set). */
		public Spec<R> label ( EntityField field ) { this.label = ( r, id ) -> r.getFieldValue(id, field); return this; }

		public Spec<R> label ( BiFunction<R, String, String> label ) { this.label = label; return this; }

		public Spec<R> back ( Payload back ) { this.back = back; return this; }

		public Spec<R> hint ( String hint ) { this.hint = hint; return this; }

		public Spec<R> add ( String text, Payload add ) { this.addText = text; this.add = add; return this; }
		
		/** A button in the header's right corner. */
		public Spec<R> corner ( String text, Payload corner ) { this.cornerText = text; this.corner = corner; return this; }

		/** Up and down buttons that reorder the records. */
		public Spec<R> movable () { this.movable = true; return this; }

		public Spec<R> row ( String text, ButtonStyle style, Icons icon, RowAction<R> action ) {

			rows.add(new Row<>(text, style, icon, action));
			return this;

		}

		public Spec<R> remove ( RowAction<R> action ) { return row("Remove", ButtonStyle.DANGER, Icons.TRASH, action); }

	}

	public static <R extends SimpleRegistry> Spec<R> manager ( String title, Class<R> registry ) {

		return new Spec<>(title, registry);

	}

	public static <R extends SimpleRegistry> RegistryManagerView build ( Spec<R> spec ) {

		R registry = EntityMapper.get(spec.registry);

		RegistryManagerView view = new RegistryManagerView(null, spec.title,
			   () -> registry.getOrderedIDs().toArray(String[]::new));

		view.setDisplayName(id -> spec.label.apply(registry, id));

		if ( spec.back != null ) view.setBackButton(Router.to(spec.back));
		if ( spec.hint != null ) view.setHint(spec.hint);
		if ( spec.add != null ) view.setAddButton(spec.addText, Router.to(spec.add));
		if ( spec.corner != null ) view.setRightButton(spec.cornerText, ButtonStyle.NAVIGATION, Router.to(spec.corner));
		if ( spec.movable )
			view.setMoveActions(id -> AppError.attempt(() -> registry.swapUp(id)),
				   id -> AppError.attempt(() -> registry.swapDown(id)));

		for ( Row<R> row : spec.rows )
			view.addRowAction(row.text(), row.style(), row.icon(), id -> AppError.attempt(() -> row.action().run(registry, id)));

		return view;

	}

	// The list screens. A new one is a spec here plus a line in ViewFactory.

	public static RegistryManagerView levels () {

		return build(manager("All Levels", LevelsRegistry.class)
			   .back(load(ADMIN_VIEW, "Settings"))
			   .hint("Higher in the list means a more advanced level.")
			   .add("Add New Level…", run(FormDialogs::newLevel))
			   .movable()
			   .remove(LevelsRegistry::deleteLevel));

	}

	public static RegistryManagerView studios () {

		return build(manager("All Studios", StudiosRegistry.class)
			   .label(( r, id ) -> {
				   Object rate = r.getFieldValue(id, PRICE);
				   return r.getFieldValue(id, NAME) + (rate == null ? " \u2014 no hourly rate" : String.format(" \u2014 $%.2f an hour", Double.parseDouble(String.valueOf(rate))));
			   })
			   .back(load(ADMIN_VIEW, "Settings"))
			   .add("Add New Studio…", run(FormDialogs::newStudio))
			   .row("Rate\u2026", ButtonStyle.NAVIGATION, null, ( r, id ) -> FormDialogs.studioRate(id))
			   .remove(StudiosRegistry::deleteStudio));

	}

	public static RegistryManagerView teachers () {

		return build(manager("All Teachers", TeachersRegistry.class)
			   .label(TeachersRegistry::getFullName)
			   .back(load(ADMIN_VIEW, "Settings"))
			   .add("Add New Teacher…", run(FormDialogs::newTeacher))
			   .remove(TeachersRegistry::deleteTeacher));

	}

	public static RegistryManagerView admins () {

		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);

		return build(manager("All Admins", AdminRegistry.class)
			   .label(( r, id ) -> r.getFieldValue(id, USERNAME) + " \u2014 " + roleName(roles, r.roleOf(id)) + (r.isActive(id) ? "" : " (inactive)"))
			   .back(load(ADMIN_VIEW, "Settings"))
			   .add("Add New Admin…", show(ADMIN_CREATION_VIEW))
			   .row("Edit…", ButtonStyle.NAVIGATION, null, ( r, id ) -> FormDialogs.editAdmin(id))
			   .remove(( r, id ) -> {
				   if ( id.equals(Session.adminID()) ) throw new AppWarning("You can’t remove your own account.");
				   if ( roles.isTopRole(r.roleOf(id)) && !Session.allows(TOP_ROLE) )
					   throw new AppWarning("Only an admin with the " + roleName(roles, roles.topRoleID()) + " role can remove one who has it.");
				   r.deleteAdmin(id);
			   }));

	}

	/** Every admin role: the top one (all permissions, can't be deleted) first. */
	public static RegistryManagerView adminRoles () {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);

		return build(manager("Admin Roles", AdminRolesRegistry.class)
			   .label(( r, id ) -> r.getFieldValue(id, NAME) + " \u2014 " + (r.isTopRole(id) ? "every permission"
					  : java.util.Arrays.stream(Permissions).filter(p -> r.allows(id, p)).count() + " of " + Permissions.length + " permissions")
					  + (r.countsAsTeacher(id) ? " \u00B7 counts as teacher" : ""))
			   .back(load(ADMIN_VIEW, "Settings"))
			   .hint("Only admins with the top role can change roles.")
			   .add("New Role…", run(FormDialogs::newAdminRole))
			   .row("Edit…", ButtonStyle.NAVIGATION, null, ( r, id ) -> FormDialogs.editAdminRole(id))
			   .remove(( r, id ) -> {
				   long using = admins.getOrderedIDs().stream().filter(a -> id.equals(admins.roleOf(a))).count();
				   if ( using > 0 ) throw new AppWarning(using + (using == 1 ? " admin has" : " admins have") + " this role. Give them another role first.");
				   r.deleteRole(id);
			   }));

	}

	private static String roleName ( AdminRolesRegistry roles, String roleID ) {

		return roleID == null || !roles.getOrderedIDs().contains(roleID) ? "no role" : roles.getFieldValue(roleID, NAME);

	}

	public static RegistryManagerView costumes () {
		
		return build(manager("Costumes", CostumesRegistry.class)
			   .label(CostumesRegistry::label)
			   .back(show(ADMIN_VIEW))
			   .corner("Piece Types\u2026", load(PIECE_TYPES_VIEW))
			   .hint("Every costume piece in storage.")
			   .add("Add Costume\u2026", run(FormDialogs::newCostume))
			   .row("Edit\u2026", ButtonStyle.NAVIGATION, null, ( r, id ) -> FormDialogs.editCostume(id))
			   .remove(( r, id ) -> {
				   java.util.List<String> places = r.whereAssigned(id);
				   if ( places.isEmpty() ) r.deleteCostume(id);
				   else removeAnyway(id + " is still assigned", "Assigned to " + String.join("; ", places)
					   + ". Removing it takes it off them.", () -> r.deleteCostume(id));
			   }));
		
	}
	
	public static RegistryManagerView pieceTypes () {
		
		return build(manager("Piece Types", PieceTypesRegistry.class)
			   .label(( r, id ) -> r.getFieldValue(id, NAME) + " \u2014 " + measurementNames(r, id))
			   .back(load(COSTUMES_VIEW))
			   .hint("Each type lists the measurements its costumes are fitted by.")
			   .add("Add Piece Type\u2026", run(FormDialogs::newPieceType))
			   .remove(( r, id ) -> {
				   String name = r.getFieldValue(id, NAME);
				   long used = EntityMapper.get(CostumesRegistry.class).countOfType(name);
				   if ( used == 0 ) r.deleteType(id);
				   else removeAnyway(used + (used == 1 ? " costume is a " : " costumes are a ") + name,
					   "They keep their measurements, but can no longer be ranked by type.", () -> r.deleteType(id));
			   }));
		
	}
	
	private static String measurementNames ( PieceTypesRegistry types, String id ) {
		
		java.util.List<EntityField> all = java.util.Arrays.asList(MEASUREMENT_FIELDS);
		String names = java.util.Arrays.stream(types.measurementsOf(types.getFieldValue(id, NAME)))
			   .map(f -> MEASUREMENT_LABELS[all.indexOf(f)]).collect(java.util.stream.Collectors.joining(", "));
		return names.isEmpty() ? "no measurements" : names;
		
	}
	
	/** The second warning when what's being removed is still in use; blocks until the admin answers. */
	private static void removeAnyway ( String title, String message, AppError.Action remove ) {
		
		Alert.confirm(Main.frame, title, message, "Remove Anyway", true, () -> AppError.attempt(remove)).show();
		
	}
	
	/** Company ranks, lowest first; separate from class levels. Every rank counts as part of the company. */
	public static RegistryManagerView companyRanks () {

		return build(manager("Company Ranks", Entities.TopLevelEntities.CompanyRanksRegistry.class)
			   .back(load(AUDITIONS_VIEW))
			   .hint("Lowest rank at the top, highest at the bottom. Every rank is part of the company.")
			   .add("Add Rank\u2026", run(FormDialogs::newRank))
			   .movable()
			   .remove(Entities.TopLevelEntities.CompanyRanksRegistry::deleteRank));

	}

}
