package databaseAccess;

import Core.Utilities.AppError;

import java.io.*;
import java.time.*;
import java.time.format.*;
import java.time.temporal.ChronoUnit;

import util.Globals;

public class Organizer {



	/**
	 * Compares the first elements of an array against an array of expected
	 * arguments.
	 *
	 * @param array     The array containing the values (e.g., split line from a
	 *                  file).
	 * @param arguments The array of arguments to check against the values.
	 * @return true if all non-null arguments match the corresponding elements in
	 *         the array; false otherwise.
	 */
	
	/**
	 * Checks if a student entry (Name and Birth Date) already exists in the
	 * registered students file.
	 *
	 * @param database         The registered students file to check.
	 * @param studentName      The student's full name (FirstName LastName).
	 * @param studentBirthDate The student's birth date.
	 * @return true if a duplicate is found, false otherwise.
	 */
	
	/**
	 * Checks if an administrator entry (Admin Name and ID) exists in the admin
	 * credentials file.
	 *
	 * @param database  The admin file to check.
	 * @param AdminName The admin's name.
	 * @param ID        The admin's ID/password.
	 * @return true if a matching entry is found, false otherwise.
	 */
	

	/**
	 * Sorts an array of production strings based on their date (MM/dd/yyyy) in
	 * ascending order.
	 *
	 * @param allProductions The array of production strings (Name Date).
	 * @return The array of production strings sorted by date.
	 */
	public static String[] sortProductionsByDate(String[] allProductions) {
	
		String[] Productions = allProductions.clone();
		// time array is not used in the final sorting logic, but kept for historical
		// context
		String[] time = new String[Productions.length];
		DateTimeFormatter format = DateTimeFormatter.ofPattern("MM/dd/yyyy");
	
		// perform Bubble Sort
		for (int i = 0; i < Productions.length - 1; i++) {
	
			boolean change = false;
	
			for (int j = 0; j < Productions.length - i - 1; j++) {
	
				// calculate the difference in months between two production dates
				long diff = ChronoUnit.MONTHS.between(
						// parse date from end of string for Production[j]
						LocalDate.parse(Productions[j].substring(Productions[j].length() - 10), format),
						// parse date from end of string for Production[j+1]
						LocalDate.parse(Productions[j + 1].substring(Productions[j + 1].length() - 10), format));
	
				// if diff < 0, it means Production[j]'s date is later than Production[j+1]'s
				// date, so swap them
				if (diff < 0) {
	
					// swap the (unused) time array elements
					String temp = time[j];
					time[j] = time[j + 1];
					time[j + 1] = temp;
	
					// swap the production array elements
					temp = Productions[j];
					Productions[j] = Productions[j + 1];
					Productions[j + 1] = temp;
					change = true;
	
				}
	
			}
	
			// optimization: if no swaps occurred, the array is sorted
			if (!change)
				return Productions;
	
		}
	
		return Productions;
	
	}

}
