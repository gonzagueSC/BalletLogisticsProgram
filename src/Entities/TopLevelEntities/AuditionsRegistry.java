package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.Chronos;
import Core.Utilities.EntityField;
import Core.Utilities.FieldWarning;
import Core.Utilities.FilePaths;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * Company auditions: name, date, judges and a rubric, all saved on the audition itself so a past audition keeps the
 * scale it was judged on even after later ones change theirs. Results stay hidden from students until published.
 */
public class AuditionsRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { NAME, DATE, JUDGES, RUBRIC, DECIDED_BY, DECIDED_ON };

	private static final ObjectMapper JSON = new ObjectMapper();

	/** A score range in a category and what it means ("1-3: needs work"). */
	public record Band( int from, int to, String text ) { }

	/** A rubric category: its name, top score, and bands. */
	public record Category( String name, int max, List<Band> bands ) {

		/** The band a score falls in, or null. */
		public Band bandFor ( double score ) {
			return bands.stream().filter(b -> score >= b.from() && score <= b.to()).findFirst().orElse(null);
		}

	}

	public AuditionsRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.auditions(), ENTITY_FIELDS, "AUDITION-%04d");

	}

	// ---- reading ----

	public LocalDate date ( String id ) { return LocalDate.parse(String.valueOf((Object) getFieldValue(id, DATE))); }

	public String name ( String id ) { return getFieldValue(id, NAME); }

	/** "Spring Company Audition, 03/14/2027" */
	public String label ( String id ) { return name(id) + ", " + date(id).format(DateFormat); }

	public boolean isPublished ( String id ) { return getFieldValue(id, DECIDED_ON) != null; }

	public List<String> judges ( String id ) {

		String judges = getFieldValue(id, JUDGES);
		return judges == null || judges.isBlank() ? List.of() : Arrays.asList(judges.split("\\|"));

	}

	public List<Category> rubric ( String id ) {

		String rubric = getFieldValue(id, RUBRIC);
		if ( rubric == null || rubric.isBlank() ) return List.of();
		try {
			return JSON.readValue(rubric, new TypeReference<List<Category>>() { });
		} catch ( IOException e ) {
			throw new IllegalStateException("Unreadable rubric on " + id, e);
		}

	}

	public int maxTotal ( String id ) { return rubric(id).stream().mapToInt(Category::max).sum(); }

	/** Newest first. */
	public List<String> newestFirst () {

		return getOrderedIDs().stream().sorted(Comparator.comparing(this::date).reversed()).toList();

	}

	// ---- setting up ----

	/** judges is a comma-separated list of names. */
	public String createAudition ( String name, String dateText, String judges ) throws Exception {

		if ( name.isBlank() ) throw new FieldWarning("Audition Name", "Enter a name.");
		LocalDate date;
		try {
			date = Chronos.getStandardizedDate(dateText);
		} catch ( AppWarning e ) {
			throw new FieldWarning("Date", e.getMessage());
		}
		Map<EntityField, String> audition = new HashMap<>();
		audition.put(NAME, name.strip());
		audition.put(DATE, date.toString());
		audition.put(JUDGES, String.join("|", judgeList(judges)));
		audition.put(RUBRIC, "[]");
		return createNewEntry(audition);

	}

	/** A new audition with another's judges and rubric (categories and bands), and no dancers or scores. */
	public String copyAudition ( String from, String name, String dateText ) throws Exception {

		ValidateID(from);
		String id = createAudition(name, dateText, String.join(", ", judges(from)));
		changeRegisterValue(id, RUBRIC, String.valueOf((Object) getFieldValue(from, RUBRIC)), false);
		return id;

	}

	public void setJudges ( String id, String judges ) throws Exception {

		mustBeOpen(id);
		changeRegisterValue(id, JUDGES, String.join("|", judgeList(judges)), false);

	}

	/** Adds a category (oldName null) or renames / rescores one, keeping its bands and its place in the rubric. */
	public void saveCategory ( String id, String oldName, String name, String maxText ) throws Exception {

		mustBeEditable(id);
		if ( name == null || name.isBlank() ) throw new FieldWarning("Category", "Enter a category name.");
		int max = whole(maxText, "Max Score", "Enter the top score as a whole number, like 10.");
		if ( max <= 0 ) throw new FieldWarning("Max Score", "The top score must be above zero.");

		List<Category> rubric = new ArrayList<>(rubric(id));
		if ( rubric.stream().anyMatch(c -> c.name().equalsIgnoreCase(name.strip()) && !c.name().equals(oldName)) )
			throw new FieldWarning("Category", "This rubric already has a category with that name.");
		int at = oldName == null ? -1 : indexOf(rubric, oldName);
		List<Band> bands = at < 0 ? List.of() : rubric.get(at).bands();
		int highest = bands.stream().mapToInt(Band::to).max().orElse(0);
		if ( highest > max ) throw new FieldWarning("Max Score", "A band goes up to " + highest + ". Change that band first.");

		Category saved = new Category(name.strip(), max, bands);
		if ( at < 0 ) rubric.add(saved);
		else rubric.set(at, saved);
		write(id, rubric);

	}

	public void removeCategory ( String id, String categoryName ) throws Exception {

		mustBeEditable(id);
		List<Category> rubric = new ArrayList<>(rubric(id));
		rubric.removeIf(c -> c.name().equals(categoryName));
		write(id, rubric);

	}

	/**
	 * Adds a band to a category (index -1) or replaces band index: a score range inside 0..max that doesn't overlap
	 * the category's other bands, and what that range means. Bands stay sorted by score.
	 */
	public void saveBand ( String id, String categoryName, int index, String fromText, String toText, String text ) throws Exception {

		mustBeEditable(id);
		List<Category> rubric = new ArrayList<>(rubric(id));
		int at = indexOf(rubric, categoryName);
		Category category = rubric.get(at);
		int from = whole(fromText, "From", "Enter a whole number.");
		int to = whole(toText, "To", "Enter a whole number.");
		if ( from < 0 || from > category.max() ) throw new FieldWarning("From", "Enter a score from 0 to " + category.max() + ".");
		if ( to < from || to > category.max() ) throw new FieldWarning("To", "Enter a score from " + from + " to " + category.max() + ".");
		if ( text == null || text.isBlank() ) throw new FieldWarning("Description", "Describe what these scores mean.");

		List<Band> bands = new ArrayList<>(category.bands());
		if ( index >= 0 ) bands.remove(index);
		for ( Band b : bands )
			if ( from <= b.to() && b.from() <= to ) throw new FieldWarning("From", "Overlaps the " + b.from() + "-" + b.to() + " band.");
		bands.add(new Band(from, to, text.strip()));
		bands.sort(Comparator.comparingInt(Band::from));
		rubric.set(at, new Category(category.name(), category.max(), bands));
		write(id, rubric);

	}

	public void removeBand ( String id, String categoryName, int index ) throws Exception {

		mustBeEditable(id);
		List<Category> rubric = new ArrayList<>(rubric(id));
		int at = indexOf(rubric, categoryName);
		List<Band> bands = new ArrayList<>(rubric.get(at).bands());
		bands.remove(index);
		rubric.set(at, new Category(rubric.get(at).name(), rubric.get(at).max(), bands));
		write(id, rubric);

	}

	/** Open, and no scores yet: once anyone is scored, everyone stays on the same scale. */
	private void mustBeEditable ( String id ) throws AppWarning {

		mustBeOpen(id);
		if ( EntityMapper.get(AuditionScoresRegistry.class).hasScores(id) )
			throw new AppWarning("Scores have been entered, so the rubric is locked to keep everyone on the same scale.");

	}

	private void write ( String id, List<Category> rubric ) throws AppWarning, IOException {

		changeRegisterValue(id, RUBRIC, JSON.writeValueAsString(rubric), false);

	}

	private static int indexOf ( List<Category> rubric, String name ) throws AppWarning {

		for ( int i = 0; i < rubric.size(); i++ ) if ( rubric.get(i).name().equals(name) ) return i;
		throw new AppWarning("That category is no longer in the rubric.");

	}

	private static int whole ( String text, String field, String message ) throws FieldWarning {

		try {
			return Integer.parseInt(text == null ? "" : text.strip());
		} catch ( NumberFormatException e ) {
			throw new FieldWarning(field, message);
		}

	}

	// ---- publishing ----

	/** Shows the results to students: each participant gets an inbox message and an audit line. Can't be undone. */
	public int publish ( String id, String admin ) throws Exception {

		if ( isPublished(id) ) throw new AppWarning("These results are already published.");
		AuditionScoresRegistry scores = EntityMapper.get(AuditionScoresRegistry.class);
		List<String> participants = scores.forAudition(id);
		if ( participants.isEmpty() ) throw new AppWarning("Nobody has been added to this audition yet.");
		List<String> unscored = participants.stream().filter(p -> !scores.isComplete(p)).toList();
		if ( !unscored.isEmpty() ) throw new AppWarning(unscored.size() + (unscored.size() == 1 ? " student still needs" : " students still need") + " scores.");

		changeRegisterValue(id, DECIDED_BY, admin, true);
		changeRegisterValue(id, DECIDED_ON, Core.Utilities.Chronos.now().withNano(0).toString(), true);
		save();
		for ( String row : participants ) {
			String studentID = scores.getFieldValue(row, STUDENT);
			EntityMapper.get(InboxRegistry.class).send(studentID, INBOX_AUDITION,
				   "Your results for " + label(id) + " are in. Open Past Auditions to see them.");
			EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID)
				   .logDecision(Entities.ObjectEntities.StudentEntity.AUDITION, admin, "Published results of " + label(id), null);
		}
		return participants.size();

	}

	// ---- helpers ----

	private void mustBeOpen ( String id ) throws AppWarning {

		if ( isPublished(id) ) throw new AppWarning("Results are published, so this audition can no longer change.");

	}

	private static List<String> judgeList ( String judges ) throws FieldWarning {

		List<String> names = Arrays.stream(judges == null ? new String[0] : judges.split(",")).map(String::strip).filter(n -> !n.isEmpty()).toList();
		if ( names.isEmpty() ) throw new FieldWarning("Judges", "Enter the judges' names, separated by commas.");
		if ( names.stream().anyMatch(n -> n.contains("|")) ) throw new FieldWarning("Judges", "Names can't contain \"|\".");
		return names;

	}

}
