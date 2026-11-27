package Core.Databases;

import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;

import java.util.List;

/**
 * Keeps data saved by older versions of the app working. The data folder is stamped with the data version it was last
 * opened with. When a change alters how something is saved, raise DATA_VERSION and add the step that upgrades data from
 * the version before; the steps run in order, once, the first time a newer app opens older data. Data stamped by a newer
 * app than this one is left untouched and the app refuses to open it, so an old copy can't damage it.
 */
public final class Migrations {

	private Migrations () { }

	/** The shape of the saved data this version reads and writes. 1: the data as of app version 1.0.0. */
	public static final int DATA_VERSION = 1;

	private interface Step { void run () throws Exception; }

	/** STEPS.get(n) upgrades data from version n to n + 1. Version 0 (saved before stamping) already has version 1's shape. */
	private static final List<Step> STEPS = List.of(() -> { });

	/** Upgrades older data, then stamps it. False when the data is newer than this app understands; nothing is changed then. */
	public static boolean run () throws Exception {

		ConfigEntity config = EntityMapper.get(ConfigEntity.class);
		int saved = config.dataVersion();
		if ( saved > DATA_VERSION ) return false;
		for ( int version = saved; version < DATA_VERSION; version++ ) STEPS.get(version).run();

		// safety nets from before versions were stamped; they find nothing to do once done, so they're cheap to repeat
		EntityMapper.get(TuitionEntriesRegistry.class).migrateTypedBalances(); // typed balances become starting entries
		EntityMapper.get(AdminRegistry.class).giveRoleWhereMissing(EntityMapper.get(AdminRolesRegistry.class).topRoleID()); // admins from before roles

		if ( saved != DATA_VERSION ) config.setDataVersion(DATA_VERSION);
		return true;

	}

	/** The version stamped on the data, for the message shown when it's too new. */
	public static int savedVersion () { return EntityMapper.get(ConfigEntity.class).dataVersion(); }

}
