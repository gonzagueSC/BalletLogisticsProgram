package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.ParentsRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import control.Session;
import io.javalin.http.Context;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Inviting every family at once: each email on a student's profile gets one sign-in link, whatever the number of
 * children behind it. Shows who has joined and who hasn't, and sends those a reminder with a new link. Same permission
 * as inviting one parent from a student's page.
 */
final class FamilyInvites {

	private FamilyInvites () { }

	static final String PATH = "/students/families/invite";
	private static final int REMIND_AFTER_DAYS = 2;

	/** One email and the students behind it. self: an adult student's own account. sent: when the last link went out (null: never). */
	private record Family( String email, List<String> students, boolean self, boolean joined, LocalDateTime sent ) {

		boolean due () { return !joined && sent != null && sent.isBefore(Core.Utilities.Chronos.now().minusDays(REMIND_AFTER_DAYS)); }

	}

	static void register ( Web.Site site ) {

		site.get(PATH, FamilyInvites::page);
		site.post(PATH, ctx -> send(site, ctx, false));
		site.post(PATH + "/remind", ctx -> send(site, ctx, true));

	}

	private static ParentsRegistry parents () { return EntityMapper.get(ParentsRegistry.class); }

	private static StudentsRegistryEntity students () { return EntityMapper.get(StudentsRegistryEntity.class); }

	/** Every active student's email with its students; withoutEmail collects the students who have none. */
	private static List<Family> families ( List<String> withoutEmail ) throws Exception {

		Map<String, List<String>> byEmail = new LinkedHashMap<>();
		for ( String id : Rosters.activeLevels().keySet() ) {
			String email = StudentPages.blank(StudentPages.info(id)[3]).strip().toLowerCase(Locale.ROOT);
			if ( Mail.isAddress(email) ) byEmail.computeIfAbsent(email, e -> new ArrayList<>()).add(id);
			else withoutEmail.add(students().getDisplay(id));
		}
		List<Family> out = new ArrayList<>();
		for ( var e : byEmail.entrySet() ) {
			String parent = parents().find(e.getKey());
			boolean self = parent != null ? !parents().selfOf(parent).isEmpty() : e.getValue().size() == 1 && ParentPages.adult(e.getValue().getFirst());
			Object expires = parent == null ? null : parents().getFieldValue(parent, INVITE_EXPIRES);
			boolean joined = parent != null && parents().isActive(parent);
			out.add(new Family(e.getKey(), e.getValue(), self, joined, expires == null || expires.toString().isBlank() ? null : LocalDateTime.parse(expires.toString()).minusDays(ParentsRegistry.INVITE_DAYS)));
		}
		return out;

	}

	private static void page ( Context ctx ) throws Exception {

		if ( !ParentPages.inviter(ctx) ) return;
		List<String> without = new ArrayList<>();
		List<Family> all = families(without);
		long joined = all.stream().filter(Family::joined).count(), fresh = all.stream().filter(f -> !f.joined() && f.sent() == null).count(), due = all.stream().filter(Family::due).count();
		View view = new View("Invite families", "/students/families");
		List<View.Action> actions = new ArrayList<>();
		if ( fresh > 0 ) actions.add(new View.Action(fresh == 1 ? "Invite 1 family" : "Invite " + fresh + " families", PATH, true, false, "Email " + (fresh == 1 ? "1 family" : fresh + " families") + " an invitation now?", true));
		if ( due > 0 ) actions.add(new View.Action(due == 1 ? "Remind 1 family" : "Remind " + due + " families", PATH + "/remind", true, false, "Email " + (due == 1 ? "1 family" : due + " families") + " a reminder now?", false));
		view.add(View.Block.facts(null, List.of(new View.Fact("Joined", joined + " of " + all.size()), new View.Fact("Not invited yet", String.valueOf(fresh)),
			   new View.Fact("Students without an email", String.valueOf(without.size()))), actions));
		view.add(View.Block.note(null, "Each email on a student's profile gets one message, even with several children. The link works once, for " + ParentsRegistry.INVITE_DAYS
			   + " days. You can remind a family who hasn't joined " + REMIND_AFTER_DAYS + " days after its last email; the reminder carries a new link.", List.of()));
		List<View.Row> rows = new ArrayList<>();
		for ( boolean done : new boolean[]{ false, true } ) // who hasn't joined first
			for ( Family f : all )
				if ( f.joined() == done ) rows.add(new View.Row(List.of(View.Cell.of(f.email()), View.Cell.of(String.join(", ", f.students().stream().map(students()::getDisplay).toList())),
					   View.Cell.of(f.joined() ? "Joined" : f.sent() == null ? "Not invited" : "Invited " + f.sent().toLocalDate().format(StudentPages.DAY))), List.of()));
		view.add(View.Block.table("Families", new View.Table(List.of("Email", "Students", "Status"), rows, "No student has an email yet."), List.of()));
		if ( !without.isEmpty() ) view.add(View.Block.table("Students without an email", new View.Table(List.of("Student"), without.stream().map(s -> new View.Row(List.of(View.Cell.of(s)), List.of())).toList(), ""), List.of()));
		Web.render(ctx, view);

	}

	/**
	 * Emails everyone not invited yet, or a reminder to those who are due. Sending twice in a row does nothing the second time.
	 * shortcut: saves the parents file once per student while the studio waits; fine for a few hundred families, batch it past that.
	 */
	private static void send ( Web.Site site, Context ctx, boolean reminder ) throws Exception {

		if ( !ParentPages.inviter(ctx) ) return;
		PostgresStore store = Uploads.store();
		if ( store == null ) {
			Web.notFound(ctx);
			return;
		}
		String studio = EntityMapper.get(ConfigEntity.class).studioName(), replyTo = Payments.studioEmail(store, ServerMain.studioKey(ctx));
		int sent = 0;
		for ( Family f : families(new ArrayList<>()) ) {
			if ( reminder ? !f.due() : f.joined() || f.sent() != null ) continue;
			try {
				String token = null;
				for ( String student : f.self() ? f.students().subList(0, 1) : f.students() ) token = parents().invite(f.email(), student, f.self()); // each link replaces the one before
				Mail.queue(store, studio, ParentPages.invitation(f.email(), replyTo, studio, site.origin(ctx) + "/parent/invite/" + token), null);
				sent++;
			} catch ( Core.Utilities.FieldWarning e ) { // an email the registry refuses: the others still go
				ServerMain.LOG.warning("A family couldn't be invited: studio=" + ServerMain.studioKey(ctx) + " (" + e.getMessage() + ")");
			}
		}
		ServerMain.LOG.info("Families invited: " + sent + (reminder ? " reminded" : "") + " studio=" + ServerMain.studioKey(ctx) + " admin=" + Session.adminName());
		ctx.redirect(PATH);

	}

}
