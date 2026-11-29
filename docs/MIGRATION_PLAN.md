# Migration plan: from the desktop app to the web

Goal: move Ballet Logistics Center from "one studio, one computer" to a secure server with a web admin panel and a
locked-down kiosk, with little to no friction for the studio. The desktop app (v1.x) counts as shipped: the studio keeps
using it until the web version covers what they use every day, and their data moves over without retyping anything.

## Where we start

| Part | Lines | What happens to it |
|---|---|---|
| Rules and data (`Entities`, `Reports`, most of `Core/Utilities`) | ~10,000 | Reused on the server, in Java |
| Storage (`Core/Databases`): every file read and write goes through `DB.java` | ~1,650 | Becomes a swappable store: files today, a database on the server |
| Screens (`control`, `Core/Swing`, `Core/ComposedObjects`, `SwingCards`) | ~12,000 | Admin screens are rebuilt as web pages; the kiosk screens stay in the desktop app |

What assumes a single local studio today, and has to change:
- **Global registries:** `EntityMapper.get(...)` is called 222 times and hands out one shared copy of each registry, read from
  one data folder. A server serves many studios at once, so each request needs its own studio's registries.
- **Global login:** `Session` keeps one logged-in admin for the whole program (30 uses). A server has many people logged in
  at once, so the admin belongs to each request.
- **No encryption:** data sits in plain JSON files. Passwords are already hashed properly (PBKDF2, 210,000 rounds, salted).
- **Permissions are checked in the screens.** On a server they must be checked by the server, since a browser can't be trusted.

## Branches and releases

- `master` is the shipped desktop app (1.x): only fixes, released as v1.0.1, v1.0.2… through the updater.
- `Migration` is all web work. Fixes made on `master` are merged into `Migration` so nothing is lost.
- The backwards-compatibility rules in AGENTS.md keep applying: the server's importer must read every data version.

## Target design

- **Server (Java):** a small web server (Javalin) that reuses today's rules and reports. Every request carries a *studio
  context* (which studio, which admin, their role) instead of the globals. Data lives in PostgreSQL, one database with a
  studio id on every row.
- **Web admin panel:** pages served by the server with light JavaScript (decision 2 below).
- **Kiosk:** the desktop app's kiosk part (check-in, a student's schedule and inbox), full-screen, talking to the server
  with a device key the admin can revoke. Check-ins made while offline wait on the computer and are sent when it's back
  online. OS lockdown: Windows "Assigned Access" (Windows Pro) runs only this app.
- **Updates:** the server itself hands out kiosk updates, only to studios and devices with a valid key. No separate
  update service, and the repo can go private.
- **Hosting:** a managed platform plus a managed PostgreSQL with daily backups (decision 4), HTTPS through Cloudflare.

## Security baseline (before any real studio data reaches the server)

- HTTPS everywhere; the server refuses plain HTTP.
- Logins: the existing PBKDF2 hashes, secure session cookies (HttpOnly, Secure, SameSite), lockout after repeated failures.
- Every permission is checked on the server, using the roles that already exist.
- Studios can never see each other's data: every query is scoped to the studio, with a test that tries to cross over.
- Encryption at rest: an encrypted database disk and encrypted backups; secrets kept in environment variables, never in git.
- An activity log (who changed what) extending the decision records already kept.
- Device keys for kiosks, revocable from the admin panel.
- Minors' medical information: shown only to roles that need it, and named in the privacy policy.
- A customer agreement and privacy policy signed before the studio pays or their data is uploaded.

## Phases

Each phase ends with something working, and the desktop app keeps working throughout.

**Phase 0: freeze and prepare (now, during the guesting period)**
- v1.0.0 is released, but it was built before the updater existed. Release v1.0.1 from `master` (updater, Back that follows
  your path, the version label) and give it to the studio once by hand; every update after that reaches them automatically.
- Choose the new name and check the domain; register it.
- Draft the customer agreement and privacy policy.
- Tell the studio: after the guesting period, the web version comes, and their data moves over for them.

**Phase 1: separate the rules from storage and globals (inside the current app; the studio sees no change)**
- Put a store interface under `DB.java`: the file store is today's behavior; a database store comes later.
- Replace the global registries and `Session` with a studio context. The desktop app uses one context, so it behaves exactly
  as now. This is the core change that lets the same rules run on the server. Done in small slices, each checked
  against the compatibility sample and the existing checks.

**Phase 2: the server foundation**
- Java server with studio accounts, admin login, roles, HTTPS, and the PostgreSQL store.
- The importer: the studio's current data folder goes in, and migrations bring it up to date, so nothing gets retyped. Run a
  dress rehearsal with a copy of their data before the real move.
- Daily backups with a tested restore, and the update endpoint for the kiosk.

**Phase 3: the web admin panel, in order of daily use**
1. Students and the directory
2. Attendance
3. Schedules and one-day class changes
4. Tuition
5. Booking requests
6. Productions, costumes, auditions
7. Printing (the PDFs are made on the server with the same code)

**Phase 4: the kiosk talks to the server**
- Device key, offline queue, lockdown setup guide.

**Phase 5: cutover (decision 3)**
- Final import of their data, a short training session, and the desktop admin screens switch to read-only.
- Rollback: their original data folder is never changed, so they can go back to the desktop app if anything goes wrong.

**Phase 6: grow**
- Subscriptions (Stripe), card payments for tuition, a public website with sign-up, more studios.

## Decisions to make

1. **Server language:** Java (reuse today's rules) or JavaScript/PHP (rewrite them). Recommended: Java.
2. **Web pages:** pages built by the server with light JavaScript (faster to build, fewer moving parts) or a single-page
   React app (richer, more work). Recommended: server-built pages for the first version.
3. **Cutover:** A, one switch once the web covers what the studio uses daily (simpler, safer, they wait longer), or B,
   feature by feature with the desktop app reading the server's data in between (they get web pages sooner, but it needs
   extra bridge work and the roles are only enforced by the client during that time). Recommended: A.
4. **Hosting:** a managed platform (Render, Railway or Fly) with managed PostgreSQL (less upkeep, a few dollars more), or a
   plain server (Hetzner, DigitalOcean: cheapest, but you maintain it). Recommended: managed.
5. **Kiosk computer:** which computer and operating system will the studio use as the kiosk?
6. **Name and domain:** decide before Phase 2, since the name goes into the server's address and emails.
