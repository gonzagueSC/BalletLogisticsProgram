package Entities.TopLevelEntities;

import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FilePaths;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static Core.Utilities.DataConstants.*;

/** The kinds of costume piece (Tutu, Shoes...) and which body measurements each one is fitted by. */
public class PieceTypesRegistry extends SimpleRegistry {

	protected static final String format = "PIECE-%04d";

	public static final EntityField[] ENTITY_FIELDS = { NAME, MEASUREMENTS };

	private static final File PIECE_TYPES = FilePaths.PieceTypes;

	public PieceTypesRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		boolean firstRun = !PIECE_TYPES.exists();

		super(PIECE_TYPES, ENTITY_FIELDS, format);

		if ( firstRun ) seed();

	}

	// Created once; after that the admin edits the list.
	private void seed () throws AppWarning, IOException {

		createType("Tutu", BUST_CHEST, WAIST, GIRTH, BACK_LENGTH);
		createType("Bodice", BUST_CHEST, WAIST, GIRTH, BACK_LENGTH);
		createType("Leo", HEIGHT, GIRTH, WAIST, HIPS, BUST_CHEST);
		createType("Uni", HEIGHT, GIRTH, WAIST, HIPS, BUST_CHEST, INSEAM);
		createType("Skirt", WAIST, HIPS);
		createType("Pants", WAIST, HIPS, INSEAM);
		createType("Tights", WAIST, HIPS, INSEAM);
		createType("Jacket", BUST_CHEST, SLEEVE_LENGTH, NECK, BACK_LENGTH);
		createType("Top", BUST_CHEST, SLEEVE_LENGTH, NECK, BACK_LENGTH);
		createType("Shoes", SHOE_SIZE);
		createType("Headpiece");
		createType("Accessory");

	}

	public String createType ( String name, EntityField... measurements ) throws AppWarning, IOException {

		if ( checkForType(name) ) throw new AppWarning("A piece type named " + name + " already exists.");

		Map<EntityField, String> data = new HashMap<>();
		data.put(NAME, name);
		data.put(MEASUREMENTS, Arrays.stream(measurements).map(EntityField::getName).collect(Collectors.joining(",")));

		return this.createNewEntry(data);

	}

	public boolean checkForType ( String name ) {

		return getAllOfField(NAME).stream().anyMatch(name::equalsIgnoreCase);

	}

	public List<String> getTypeNames () {

		return getAllOfField(NAME);

	}

	/** The measurements a type is fitted by; none for an unknown type. */
	public EntityField[] measurementsOf ( String typeName ) {

		for ( String id : getOrderedIDs() ) {

			if ( typeName != null && typeName.equalsIgnoreCase(getFieldValue(id, NAME)) ) {

				String names = getFieldValue(id, MEASUREMENTS);
				List<String> wanted = names == null ? List.of() : List.of(names.split(","));
				return Arrays.stream(MEASUREMENT_FIELDS).filter(f -> wanted.contains(f.getName())).toArray(EntityField[]::new);

			}

		}

		return new EntityField[0];

	}

	public void deleteType ( String id ) throws AppWarning, IOException {

		this.deleteRegister(id);

	}

}
