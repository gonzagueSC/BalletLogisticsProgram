package control;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import Core.ComposedObjects.FormDialog;
import Core.ComposedObjects.Prompt;
import Core.Databases.EntityMapper;
import Core.Swing.Dialog;
import Core.Swing.TextField;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.LevelsRegistry;
import Entities.TopLevelEntities.ProductionsRegistryEntity;
import Entities.TopLevelEntities.SchedulesRegistry;
import Entities.TopLevelEntities.StudiosRegistry;
import Entities.TopLevelEntities.TeachersRegistry;

import static control.Payload.*;
import static control.ViewConstants.*;

/** "New X" dialogs: text fields, a duplicate check, a save, and where to go after saving. */
public final class FormDialogs {

	private static final String DATE_HINT = "MM/dd/yyyy";

	/** The save itself; values are keyed by field label. An AppWarning's message is shown to the user. */
	public interface Save { void run ( Map<String, String> values ) throws Exception; }

	private record Field( String label, String placeholder, boolean required ) { }

	/** Says whether a value is already taken. */
	public interface Check { boolean test ( String value ) throws Exception; }
	
	private record Unique( String label, Check exists, String message ) { }

	/** Everything a form dialog can vary; unset parts are left out. */
	public static final class Spec {

		private final String title;
		private final List<Field> fields = new ArrayList<>();
		private final List<Unique> uniques = new ArrayList<>();
		private Save save;
		private String failLabel, failMessage;
		private Payload then;

		private Spec ( String title ) { this.title = title; }

		/** A required field; left blank it shows "Enter a <label>." */
		public Spec field ( String label ) { return field(label, null); }

		public Spec field ( String label, String placeholder ) { fields.add(new Field(label, placeholder, true)); return this; }

		public Spec optional ( String label, String placeholder ) { fields.add(new Field(label, placeholder, false)); return this; }

		/** Refuses the save when exists says the value is taken. */
		public Spec unique ( String label, Check exists, String message ) {

			uniques.add(new Unique(label, exists, message));
			return this;

		}

		public Spec save ( Save save ) { this.save = save; return this; }

		/** What a failed save shows: under a field, or as a popup when label is null. Otherwise a generic popup. */
		public Spec onFail ( String label, String message ) { this.failLabel = label; this.failMessage = message; return this; }

		public Spec then ( Payload then ) { this.then = then; return this; }

	}

	public static Spec form ( String title ) {

		return new Spec(title);

	}

	public static FormDialog build ( Spec spec ) {

		int height = spec.fields.size() > 2 ? Dialog.DEFAULT_HEIGHT : FormDialog.SMALL_HEIGHT;
		FormDialog dialog = new FormDialog(Main.frame, spec.title, spec.fields.size(), 1, Dialog.DEFAULT_WIDTH, height);

		Map<String, EntityField> inputs = new LinkedHashMap<>();

		try {

			for ( Field field : spec.fields ) {

				EntityField input = new EntityField(field.label(), String.class);
				inputs.put(field.label(), input);
				dialog.getForm().addField(input);

				if ( field.placeholder() != null )
					((TextField) dialog.getForm().getInput(input)).setPlaceholder(field.placeholder());

			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		dialog.onSave(entered -> save(spec, dialog, inputs, entered));
		dialog.show();

		return dialog;

	}

	private static boolean save ( Spec spec, FormDialog dialog, Map<String, EntityField> inputs, Map<EntityField, String> entered ) {

		Map<String, String> values = new HashMap<>();
		inputs.forEach(( label, input ) -> values.put(label, entered.get(input)));

		for ( Field field : spec.fields ) {

			if ( field.required() && values.get(field.label()).isBlank() ) {

				dialog.getForm().showError(inputs.get(field.label()), "Enter a " + field.label().toLowerCase() + ".");
				return false;

			}

		}

		try {

			for ( Unique unique : spec.uniques ) {

				if ( unique.exists().test(values.get(unique.label())) ) {

					dialog.getForm().showError(inputs.get(unique.label()), unique.message());
					return false;

				}

			}

			spec.save.run(values);

		} catch ( Exception e ) {

			if ( spec.failMessage != null && spec.failLabel != null )
				dialog.getForm().showError(inputs.get(spec.failLabel), spec.failMessage);
			else if ( spec.failMessage != null ) Prompt.error(dialog.getForm(), spec.failMessage);
			else if ( e instanceof AppWarning ) Prompt.error(dialog.getForm(), e.getMessage());
			else {

				AppError.log(e);
				Prompt.error(dialog.getForm(), "Something went wrong while saving. Try again.");

			}

			return false;

		}

		if ( spec.then != null ) Main.Router.go(spec.then);

		return true;

	}

	private static double number ( String value, String message ) throws AppWarning {

		try {

			return Double.parseDouble(value);

		} catch ( NumberFormatException e ) {

			throw new AppWarning(message);

		}

	}

	/** A duplicate check that counts a failed lookup as taken, so nothing is saved over it. */
	private static boolean taken ( java.util.concurrent.Callable<Boolean> check ) {
		
		try {
			
			return check.call();
			
		} catch ( Exception e ) {
			
			return true;
			
		}
		
	}
	
	private static ProductionEntity production ( String name ) throws Exception {

		return EntityMapper.get(ProductionsRegistryEntity.class).getProduction(name);

	}

	// The dialogs. A new one is a spec here.

	public static void newLevel () {

		LevelsRegistry levels = EntityMapper.get(LevelsRegistry.class);
		String numbers = "Enter the hours and classes per week as numbers.";

		build(form("New Level")
			   .field("Level Name")
			   .field("Recommended Hours to be Promoted")
			   .field("Required Classes Per Week")
			   .unique("Level Name", levels::checkForLevel, "A level with that name already exists.")
			   .save(v -> levels.createLevel(v.get("Level Name"),
				   number(v.get("Recommended Hours to be Promoted"), numbers),
				   number(v.get("Required Classes Per Week"), numbers)))
			   .then(load(LEVEL_MANAGER_VIEW)));

	}

	public static void newStudio () {

		StudiosRegistry studios = EntityMapper.get(StudiosRegistry.class);

		build(form("New Studio")
			   .field("Studio Name")
			   .unique("Studio Name", studios::checkForStudio, "A studio with that name already exists.")
			   .save(v -> studios.createStudio(v.get("Studio Name")))
			   .then(load(STUDIO_MANAGER_VIEW)));

	}

	public static void newTeacher () {

		TeachersRegistry teachers = EntityMapper.get(TeachersRegistry.class);

		build(form("New Teacher")
			   .field("Teacher Name")
			   .unique("Teacher Name", name -> teachers.checkForTeacher(TeachersRegistry.splitName(name)[0],
				   TeachersRegistry.splitName(name)[1]), "A teacher with that name already exists.")
			   .save(v -> teachers.createTeacher(TeachersRegistry.splitName(v.get("Teacher Name"))[0],
				   TeachersRegistry.splitName(v.get("Teacher Name"))[1]))
			   .then(load(TEACHER_MANAGER_VIEW)));

	}

	public static void newProduction () {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);

		build(form("New Production")
			   .field("Production Name")
			   .field("Production End", DATE_HINT)
			   .unique("Production Name", productions::productionExists, "A production with that name already exists.")
			   .save(v -> productions.createProduction(v.get("Production Name"), v.get("Production End")))
			   .onFail("Production End", "Enter the date as MM/DD/YYYY.")
			   .then(load(SHOW_DIRECTORY_VIEW)));

	}

	public static void newCast ( String productionName ) {

		build(form("New Cast")
			   .field("Cast Name")
			   .unique("Cast Name", name -> taken(() -> production(productionName).castExists(name)),
				   "A cast with that name already exists.")
			   .save(v -> production(productionName).addCast(v.get("Cast Name")))
			   .then(load(SHOW_VIEW, productionName)));

	}

	public static void newRole ( String productionName ) {

		build(form("New Role")
			   .field("Role Name")
			   .unique("Role Name", name -> taken(() -> production(productionName).roleExists(name)),
				   "A role with that name already exists.")
			   .save(v -> production(productionName).addRole(v.get("Role Name")))
			   .then(load(SHOW_VIEW, productionName)));

	}

	public static void pauseClass ( String classID, Runnable afterSave ) {

		build(form("Pause Class")
			   .optional("Start Date", DATE_HINT)
			   .optional("End Date", DATE_HINT)
			   .save(v -> {
				   String start = v.get("Start Date");
				   LocalDate startDate = start.isBlank() ? LocalDate.now() : Chronos.isValidDate(start);
				   EntityMapper.get(SchedulesRegistry.class).pauseClass(classID, startDate, Chronos.isValidDate(v.get("End Date")));
			   })
			   .onFail(null, "Enter the date as MM/DD/YYYY.")
			   .then(run(afterSave)));

	}

}
