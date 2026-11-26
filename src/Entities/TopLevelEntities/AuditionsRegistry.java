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

		super(FilePaths.Auditions, ENTITY_FIELDS, "AUDITION-%04d");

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

	public void setJudges ( String id, String judges ) throws Exception {

		mustBeOpen(id);
		changeRegisterValue(id, JUDGES, String.join("|", judgeList(judges)), false);

	}

	/**
	 * Adds a category, or replaces the one with the same name. bands is "1-3: needs work; 4-7: solid; 8-10: excellent"
	 * (separated by semicolons or new lines); each band must sit inside 0..max.
	 */
	public void putCategory ( String id, String categoryName, String maxText, String bandsText ) throws Exception {

		mustBeOpen(id);
		if ( EntityMapper.get(AuditionScoresRegistry.class).hasScores(id) )
			throw new AppWarning("Scores have been entered, so the rubric is locked to keep everyone on the same scale.");
		if ( categoryName.isBlank() ) throw new FieldWarning("Category", "Enter a category name.");
		int max;
		try {
			max = Integer.parseInt(maxText.strip());
		} catch ( NumberFormatException e ) {
			throw new FieldWarning("Max Score", "Enter the top score as a whole number, like 10.");
		}
		if ( max <= 0 ) throw new FieldWarning("Max Score", "The top score must be above zero.");

		List<Band> bands = new ArrayList<>();
		for ( String part : bandsText.split("[;\\n]") ) {
			if ( part.isBlank() ) continue;
			var m = java.util.regex.Pattern.compile("^\\s*(\\d+)\\s*(?:-|\\u2013|to)\\s*(\\d+)\\s*:\\s*(.+)$").matcher(part);
			if ( !m.find() ) throw new FieldWarning("Bands", "Write each band like \"1-3: needs work\", separated by semicolons.");
			int from = Integer.parseInt(m.group(1)), to = Integer.parseInt(m.group(2));
			if ( from > to || to > max ) throw new FieldWarning("Bands", "\"" + part.strip() + "\" doesn't fit inside 0 to " + max + ".");
			bands.add(new Band(from, to, m.group(3).strip()));
		}

		List<Category> rubric = new ArrayList<>(rubric(id));
		rubric.removeIf(c -> c.name().equalsIgnoreCase(categoryName.strip()));
		rubric.add(new Category(categoryName.strip(), max, bands));
		changeRegisterValue(id, RUBRIC, JSON.writeValueAsString(rubric), false);

	}

	public void removeCategory ( String id, String categoryName ) throws Exception {

		mustBeOpen(id);
		if ( EntityMapper.get(AuditionScoresRegistry.class).hasScores(id) )
			throw new AppWarning("Scores have been entered, so the rubric is locked to keep everyone on the same scale.");
		List<Category> rubric = new ArrayList<>(rubric(id));
		rubric.removeIf(c -> c.name().equals(categoryName));
		changeRegisterValue(id, RUBRIC, JSON.writeValueAsString(rubric), false);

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
		changeRegisterValue(id, DECIDED_ON, LocalDateTime.now().withNano(0).toString(), true);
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
