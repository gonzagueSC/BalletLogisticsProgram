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
import Entities.TopLevelEntities.AdminRegistry;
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
			   .back(show(SYSTEM_SETTINGS_VIEW))
			   .hint("Higher in the list means a more advanced level.")
			   .add("Add New Level…", run(DialogGenerator::createNewLevelFrame))
			   .movable()
			   .remove(LevelsRegistry::deleteLevel));

	}

	public static RegistryManagerView studios () {

		return build(manager("All Studios", StudiosRegistry.class)
			   .back(show(SYSTEM_SETTINGS_VIEW))
			   .add("Add New Studio…", run(DialogGenerator::createNewStudioFrame))
			   .remove(StudiosRegistry::deleteStudio));

	}

	public static RegistryManagerView teachers () {

		return build(manager("All Teachers", TeachersRegistry.class)
			   .label(TeachersRegistry::getFullName)
			   .back(show(SYSTEM_SETTINGS_VIEW))
			   .add("Add New Teacher…", run(DialogGenerator::createNewTeacherFrame))
			   .remove(TeachersRegistry::deleteTeacher));

	}

	public static RegistryManagerView admins () {

		return build(manager("All Admins", AdminRegistry.class)
			   .label(USERNAME)
			   .back(show(SYSTEM_SETTINGS_VIEW))
			   .add("Add New Admin…", show(ADMIN_CREATION_VIEW))
			   .remove(AdminRegistry::deleteRegister));

	}

}
