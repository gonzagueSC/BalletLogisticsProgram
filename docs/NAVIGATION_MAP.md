# PointeHQ Navigation Map

**How to read this:** each page shows its path, title and who can see it, then a table of every button and link on it.
Kinds: **link** (opens a page), **button** (saves straight away), **asks to confirm** (a button that pops up the quoted question first).
"Admin" means any signed-in admin unless a permission is named. Permission names are the role switches in Settings > Roles.
"Service only" means the page works only when the studio runs on the PointeHQ database service; otherwise it shows a one-line note.
`{id}` and similar are placeholders. Source: server/src/main/java/server/ (Migration branch), read 2026-12-01.

---

## 1. Site map

```
pointehq.com  (public site, bare domain only)
├── Home  /
├── Pricing  /pricing
├── Sign up  /signup  ──> <studio>/setup (7 steps) ──> /setup/pay ──(Stripe Checkout)──> /welcome?studio=…
└── Footer: Privacy Policy /privacy · Terms of Use /terms · Customer Agreement /customer-agreement · Data Processing Addendum /data-processing

<studio>.pointehq.com  (studio admin site)
├── Sign in  /login   (links to Parent sign-in)
└── Top menu (Web.Frame.SECTIONS, in this order)
    ├── Home  /
    ├── Students  /students
    │   ├── Add a student · Kiosk PINs · Trial requests · Forms · Families
    │   └── A student  /students/{id}
    │       ├── Edit profile · Enrollment · Medical conditions · Measurements
    │       ├── Tuition → Record payment · Adjust balance · Plan and discount · Void…
    │       ├── Attendance
    │       ├── Kiosk PIN
    │       ├── Parents → invite links
    │       ├── Medical documents
    │       └── Family
    ├── Schedules  /schedules   (classes, week, one-day changes, rehearsals)
    ├── Bookings  /bookings
    ├── Productions  /productions → a production (roles, casting, casts, performances)
    ├── Auditions  /auditions → an audition (dancers, scores, rubric, publish)
    ├── Costumes  /costumes
    ├── Print  /print → a report → PDF
    ├── Books  /books → an account
    ├── Settings  /settings
    │   ├── Levels · Studios (hourly rate) · Teachers · Admins · Roles
    │   └── Pricing · Studio info · Kiosks · Billing · Card payments · Website embeds · Adult age · Delete studio
    └── Sign out (<admin name>)

<studio>.pointehq.com/parent  (parents and adult students)
├── Sign in  /parent/login   (links to Staff sign-in)
├── Invitation  /parent/invite/{token}
└── Top menu: My children  /parent
    └── A child  /parent/children/{id}
        ├── Edit contact details · Edit medical notes
        ├── Pay … by card  (→ Stripe)
        ├── Forms → Read and sign / Receipt
        └── Medical documents

<studio>.pointehq.com/kiosk  (check-in kiosk, one script, no menu)
└── Pair this kiosk → Welcome (sign in) → Choose your own PIN → Hi, <name>! (check in / out) → This week & Messages
                                      └── The kiosk is offline (saved check-ins)

Website embeds  (iframes on the studio's own site, only when turned on)
├── Class schedule  /embed/schedule
└── Trial-class form  /embed/trial
```

---

## 2. Parts every admin page shares

The menu on the left collapses to a strip of icons (button at its top); the browser remembers it. Phones keep the bottom bar.

Rendered by layout.jte / view.jte / form.jte.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <studio name> (top left) | `/` | link | signed in |
| Home, Students, Schedules, Bookings, Productions, Auditions, Costumes, Print, Books, Settings | the section paths | link | signed in; all 10 shown to every admin whatever their permissions |
| Sign out (<admin name>) | POST `/logout` → `/login` | button | signed in |
| ← Back | the page's back path (or browser history when you came from this site) | link | the page has a back path |
| Billing notice banner | (text only) | — | payment missing, read-only, or deletion scheduled (Accounts.java:62-75) |
| Report a problem (page foot) | `/report` (staff) or `/parent/report` (parents, adult students) | link | signed in; not on the operator's page |

Banner texts:
- Payment missing: "A PointeHQ payment didn't go through. Update the card under Settings > Billing by <date>, or the studio becomes read-only (nothing is deleted)."
- Read-only: "This studio is read-only until the PointeHQ subscription is paid: …Fix it under Settings > Billing."
- Deletion: "This studio will be deleted on <date>. … cancel this under Settings > Delete studio."

Shared result pages:

| Page | Title | Buttons |
|---|---|---|
| Missing permission (any page) | Not allowed — "Your role doesn't include <permission>. An admin with the top role can add it." | ← Back to `/` |
| Refused form/upload | Not saved / Not uploaded | Back (link to the form's page) |
| Any form page | the form's title | Save (submit; every web form uses "Save") · ← Back |

### Admin sign-in — `/login`
Title: Sign in · <studio>. No menu.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Sign in | POST `/login` → `/` | button | always |
| Parent sign-in | `/parent/login` | link | always (after "Parent?") |

Fields: Username, Password.

---

## 3. Home — `/`
Title: "Welcome, <admin name>". Any signed-in admin. No Back.
Five cards. Notes show waiting counts (trial requests, booking requests).

| Card | Label | Goes to | Kind | Shown when |
|---|---|---|---|---|
| Students | Student directory | `/students` | link | always |
| Students | Add a student | `/students/new` | link | always |
| Students | Trial requests | `/students/trials` | link | always |
| Schedules & Bookings | Schedules | `/schedules` | link | always |
| Schedules & Bookings | Bookings | `/bookings` | link | always |
| Productions | Productions | `/productions` | link | always |
| Productions | Costumes | `/costumes` | link | always |
| Productions | Auditions | `/auditions` | link | always |
| Print | Print | `/print` | link | always |
| System Settings | Settings | `/settings` | link | always |

None of these links check permissions; the target page does.

---

## 4. Students

### Student Directory — `/students`
Any signed-in admin. Back → `/`.
Filter (GET): Name, Level (All + levels), Status (All, ACTIVE, INACTIVE, MEDICAL LEAVE), button **Show**.
Table: Name (link to student), Level, Status, Age. 25 per page.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <Last, First> (each row) | `/students/{id}` | link | always |
| Add a student | `/students/new` | link | always (form needs Students) |
| Kiosk PINs | `/students/pins` | link | always (page needs Students) |
| Trial requests | `/students/trials` | link | always (page needs Students) |
| Forms | `/students/forms` | link | always (page needs Students, service only) |
| Families | `/students/families` | link | always (page needs Finances, service only) |
| ← Previous | `/students?page=…` | link | not on page 1 |
| Next → | `/students?page=…` | link | more pages follow |

#### New Student — `/students/new` (form)
Students permission. Back → `/students`. After save → `/students`.
Fields: First Name, Last Name, Level (dropdown), Email, Phone No., Medical Conditions (optional), Date Of Birth, Gender (Female / Male / Other).

### A student — `/students/{id}`
Title: "<First> <Last>". Any signed-in admin. Back → `/students`.
Facts: Level, Status, Date of birth, Gender, Email, Phone, Address, Joined, Company rank (if set).
Extra blocks (Students only): "Medical conditions" (text), "Measurements" (if any).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Edit profile | `/students/{id}/profile` | link | Students |
| Enrollment | `/students/{id}/enrollment` | link | Students |
| Medical conditions | `/students/{id}/medical` | link | Students |
| Measurements | `/students/{id}/measurements` | link | Students |
| Tuition | `/students/{id}/tuition` | link | Finances |
| Attendance | `/students/{id}/attendance` | link | Attendance |
| Kiosk PIN | `/students/{id}/pin` | link | Students |
| Parents | `/students/{id}/parents` | link | Students (page also needs Finances) |
| Medical documents | `/students/{id}/medical-documents` | link | Medical documents |
| Family | `/students/families/{family}` | link | Finances, service only |

Pages reached only from here:

#### Student Profile — `/students/{id}/profile` (form)
Students. Back and after save → `/students/{id}`.
Fields: First Name, Last Name, Email, Date Of Birth, Gender (free text), Address (optional).

#### Enrollment Details — `/students/{id}/enrollment` (form)
Students. Back/after → student. Fields: Date Joined, Activity Status (free text), Level (dropdown).

#### Medical Conditions — `/students/{id}/medical` (form)
Students. Back/after → student. Fields: Medical Conditions.

#### Costume Measurements — `/students/{id}/measurements` (form)
Students. Back/after → student. Fields (all optional): Height, Girth, Waist, Hips, Bust/Chest, Inseam, Sleeve Length, Neck, Back Length, Shoe Size.
The desktop's "Mark as Current" corner button is not drawn on the web (form.jte has no corner button).

#### Tuition — `/students/{id}/tuition`
Title: "<First> <Last>: <balance text>". Finances. Back → student.
Table "Entries": Date, Item, Amount, Balance after (newest first; owing balances in red).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Void… (row) | `/students/{id}/void/{entry}` | link | row is a payment not yet voided |
| Record payment | `/students/{id}/payment` | link | always |
| Adjust balance | `/students/{id}/adjust` | link | always |
| Plan and discount | `/students/{id}/plan` | link | always |

Forms (Finances; Back/after → tuition page):

| Path | Title | Fields |
|---|---|---|
| `/students/{id}/payment` | Record Payment | Amount, Date (optional, today), Method (blank / Cash / Check / Card / Other, optional), Note (optional) |
| `/students/{id}/adjust` | Adjust Balance | Direction (Add credit / Add a charge), Amount, Reason |
| `/students/{id}/plan` | Plan & Discount | Tuition Plan (optional), Discount (%) |
| `/students/{id}/void/{entry}` | Void <amount> Payment | Reason |

#### Attendance — `/students/{id}/attendance`
Title: "<First> <Last>: Attendance". Attendance permission. Back → student.
Filter: From, To (default last 90 days), button **Show**. Table: Date, Class, In, Out. Heading shows compliance %. No other buttons.

#### Starting kiosk PIN — `/students/{id}/pin` (form)
Title: "Starting kiosk PIN for <name>". Students. Back/after → student. Fields: PIN.

#### Parents — `/students/{id}/parents`
Title: "Parents of <name>". Students **and** Finances. Back → student.
Table: Name, Email, Status ("The student's own account ·" prefix for adult-student accounts; Signed up / Invited).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| New sign-in link (row) | POST `/students/{id}/parents/{parent}/link` → Parent Sign-in Link page | button | each parent |
| Remove (row) | POST `/students/{id}/parents/{parent}/remove` | asks to confirm: "Remove this parent's access to this student?" | each parent |
| Make a link ("Invite a parent") | POST `/students/{id}/parents/invite` → Parent Sign-in Link page | button | always |
| Make a link ("Invite the student") | POST `/students/{id}/parents/invite-student` → Parent Sign-in Link page | button | student is at least the adult age |

Fields: Parent's email / Student's email (pre-filled with the student's email if it has an @).

##### Parent Sign-in Link (result of the buttons above)
Back → `/students/{id}/parents`. Facts: For, Link (shown once).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Email it | `mailto:` with subject and body | link | always |
| Done | `/students/{id}/parents` | link | always |

A refused invite shows "Invite a Parent" with the error, Back → parents page.

#### Medical Documents — `/students/{id}/medical-documents`
Title: "Medical Documents: <name>". Medical documents permission, service only. Back → student.
Table: Document, Uploaded by, Date.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Download (row) | `/students/{id}/medical-documents/{file}` | link | each document |
| Remove (row) | POST `…/{file}/remove` | asks to confirm: "Remove this document for good?" | each document |
| Upload | POST `/students/{id}/medical-documents` | button | always |

Upload field: Document (PDF, JPG, PNG, HEIC; 10 MB).

### Kiosk PINs — `/students/pins`
Students. Back → `/students`. Note: "<n> students don't have a kiosk PIN yet…"

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Give each of them a starting PIN | POST `/students/pins` → New Kiosk PINs | button | always (even when n is 0) |

#### New Kiosk PINs (result)
Back → `/students`. Table "Print this page now: the starting PINs are shown only once": Student, PIN. No buttons.

### Trial Requests — `/students/trials`
Students. Back → `/students`. Table: Date, Name, Contact, Details, Status (New in red).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Mark handled (row) | POST `/students/trials/{id}/handled` | button | status is New |

Empty text points to "Settings > Website embeds".

### Forms — `/students/forms`
Students, service only. Back → `/students`. Table: Form (link), Who signs, Signed ("x of y", "—" or "Retired").

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <form title> (row) | `/students/forms/{form}` | link | each form |
| Add a form | `/students/forms/new` | link | always |

#### Add a Form — `/students/forms/new`
Back → `/students/forms`. Inline form: Title, Who signs (Every student / Optional / Cast of <production>…), PDF (file). Button **Add the form** → the new form's page.

#### A form — `/students/forms/{form}`
Title: the form's title. Back → `/students/forms`.
Facts: Who signs, Version, PDF fingerprint, Status (In use / Retired).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Download the PDF | `/students/forms/{form}/files/{file}` | link | always |
| Check the signature records | `/students/forms/{form}/check` | link | always |
| Retire | POST `…/retire` | asks to confirm: "Retire this form? Families stop seeing it; signatures are kept." | form in use |
| Use again | POST `…/restore` | button | form retired |
| <student name> (row, "Who has signed version n") | `/students/{student}` | link | someone must sign |
| Signed by <name> on <date> (row) | `…/signatures/{signature}` | link | signed |
| <date> (row, "Every signature") | `…/signatures/{signature}` | link | each signature |
| Save ("Who signs") | POST `…/needed` | button | always |
| Upload the new version ("New version") | POST `…/replace` | button | always |

Fields: Who signs (dropdown); PDF (file).

#### Signature Records — `/students/forms/{form}/check`
Back → the form. Note: all records intact, or "x of y … don't match". Button: **Back** (link to the form).

#### Signature Receipt — `/students/forms/{form}/signatures/{signature}`
Back → the form. Facts: Form, Version, PDF fingerprint, For, Signed by, Account, Signed at, IP address, Device, Record fingerprint, Previous record.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Download the signed PDF | `/students/forms/{form}/files/{file}` | link | always |

### Families — `/students/families`
Finances, service only. Back → `/students`. Table: Family (link), Students, Balance.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <family name> (row) | `/students/families/{family}` | link | each family |
| Put <student> in the same family (row) | POST `/students/families/{family}/add?student={id}` | button | block "Suggested: same parent, different families" has pairs |

#### A family — `/students/families/{family}`
Title: "<Last names> family" or its own name. Back → `/students/families`.
Facts: Students, Balance. Table "Statement": Date, Student, What, Amount (latest 200).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Add to this family ("Add a student") | POST `…/add` | button | some students are in other families |
| Save ("Name") | POST `…/name` | button | always |

Fields: Student (dropdown "Name · ID"); Family name.

---

## 5. Schedules — `/schedules`
Title: Schedules. Any signed-in admin can view. Back → `/`.
Blocks: the calendar (first), Classes, Upcoming one-day changes, Upcoming rehearsals.

### The calendar (top of `/schedules`)
Top bar: the title; a Month / Week / Day switch; ‹ previous · Today · next ›. Below it a "Filters" fold (open by itself
when a filter is on, showing how many): Date, Studio, Level, Teacher, Show (tick any of Classes, One-off classes,
Rehearsals, Studio bookings, Performances, Auditions), and Apply. Every link below keeps the filters. On phones the week
becomes one column of days and the month shows colored bars per day (tap the day for details).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| ← previous / next → (month, week or day) | the same view, one step back/forward | link | always |
| Month · Week · Day (switch) | the same date in that view | link | always |
| Today (beside ‹ and ›) | today, same view | link | always |
| Week of MM/dd (left of each month row) | that week's view | link | Month view |
| Day number (month) · day heading (week) | that day's view | link | Month, Week |
| A class | `/schedules/classes/{id}/change?date=…` (date filled in) | link | Schedules & Studios |
| A rehearsal or performance | `/productions/{name}` | link | Productions & Costumes |
| A studio booking | `/bookings` | link | Bookings |
| An audition | `/auditions/{id}` | link | Auditions & Company |
| A one-off class | (details only; remove it under Upcoming one-day changes) | — | — |
| Print this view | `/print/schedule?…&chosen=1` with the same choices | link | Schedules & Studios |

Day view: a column per studio, hours down the side; auditions (all day) and anything without a studio are listed above
the grid; cancelled classes are listed, struck through.

| Block | Label | Goes to | Kind | Shown when |
|---|---|---|---|---|
| Classes (row) | Change one day… | `/schedules/classes/{id}/change` | link | Schedules & Studios |
| Classes (row) | Pause… | `/schedules/classes/{id}/pause` | link | Schedules & Studios |
| Classes (row) | End | POST `/schedules/classes/{id}/end` | asks to confirm: "End <class> from today? Past attendance is kept." | Schedules & Studios |
| Classes | Add a class | `/schedules/new-class` | link | Schedules & Studios |
| Classes | Add a one-off class | `/schedules/one-off` | link | Schedules & Studios |
| One-day changes (row) | Remove | POST `/schedules/changes/{id}/remove` | asks to confirm: "Undo this change? Students in the class's levels will be told." | Schedules & Studios |
| Rehearsals | Add a rehearsal | `/schedules/new-rehearsal` | link | Schedules & Studios |

Forms (Schedules & Studios; Back/after → `/schedules`):

| Path | Title | Fields |
|---|---|---|
| `/schedules/new-class` | New Class | Class Name, Days (e.g. Mon Wed), Times, Studio (dropdown), Teacher (dropdown), Levels |
| `/schedules/classes/{id}/change` | <class>: One Day | Date, This Day (Held as shown / Cancelled this day), Times (optional, pre-filled), Studio, Teacher, Reason (optional) |
| `/schedules/classes/{id}/pause` | Pause Class | Start Date (optional), End Date (optional) |
| `/schedules/one-off` | New One-Off Class | Class Name, Date, Times, Studio, Teacher, Levels, Reason (optional) |
| `/schedules/new-rehearsal` | New Rehearsal | Production (dropdown), Rehearsal Name, Date, Times, Studio, Teacher, Roles |

---

## 6. Bookings — `/bookings`
Title: Bookings. Needs **Schedules & Studios** (not the "Bookings" permission). Back → `/`.

| Block | Label | Goes to | Kind | Shown when |
|---|---|---|---|---|
| Waiting for a decision (row) | Approve | POST `/bookings/{id}/approve` | button | pending request |
| Waiting for a decision (row) | Deny… | `/bookings/{id}/deny` | link | pending request |
| Coming up (row) | Cancel… | `/bookings/{id}/cancel` | link | approved, today or later |

Forms (Schedules & Studios; Back/after → `/bookings`):

| Path | Title | Fields |
|---|---|---|
| `/bookings/{id}/deny` | Deny <booking> | Reason (optional) |
| `/bookings/{id}/cancel` | Cancel <booking> | Reason, Refund the studio charge (checkbox, on) |

---

## 7. Productions — `/productions`
Title: Productions. Any signed-in admin can view. Back → `/`. Table: Production (link), Date.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <production> (row) | `/productions/{name}` | link | each production |
| Add a production | `/productions/new` | link | Productions & Costumes |

#### New Production — `/productions/new` (form)
Productions & Costumes. Back/after → `/productions`. Fields: Production Name, Production End.

### A production — `/productions/{name}`
Title: the name. Any signed-in admin can view. Back → `/productions`.
Blocks: Roles and casting (Role, Dancers), Casts (list), Performances.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Add a role | `/productions/{name}/role` | link | Productions & Costumes |
| Cast a dancer | `/productions/{name}/casting` | link | Productions & Costumes |
| Add a cast | `/productions/{name}/cast` | link | Productions & Costumes |
| Add a performance | `/productions/{name}/performance` | link | Productions & Costumes |

Forms (Productions & Costumes; Back/after → the production):

| Path | Title | Fields |
|---|---|---|
| `/productions/{name}/role` | New Role | Role Name |
| `/productions/{name}/casting` | Cast a Dancer in <name> | Role (dropdown), Dancer (dropdown "Name · ID"), Casts (optional) |
| `/productions/{name}/cast` | New Cast | Cast Name |
| `/productions/{name}/performance` | New Performance | Performance Name, Performance Date |

---

## 8. Auditions — `/auditions`
Title: Auditions. Needs **Auditions & Company**. Back → `/`. Table: Audition (link), Results (Published / Open).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <audition> (row) | `/auditions/{id}` | link | each audition |
| New audition | `/auditions/new` | link | always |

#### New Audition — `/auditions/new` (form)
Back/after → `/auditions`. Fields: Audition Name, Date, Judges.

### An audition — `/auditions/{id}`
Title: the audition's label. Auditions & Company. Back → `/auditions`.
Blocks: Dancers (Dancer, Total, Place), Rubric (category: bands). Note "Results are published…" once published.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Scores… (row) | `/auditions/{id}/scores/{row}` | link | not published |
| Add a dancer | `/auditions/{id}/participant` | link | not published |
| Publish results | POST `/auditions/{id}/publish` | asks to confirm: "Publish these results? Dancers will see them, and the scores can't change after." | not published |
| Add a category | `/auditions/{id}/category` | link | not published |

Forms (Auditions & Company; refused once published; Back/after → the audition):

| Path | Title | Fields |
|---|---|---|
| `/auditions/{id}/participant` | Add a Dancer | Dancer (dropdown of students not yet in it) |
| `/auditions/{id}/category` | Add Category | Category, Max Score |
| `/auditions/{id}/scores/{row}` | Scores: <dancer> | one per category "<Category> (out of N)", one per judge "<Judge>'s notes" (all optional) |

The desktop's rubric band and judge forms (FormDialogs.editBand, editJudges) have no web route.

---

## 9. Costumes — `/costumes`
Title: Costumes. Any signed-in admin can view. Back → `/`.
Table "Inventory": the Costume Inventory report's columns (no links in rows).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| New <piece type, lower case> (one per type) | `/costumes/new?type=<Type>` | link | Productions & Costumes |
| Add a piece type | `/costumes/new-type` | link | Productions & Costumes |

Forms (Productions & Costumes; Back/after → `/costumes`):

| Path | Title | Fields |
|---|---|---|
| `/costumes/new?type=<Type>` | New <Type> | ID (suggested), Name, the type's measurements (from Height, Girth, Waist, Hips, Bust/Chest, Inseam, Sleeve Length, Neck, Back Length, Shoe Size), Notes |
| `/costumes/new-type` | New Piece Type | Piece Type Name. Picking its measurements happens in a desktop picker after save (unclear on the web: see FormDialogs.java:516) |
| `/costumes/{id}/edit` | Edit <id> | Name, the type's measurements, Notes. **No link anywhere leads here.** |

---

## 10. Print — `/print`
Title: Print. Any signed-in admin. Back → `/`.
Table "Report": one link per report the role may print. Note about presets.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Student List | `/print/students` | link | Students |
| Medical Conditions | `/print/medical` | link | Students |
| Attendance Report | `/print/attendance` | link | Attendance |
| Attendance History | `/print/history` | link | Attendance |
| Costume Inventory | `/print/costumes` | link | Productions & Costumes |
| Costume Assignments | `/print/costume-assignments` | link | Productions & Costumes |
| Casting List | `/print/casting` | link | Productions & Costumes |
| Audition Results | `/print/auditions` | link | Auditions & Company |
| Audition Feedback | `/print/audition-pages` | link | Auditions & Company |
| Tuition Statement | `/print/statements` | link | Finances |
| Schedule | `/print/schedule` | link | Schedules & Studios |

### A report — `/print/{key}`
"Choose what to print" (every report with choices): a form built from the report's own choices (for Schedule: View,
Date, Studio, Level, Teacher, and a tick box per kind). Show reloads the preview with them; Download PDF uses them;
"Save as my preset" (POST `/print/{key}/save`) keeps them as the admin's open preset (shared with the desktop).

Title: the report's title (Spanish if the preset says so). The report's permission. Back → `/print`.
Shows the report's tables, or "This report is a drawing; download the PDF to see it."

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Download PDF | `/print/{key}/pdf` (file) | link | always |

---

## 11. Books — `/books`
Title: Books. Needs **Finances**, service only. **No Back link.**
Account tables by kind: What the studio has, What it owes, Money in, Money out, Owner (Account link, Balance).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <account> (row) | `/books/accounts/{account}` | link | each account |
| Owed by families (row) | `/students/families` | link | in "What the studio has" |
| Record ("Money out") | POST `/books/out` | button | always |
| Record ("Money in") | POST `/books/in` | button | always |
| Undo (row, "Latest entries") | POST `/books/entries/{entry}/reverse` | asks to confirm: "Undo this entry? An opposite entry is added; this one stays in the books." | not tuition, not already undone or an undo |
| Add ("Add an account") | POST `/books/accounts` | button | always |

Fields:
- Money out: Date, Amount, Paid from (asset accounts), For (expense/equity accounts), Note.
- Money in: Date, Amount, Into (asset accounts), From (income/equity accounts), Note.
- Add an account: Name, Kind (asset / liability / income / expense / equity).

### An account — `/books/accounts/{account}`
Title: the account's name. Finances. Back → `/books`. Table: Date, What, In / out.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Undo (row) | POST `/books/entries/{entry}/reverse` | asks to confirm (same text as above) | same as above |

---

## 12. Settings — `/settings`
Title: System Settings. Any signed-in admin can view. Back → `/`.

| Block | Label | Goes to | Kind | Shown when |
|---|---|---|---|---|
| Levels | Add a level | `/settings/new-level` | link | Schedules & Studios |
| Studios (row) | Hourly rate… | `/settings/studios/{id}/rate` | link | Schedules & Studios |
| Studios | Add a studio | `/settings/new-studio` | link | Schedules & Studios |
| Teachers | Add a teacher | `/settings/new-teacher` | link | Schedules & Studios |
| Admins (row) | Edit… | `/settings/admins/{id}` | link | block shown with Admins & Settings |
| Roles (row) | Edit… | `/settings/roles/{id}` | link | block shown with top role |
| Roles | Add a role | `/settings/new-role` | link | top role |
| Studio | Pricing | `/settings/pricing` | link | Finances |
| Studio | Studio info | `/settings/studio-info` | link | Admins & Settings |
| Studio | Kiosks | `/settings/kiosks` | link | Admins & Settings |
| Studio | Billing | `/settings/billing` | link | Admins & Settings |
| Studio | Card payments | `/settings/card-payments` | link | Admins & Settings |
| Studio | Website embeds | `/settings/embeds` | link | Admins & Settings |
| Studio | Adult age | `/settings/adult-age` | link | Admins & Settings |
| Studio | Delete studio | `/settings/delete` | link | top role |

Studio facts: Name, Address, Report color, Adult age.

Forms (Back/after → `/settings`):

| Path | Title | Permission | Fields |
|---|---|---|---|
| `/settings/new-level` | New Level | Schedules & Studios | Level Name, Recommended Hours to be Promoted, Required Classes Per Week |
| `/settings/new-studio` | New Studio | Schedules & Studios | Studio Name, Hourly Rate |
| `/settings/new-teacher` | New Teacher | Schedules & Studios | Teacher Name |
| `/settings/studios/{id}/rate` | Hourly Rate for <studio> | Schedules & Studios | Hourly Rate |
| `/settings/admins/{id}` | Edit <username> | Admins & Settings | Role, Status (Active / Inactive), First Name, Last Name |
| `/settings/new-role` | New Role | top role | Role Name |
| `/settings/roles/{id}` | Edit Role | top role | Role Name; switches: Students, Attendance, Finances, Bookings, Schedules & Studios, Productions & Costumes, Auditions & Company, Admins & Settings, Medical documents (hidden for the top role); Counts as Teacher |
| `/settings/pricing` | Pricing | Finances | Class Price |
| `/settings/studio-info` | Studio Info | Admins & Settings | Studio Name, Address (optional), Report Color (Plum, Navy, Deep Teal, Forest, Burgundy, Petrol Blue, Charcoal, Rose) |

There is no page to add an admin on the web (admins are listed and edited only).

### Adult Age — `/settings/adult-age`
Admins & Settings. Back → `/settings`. Inline: Age (16–21). Button **Save** → `/settings`.

### Kiosks — `/settings/kiosks`
Admins & Settings. Back → `/settings`. Table: Kiosk, Status, Last seen.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Revoke (row) | POST `/settings/kiosks/{id}/revoke` | asks to confirm: "Revoke this kiosk? It stops working at once and has to be paired again." | kiosk active |
| Get a code ("Pair a kiosk") | POST `/settings/kiosks/pair` → Pair a Kiosk | button | always |

Field: Kiosk name.

#### Pair a Kiosk (result)
Back → `/settings/kiosks`. Fact: Pairing code. Button: **Done** (link → `/settings/kiosks`).

### Billing — `/settings/billing`
Admins & Settings. Back → `/settings`. "Billing isn't set up on this server." when not on the service or Stripe is off.
Facts "PointeHQ subscription": Status, Students, Price.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Subscribe | POST `/settings/billing/subscribe` → Stripe Checkout | button | not paid up, no deletion pending |
| Manage card and invoices | POST `/settings/billing/manage` → Stripe portal | button | a Stripe customer exists |

### Card Payments — `/settings/card-payments`
Admins & Settings. Back → `/settings`. "Card payments aren't set up on this server." when not on the service or Stripe is off.

| State | Label | Goes to | Kind |
|---|---|---|---|
| On | Open Stripe setup | POST `/settings/card-payments/connect` → Stripe | button |
| On | Turn off | POST `/settings/card-payments/off` | asks to confirm: "Stop taking card payments? Parents won't see the Pay button. The Stripe account isn't changed." |
| Off (connected) | Open Stripe setup | POST `…/connect` → Stripe | button |
| Off (connected) | Turn on | POST `…/on` | button |
| Not connected | Connect Stripe | POST `…/connect` → Stripe | button |

If Stripe hasn't finished checking: page "Card Payments" with a note and **Back** (link → `/settings/card-payments`).

### Website Embeds — `/settings/embeds`
Admins & Settings. Back → `/settings`. Two blocks: "Class schedule", "Trial-class form". Facts: Status; when on, "Paste into your website" (iframe code).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Turn on / Turn off (Class schedule) | POST `/settings/embeds/schedule` | button | always (label by state) |
| Turn on / Turn off (Trial-class form) | POST `/settings/embeds/trial` | button | always (label by state) |

"Links for your website" shows two addresses to copy: `/trial` (book a trial class) and `/parent/login` (family sign-in).

### Studio Logo — `/settings/logo`
Admins & Settings. Back → `/settings`. **Upload** / **Replace the logo**, **Remove the logo**. Shown in the menu, on the sign-in pages, the kiosk, the parent portal and printouts.

### Delete Studio — `/settings/delete`
Top role. Back → `/settings`.

| State | Label | Goes to | Kind |
|---|---|---|---|
| Not on the service | (note only) | — | — |
| Deletion scheduled | Download the studio's data | `/settings/delete/export` (.zip) | link |
| Deletion scheduled | Cancel the deletion | POST `/settings/delete/undo` | button |
| Not scheduled | Download the studio's data | `/settings/delete/export` (.zip) | link |
| Not scheduled | Delete the studio | POST `/settings/delete` | asks to confirm: "Delete this studio and all its data in 30 days? The subscription is cancelled now." |

If Stripe can't cancel: page "Delete Studio" with **Back** (link → `/settings/delete`).

---

## 13. Parent site (`/parent`)

Parents and adult students. Frame: studio name (→ `/parent`), one menu item **My children** (`/parent`), **Sign out (<parent name>)** (POST `/parent/logout` → `/parent/login`). Every child page checks the child is theirs (else 404).

### Parent sign-in — `/parent/login`
No menu. Note "Parent sign-in".

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Sign in | POST `/parent/login` → `/parent` | button | always |
| Staff sign-in | `/login` | link | always (after "Studio staff?") |

Fields: Email, Password.

### Invitation — `/parent/invite/{token}` (form)
Title: "Welcome to <studio>". No menu, no Back. Fields: Your name, Password. Button **Save** → `/parent` (signed in).
Expired or used link → "This link has expired" with **Sign in** (link → `/parent/login`).

### My children — `/parent`
No Back. Table: Name (link), Level. Table "Family balance" (service only): Family, Balance.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| <child name> (row) | `/parent/children/{id}` | link | each linked child |

### A child — `/parent/children/{id}`
Title: "<First> <Last>". Back → `/parent`.
Facts: Level, Email, Phone, Address, Medical notes. A calendar (Month / Week / Day, with previous/next and Today, view only):
the child's classes and one-offs, and the rehearsals and performances of productions they're cast in. Tables: Messages from
the studio (latest 20), Tuition: <balance> (latest 15).

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Edit contact details | `/parent/children/{id}/contact` | link | always |
| Edit medical notes | `/parent/children/{id}/medical` | link | always |
| Pay <amount> by card | POST `/parent/children/{id}/pay` → Stripe | button | owes at least $0.50 and the studio takes card payments |
| Read and sign (row, "Forms") | `/parent/children/{id}/forms/{form}` | link | service only; form not signed; signer is a parent, or the child is an adult |
| Receipt (row, "Forms") | `/parent/children/{id}/signatures/{signature}` | link | service only; form signed |
| Medical documents | `/parent/children/{id}/medical-documents` | link | service only; signer is a parent, or the child is an adult |

Pages reached only from a child's page (Back/after → the child):

| Path | Title | Fields / buttons |
|---|---|---|
| `/parent/children/{id}/contact` | Contact details for <first> | Email, Phone, Address (all optional); Save |
| `/parent/children/{id}/medical` | Medical notes for <first> | Medical notes (optional); Save |

#### Sign a form — `/parent/children/{id}/forms/{form}`
Title: the form's title. Back → child. Facts: For, Version, PDF fingerprint.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Download the form (PDF) | `/parent/children/{id}/form-files/{file}` | link | always |
| See the receipt | `/parent/children/{id}/signatures/{signature}` | link | already signed |
| Sign | POST `/parent/children/{id}/forms/{form}` → receipt | button | not signed yet |

Fields: Your full name; checkbox "I have read this form and agree to it" (+ ", signing as this student's parent or guardian" for parents).

#### Signature Receipt — `/parent/children/{id}/signatures/{signature}`
Same facts as the staff receipt. Back → child. Button: **Download the signed PDF** (link → `…/form-files/{file}`).

#### Medical Documents — `/parent/children/{id}/medical-documents`
Title: "Medical Documents: <name>". Back → child. Table: Document, Uploaded by, Date.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Download (row) | `…/medical-documents/{file}` | link | each document |
| Upload | POST `…/medical-documents` | button | always |

No Remove button here (staff only).

---

## 14. Kiosk screens (`/kiosk`, kiosk.js)

One page; screens are drawn by script. No menu, no Back. Every screen returns to Welcome after 45 idle seconds. Heading on all: studio name.

| Screen | Heading | Fields | Buttons (→ result) | Shown when |
|---|---|---|---|---|
| Pair | Pair this kiosk | Pairing code | **Pair** (→ Welcome) | kiosk has no device key. Note: "An admin gets a code under Settings → Kiosks." |
| Welcome | Welcome! Sign in to check in. | Your full name, Your 4-digit PIN | **Sign in** (→ Choose PIN, Signed in, or Offline) | paired. Shows "<n> check-ins waiting to be sent." when queued |
| Choose PIN | Hi, <first>! Choose your own PIN | New PIN, The same PIN again | **Save my PIN** (→ Signed in) | first sign-in with a starting PIN |
| Signed in | Hi, <first>! | — | **Check out** (only when checked in); one button per class (check in); **My week and messages**; **Done** (→ Welcome) | signed in |
| Offline | The kiosk is offline | — | one button per today's class (or "Open Practice"); **Check out**; **Cancel** (→ Welcome) | sign-in failed with no connection |
| My week | This week / Messages | — | **Done** (→ Welcome) | from "My week and messages" |

Check-in/out messages: "Checked in. Have a great class!", "Checked out. See you next time!", "Saved. It will be sent as soon as the kiosk is back online."

---

## 15. Public site (pointehq.com)

Answers only on the bare domain (and www). Header: **PointeHQ** (→ `/`), nav **Home**, **Pricing**, **Sign up**. Footer on every page: **Privacy Policy**, **Terms of Use**, **Customer Agreement**, **Data Processing Addendum**.

| Page | Path | Buttons / links in the page body |
|---|---|---|
| Home | `/` | **Start your studio** (→ `/signup`), **See pricing** (→ `/pricing`) |
| Pricing | `/pricing` | tier table; **Start your studio** (→ `/signup`) |
| Start your studio | `/signup` | form below; **Set up my studio** (POST `/signup` → `<studio>/setup/start` → `/setup`) |
| Welcome | `/welcome?studio=<key>` | ready: **Open <studio>.<domain>** (→ `https://<studio>.<domain>/login`); not ready: "Setting up your studio…", page refreshes every 3 s |
| Privacy Policy | `/privacy` | none |
| Terms of Use | `/terms` | none |
| Customer Agreement | `/customer-agreement` | none |
| Data Processing Addendum | `/data-processing` | none |

Sign-up fields: Studio name, Your first name, Web address, Your email, Admin username, Password, terms checkbox (links to Customer Agreement, Data Processing Addendum, Terms of Use, Privacy Policy).
Stripe's cancel returns to `/setup/pay`.

### Setup, before and after paying — `/setup` (on the studio's address, top role only)

| Step | Path | Notes |
|---|---|---|
| About your studio | `/setup/about` | first name, number of students (sets the first price), shows, company, email language, what they use now |
| Logo, levels, rooms, teachers and staff, prices, first class | `/setup/logo` … `/setup/class` | each can be skipped (**Skip for now**) |
| Pay | `/setup/pay` | **Pay and open my studio** (→ Stripe Checkout), **Look around first** (→ `/`), **Change the number of students** |
| Teachers and staff invites | `/setup/invites` | once paid |
| Student list | `/setup/students` | once paid; the operator sees it on `/ops` and marks the studio as moved over |

Until it's paid: a bar with **Finish and pay** on every page, `/kiosk` is a try-out, and students, families, emails, card payments and public pages answer "This opens once you've paid".
After: Today (`/`) lists what's left under "Getting started" (**Hide this list**). Studios started at `/ops/studios/new` get the same steps without the payment.
Unpaid studios get emails after 1, 7 and 25 days and are deleted after 30.

### Invite families — `/students/families/invite`
Students and Finances. From Families. **Invite N families** (one email per address), **Remind N families** (2 days after the last email), who has joined.

---

## 16. Website embeds

Served on the studio's address, inside an iframe; 404 unless turned on in Settings > Website embeds. No menu, no links out.

| Page | Path | Content / buttons |
|---|---|---|
| Class schedule | `/embed/schedule` | next 7 days, one block per day: Time, Class (with change note), Levels. No buttons |
| Book a trial class | `/embed/trial` | fields: Your name, Email, Phone, Dancer's name and age, Anything we should know? (optional), hidden trap "Leave this empty". **Send** (POST `/embed/trial`) → "Thank you!" message. Requests land in Students > Trial requests |

---

## 17. Routes with no page

Not navigation, listed so nothing is missing: `/stripe/webhook` (Stripe events), `/kiosk/api/pair`, `/kiosk/api/today`, `/kiosk/api/signin`, `/kiosk/api/checkin`, `/kiosk/api/checkout`, `/kiosk/api/pin`, `/kiosk/api/me` (kiosk script), `/theme.css`, `/kiosk-sw.js`, `/static/*`, `/health`, and file downloads (`…/files/{file}`, `…/form-files/{file}`, `…/medical-documents/{file}`, `/print/{key}/pdf`, `/settings/delete/export`).

---

## 17b. Pilot: reports and the operator's page

### Report a Problem — `/report` (staff) · `/parent/report` (parents, adult students)
Reached from "Report a problem" at the foot of every signed-in page; remembers the page you came from.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Send | POST to the same path | button | always |

Fields: This is (A problem / An idea), What happened (up to 2,000 characters).
Result page "Thank You": Back to where you were → the page you came from (or `/` / `/parent`).

### Operator Sign-in and Pilot Reports — `/ops` (pointehq.com only)
Exists only when the server has `OPS_PASSWORD`; not on any studio's address. Its own top bar: "Reports" and "Sign out (operator)".

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Sign in | POST `/ops/login` → `/ops` | button | signed out (field: Password) |
| Done | POST `/ops/reports/{id}/done` → `/ops` | button | on each open report |
| Sign out (operator) | POST `/ops/logout` → `/ops` | button | signed in |

Tables: Open (Sent, Studio, What, Page, Message) · Recent errors (What, Times, First, Last) · Done lately.

### Outreach and Revenue Calculator — `/ops/outreach`, `/ops/revenue` (pointehq.com only, operator)
In the operator menu under Studios.

| Label | Goes to | Kind | Shown when |
|---|---|---|---|
| Emailed / Followed up / Replied / Closed | POST `/ops/outreach/{id}/{step}` → the same list | button | by stage; none once closed or not interested |
| Add a studio | `/ops/outreach/new` | link | always |
| (studio's name) | `/ops/outreach/{id}`: edit, stage, notes, Remove | link | each row |
| Import | POST `/ops/outreach/import` (CSV of the Outreach sheet) | button | always |
| Show | `/ops/revenue?…` | button | the calculator; saves nothing |

## 18. Notes for redesign

Facts only.

**Menu and permissions**
- The top menu shows all 10 items to every admin. Bookings needs Schedules & Studios, Auditions needs Auditions & Company, Books needs Finances; others get "Not allowed".
- The Bookings page checks Schedules & Studios. The "Bookings" role permission is not used anywhere in the web server.
- Home and the Student Directory show all their links to every admin; the target pages check permissions.
- Home has 5 cards; the menu has 10 flat items. Books, Kiosk PINs, Forms and Families are not on Home. Home groups Costumes and Auditions under "Productions"; the menu lists them separately.
- Home's card is titled "System Settings"; the menu says "Settings"; the page title is "System Settings".

**Pages reached only from another page**
- Everything about one student (profile, enrollment, medical, measurements, tuition, attendance, PIN, parents, medical documents) is reached only from the student's page.
- Families is reached from three places: Student Directory "Families", a student's "Family", and Books "Owed by families".
- Kiosk PINs, Trial requests, Forms and Families live under Students but are only buttons on the directory (Trial requests is also on Home).
- Kiosks (pairing), Billing, Card payments, Website embeds, Adult age and Delete studio are only buttons on the Settings page's "Studio" block.
- `/costumes/{id}/edit` exists but no page links to it.
- The parent invitation page is reached only from a link the admin emails.

**Same thing in two places**
- Trial requests: Home and Student Directory.
- Kiosk PINs: bulk on Students (`/students/pins`), one student's on their page (`/students/{id}/pin`); kiosk pairing is under Settings > Kiosks.
- "Undo" in Books appears on `/books` (latest 30) and each account page.
- Signature receipts: staff (`/students/forms/…/signatures/…`) and parent (`/parent/children/…/signatures/…`) versions of the same page.
- Medical documents: staff and parent versions; only staff can Remove.

**Busy pages**
- A student's page: up to 10 buttons in one row.
- Settings: 6 blocks; the "Studio" block alone has up to 8 buttons.
- Schedules: 4 blocks, 3 buttons on every class row.
- A form (`/students/forms/{form}`): 3 action buttons, 2 tables of links, 2 inline forms.
- Books: 5 account tables, 3 inline forms and a table of Undo buttons on one page.

**Labels**
- Same label, different meaning: "Add a role" (production role, Productions) and "Add a role" (admin role, Settings); both forms are titled "New Role". "Pricing" is the class price in Settings and the PointeHQ subscription price on the public site.
- Same thing, different words: "Medical conditions" (staff button and form) vs "Medical notes" (parent page and form); "Enrollment" (button) vs "Enrollment Details" (form title); "Edit profile" vs "Student Profile"; "Plan and discount" vs "Plan & Discount"; "Add a category" vs "Add Category".
- Adding things: mostly "Add a …", but "New audition" and "New <piece type>" on Costumes.
- Ellipsis "…" on some links that open a form ("Void…", "Deny…", "Cancel…", "Edit…", "Hourly rate…", "Change one day…", "Pause…", "Scores…") but not on others ("Add a class", "Record payment", "Adjust balance").
- Removing things uses six words: Remove, Retire, Revoke, End, Undo, Delete.
- Page titles are Title Case ("Student Directory", "Trial Requests", "Add a Form"); buttons are sentence case ("Trial requests", "Add a form").
- Directions to other screens use ">" ("Settings > Billing", "Students > Trial requests"); the kiosk uses "→" ("Settings → Kiosks").
- Every web form's submit button reads "Save", including Record Payment, Void and New Student.

**Back links**
- Books (`/books`), Home, My children (`/parent`) and the parent invitation have no Back link; every other top-menu page has Back → Home.

**Depends on the database service**
- Families, Forms, Medical documents, Books, Billing, Card payments, Delete studio, and on the parent site Family balance, Forms and Medical documents. Without the service their buttons still show; the pages show a one-line note.

**Not on the web**
- The desktop's "Mark as Current" button on Costume Measurements is not drawn.
- Rubric bands and judges can't be edited on the web (FormDialogs.editBand / editJudges have no route).
- New Piece Type's measurement picker is a desktop dialog (unclear on the web: see FormDialogs.java:516).
- There is no "add an admin" page.


