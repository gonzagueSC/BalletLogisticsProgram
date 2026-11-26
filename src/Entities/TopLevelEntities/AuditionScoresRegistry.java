package Entities.TopLevelEntities;

import Core.Databases.EntityMapper;
import Core.Databases.SimpleRegistry;
import Core.Utilities.AppWarning;
import Core.Utilities.EntityField;
import Core.Utilities.FieldWarning;
import Core.Utilities.FilePaths;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.instrument.IllegalClassFormatException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static Core.Utilities.DataConstants.*;

/**
 * One row per student per audition: the averaged score for each category (averaged on paper before entry) and each
 * judge's comment. Totals and placings are worked out from these when needed, never stored.
 */
public class AuditionScoresRegistry extends SimpleRegistry {

	public static final EntityField[] ENTITY_FIELDS = { AUDITION, STUDENT, SCORES, COMMENTS };

	private static final ObjectMapper JSON = new ObjectMapper();

	public AuditionScoresRegistry () throws AppWarning, IllegalClassFormatException, IOException {

		super(FilePaths.AuditionScores, ENTITY_FIELDS, "SCORE-%05d");

	}

	private static AuditionsRegistry auditions () { return EntityMapper.get(AuditionsRegistry.class); }

	// ---- reading ----

	public List<String> forAudition ( String auditionID ) {

		return getOrderedIDs().stream().filter(id -> auditionID.equals(getFieldValue(id, AUDITION))).toList();

	}

	public List<String> forStudent ( String studentID ) {

		return getOrderedIDs().stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT))).toList();

	}

	public String rowFor ( String auditionID, String studentID ) {

		return forAudition(auditionID).stream().filter(id -> studentID.equals(getFieldValue(id, STUDENT))).findFirst().orElse(null);

	}

	public Map<String, Double> scores ( String row ) { return read(getFieldValue(row, SCORES), new TypeReference<LinkedHashMap<String, Double>>() { }); }

	public Map<String, String> comments ( String row ) { return read(getFieldValue(row, COMMENTS), new TypeReference<LinkedHashMap<String, String>>() { }); }

	public boolean isComplete ( String row ) {

		Map<String, Double> scores = scores(row);
		List<AuditionsRegistry.Category> rubric = auditions().rubric(getFieldValue(row, AUDITION));
		return !rubric.isEmpty() && rubric.stream().allMatch(c -> scores.containsKey(c.name()));

	}

	public double total ( String row ) { return scores(row).values().stream().mapToDouble(Double::doubleValue).sum(); }

	public boolean hasScores ( String auditionID ) { return forAudition(auditionID).stream().anyMatch(row -> !scores(row).isEmpty()); }

	/** Fully scored rows, highest total first. */
	public List<String> ranked ( String auditionID ) {

		return forAudition(auditionID).stream().filter(this::isComplete).sorted(Comparator.comparingDouble(this::total).reversed()).toList();

	}

	/** 1 for the top total; equal totals share a place (1, 2, 2, 4). 0 when the row isn't fully scored. */
	public int place ( String row ) {

		if ( !isComplete(row) ) return 0;
		double mine = total(row);
		return 1 + (int) ranked(getFieldValue(row, AUDITION)).stream().filter(other -> total(other) > mine).count();

	}

	// ---- entering ----

	public void addParticipants ( String auditionID, List<String> studentIDs ) throws Exception {

		mustBeOpen(auditionID);
		for ( String studentID : studentIDs ) {
			if ( rowFor(auditionID, studentID) != null ) continue;
			Map<EntityField, String> row = new HashMap<>();
			row.put(AUDITION, auditionID);
			row.put(STUDENT, studentID);
			row.put(SCORES, "{}");
			row.put(COMMENTS, "{}");
			createNewEntry(row);
		}

	}

	public void removeParticipant ( String row ) throws Exception {

		mustBeOpen(getFieldValue(row, AUDITION));
		deleteRegister(row);

	}

	/** Saves the averaged score for each category (blank leaves it unscored) and each judge's comment. */
	public void setScores ( String row, Map<String, String> scoreTexts, Map<String, String> commentTexts ) throws Exception {

		String auditionID = getFieldValue(row, AUDITION);
		mustBeOpen(auditionID);
		Map<String, Double> scores = new LinkedHashMap<>();
		for ( AuditionsRegistry.Category c : auditions().rubric(auditionID) ) {
			String text = scoreTexts.getOrDefault(c.name(), "").strip();
			if ( text.isEmpty() ) continue;
			double score;
			try {
				score = Double.parseDouble(text);
			} catch ( NumberFormatException e ) {
				throw new FieldWarning(c.name(), "Enter a number from 0 to " + c.max() + ".");
			}
			if ( score < 0 || score > c.max() ) throw new FieldWarning(c.name(), "Enter a number from 0 to " + c.max() + ".");
			scores.put(c.name(), score);
		}
		Map<String, String> comments = new LinkedHashMap<>();
		for ( String judge : auditions().judges(auditionID) ) {
			String comment = commentTexts.getOrDefault(judge, "").strip();
			if ( !comment.isEmpty() ) comments.put(judge, comment);
		}
		changeRegisterValue(row, SCORES, JSON.writeValueAsString(scores), true);
		changeRegisterValue(row, COMMENTS, JSON.writeValueAsString(comments), true);
		save();

	}

	// ---- helpers ----

	private void mustBeOpen ( String auditionID ) throws AppWarning {

		if ( auditions().isPublished(auditionID) ) throw new AppWarning("Results are published, so this audition can no longer change.");

	}

	private static <T> T read ( String json, TypeReference<T> type ) {

		try {
			return JSON.readValue(json == null || json.isBlank() ? "{}" : json, type);
		} catch ( IOException e ) {
			throw new IllegalStateException("Unreadable audition scores", e);
		}

	}

}
