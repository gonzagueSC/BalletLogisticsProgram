package server;

import Core.Databases.EntityMapper;
import Core.Databases.SignedIn;
import Core.Databases.Studio;
import Core.Utilities.FilePaths;
import Entities.ObjectEntities.StudentEntity;
import Entities.TopLevelEntities.AttendanceRegistry;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import control.Session;
import io.javalin.http.Context;

import java.io.File;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static Core.Utilities.DataConstants.*;

/**
 * Removing a student (Students): one added by mistake, with nothing on record yet, is deleted outright; one with any
 * history (tuition, check-ins, parents, forms, casting, anything kept about them) is archived instead: marked Inactive,
 * off rosters and lists, with every record kept. Also taking a student out of a family into one of their own.
 */
final class StudentRemoval {

	private StudentRemoval () { }

	static void register ( Web.Site site ) {

		site.post("/students/{id}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_STUDENTS) ) return;
			String id = StudentPages.student(ctx);
			if ( id == null ) {
				Web.notFound(ctx);
				return;
			}
			StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
			String name = students.getDisplay(id);
			List<String> history = history(id);
			if ( history.isEmpty() ) {
				PostgresStore store = Uploads.store();
				if ( store != null ) Sql.update(store, "delete from family_students where studio_id = {studio} and student_id = ?", id);
				students.loadedStudents().remove(id);
				students.deleteRegister(id);
				File record = new File(FilePaths.studentsFolder(), id);
				if ( Studio.current().store().exists(record) ) Studio.current().store().delete(record);
				ServerMain.LOG.info("Student deleted: studio=" + ServerMain.studioKey(ctx) + " student=" + id + " admin=" + SignedIn.adminID());
				Web.render(ctx, new View("Deleted", "/students").add(View.Block.note(null, name + " had nothing on record, so they were deleted.", List.of(View.Action.link("Students", "/students")))));
				return;
			}
			StudentEntity student = students.getStudent(id);
			if ( !"INACTIVE".equalsIgnoreCase(String.valueOf((Object) student.getFieldValue(ACTIVITY_STATUS))) ) {
				student.saveField(ACTIVITY_STATUS, "INACTIVE", false);
				student.addLog(Entities.ObjectEntities.StudentEntity.PROFILEDATA + " " + Core.Utilities.Chronos.today() + ": Status Changed to INACTIVE");
				Session.logDecision(id, Entities.ObjectEntities.StudentEntity.PROFILEDATA, "Archived instead of deleted", "has " + String.join(", ", history));
			}
			Web.render(ctx, new View("Archived", "/students/" + id).add(View.Block.note(null, name + " has " + String.join(", ", history) + " on record, so they were archived (marked Inactive) "
				   + "instead of deleted. They leave rosters and lists, and everything about them is kept. Set them Active again under Edit details.", List.of(View.Action.link("Back to " + name, "/students/" + id)))));
		});

		site.post("/students/families/{family}/remove", ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			String f = ctx.pathParam("family"), student = Web.id(ctx.queryParam("student"));
			Families.Family family = store == null || !f.matches("\\d{1,18}") ? null : Families.find(store, Long.parseLong(f));
			if ( family == null || student == null || !family.students().contains(student) ) {
				Web.notFound(ctx);
				return;
			}
			if ( family.students().size() > 1 ) Families.move(store, student, Families.fresh(store), SignedIn.adminID());
			ctx.redirect("/students/families/" + family.id());
		});

	}

	/** What's on record about the student, by kind; empty when they can be deleted outright. */
	static List<String> history ( String id ) throws Exception {

		List<String> found = new ArrayList<>();
		if ( !AttendanceRegistry.visits(LocalDate.of(1900, 1, 1), LocalDate.of(2200, 1, 1), id).isEmpty() ) found.add("check-ins");
		if ( !EntityMapper.get(TuitionEntriesRegistry.class).forStudent(id).isEmpty() ) found.add("tuition entries");
		if ( !ParentPages.parents().parentsOf(id).isEmpty() ) found.add("parent accounts");
		String[] kept = { StudentEntity.CASTING, StudentEntity.AUDITION, StudentEntity.FINANCIAL, StudentEntity.BOOKING, StudentEntity.ADMINNOTE, StudentEntity.LEVELCHANGE };
		if ( Arrays.stream(EntityMapper.get(StudentsRegistryEntity.class).getStudent(id).getAllRecords()).anyMatch(l -> Arrays.stream(kept).anyMatch(l::startsWith)) ) found.add("log entries");
		PostgresStore store = Uploads.store();
		if ( store != null ) // every table that keeps something about a student, except the family it's in
			for ( Object[] t : Sql.rows(store, "select table_name, column_name from information_schema.columns where table_schema = current_schema() and column_name in ('student', 'student_id') "
				   + "and table_name <> 'family_students' and table_name in (select table_name from information_schema.columns where table_schema = current_schema() and column_name = 'studio_id')") ) {
				Long n = Sql.one(store, "select count(*) from " + t[0] + " where studio_id = {studio} and " + t[1] + " = ?", id); // names come from the schema itself, never from a request
				if ( n != null && n > 0 && !found.contains("other records") ) found.add("other records");
			}
		return found;

	}

}
