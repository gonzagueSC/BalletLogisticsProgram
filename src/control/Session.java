package control;

import Core.ComposedObjects.Alert;
import Core.Databases.EntityMapper;
import Core.Utilities.EntityField;
import Entities.TopLevelEntities.AdminRegistry;
import Entities.TopLevelEntities.AdminRolesRegistry;

import java.util.Arrays;

import static Core.Utilities.DataConstants.*;

/**
 * The logged-in admin and what their role allows. Who is signed in is kept by SignedIn: one for the desktop app, one
 * per request on the server. Memory only: going back to the main menu logs out, and a restart asks again.
 */
public final class Session {

	private Session () { }

	public static void logIn ( String id ) { Core.Databases.SignedIn.set(id); }

	public static void logOut () { Core.Databases.SignedIn.set(null); }

	public static String adminID () { return Core.Databases.SignedIn.adminID(); }

	/** The logged-in admin's username, for decision records; "" when nobody is logged in. */
	public static String adminName () {

		String adminID = adminID();
		return adminID == null ? "" : EntityMapper.get(AdminRegistry.class).getFieldValue(adminID, USERNAME);

	}

	/** Read from the registries each time, so a role edited mid-session takes effect at once. */
	public static boolean allows ( EntityField permission ) {

		AdminRegistry admins = EntityMapper.get(AdminRegistry.class);
		String adminID = adminID();
		if ( adminID == null || !admins.getOrderedIDs().contains(adminID) || !admins.isActive(adminID) ) return false;
		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		String role = admins.roleOf(adminID);
		return roles.allows(role, permission) || permission == PERM_COSTUMES && roles.allows(role, PERM_PRODUCTIONS); // Productions & Costumes includes costumes

	}

	/** True when allowed; otherwise shows an Alert naming the permission that's missing. */
	public static boolean require ( EntityField permission ) {

		if ( allows(permission) ) return true;

		String title, message;
		if ( adminID() == null ) {
			title = "Log in first";
			message = "Log in as an admin to do this.";
		} else if ( permission == TOP_ROLE ) {
			title = "Needs the " + topRoleName() + " role";
			message = "Only admins with the " + topRoleName() + " role can change roles.";
		} else {
			title = "Needs the " + label(permission) + " permission";
			message = "Your role doesn't include it. An admin with the " + topRoleName() + " role can add it.";
		}
		Alert.message(Main.frame, Alert.Kind.WARNING, title, message).show();
		return false;

	}

	public static String label ( EntityField permission ) {

		int i = Arrays.asList(Permissions).indexOf(permission);
		return i < 0 ? topRoleName() + " role" : PERMISSION_LABELS[i];

	}

	private static String topRoleName () {

		AdminRolesRegistry roles = EntityMapper.get(AdminRolesRegistry.class);
		return roles.getFieldValue(roles.topRoleID(), NAME);

	}

	/** Writes a decision by the logged-in admin into the student's audit log (shown in the Teacher Panel). */
	public static void logDecision ( String studentID, String category, String action, String reason ) throws Exception {

		EntityMapper.get(Entities.TopLevelEntities.StudentsRegistryEntity.class).getStudent(studentID).logDecision(category, adminName(), action, reason);

	}

}
