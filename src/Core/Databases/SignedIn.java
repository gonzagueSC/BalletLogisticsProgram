package Core.Databases;

/**
 * Who is signed in. The server binds a separate one for each request (run), so two admins of the same studio, or of
 * different studios, never share it. When none is bound, as in the desktop app, there's one for the whole app.
 */
public final class SignedIn {

	private SignedIn () { }

	private static final class Holder { private volatile String adminID; }

	private static final ScopedValue<Holder> CURRENT = ScopedValue.newInstance();
	private static final Holder DESKTOP = new Holder();

	private static Holder holder () { return CURRENT.isBound() ? CURRENT.get() : DESKTOP; }

	/** The signed-in admin's ID, or null. */
	public static String adminID () { return holder().adminID; }

	/** Signs adminID in (null signs out) for this request, or for the desktop app. */
	public static void set ( String adminID ) { holder().adminID = adminID; }

	/** Runs work with adminID signed in for it alone. */
	public static <T, X extends Throwable> T run ( String adminID, ScopedValue.CallableOp<T, X> work ) throws X {

		Holder request = new Holder();
		request.adminID = adminID;
		return ScopedValue.where(CURRENT, request).call(work);

	}

}
