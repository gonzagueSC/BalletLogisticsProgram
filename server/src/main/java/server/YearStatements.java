package server;

import Core.Databases.EntityMapper;
import Entities.TopLevelEntities.ConfigEntity;
import Entities.TopLevelEntities.StudentsRegistryEntity;
import Entities.TopLevelEntities.TuitionEntriesRegistry;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import io.javalin.http.Context;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static Core.Utilities.DataConstants.*;

/**
 * Year-end payment statements: every tuition payment a family made in a calendar year, per child, with the studio's
 * name, address and tax ID, for childcare tax credits and FSA claims. A payment voided later doesn't count. Families
 * get last year's in the portal from January 1 and an email when it's ready; staff with Finances print one for any
 * family and year, this year so far included.
 * shortcut: a child who moved families shows on their current family's statement with all the year's payments;
 * split by the date of the move if a studio needs it.
 */
final class YearStatements {

	private YearStatements () { }

	private static final String STAFF = "/students/families/{family}/statement", PARENT = "/parent/families/{family}/statement";

	record Payment( String student, LocalDate on, String method, long cents ) { }

	static void register ( Web.Site site ) {

		site.get(STAFF, ctx -> {
			if ( !Web.allowed(ctx, PERM_FINANCES) ) return;
			PostgresStore store = Uploads.store();
			Families.Family f = store == null || !ctx.pathParam("family").matches("\\d{1,18}") ? null : Families.find(store, Long.parseLong(ctx.pathParam("family")));
			Integer year = year(ctx, Core.Utilities.Chronos.today().getYear());
			if ( f == null || year == null ) Web.notFound(ctx);
			else send(ctx, f, year);
		});
		site.config().routes.get(PARENT, ParentPages.parentPage(site, false, ctx -> {
			Long family = ParentPages.ownFamily(ctx);
			if ( family == null ) return;
			Integer year = year(ctx, Core.Utilities.Chronos.today().getYear() - 1); // a finished year only
			if ( year == null ) Web.notFound(ctx);
			else send(ctx, Families.find(Uploads.store(), family), year);
		}));

	}

	/** ?year=, from 7 years back to latest; null when missing or out of range. */
	private static Integer year ( Context ctx, int latest ) {

		String y = ctx.queryParam("year");
		if ( y == null || !y.matches("\\d{4}") ) return null;
		int year = Integer.parseInt(y);
		return year > latest || year < latest - 7 ? null : year;

	}

	static String link ( long family, int year, boolean parent ) { return (parent ? PARENT : STAFF).replace("{family}", String.valueOf(family)) + "?year=" + year; }

	/** The year's payments by the family's students, by date; voided payments left out. */
	static List<Payment> payments ( Families.Family f, int year ) { return payments(f, paid(year)); }

	static List<Payment> payments ( Families.Family f, Map<String, List<Payment>> paid ) {

		List<Payment> list = new ArrayList<>();
		for ( String student : f.students() ) list.addAll(paid.getOrDefault(student, List.of()));
		list.sort(java.util.Comparator.comparing(Payment::on));
		return list;

	}

	/** Every student's payments in the year, voided ones left out, in two passes over the studio's entries. */
	static Map<String, List<Payment>> paid ( int year ) {

		TuitionEntriesRegistry entries = EntityMapper.get(TuitionEntriesRegistry.class);
		Set<String> voided = new HashSet<>();
		for ( String e : entries.getOrderedIDs() ) if ( VOID.equals(entries.kind(e)) && entries.getFieldValue(e, LINK) != null ) voided.add(entries.getFieldValue(e, LINK));
		Map<String, List<Payment>> paid = new HashMap<>();
		for ( String e : entries.getOrderedIDs() )
			if ( PAYMENT.equals(entries.kind(e)) && entries.date(e).getYear() == year && !voided.contains(e) ) {
				String student = entries.getFieldValue(e, STUDENT), method = entries.getFieldValue(e, METHOD);
				paid.computeIfAbsent(student, k -> new ArrayList<>()).add(new Payment(student, entries.date(e), method == null ? "" : method, Math.round(entries.amount(e) * 100)));
			}
		return paid;

	}

	private static void send ( Context ctx, Families.Family f, int year ) throws Exception {

		ctx.contentType("application/pdf").header("Content-Disposition", "attachment; filename=\"payments-" + year + ".pdf\"").result(pdf(f, year));

	}

	static byte[] pdf ( Families.Family f, int year ) throws Exception {

		ConfigEntity config = EntityMapper.get(ConfigEntity.class);
		StudentsRegistryEntity students = EntityMapper.get(StudentsRegistryEntity.class);
		List<Payment> payments = payments(f, year);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Document document = new Document(PageSize.LETTER, 60, 60, 60, 60);
		PdfWriter.getInstance(document, out);
		document.open();
		Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16), head = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11), text = FontFactory.getFont(FontFactory.HELVETICA, 11);
		document.add(new Paragraph(config.studioName(), head));
		if ( !config.studioAddress().isBlank() ) document.add(new Paragraph(config.studioAddress(), text));
		if ( !config.taxID().isBlank() ) document.add(new Paragraph("Tax ID: " + config.taxID(), text));
		document.add(new Paragraph(" ", text));
		document.add(new Paragraph("Payment statement for " + year, title));
		document.add(new Paragraph("Family: " + FamilyPages.name(f), text));
		document.add(new Paragraph("Every tuition payment received from January 1 to December 31, " + year + ", by child.", text));
		document.add(new Paragraph(" ", text));
		long total = 0;
		for ( String student : f.students() ) {
			List<Payment> mine = payments.stream().filter(p -> p.student().equals(student)).toList();
			if ( mine.isEmpty() ) continue;
			document.add(new Paragraph(students.getDisplay(student), head));
			PdfPTable table = new PdfPTable(new float[]{ 2, 3, 2 });
			table.setWidthPercentage(100);
			long sum = 0;
			for ( Payment p : mine ) {
				table.addCell(new Paragraph(p.on().format(StudentPages.DAY), text));
				table.addCell(new Paragraph(p.method(), text));
				table.addCell(new Paragraph(Ledger.money(p.cents()), text));
				sum += p.cents();
			}
			table.addCell(new Paragraph("", text));
			table.addCell(new Paragraph("Total for " + students.getDisplay(student), head));
			table.addCell(new Paragraph(Ledger.money(sum), head));
			document.add(table);
			document.add(new Paragraph(" ", text));
			total += sum;
		}
		if ( payments.isEmpty() ) document.add(new Paragraph("No payments were received in " + year + ".", text));
		document.add(new Paragraph("Total paid in " + year + ": " + Ledger.money(total), head));
		document.add(new Paragraph(" ", text));
		document.add(new Paragraph("Made " + Core.Utilities.Chronos.today().format(StudentPages.DAY) + ". Payments voided later are not included.", text));
		document.close();
		return out.toByteArray();

	}

	// ---- the January email ----

	static void hourly ( StudioDirectory studios, Function<String, String> origin ) throws Exception {

		studios.each("Year-end statements", ( store, key ) -> email(store, Core.Utilities.Chronos.today(), origin.apply(key)));

	}

	/**
	 * In January, once per studio and year: tells each family that paid in the year that its statement is in the
	 * portal. Marked done after the emails are queued; each email is queued once, so a run cut short is finished next hour.
	 */
	static void email ( PostgresStore store, LocalDate today, String origin ) throws Exception {

		int year = today.getYear() - 1;
		if ( today.getMonthValue() != 1 || !Sql.rows(store, "select 1 from statement_years where studio_id = {studio} and year = ?", year).isEmpty() ) return;
		String studio = EntityMapper.get(ConfigEntity.class).studioName();
		Map<String, List<Payment>> paid = paid(year);
		for ( Families.Family f : Families.all(store) ) {
			if ( payments(f, paid).isEmpty() ) continue;
			List<String> told = new ArrayList<>();
			for ( String student : f.students() )
				for ( String parent : ParentPages.parents().parentsOf(student) ) {
					String email = ParentPages.parents().getFieldValue(parent, EMAIL);
					if ( told.contains(parent) || !ParentPages.parents().isActive(parent) || !Mail.isAddress(email) ) continue;
					told.add(parent);
					Mail.queue(store, studio, new Mail.Message(email, null, "Your " + year + " payment statement", "Hello,\n\nYour statement of the payments you made to " + studio + " in " + year
						   + " is ready, with the studio's tax ID, for childcare tax credits or FSA claims.\n\nDownload it: " + origin + link(f.id(), year, true) + "\n"), "statement:" + year + ":" + f.id() + ":" + parent);
				}
		}
		Sql.update(store, "insert into statement_years (studio_id, year) values ({studio}, ?) on conflict do nothing", year);

	}

}
