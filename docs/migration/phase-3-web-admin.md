# Phase 3: the web admin panel

**Goal:** everything the studio's admins do in the desktop app, they can do in a browser, from any device. **Effort:**
about 10–20 sessions, the largest phase: about 12,000 lines of screens are rebuilt as pages, while the rules underneath
are reused.

## Done when
- Each feature below is marked "web parity": it does what the desktop does, with the same permission checks enforced on
  the server, and a test.
- The studio has tried each feature on staging with a copy of their own data and signed off on the list they actually
  use (that list is the cutover gate in Phase 5).
- It works on a phone, a tablet and a laptop, and with a keyboard and a screen reader for the basics.

## How each feature is built (the same steps every time)
1. Pages (JTE templates, HTML escaped by default) plus small bits of JavaScript only where they help, such as pickers and
   live counts.
2. Server handlers that check the input, the studio and the role, then call the existing rules.
3. A test for the handler: allowed role, refused role, another studio's record (404), bad input.
4. A parity checklist against the desktop screen, and a run-through on staging.

## Order (by daily use)
1. **Sign-in, the Admin home with the five sections, and the navigation** (Back follows where you came from, as on the desktop).
2. **Students:** directory with filters and paging, profile, add and edit, teacher notes, medical notes (only for roles
   that need them).
3. **Attendance:** the report, a student's history and the compliance view.
4. **Schedules:** classes, rehearsals, one-day changes and one-offs, the week calendar.
5. **Tuition:** balances, payments, voids, adjustments, the monthly suggestion.
6. **Bookings:** requests and decisions.
7. **Productions, costumes and auditions:** roles and casting, performances, costume inventory and assignments, rubrics,
   scores, judges' notes, publishing.
8. **Printing:** the same print options and presets; PDFs made on the server with today's code and downloaded.
9. **System settings:** levels, studios, teachers, admins and roles, pricing, studio info (logo upload, report color),
   appearance (the palettes become CSS themes).

## Design notes
- **Look:** port the current palettes (Glacier, Lagoon, Orchid, Saffron…) and the "accent only for clickables" rule into
  CSS. The studio's logo and color appear in the header.
- **Uploads (logo):** size and type limited (PNG, JPEG), re-encoded on the server, and stored under the studio with a
  server-chosen name.
- **Printing:** PDFs are made on request and streamed; nothing is kept in a public place.
- **Activity log:** sign-ins, permission refusals, payments, voids, class changes and role changes are recorded with
  who and when.

## Security checklist for this phase
- [ ] Every page and action checks the studio and the role on the server (no hiding buttons as the only protection).
- [ ] CSRF token on every form; HTML escaped in templates; no raw HTML from user input.
- [ ] Medical notes and tuition visible only to roles with those permissions.
- [ ] Uploads limited and re-encoded; downloads checked against the studio and the role.
- [ ] Generic error pages; details only in server logs, without personal data.

## Risks
- **Scope creep.** Rebuild what exists first; new features wait for Phase 6 unless the studio needs them to switch.
- **Two copies of the screens during the move.** The desktop admin stays the studio's daily tool until cutover, so web
  bugs never block their work.
