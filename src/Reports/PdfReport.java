package Reports;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Writes every report on Letter paper (landscape when the table is wide) in one of three styles, with the studio's
 * name, address, color and logo, the title, print date and what it was filtered to, the table with headings repeated on
 * every page, numbers right-aligned, low figures in red, and "Page x of y". Built-in Helvetica and Times cover Spanish.
 */
public final class PdfReport {

	public static final String MINIMAL = "Minimal", BAND = "Studio band", CLASSIC = "Classic";
	public static final String[] STYLES = { MINIMAL, BAND, CLASSIC };

	/** The studio as it heads every report; logo may be null. */
	public record Studio( String name, String address, Color accent, File logo ) { }

	private static final Color INK = new Color(0x1F, 0x22, 0x30), SOFT = new Color(0x6B, 0x70, 0x80), RULE = new Color(0xDD, 0xDF, 0xE4),
		   RED = new Color(0xB4, 0x23, 0x18);

	private PdfReport () { }

	public static void write ( File file, Studio studio, String title, String subtitle, Report.Table table, boolean spanish, String style ) throws IOException {

		write(file, studio, title, subtitle, List.of(new Report.Part(null, table)), spanish, style);

	}

	/** Each part on its own page under the letterhead, with its heading, facts, table, total and notes. */
	public static void write ( File file, Studio studio, String title, String subtitle, List<Report.Part> parts, boolean spanish, String style ) throws IOException {

		boolean wide = parts.stream().anyMatch(p -> p.table().headings().size() > 6);
		frame(file, studio, title, subtitle, spanish, style, wide, canvas -> {
			if ( parts.isEmpty() ) {
				canvas.header();
				canvas.document().add(new Paragraph(spanish ? "No hay nada que mostrar." : "Nothing to show.", canvas.font(canvas.italic, 10, SOFT)));
			}
			for ( int i = 0; i < parts.size(); i++ ) {
				if ( i > 0 ) canvas.newSection();
				canvas.header();
				Report.Part part = parts.get(i);
				if ( part.section() != null ) sectionTop(canvas, part.section());
				canvas.document().add(grid(part.table(), style, studio.accent(), canvas.face, canvas.bold, canvas.italic, spanish));
				if ( part.section() != null ) sectionBottom(canvas, part.section());
				else {
					Paragraph count = new Paragraph("Total: " + part.table().count(), canvas.font(canvas.face, 8.5f, SOFT));
					count.setSpacingBefore(8);
					canvas.document().add(count);
				}
			}
		});

	}

	/** A landscape page under the letterhead for a report that draws itself (a schedule grid). */
	public static void draw ( File file, Studio studio, String title, String subtitle, boolean spanish, String style, Body body ) throws IOException {

		frame(file, studio, title, subtitle, spanish, style, true, canvas -> {
			canvas.header();
			body.write(canvas);
		});

	}

	/** What fills the pages; it gets the canvas with the document, fonts and colors of the chosen style. */
	public interface Body { void write ( Canvas canvas ) throws com.lowagie.text.DocumentException; }

	/** The open document and the chosen style, for whatever fills the pages. */
	public static final class Canvas {

		private final Document document;
		private final PdfWriter writer;
		private final Studio studio;
		private final Pages pages;
		private final String title, subtitle, printed;
		public final String style, face, bold, italic;
		public final boolean spanish;

		private Canvas ( Document document, PdfWriter writer, Studio studio, Pages pages, String title, String subtitle, String printed, String style, boolean spanish ) {
			this.document = document;
			this.writer = writer;
			this.studio = studio;
			this.pages = pages;
			this.title = title;
			this.subtitle = subtitle;
			this.printed = printed;
			this.style = style;
			this.spanish = spanish;
			boolean classic = CLASSIC.equals(style);
			face = classic ? FontFactory.TIMES_ROMAN : FontFactory.HELVETICA;
			bold = classic ? FontFactory.TIMES_BOLD : FontFactory.HELVETICA_BOLD;
			italic = classic ? FontFactory.TIMES_ITALIC : FontFactory.HELVETICA_OBLIQUE;
		}

		public Document document () { return document; }

		public PdfContentByte content () { return writer.getDirectContent(); }

		public Color accent () { return studio.accent(); }

		/** How far down the page the next thing goes, in points from the bottom. */
		public float y () { return writer.getVerticalPosition(true); }

		public Font font ( String face, float size, Color color ) { return PdfReport.font(face, size, Font.NORMAL, color); }

		/** The title block for Minimal and Classic; the studio band draws itself as the page starts. */
		void header () throws com.lowagie.text.DocumentException {

			if ( BAND.equals(style) ) return;
			document.add(CLASSIC.equals(style) ? classicHeader(studio, title, subtitle, printed) : minimalHeader(studio, title, subtitle, printed));

		}

		/** A new page that starts with the letterhead again (the band needs its taller top margin back first). */
		void newSection () {

			if ( BAND.equals(style) ) {
				document.setMargins(document.leftMargin(), document.rightMargin(), BAND_TOP, document.bottomMargin());
				pages.bandNext = true;
			}
			document.newPage();

		}

	}

	private static final float BAND_TOP = 116;

	private interface Fill { void write ( Canvas canvas ) throws com.lowagie.text.DocumentException; }

	private static void frame ( File file, Studio studio, String title, String subtitle, boolean spanish, String style, boolean landscape, Fill fill ) throws IOException {

		boolean classic = CLASSIC.equals(style), band = BAND.equals(style);
		Document document = new Document(landscape ? PageSize.LETTER.rotate() : PageSize.LETTER, classic ? 64 : 54, classic ? 64 : 54, band ? BAND_TOP : 50, 54);
		String printed = (spanish ? "Impreso " : "Printed ") + Core.Utilities.Chronos.today().format(DateTimeFormatter.ofPattern("MM/dd/yyyy"));

		try ( FileOutputStream out = new FileOutputStream(file) ) {

			PdfWriter writer = PdfWriter.getInstance(document, out);
			Pages pages = new Pages(spanish, classic ? FontFactory.TIMES_ROMAN : FontFactory.HELVETICA, band ? studio : null, title, printed, subtitle);
			writer.setPageEvent(pages);
			document.addTitle(title);
			document.open();
			Canvas canvas = new Canvas(document, writer, studio, pages, title, subtitle, printed, style, spanish);
			fill.write(canvas);
			document.close(); // before the file stream closes, or the end of the PDF is never written

		} catch ( com.lowagie.text.DocumentException e ) {
			throw new IOException(e);
		} finally {
			if ( document.isOpen() ) document.close();
		}

	}

	/** The section's heading (a student's name) and its facts on one line under it. */
	private static void sectionTop ( Canvas canvas, Report.Section section ) throws com.lowagie.text.DocumentException {

		Paragraph heading = new Paragraph(section.heading(), canvas.font(canvas.bold, 16, INK));
		heading.setSpacingBefore(CLASSIC.equals(canvas.style) ? 10 : 14);
		if ( BAND.equals(canvas.style) ) heading.setSpacingAfter(10); // the band's table has no space of its own above it
		canvas.document().add(heading);
		if ( section.facts().isEmpty() ) return;
		heading.setSpacingAfter(0);
		Paragraph facts = new Paragraph();
		for ( int i = 0; i < section.facts().size(); i++ ) {
			String[] fact = section.facts().get(i);
			if ( i > 0 ) facts.add(new com.lowagie.text.Chunk("     ", canvas.font(canvas.face, 9.5f, SOFT)));
			facts.add(new com.lowagie.text.Chunk(fact[0] + ": ", canvas.font(canvas.face, 9.5f, SOFT)));
			facts.add(new com.lowagie.text.Chunk(fact[1], canvas.font(canvas.face, 9.5f, INK)));
		}
		facts.setSpacingBefore(3);
		if ( BAND.equals(canvas.style) ) facts.setSpacingAfter(10);
		canvas.document().add(facts);

	}

	/** The total, right-aligned and large, then each note under its label. */
	private static void sectionBottom ( Canvas canvas, Report.Section section ) throws com.lowagie.text.DocumentException {

		if ( section.total() != null ) {
			PdfPTable total = new PdfPTable(1);
			total.setWidthPercentage(100);
			total.setSpacingBefore(10);
			Phrase phrase = new Phrase();
			phrase.add(new com.lowagie.text.Chunk(section.total()[0] + "   ", canvas.font(canvas.face, 10, SOFT)));
			phrase.add(new com.lowagie.text.Chunk(section.total()[1], canvas.font(canvas.bold, 15, BAND.equals(canvas.style) ? canvas.accent() : INK)));
			PdfPCell cell = new PdfPCell(phrase);
			cell.setBorder(Rectangle.NO_BORDER);
			cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
			total.addCell(cell);
			canvas.document().add(total);
		}
		for ( String[] note : section.notes() ) {
			if ( !note[0].isBlank() ) {
				Paragraph label = new Paragraph(note[0], canvas.font(canvas.bold, 10.5f, INK));
				label.setSpacingBefore(14);
				canvas.document().add(label);
			}
			Paragraph text = new Paragraph(note[1], canvas.font(canvas.face, 10, INK));
			text.setLeading(14);
			text.setSpacingBefore(note[0].isBlank() ? 16 : 3);
			canvas.document().add(text);
		}

	}

	// ---- headers ----

	/** Studio name small and colored, a large title, the dates, printed date and address on the right, an accent rule. */
	private static PdfPTable minimalHeader ( Studio studio, String title, String subtitle, String printed ) {

		PdfPTable header = new PdfPTable(studio.logo() == null ? new float[]{ 3, 2 } : new float[]{ 0.6f, 3, 2 });
		header.setWidthPercentage(100);
		if ( studio.logo() != null ) {
			PdfPCell logo = logo(studio.logo(), 40);
			logo.setRowspan(3);
			header.addCell(logo);
		}
		header.addCell(cell(studio.name().toUpperCase(), font(FontFactory.HELVETICA_BOLD, 10, Font.NORMAL, studio.accent()), Element.ALIGN_LEFT, 0, Rectangle.NO_BORDER));
		header.addCell(cell(printed, font(FontFactory.HELVETICA, 8, Font.NORMAL, SOFT), Element.ALIGN_RIGHT, 0, Rectangle.NO_BORDER));
		header.addCell(cell(title, font(FontFactory.HELVETICA_BOLD, 22, Font.NORMAL, INK), Element.ALIGN_LEFT, 0, Rectangle.NO_BORDER));
		header.addCell(cell(studio.address(), font(FontFactory.HELVETICA, 8, Font.NORMAL, SOFT), Element.ALIGN_RIGHT, 0, Rectangle.NO_BORDER));
		PdfPCell line = cell(subtitle, font(FontFactory.HELVETICA, 9, Font.NORMAL, SOFT), Element.ALIGN_LEFT, 0, Rectangle.BOTTOM);
		line.setColspan(2);
		line.setBorderColorBottom(studio.accent());
		line.setBorderWidthBottom(1.5f);
		line.setPaddingBottom(8);
		header.addCell(line);
		return header;

	}

	/** A centered letterhead (logo, name, address) over a double rule, then the title and dates. */
	private static PdfPTable classicHeader ( Studio studio, String title, String subtitle, String printed ) {

		PdfPTable header = new PdfPTable(1);
		header.setWidthPercentage(100);
		if ( studio.logo() != null ) {
			PdfPCell logo = logo(studio.logo(), 44);
			logo.setHorizontalAlignment(Element.ALIGN_CENTER);
			header.addCell(logo);
		}
		header.addCell(cell(studio.name(), font(FontFactory.TIMES_BOLD, 22, Font.NORMAL, INK), Element.ALIGN_CENTER, 0, Rectangle.NO_BORDER));
		PdfPCell address = cell(studio.address(), font(FontFactory.TIMES_ITALIC, 10, Font.NORMAL, SOFT), Element.ALIGN_CENTER, 0, Rectangle.BOTTOM);
		address.setBorderWidthBottom(0.8f);
		address.setPaddingBottom(8);
		header.addCell(address);
		PdfPCell gap = cell("", font(FontFactory.TIMES_ROMAN, 2, Font.NORMAL, INK), Element.ALIGN_CENTER, 0, Rectangle.BOTTOM);
		gap.setFixedHeight(3);
		gap.setBorderWidthBottom(0.3f);
		header.addCell(gap);
		PdfPCell name = cell(title, font(FontFactory.TIMES_BOLD, 15, Font.NORMAL, INK), Element.ALIGN_CENTER, 0, Rectangle.NO_BORDER);
		name.setPaddingTop(12);
		header.addCell(name);
		header.addCell(cell(String.join("  ·  ", List.of(subtitle == null ? "" : subtitle, printed).stream().filter(x -> !x.isBlank()).toList()),
			   font(FontFactory.TIMES_ITALIC, 10, Font.NORMAL, SOFT), Element.ALIGN_CENTER, 0, Rectangle.NO_BORDER));
		return header;

	}

	// ---- the table ----

	private static PdfPTable grid ( Report.Table table, String style, Color accent, String face, String bold, String italic, boolean spanish ) {

		boolean classic = CLASSIC.equals(style), band = BAND.equals(style);
		int columns = Math.max(1, table.headings().size());
		boolean[] numeric = numericColumns(table, columns);
		Color tint = blend(accent, Color.WHITE, 0.85), zebra = blend(accent, Color.WHITE, 0.95);

		PdfPTable grid = new PdfPTable(columns);
		grid.setWidthPercentage(100);
		try {
			grid.setWidths(widths(table, columns));
		} catch ( com.lowagie.text.DocumentException impossible ) { } // the widths always match the column count
		grid.setSpacingBefore(classic ? 14 : band ? 0 : 16);
		grid.setHeaderRows(1);

		for ( int i = 0; i < table.headings().size(); i++ ) {
			String heading = table.headings().get(i);
			PdfPCell cell;
			if ( band ) cell = cell(heading, font(bold, 9, Font.NORMAL, INK), align(numeric[i]), 7, Rectangle.NO_BORDER);
			else if ( classic ) cell = cell(heading, font(bold, 10, Font.NORMAL, INK), align(numeric[i]), 5, Rectangle.TOP | Rectangle.BOTTOM);
			else cell = cell(heading.toUpperCase(), font(bold, 7.5f, Font.NORMAL, SOFT), align(numeric[i]), 6, Rectangle.BOTTOM);
			if ( band ) cell.setBackgroundColor(tint);
			if ( classic ) {
				cell.setBorderWidthTop(0.8f);
				cell.setBorderWidthBottom(0.4f);
			} else if ( !band ) {
				cell.setBorderColorBottom(INK);
				cell.setBorderWidthBottom(1f);
			}
			grid.addCell(cell);
		}

		int stripe = 0;
		for ( Report.Table.Row row : table.rows() ) {
			if ( row.heading() != null ) {
				String text = row.heading().isBlank() ? "—" : row.heading();
				PdfPCell cell = band ? cell(text.toUpperCase(), font(bold, 8, Font.NORMAL, blend(accent, Color.WHITE, 0.25)), Element.ALIGN_LEFT, 7, Rectangle.NO_BORDER)
					   : cell(text, font(classic ? FontFactory.TIMES_BOLDITALIC : bold, 10, Font.NORMAL, classic ? INK : accent), Element.ALIGN_LEFT, 6, Rectangle.NO_BORDER);
				cell.setColspan(columns);
				cell.setPaddingTop(12);
				grid.addCell(cell);
				stripe = 0;
				continue;
			}
			for ( int i = 0; i < row.cells().size(); i++ ) {
				boolean low = row.low() != null && row.low().get(i);
				String fontFace = !classic && !band && i == 0 ? bold : face;
				PdfPCell cell = cell(row.cells().get(i), font(fontFace, classic ? 10.5f : 9.5f, Font.NORMAL, low ? RED : INK), align(numeric[i]), classic ? 4 : 6,
					   classic || band ? Rectangle.NO_BORDER : Rectangle.BOTTOM);
				if ( !classic && !band ) {
					cell.setBorderColorBottom(RULE);
					cell.setBorderWidthBottom(0.5f);
				}
				if ( band && stripe % 2 == 1 ) cell.setBackgroundColor(zebra);
				grid.addCell(cell);
			}
			stripe++;
		}

		if ( table.rows().isEmpty() ) {
			PdfPCell none = cell(spanish ? "No hay nada que mostrar." : "Nothing to show.", font(italic, 9, Font.NORMAL, SOFT), Element.ALIGN_LEFT, 6, Rectangle.NO_BORDER);
			none.setColspan(columns);
			grid.addCell(none);
		}
		if ( classic ) {
			PdfPCell end = cell("", font(face, 2, Font.NORMAL, INK), Element.ALIGN_LEFT, 0, Rectangle.TOP);
			end.setColspan(columns);
			end.setBorderWidthTop(0.8f);
			grid.addCell(end);
		}
		return grid;

	}

	/** Columns as wide as their longest text (within limits), so a long Item doesn't wrap beside a short Date. */
	private static float[] widths ( Report.Table table, int columns ) {

		float[] widths = new float[columns];
		for ( int i = 0; i < columns; i++ ) widths[i] = i < table.headings().size() ? table.headings().get(i).length() : 1;
		for ( Report.Table.Row row : table.rows() )
			if ( row.cells() != null ) for ( int i = 0; i < row.cells().size() && i < columns; i++ ) widths[i] = Math.max(widths[i], row.cells().get(i).length());
		for ( int i = 0; i < columns; i++ ) widths[i] = Math.clamp(widths[i], 6, 40);
		return widths;

	}

	/** A column is right-aligned when every filled cell reads as a number ($, % and commas allowed). */
	private static boolean[] numericColumns ( Report.Table table, int columns ) {

		boolean[] numeric = new boolean[columns];
		java.util.Arrays.fill(numeric, true);
		boolean[] any = new boolean[columns];
		for ( Report.Table.Row row : table.rows() ) {
			if ( row.cells() == null ) continue;
			for ( int i = 0; i < row.cells().size() && i < columns; i++ ) {
				String text = row.cells().get(i);
				if ( text == null || text.isBlank() ) continue;
				any[i] = true;
				if ( !text.strip().matches("[-\\u2212+]?\\$?[\\d,]+(\\.\\d+)?%?") ) numeric[i] = false;
			}
		}
		for ( int i = 0; i < columns; i++ ) numeric[i] &= any[i];
		return numeric;

	}

	// ---- small helpers ----

	private static Font font ( String face, float size, int style, Color color ) {

		return FontFactory.getFont(face, BaseFont.CP1252, true, size, style, color);

	}

	private static int align ( boolean numeric ) { return numeric ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT; }

	private static PdfPCell cell ( String text, Font font, int align, float padding, int border ) {

		PdfPCell cell = new PdfPCell(new Phrase(text == null ? "" : text, font));
		cell.setBorder(border);
		cell.setHorizontalAlignment(align);
		cell.setPadding(padding);
		return cell;

	}

	private static PdfPCell logo ( File file, float size ) {

		try {
			Image image = Image.getInstance(file.getPath());
			image.scaleToFit(size, size);
			PdfPCell cell = new PdfPCell(image, false);
			cell.setBorder(Rectangle.NO_BORDER);
			cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
			return cell;
		} catch ( Exception e ) {
			PdfPCell none = new PdfPCell(new Phrase(""));
			none.setBorder(Rectangle.NO_BORDER);
			return none; // a missing or unreadable logo shouldn't stop the report
		}

	}

	static Color blend ( Color color, Color with, double amount ) {

		return new Color((int) (color.getRed() + (with.getRed() - color.getRed()) * amount), (int) (color.getGreen() + (with.getGreen() - color.getGreen()) * amount),
			   (int) (color.getBlue() + (with.getBlue() - color.getBlue()) * amount));

	}

	/** Page numbers on every page; the studio band across the top of the first page of each section in that style. */
	private static final class Pages extends PdfPageEventHelper {

		private final boolean spanish;
		private final String face, title, printed, subtitle;
		private final Studio band;
		private PdfTemplate total;
		private boolean bandNext;

		Pages ( boolean spanish, String face, Studio band, String title, String printed, String subtitle ) {
			this.spanish = spanish;
			this.face = face;
			this.band = band;
			this.title = title;
			this.printed = printed;
			this.subtitle = subtitle;
			this.bandNext = band != null;
		}

		@Override
		public void onOpenDocument ( PdfWriter writer, Document document ) { total = writer.getDirectContent().createTemplate(40, 12); }

		@Override
		public void onStartPage ( PdfWriter writer, Document document ) {

			if ( !bandNext ) return;
			bandNext = false;
			document.setMargins(document.leftMargin(), document.rightMargin(), 50, document.bottomMargin()); // pages continuing a section have no band
			float width = document.getPageSize().getWidth(), top = document.getPageSize().getHeight(), height = 92;
			PdfContentByte under = writer.getDirectContentUnder();
			under.setColorFill(band.accent());
			under.rectangle(0, top - height, width, height);
			under.fill();

			PdfContentByte canvas = writer.getDirectContent();
			float x = document.left();
			if ( band.logo() != null ) {
				try {
					Image image = Image.getInstance(band.logo().getPath());
					image.scaleToFit(52, 52);
					image.setAbsolutePosition(x, top - height / 2 - image.getScaledHeight() / 2);
					canvas.addImage(image);
					x += image.getScaledWidth() + 12;
				} catch ( Exception ignored ) { } // a missing logo shouldn't stop the report
			}
			Color light = blend(band.accent(), Color.WHITE, 0.82);
			ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, new Phrase(band.name(), font(FontFactory.HELVETICA_BOLD, 18, Font.NORMAL, Color.WHITE)), x, top - 44, 0);
			ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, new Phrase(band.address(), font(FontFactory.HELVETICA, 9, Font.NORMAL, light)), x, top - 60, 0);
			float right = document.right();
			ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, new Phrase(title.toUpperCase(), font(FontFactory.HELVETICA_BOLD, 11, Font.NORMAL, Color.WHITE)), right, top - 42, 0);
			String line = (subtitle == null || subtitle.isBlank() ? "" : subtitle + "  ·  ") + printed;
			ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, new Phrase(line, font(FontFactory.HELVETICA, 8.5f, Font.NORMAL, light)), right, top - 58, 0);

		}

		@Override
		public void onEndPage ( PdfWriter writer, Document document ) {

			PdfContentByte canvas = writer.getDirectContent();
			String text = (spanish ? "Página " : "Page ") + writer.getPageNumber() + (spanish ? " de " : " of ");
			Font font = font(face, 8, Font.NORMAL, SOFT);
			float width = font.getBaseFont().getWidthPoint(text, 8);
			float x = (document.right() + document.left()) / 2 - width / 2, y = document.bottom() - 26;
			ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, new Phrase(text, font), x, y, 0);
			canvas.addTemplate(total, x + width, y);

		}

		@Override
		public void onCloseDocument ( PdfWriter writer, Document document ) {

			ColumnText.showTextAligned(total, Element.ALIGN_LEFT, new Phrase(String.valueOf(writer.getPageNumber() - 1), font(face, 8, Font.NORMAL, SOFT)), 0, 0, 0);

		}

	}

}
