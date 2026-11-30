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

		super(FilePaths.auditionScores(), ENTITY_FIELDS, "SCORE-%05d");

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

	// ---- placement ----

	/** A student's company rank name, or null when they're not in the company. */
	public static String rankOf ( String studentID ) throws Exception {

		Object rank = EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID).getFieldValue(COMPANY_RANK);
		return rank == null || String.valueOf(rank).isBlank() ? null : String.valueOf(rank);

	}

	/**
	 * Who from the same audition this placement would put out of score order: someone who scored higher but would
	 * rank lower, or scored lower but would rank higher. Empty when the placement follows the scores.
	 */
	public List<String> inversions ( String row, String newRank ) throws Exception {

		CompanyRanksRegistry ranks = EntityMapper.get(CompanyRanksRegistry.class);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		int mine = ranks.order(newRank);
		double total = total(row);
		List<String> out = new java.util.ArrayList<>();
		for ( String other : ranked(getFieldValue(row, AUDITION)) ) {
			if ( other.equals(row) ) continue;
			int theirs = ranks.order(rankOf(getFieldValue(other, STUDENT)));
			String name = students.getDisplay(getFieldValue(other, STUDENT));
			if ( total(other) > total && mine > theirs ) out.add(name + " scored higher but would be ranked lower");
			if ( total(other) < total && mine < theirs ) out.add(name + " scored lower but would be ranked higher");
		}
		return out;

	}

	/** "possible promotion", "review", or null: suggestions only; nothing changes because of them. */
	public String flag ( String row ) throws Exception {

		boolean member = rankOf(getFieldValue(row, STUDENT)) != null;
		double total = total(row);
		for ( String other : ranked(getFieldValue(row, AUDITION)) ) {
			if ( other.equals(row) ) continue;
			boolean otherMember = rankOf(getFieldValue(other, STUDENT)) != null;
			if ( !member && otherMember && total > total(other) ) return "possible promotion";
			if ( member && !otherMember && total < total(other) ) return "review";
		}
		return null;

	}

	/**
	 * Places the student in a rank (null: out of the company). A placement out of score order needs a reason, which
	 * goes in the decision record. The student is told and it's logged on them; placing them where they already are
	 * does nothing.
	 */
	public void place ( String row, String newRank, String admin, String reason ) throws Exception {

		String studentID = getFieldValue(row, STUDENT), was = rankOf(studentID);
		if ( java.util.Objects.equals(was, newRank) ) return;
		if ( !inversions(row, newRank).isEmpty() && (reason == null || reason.isBlank() ) )
			throw new FieldWarning("Reason", "This placement goes against the scores, so write why.");
		String audition = EntityMapper.get(AuditionsRegistry.class).label(getFieldValue(row, AUDITION));
		var student = EntityMapper.get(StudentsRegistryEntity.class).getStudent(studentID);
		student.saveField(COMPANY_RANK, newRank == null ? "" : newRank, false);
		student.logDecision(Entities.ObjectEntities.StudentEntity.AUDITION, admin,
			   (newRank == null ? "Removed from the company" : "Placed in " + newRank) + (was == null ? "" : " (was " + was + ")") + " after " + audition, reason);
		EntityMapper.get(InboxRegistry.class).send(studentID, INBOX_RANK,
			   newRank == null ? "You're no longer in a company rank." : "You've been placed in " + newRank + ".");

	}

	/** One judge's comment on a student; blank clears it. */
	public void setComment ( String row, String judge, String text ) throws Exception {

		String auditionID = getFieldValue(row, AUDITION);
		mustBeOpen(auditionID);
		if ( !auditions().judges(auditionID).contains(judge) ) throw new AppWarning(judge + " isn't a judge of this audition.");
		Map<String, String> comments = comments(row);
		if ( text == null || text.isBlank() ) comments.remove(judge);
		else comments.put(judge, text.strip());
		changeRegisterValue(row, COMMENTS, JSON.writeValueAsString(comments), false);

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
