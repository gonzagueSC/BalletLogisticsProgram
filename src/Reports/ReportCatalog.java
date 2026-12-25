package Reports;

import Core.Databases.EntityMapper;
import Entities.ObjectEntities.ProductionEntity;
import Entities.TopLevelEntities.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static Core.Utilities.DataConstants.*;

/** Every printable table. A new report is one more entry here; the print screen and PDF writer handle the rest. */
public final class ReportCatalog {

	private ReportCatalog () { }

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM/dd/yyyy");

	/** Choices that point at a record read "Label · ID"; this gets the ID back. */
	public static String idOf ( String choice ) { return choice == null || !choice.contains(" · ") ? choice : choice.substring(choice.lastIndexOf(" · ") + 3); }

	// ---- shared readers ----

	private record Student( String id, String[] info, String rank ) { }

	private static List<Student> students () {

		StudentsRegistryEntity registry = EntityMapper.get(StudentsRegistryEntity.class);
		List<Student> all = new ArrayList<>();
		for ( String id : registry.getOrderedIDs() ) {
			try {
				var student = registry.getStudent(id);
				Object rank = student.getFieldValue(COMPANY_RANK);
				all.add(new Student(id, student.getInfo(), rank == null || String.valueOf(rank).isBlank() ? "" : String.valueOf(rank)));
			} catch ( Exception e ) {
				Core.Utilities.AppError.log(e); // one unreadable student shouldn't stop a report
			}
		}
		return all;

	}

	private static String day ( String iso ) {

		try {
			return LocalDate.parse(iso).format(DAY);
		} catch ( Exception e ) {
			return iso == null || "-1".equals(iso) ? "" : iso;
		}

	}

	private static String age ( String iso ) {

		try {
			return String.valueOf(Period.between(LocalDate.parse(iso), Core.Utilities.Chronos.today()).getYears());
		} catch ( Exception e ) {
			return "";
		}

	}

	private static String blank ( String value ) { return value == null || "-1".equals(value) ? "" : value; }

	private static boolean any ( String filter ) { return filter == null || filter.isBlank(); }

	private static LocalDate date ( Map<String, String> filters, String key, LocalDate fallback ) {

		try {
			return any(filters.get(key)) ? fallback : Core.Utilities.Chronos.getStandardizedDate(filters.get(key));
		} catch ( Exception e ) {
			return fallback;
		}

	}

	/** "11/01/2026 to 11/30/2026", using the same defaults the rows do. */
	private static String range ( Map<String, String> f, int defaultDays, boolean spanish ) {

		LocalDate to = date(f, "to", Core.Utilities.Chronos.today()), from = date(f, "from", to.minusDays(defaultDays));
		return from.format(DAY) + (spanish ? " a " : " to ") + to.format(DAY);

	}

	/** Compliance under this prints in red on the attendance report. */
	public static final int LOW_COMPLIANCE = 75;

	/** Every role in every production, for the Roles filters. */
	private static List<String> allRoles () {

		ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
		return productions.getAllProductions().stream().flatMap(p -> productions.read(p, x -> x.getAllRoles(), List.<String>of()).stream()).distinct().sorted().toList();

	}

	private static String hours ( double hours ) { return hours == Math.rint(hours) ? String.valueOf((long) hours) : String.format("%.1f", hours); }

	private static List<String> levels () { return EntityMapper.get(LevelsRegistry.class).getAllLevelNames(); }

	private static List<String> studentChoices () {

		StudentsRegistryEntity registry = EntityMapper.get(StudentsRegistryEntity.class);
		return registry.getOrderedIDs().stream().map(id -> registry.getDisplay(id) + " · " + id).toList();

	}

	private static <T> Report<T> studentColumns ( Report<T> report, java.util.function.Function<T, Student> of ) {

		return report
			   .column("last", "Last Name", "Apellido", r -> of.apply(r).info()[1])
			   .column("first", "First Name", "Nombre", r -> of.apply(r).info()[0])
			   .column("level", "Level", "Nivel", r -> of.apply(r).info()[2]);

	}

	// ---- the reports ----

	private static final String[] SPANISH_MEASUREMENTS = { "Altura", "Contorno", "Cintura", "Cadera", "Busto/Pecho", "Entrepierna",
		   "Largo de Manga", "Cuello", "Largo de Espalda", "Talla de Zapato" };

	public static final Map<String, Report<?>> REPORTS = new LinkedHashMap<>();

	public static final String HIDE_PLACE = "Hide place", SHOW_PLACE = "Show place", EVERYONE = "Everyone", OWING = "Only students who owe";

	private static final Map<String, String> SPANISH_ENTRIES = Map.of(STARTING, "Saldo inicial", PAYMENT, "Pago", CLASS_CHARGE, "Clase", STUDIO_CHARGE, "Reserva de estudio",
		   VOID, "Pago anulado", ADJUSTMENT, "Ajuste", REFUND, "Reembolso de estudio", "Cash", "efectivo", "Check", "cheque", "Card", "tarjeta");


	static {

		Report<Student> students = new Report<Student>("students", "Student List", "Lista de Estudiantes", PERM_STUDENTS, f -> students().stream()
			   .filter(s -> Report.allows(f, "level", s.info()[2]))
			   .filter(s -> Report.allows(f, "status", s.info()[10]))
			   .filter(s -> Report.allows(f, "rank", s.rank().isEmpty() ? "No rank" : s.rank()))
			   .toList())
			   .choice("level", "Level", "Nivel", ReportCatalog::levels)
			   .choice("status", "Status", "Estado", () -> List.of("ACTIVE", "INACTIVE", "MEDICAL LEAVE"))
			   .choice("rank", "Company Rank", "Rango", () -> Stream.concat(Stream.of("No rank"), EntityMapper.get(CompanyRanksRegistry.class).names().stream()).toList());
		studentColumns(students, s -> s)
			   .column("birth", "Date of Birth", "Fecha de Nacimiento", s -> day(s.info()[6]))
			   .column("age", "Age", "Edad", s -> age(s.info()[6]))
			   .column("gender", "Gender", "Género", s -> blank(s.info()[7]))
			   .column("email", "Email", "Correo", s -> blank(s.info()[3]))
			   .column("phone", "Phone", "Teléfono", s -> blank(s.info()[4]))
			   .column("joined", "Date Joined", "Fecha de Ingreso", s -> day(s.info()[8]))
			   .column("status", "Status", "Estado", s -> blank(s.info()[10]))
			   .column("rank", "Company Rank", "Rango", Student::rank)
			   .column("address", "Address", "Dirección", s -> blank(s.info()[9]))
			   .defaults(List.of("last", "first", "level", "age", "phone"), "last", null);
		REPORTS.put(students.key, students);

		Report<Student> medical = new Report<Student>("medical", "Medical Conditions", "Condiciones Médicas", PERM_STUDENTS, f -> students().stream()
			   .filter(s -> !blank(s.info()[5]).isBlank() && !"none".equalsIgnoreCase(s.info()[5].strip()))
			   .filter(s -> Report.allows(f, "level", s.info()[2]))
			   .toList())
			   .choice("level", "Level", "Nivel", ReportCatalog::levels);
		studentColumns(medical, s -> s)
			   .column("condition", "Medical Conditions", "Condiciones Médicas", s -> s.info()[5])
			   .column("birth", "Date of Birth", "Fecha de Nacimiento", s -> day(s.info()[6]))
			   .column("phone", "Phone", "Teléfono", s -> blank(s.info()[4]))
			   .column("email", "Email", "Correo", s -> blank(s.info()[3]))
			   .defaults(List.of("last", "first", "condition", "phone"), "last", "level");
		REPORTS.put(medical.key, medical);

		record Attendance( Student student, double classes, double hours, double compliance ) { }
		Report<Attendance> attendance = new Report<Attendance>("attendance", "Attendance Report", "Reporte de Asistencia", PERM_ATTENDANCE, f -> {
			LocalDate to = date(f, "to", Core.Utilities.Chronos.today()), from = date(f, "from", to.minusDays(30));
			List<Attendance> rows = new ArrayList<>();
			for ( Student s : students() ) {
				if ( !Report.allows(f, "level", s.info()[2]) ) continue;
				try {
					long classes = AttendanceRegistry.visits(from, to, s.id()).stream().filter(v -> !"Open Practice".equals(v.className())).count();
					rows.add(new Attendance(s, classes, AttendanceRegistry.getHoursOverRange(from, to, s.id()),
						   AttendanceRegistry.getComplianceScoreOverRange(from, to, s.id())));
				} catch ( Exception e ) {
					Core.Utilities.AppError.log(e);
				}
			}
			return rows;
		})
			   .typed("from", "From", "Desde")
			   .typed("to", "To", "Hasta")
			   .choice("level", "Level", "Nivel", ReportCatalog::levels)
			   .note(( f, es ) -> range(f, 30, es));
		studentColumns(attendance, Attendance::student)
			   .column("classes", "Classes Attended", "Clases Asistidas", a -> hours(a.classes()))
			   .column("hours", "Hours", "Horas", a -> hours(a.hours()))
			   .column("compliance", "Compliance", "Cumplimiento", a -> Math.round(a.compliance()) + "%")
			   .low(v -> Integer.parseInt(v.replace("%", "")) < LOW_COMPLIANCE)
			   .defaults(List.of("last", "first", "classes", "hours", "compliance"), "last", "level");
		REPORTS.put(attendance.key, attendance);

		Report<AttendanceRegistry.Visit> history = new Report<AttendanceRegistry.Visit>("history", "Attendance History", "Historial de Asistencia", PERM_ATTENDANCE, f -> {
			LocalDate to = date(f, "to", Core.Utilities.Chronos.today()), from = date(f, "from", to.minusDays(90));
			List<AttendanceRegistry.Visit> visits = new ArrayList<>();
			for ( String student : Report.picked(f, "student") ) { // nobody picked: nothing to show, unlike other filters
				try {
					visits.addAll(AttendanceRegistry.visits(from, to, idOf(student)));
				} catch ( Exception e ) {
					Core.Utilities.AppError.log(e);
				}
			}
			return visits;
		})
			   .choice("student", "Student", "Estudiante", ReportCatalog::studentChoices)
			   .typed("from", "From", "Desde")
			   .typed("to", "To", "Hasta")
			   .note(( f, es ) -> range(f, 90, es))
			   .column("student", "Student", "Estudiante", v -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay(v.studentID()))
			   .column("date", "Date", "Fecha", v -> v.date().format(DAY))
			   .column("class", "Class", "Clase", AttendanceRegistry.Visit::className)
			   .column("in", "In", "Entrada", v -> time(v.in()))
			   .column("out", "Out", "Salida", v -> time(v.out()))
			   .column("hours", "Hours", "Horas", v -> v.in() == null || v.out() == null ? "" : hours(v.minutes() / 60.0))
			   .column("marks", "Marks", "Marcas", v -> String.join(", ", v.marks()))
			   .defaults(List.of("date", "class", "in", "out", "hours", "marks"), "date", null);
		REPORTS.put(history.key, history);

		Report<String> inventory = new Report<String>("costumes", "Costume Inventory", "Inventario de Vestuario", PERM_PRODUCTIONS, f -> costumes().getOrderedIDs().stream()
			   .filter(id -> Report.allows(f, "type", costumes().getFieldValue(id, TYPE)))
			   .toList())
			   .choice("type", "Piece Type", "Tipo de Pieza", () -> EntityMapper.get(PieceTypesRegistry.class).getTypeNames())
			   .column("id", "Costume ID", "ID", id -> id)
			   .column("name", "Name", "Nombre", id -> String.valueOf(blankOf(costumes().getFieldValue(id, NAME))))
			   .column("type", "Type", "Tipo", id -> String.valueOf(blankOf(costumes().getFieldValue(id, TYPE))))
			   .column("assigned", "Assigned To", "Asignado a", id -> String.join("; ", costumes().whereAssigned(id)))
			   .column("notes", "Notes", "Notas", id -> String.valueOf(blankOf(costumes().getFieldValue(id, NOTES))));
		for ( int i = 0; i < MEASUREMENT_FIELDS.length; i++ ) {
			var field = MEASUREMENT_FIELDS[i];
			inventory.column("m" + i, MEASUREMENT_LABELS[i], SPANISH_MEASUREMENTS[i], id -> String.valueOf(blankOf(costumes().getFieldValue(id, field))));
		}
		inventory.defaults(List.of("id", "name", "type", "assigned"), "id", null);
		REPORTS.put(inventory.key, inventory);

		record Assignment( String production, String id, Entities.ObjectEntities.ProductionCostumesRegistry registry ) { }
		Report<Assignment> assigned = new Report<Assignment>("costume-assignments", "Costume Assignments", "Vestuario Asignado", PERM_PRODUCTIONS, f -> {
			List<Assignment> rows = new ArrayList<>();
			ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
			for ( String production : productions.getAllProductions() ) {
				if ( !Report.allows(f, "production", production) ) continue;
				var registry = productions.read(production, ProductionEntity::getCostumeAssignments, null);
				if ( registry == null ) continue;
				for ( String id : registry.getOrderedIDs() )
					if ( Report.allows(f, "status", registry.getFieldValue(id, COSTUME_STATUS)) && Report.allows(f, "role", registry.getFieldValue(id, ROLE)) )
						rows.add(new Assignment(production, id, registry));
			}
			return rows;
		})
			   .choice("production", "Production", "Producción", () -> EntityMapper.get(ProductionsRegistryEntity.class).getAllProductions())
			   .choice("status", "Status", "Estado", () -> List.of(COSTUME_STATUSES))
			   .choice("role", "Role", "Papel", ReportCatalog::allRoles)
			   .column("production", "Production", "Producción", Assignment::production)
			   .column("role", "Role", "Papel", a -> a.registry().getFieldValue(a.id(), ROLE))
			   .column("dancer", "Dancer", "Bailarín(a)", a -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay(a.registry().getFieldValue(a.id(), STUDENT)))
			   .column("costume", "Costume", "Vestuario", a -> {
				   String id = a.registry().getFieldValue(a.id(), COSTUME);
				   return costumes().idTaken(id) ? costumes().label(id) : id;
			   })
			   .column("status", "Status", "Estado", a -> a.registry().getFieldValue(a.id(), COSTUME_STATUS))
			   .column("notes", "Fitting Notes", "Notas de Prueba", a -> String.valueOf(blankOf(a.registry().getFieldValue(a.id(), NOTES))))
			   .defaults(List.of("role", "dancer", "costume", "status", "notes"), "dancer", "production");
		REPORTS.put(assigned.key, assigned);

		record Casting( String production, String role, String student ) { }
		Report<Casting> casting = new Report<Casting>("casting", "Casting List", "Lista de Reparto", PERM_PRODUCTIONS, f -> {
			List<Casting> rows = new ArrayList<>();
			ProductionsRegistryEntity productions = EntityMapper.get(ProductionsRegistryEntity.class);
			for ( String production : productions.getAllProductions() ) {
				if ( !Report.allows(f, "production", production) ) continue;
				for ( String role : productions.read(production, p -> p.getAllRoles(), List.<String>of()) ) {
					if ( !Report.allows(f, "role", role) ) continue;
					for ( String student : productions.read(production, p -> p.getStudentsByRole(role), new String[0]) ) rows.add(new Casting(production, role, student));
				}
			}
			return rows;
		})
			   .choice("production", "Production", "Producción", () -> EntityMapper.get(ProductionsRegistryEntity.class).getAllProductions())
			   .choice("role", "Role", "Papel", ReportCatalog::allRoles)
			   .column("production", "Production", "Producción", Casting::production)
			   .column("role", "Role", "Papel", Casting::role)
			   .column("dancer", "Dancer", "Bailarín(a)", c -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay(c.student()))
			   .column("casts", "Casts", "Elencos", c -> String.join(", ", EntityMapper.get(ProductionsRegistryEntity.class)
					  .read(c.production(), p -> p.getCastsByStudentRole(c.student(), c.role()), new String[0])))
			   .defaults(List.of("dancer", "casts"), "dancer", "role");
		REPORTS.put(casting.key, casting);

		Report<String> results = new Report<String>("auditions", "Audition Results", "Resultados de Audición", PERM_AUDITIONS,
			   f -> any(f.get("audition")) ? List.of() : scores().ranked(idOf(Report.picked(f, "audition").getFirst())))
			   .one("audition", "Audition", "Audición", () -> auditions().newestFirst().stream().map(id -> auditions().label(id) + " · " + id).toList())
			   .column("place", "Place", "Lugar", row -> String.valueOf(scores().place(row)))
			   .column("dancer", "Dancer", "Bailarín(a)", row -> EntityMapper.get(StudentsRegistryEntity.class).getDisplay(scores().getFieldValue(row, STUDENT)))
			   .column("total", "Total", "Total", row -> hours(scores().total(row)) + " / " + auditions().maxTotal(scores().getFieldValue(row, AUDITION)))
			   .column("scores", "Scores", "Puntuaciones", row -> {
				   var mine = scores().scores(row);
				   return String.join(" · ", auditions().rubric(scores().getFieldValue(row, AUDITION)).stream()
						  .map(c -> c.name() + " " + (mine.containsKey(c.name()) ? hours(mine.get(c.name())) : "–")).toList());
			   })
			   .column("rank", "Company Rank", "Rango", row -> {
				   try {
					   String rank = AuditionScoresRegistry.rankOf(scores().getFieldValue(row, STUDENT));
					   return rank == null ? "" : rank;
				   } catch ( Exception e ) {
					   return "";
				   }
			   })
			   .defaults(List.of("place", "dancer", "total", "scores"), "place", null);
		REPORTS.put(results.key, results);

		// one page per published result, for families: scores with what they mean, and each judge's notes as Judge A, B…
		record Mark( String row, String category, String score, String meaning ) { }
		Report<Mark> resultPages = new Report<Mark>("audition-pages", "Audition Feedback", "Comentarios de Audición", PERM_AUDITIONS, f -> {
			if ( any(f.get("audition")) ) return List.of();
			String audition = idOf(Report.picked(f, "audition").getFirst());
			if ( !auditions().isPublished(audition) ) return List.of();
			List<Mark> rows = new ArrayList<>();
			for ( String row : scores().ranked(audition) ) {
				if ( !pickedStudent(f, scores().getFieldValue(row, STUDENT)) ) continue;
				Map<String, Double> mine = scores().scores(row);
				for ( AuditionsRegistry.Category c : auditions().rubric(audition) ) {
					Double score = mine.get(c.name());
					AuditionsRegistry.Band band = score == null ? null : c.bandFor(score);
					rows.add(new Mark(row, c.name(), (score == null ? "–" : hours(score)) + " / " + c.max(), band == null ? "" : band.text()));
				}
			}
			return rows;
		})
			   .one("audition", "Audition", "Audición", () -> auditions().newestFirst().stream().filter(auditions()::isPublished).map(id -> auditions().label(id) + " · " + id).toList())
			   .choice("student", "Student", "Estudiante", ReportCatalog::studentChoices)
			   .option("place", "Place", "Lugar", HIDE_PLACE, SHOW_PLACE)
			   .column("category", "Category", "Categoría", Mark::category)
			   .column("score", "Score", "Puntuación", Mark::score)
			   .column("meaning", "What It Means", "Significado", Mark::meaning)
			   .defaults(List.of("category", "score", "meaning"), null, null)
			   .perPage(Mark::row, ( rows, f, es ) -> {
				   String row = rows.getFirst().row(), audition = scores().getFieldValue(row, AUDITION);
				   List<String[]> facts = new ArrayList<>(); // the audition itself is already under the title
				   if ( Report.picked(f, "place").contains(SHOW_PLACE) )
					   facts.add(new String[]{ es ? "Lugar" : "Place", scores().place(row) + (es ? " de " : " of ") + scores().ranked(audition).size() });
				   List<String[]> notes = new ArrayList<>();
				   List<String> judges = auditions().judges(audition);
				   for ( int i = 0; i < judges.size(); i++ ) {
					   String note = scores().comments(row).get(judges.get(i));
					   if ( note != null && !note.isBlank() ) notes.add(new String[]{ (es ? "Juez " : "Judge ") + (char) ('A' + i), note.strip() });
				   }
				   return new Report.Section(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(scores().getFieldValue(row, STUDENT)), facts,
						  new String[]{ "Total", hours(scores().total(row)) + " / " + auditions().maxTotal(audition) }, notes);
			   });
		REPORTS.put(resultPages.key, resultPages);

		// a statement per student: the balance carried in, every entry in the dates picked, and what's due
		record Line( String student, LocalDate date, String item, double amount, double after ) { }
		Report<Line> statements = new Report<Line>("statements", "Tuition Statement", "Estado de Cuenta", PERM_FINANCES, ( f, es ) -> {
			LocalDate to = date(f, "to", Core.Utilities.Chronos.today()), from = date(f, "from", to.minusDays(30));
			boolean owingOnly = Report.picked(f, "who").contains(OWING);
			List<Line> rows = new ArrayList<>();
			for ( Student s : students() ) {
				if ( !pickedStudent(f, s.id()) || !Report.allows(f, "level", s.info()[2]) ) continue;
				double carried = 0;
				List<String> inRange = new ArrayList<>();
				for ( String id : entries().forStudent(s.id()) ) {
					if ( entries().date(id).isBefore(from) ) carried += entries().amount(id);
					else if ( !entries().date(id).isAfter(to) ) inRange.add(id);
				}
				double closing = carried + inRange.stream().mapToDouble(entries()::amount).sum();
				if ( Math.abs(carried) < 0.005 && inRange.isEmpty() || owingOnly && closing > -0.005 ) continue;
				double running = carried;
				rows.add(new Line(s.id(), from, es ? "Saldo anterior" : "Previous balance", 0, carried));
				for ( String id : inRange ) rows.add(new Line(s.id(), entries().date(id), entryText(entries(), id, es), entries().amount(id), running += entries().amount(id)));
			}
			return rows;
		})
			   .choice("student", "Student", "Estudiante", ReportCatalog::studentChoices)
			   .choice("level", "Level", "Nivel", ReportCatalog::levels)
			   .option("who", "Who", "Quién", EVERYONE, OWING)
			   .typed("from", "From", "Desde")
			   .typed("to", "To", "Hasta")
			   .text("message", "Message", "Mensaje")
			   .note(( f, es ) -> range(f, 30, es))
			   .column("date", "Date", "Fecha", l -> l.date().format(DAY))
			   .column("item", "Item", "Concepto", Line::item)
			   .column("charge", "Charge", "Cargo", l -> l.amount() < 0 ? TuitionEntriesRegistry.money(-l.amount()) : "")
			   .column("payment", "Payment", "Pago", l -> l.amount() > 0 ? TuitionEntriesRegistry.money(l.amount()) : "")
			   .column("balance", "Balance", "Saldo", l -> TuitionEntriesRegistry.money(Math.abs(l.after()) < 0.005 ? 0 : -l.after())) // owed prints positive, as statements do
			   .defaults(List.of("date", "item", "charge", "payment", "balance"), null, null)
			   .perPage(Line::student, ( rows, f, es ) -> {
				   double closing = rows.getLast().after();
				   String total = closing > 0.005 ? (es ? "Saldo a favor" : "Credit") : (es ? "Saldo pendiente" : "Balance due");
				   String message = f.get("message");
				   return new Report.Section(EntityMapper.get(StudentsRegistryEntity.class).getDisplay(rows.getFirst().student()),
						  List.of(), // the dates are already under the title
						  new String[]{ total, TuitionEntriesRegistry.money(Math.abs(closing) < 0.005 ? 0 : Math.abs(closing)) },
						  message == null || message.isBlank() ? List.of() : List.<String[]>of(new String[]{ "", message.strip() }));
			   });
		REPORTS.put(statements.key, statements);

		Report<PdfSchedule.Slot> schedule = new Report<PdfSchedule.Slot>("schedule", "Schedule", "Horario", PERM_SCHEDULES, PdfSchedule::slots)
			   .option("view", "View", "Vista", PdfSchedule.WEEK, PdfSchedule.MONTH, PdfSchedule.DAY)
			   .typed("date", "Date", "Fecha")
			   .choice("campus", "Campus", "Sede", () -> PdfSchedule.campusNames.get())
			   .choice("room", "Studio", "Estudio", () -> EntityMapper.get(StudiosRegistry.class).getAllStudioNames())
			   .choice("level", "Level", "Nivel", ReportCatalog::levels)
			   .choice("teacher", "Teacher", "Maestro(a)", () -> EntityMapper.get(TeachersRegistry.class).getAllTeacherNames())
			   .choice("show", "Show", "Mostrar", () -> List.of(PdfSchedule.KINDS))
			   .choice("fittings", "Fittings of", "Pruebas de", () -> EntityMapper.get(ProductionsRegistryEntity.class).getAllProductions())
			   .note(PdfSchedule::span)
			   .drawn(PdfSchedule::draw);
		REPORTS.put(schedule.key, schedule);

	}

	// Looked up each time a report runs, never kept, so on the server every report reads the current studio's data.
	private static CostumesRegistry costumes () { return EntityMapper.get(CostumesRegistry.class); }

	private static AuditionsRegistry auditions () { return EntityMapper.get(AuditionsRegistry.class); }

	private static AuditionScoresRegistry scores () { return EntityMapper.get(AuditionScoresRegistry.class); }

	private static TuitionEntriesRegistry entries () { return EntityMapper.get(TuitionEntriesRegistry.class); }

	/** Nobody picked under Student means everyone. */
	private static boolean pickedStudent ( Map<String, String> f, String studentID ) {

		List<String> picks = Report.picked(f, "student");
		return picks.isEmpty() || picks.stream().anyMatch(p -> studentID.equals(idOf(p)));

	}

	/** "Payment (cash)", "Class: Ballet II", "Adjustment: sibling discount", in the preset's language. */
	private static String entryText ( TuitionEntriesRegistry entries, String id, boolean es ) {

		String kind = entries.kind(id), method = entries.getFieldValue(id, METHOD), note = entries.getFieldValue(id, NOTES);
		String text = es ? SPANISH_ENTRIES.getOrDefault(kind, kind) : kind;
		if ( method != null && !method.isBlank() ) text += " (" + (es ? SPANISH_ENTRIES.getOrDefault(method, "otro") : method.toLowerCase()) + ")";
		return note == null || note.isBlank() ? text : text + ": " + note;

	}

	private static Object blankOf ( Object value ) { return value == null ? "" : value; }

	private static String time ( LocalTime time ) { return time == null ? "" : time.format(SchedulesRegistry.DISPLAY_TIME); }

}
