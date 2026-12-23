package server;

import java.util.Map;

/** The menu's line icons (one set, one stroke), drawn inline so they follow the text color. Always shown beside a label. */
public final class Icons {

	private Icons () { }

	private static final Map<String, String> PATHS = Map.ofEntries(
		   Map.entry("today", "<path d=\"M3 10.5 12 3l9 7.5\"/><path d=\"M5 9v12h14V9\"/><path d=\"M10 21v-6h4v6\"/>"),
		   Map.entry("students", "<circle cx=\"9\" cy=\"8\" r=\"3.5\"/><path d=\"M2.5 20a6.5 6.5 0 0 1 13 0\"/><path d=\"M16 4.6a3.5 3.5 0 0 1 0 6.8\"/><path d=\"M21.5 20a6.5 6.5 0 0 0-3.5-5.8\"/>"),
		   Map.entry("classes", "<rect x=\"3\" y=\"5\" width=\"18\" height=\"16\" rx=\"2\"/><path d=\"M3 10h18M8 3v4M16 3v4\"/>"),
		   Map.entry("shows", "<path d=\"M3 4h18v4a3 3 0 0 0 0 6v4H3v-4a3 3 0 0 0 0-6z\"/><path d=\"M13 4v2M13 10v2M13 16v2\"/>"),
		   Map.entry("money", "<rect x=\"3\" y=\"6\" width=\"18\" height=\"13\" rx=\"2\"/><path d=\"M3 10h18\"/><path d=\"M16 15h2\"/>"),
		   Map.entry("settings", "<path d=\"M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1\"/><circle cx=\"15\" cy=\"6\" r=\"2\"/><circle cx=\"9\" cy=\"12\" r=\"2\"/><circle cx=\"17\" cy=\"18\" r=\"2\"/>"),
		   Map.entry("message", "<path d=\"M4 5h16v11H10l-4.5 3.5V16H4z\"/><path d=\"M8 9.5h8M8 12.5h5\"/>"),
		   Map.entry("more", "<path d=\"M4 6h16M4 12h16M4 18h16\"/>"),
		   Map.entry("star", "<path d=\"m12 3 2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z\"/>"),
		   Map.entry("clipboard", "<rect x=\"5\" y=\"4\" width=\"14\" height=\"17\" rx=\"2\"/><path d=\"M9 4V3h6v1M9 10h6M9 14h6M9 18h3\"/>"),
		   Map.entry("heart", "<path d=\"M12 20s-7.5-4.6-7.5-10A4.3 4.3 0 0 1 12 7.5 4.3 4.3 0 0 1 19.5 10C19.5 15.4 12 20 12 20z\"/>"),
		   Map.entry("sun", "<circle cx=\"12\" cy=\"12\" r=\"4\"/><path d=\"M12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4\"/>"),
		   Map.entry("lock", "<rect x=\"5\" y=\"10.5\" width=\"14\" height=\"10\" rx=\"2\"/><path d=\"M8 10.5v-3a4 4 0 0 1 8 0v3\"/>"),
		   Map.entry("globe", "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M3 12h18M12 3c2.4 2.6 3.6 5.6 3.6 9s-1.2 6.4-3.6 9c-2.4-2.6-3.6-5.6-3.6-9S9.6 5.6 12 3z\"/>"),
		   Map.entry("hanger", "<path d=\"M10 6a2 2 0 1 1 2 2v1.5\"/><path d=\"M12 9.5 3.6 15.4A1.4 1.4 0 0 0 4.4 18h15.2a1.4 1.4 0 0 0 .8-2.6z\"/>"),
		   Map.entry("code", "<path d=\"m8 8-4 4 4 4M16 8l4 4-4 4M13.5 5l-3 14\"/>"),
		   Map.entry("report", "<path d=\"M4 20V4M4 20h16\"/><path d=\"M8 16v-5M12 16V8M16 16v-3\"/>"));

	/** The icon as inline SVG, hidden from screen readers (the label beside it says what it is). */
	public static String svg ( String name ) {

		return "<svg class=\"icon\" viewBox=\"0 0 24 24\" width=\"22\" height=\"22\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.6\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\">"
			   + PATHS.getOrDefault(name, PATHS.get("more")) + "</svg>";

	}

}
