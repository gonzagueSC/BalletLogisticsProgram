package Reports;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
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

/**
 * Writes every report the same way: Letter paper (landscape when the table is wide), the studio's name and address
 * with the report's title and print date at the top, the table with its headings repeated on each page, group
 * headings, light row shading, and "Page x of y" at the bottom. Built-in Helvetica covers Spanish accents.
 */
public final class PdfReport {

	private static final Color INK = new Color(0x22, 0x22, 0x22), RULE = new Color(0xBB, 0xBB, 0xBB),
		   HEAD = new Color(0xE6, 0xE6, 0xE6), GROUP = new Color(0xF2, 0xF2, 0xF2), STRIPE = new Color(0xFA, 0xFA, 0xFA);

	private PdfReport () { }

	private static Font font ( float size, int style ) {

		return FontFactory.getFont(FontFactory.HELVETICA, BaseFont.CP1252, true, size, style, INK);

	}

	public static void write ( File file, String studio, String address, String title, String subtitle, Report.Table table, boolean spanish ) throws IOException {

		boolean wide = table.headings().size() > 6;
		Document document = new Document(wide ? PageSize.LETTER.rotate() : PageSize.LETTER, 42, 42, 42, 48);
		try ( FileOutputStream out = new FileOutputStream(file) ) {

			PdfWriter writer = PdfWriter.getInstance(document, out);
			writer.setPageEvent(new PageNumbers(spanish));
			document.addTitle(title);
			document.open();

			PdfPTable header = new PdfPTable(new float[]{ 3, 2 });
			header.setWidthPercentage(100);
			header.addCell(plain(studio, font(15, Font.BOLD), Element.ALIGN_LEFT));
			header.addCell(plain(title, font(13, Font.BOLD), Element.ALIGN_RIGHT));
			header.addCell(plain(address, font(9, Font.NORMAL), Element.ALIGN_LEFT));
			header.addCell(plain((spanish ? "Impreso " : "Printed ") + LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd/yyyy")),
				   font(9, Font.NORMAL), Element.ALIGN_RIGHT));
			document.add(header);

			if ( subtitle != null && !subtitle.isBlank() ) {
				Paragraph line = new Paragraph(subtitle, font(9, Font.ITALIC));
				line.setSpacingBefore(4);
				document.add(line);
			}

			PdfPTable grid = new PdfPTable(Math.max(1, table.headings().size()));
			grid.setWidthPercentage(100);
			grid.setSpacingBefore(10);
			grid.setHeaderRows(1);
			for ( String heading : table.headings() ) {
				PdfPCell cell = cell(heading, font(9, Font.BOLD));
				cell.setBackgroundColor(HEAD);
				grid.addCell(cell);
			}
			int stripe = 0;
			for ( Report.Table.Row row : table.rows() ) {
				if ( row.heading() != null ) {
					PdfPCell cell = cell(row.heading().isBlank() ? "—" : row.heading(), font(10, Font.BOLD));
					cell.setColspan(table.headings().size());
					cell.setBackgroundColor(GROUP);
					cell.setPaddingTop(6);
					grid.addCell(cell);
					stripe = 0;
					continue;
				}
				for ( String text : row.cells() ) {
					PdfPCell cell = cell(text, font(9, Font.NORMAL));
					if ( stripe % 2 == 1 ) cell.setBackgroundColor(STRIPE);
					grid.addCell(cell);
				}
				stripe++;
			}
			if ( table.rows().isEmpty() ) {
				PdfPCell none = cell(spanish ? "No hay nada que mostrar." : "Nothing to show.", font(9, Font.ITALIC));
				none.setColspan(Math.max(1, table.headings().size()));
				grid.addCell(none);
			}
			document.add(grid);

			Paragraph count = new Paragraph((spanish ? "Total: " : "Total: ") + table.count(), font(9, Font.NORMAL));
			count.setSpacingBefore(6);
			document.add(count);
			document.close(); // before the file stream closes, or the end of the PDF is never written

		} catch ( com.lowagie.text.DocumentException e ) {
			throw new IOException(e);
		} finally {
			if ( document.isOpen() ) document.close();
		}

	}

	private static PdfPCell plain ( String text, Font font, int align ) {

		PdfPCell cell = new PdfPCell(new Phrase(text == null ? "" : text, font));
		cell.setBorder(Rectangle.NO_BORDER);
		cell.setHorizontalAlignment(align);
		cell.setPaddingBottom(2);
		return cell;

	}

	private static PdfPCell cell ( String text, Font font ) {

		PdfPCell cell = new PdfPCell(new Phrase(text == null ? "" : text, font));
		cell.setBorderColor(RULE);
		cell.setBorderWidth(0.5f);
		cell.setPadding(4);
		return cell;

	}

	/** "Page 2 of 5": the total is written into a placeholder once the last page is done. */
	private static final class PageNumbers extends PdfPageEventHelper {

		private final boolean spanish;
		private PdfTemplate total;

		PageNumbers ( boolean spanish ) { this.spanish = spanish; }

		@Override
		public void onOpenDocument ( PdfWriter writer, Document document ) { total = writer.getDirectContent().createTemplate(40, 12); }

		@Override
		public void onEndPage ( PdfWriter writer, Document document ) {

			PdfContentByte canvas = writer.getDirectContent();
			String text = (spanish ? "Página " : "Page ") + writer.getPageNumber() + (spanish ? " de " : " of ");
			Font font = font(8, Font.NORMAL);
			float width = font.getBaseFont().getWidthPoint(text, 8);
			float x = (document.right() + document.left()) / 2 - width / 2, y = document.bottom() - 24;
			ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, new Phrase(text, font), x, y, 0);
			canvas.addTemplate(total, x + width, y);

		}

		@Override
		public void onCloseDocument ( PdfWriter writer, Document document ) {

			ColumnText.showTextAligned(total, Element.ALIGN_LEFT, new Phrase(String.valueOf(writer.getPageNumber() - 1), font(8, Font.NORMAL)), 0, 0, 0);

		}

	}

}
