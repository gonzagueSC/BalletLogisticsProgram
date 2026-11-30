# Phase 2: the server foundation

**Progress (2026-11-30):**
- ✅ Gradle build with locked versions, Dependabot and a checks workflow (`gradle check` on every push).
- ✅ Server skeleton: the studio comes from the subdomain, and studio data is unreachable outside a request (fail closed).
- ✅ Secure sign-in: session cookie flags, a new session at sign-in, CSRF tokens, the login limit, security headers,
  escaped templates, and a 19-point security check run by `gradle check`.
- ✅ Importer: a desktop data folder becomes a studio, with checks, refusals and a summary.
- ✅ PostgreSQL: schema managed by Flyway (`studios`, `documents`), `PostgresStore` (one row per file of today's layout,
  every query scoped to its studio), studios found by subdomain, the importer loads into the database and hides a studio
  until its import is complete. A 13-point database check runs with `gradle check`, and the server security check runs
  a second time against database studios. The cloud checks use a throwaway PostgreSQL.
- ⏳ Hosting, domain, backups and the kiosk update endpoint (need the hosting account and the database).
- ❓ A logging bridge so the web server's own messages reach the log: `org.slf4j:slf4j-jdk14` (one small package, to approve).

**Goal:** a secure server, reachable at `<studio>.pointehq.com`, that holds studios' data and lets their admins sign in,
with the studio's current data imported unchanged. **Effort:** about 6–10 sessions.

## Running it locally
```bash
# studios as folders (quickest): copy a desktop data folder to server-data/<studio>, then
SECURE=false BASE_DOMAIN=localhost DATA_DIR=server-data ./gradlew :server:run
# open http://<studio>.localhost:7070 (most browsers send *.localhost to this computer)

# with PostgreSQL: set DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD (see server/.env.example), import a studio, run
./gradlew :server:installDist && server/build/install/server/bin/server   # the importer: java -cp "server/build/install/server/lib/*" server.Importer <data folder> <studio>
```

## Done when
- A staging server runs with a test studio imported from the compatibility sample. An admin signs in at
  `test.pointehq.com`, the role checks hold, and another studio's data is unreachable (automated test).
- Daily backups run, and restoring one onto a fresh database has been done once and works.
- Every Phase 2 item in the security checklist below is checked off.

## New dependencies (each confirmed to exist, be maintained and widely used before adding)
| Package | Why |
|---|---|
| Gradle (build tool) | Pinned versions with a lockfile, so Dependabot can watch for vulnerabilities |
| `io.javalin:javalin` | The small web server |
| `org.postgresql:postgresql` | The database driver |
| `com.zaxxer:HikariCP` | Database connection pool |
| `org.flywaydb:flyway-core` + `flyway-database-postgresql` | Versioned database schema changes |
| `gg.jte:jte` | Page templates that escape HTML by default |
Jackson and OpenPDF stay as they are.

## Design
- **Three modules, one repo:** `core` (rules, registries, reports, store interface), `desktop` (Swing, kiosk later), and
  `server` (Javalin). The desktop build and the compatibility check keep working.
- **Database tables:**
  - `studios`: id, subdomain, name, status (active / suspended), created.
  - `documents`: studio id, path, content, version, updated: one row per file of today's layout. This is the
    `PostgresStore`, so registries, migrations and the importer all work unchanged.
  - `kiosk_devices`, `audit_log`, `update_keys`: new things only the server has.
- **Concurrency:** today's code rewrites a whole file per change. On the server, writes within one studio go one at a
  time (a per-studio lock), and each document's `version` refuses a write based on stale data.
  `shortcut: one server instance with per-studio locks; split hot documents into rows or add more instances when there are many busy studios`.
- **Which studio:** read from the request's host (`elite.pointehq.com` → `elite`), bound as the studio context for the
  request. An unknown subdomain gets 404. A wildcard DNS entry and a wildcard HTTPS certificate cover all studios.
- **Sign-in:** the existing admin accounts and PBKDF2 hashes. A session cookie (HttpOnly, Secure, SameSite=Lax) tied
  to one studio, a 12-hour expiry, and logout ends it on the server.
- **Permissions:** the existing roles and permissions, checked by the server on every request. The screens no longer
  decide anything.
- **Importer:** a command run by you (not a public upload at first): it takes a studio's data folder, checks its shape
  and size, loads it into `documents`, runs `Migrations`, and prints a summary to compare with the desktop. Run it on a
  copy first (dress rehearsal).
- **Updates for the kiosk:** `/updates/latest`, answered only for valid device or studio keys. The installers live in
  private storage, or in a private GitHub repo read with a token held only by the server.
- **Hosting:** a managed platform (Render, Railway or Fly) running a Docker image, with managed PostgreSQL that has
  encrypted storage and daily backups. Cloudflare sits in front for DNS, HTTPS and basic protection. Separate staging and
  production, each with its own secrets.

## Security checklist for this phase (from security-guidelines.md)
- [ ] Secrets only in the platform's environment variables; `.env.example` committed; gitleaks runs before commits.
- [ ] HTTPS only, with HSTS; no debug output or stack traces in responses; generic error messages.
- [ ] Every query scoped to the request's studio; a test that studio A gets 404 for studio B's records.
- [ ] Every action checks the role on the server; a test per role that it's refused what it can't do.
- [ ] Input checked against a schema (types, lengths, ranges); request size limits; prepared statements only.
- [ ] CSRF tokens on every form; security headers (CSP, X-Content-Type-Options, frame-ancestors); CORS limited to `*.pointehq.com`.
- [ ] Login rate-limited per account and per address; failed sign-ins logged.
- [ ] Database not reachable from the internet; the app uses a least-privilege database user.
- [ ] Backups daily, encrypted, and a restore tested.
- [ ] Spending alerts on hosting and email.

## Risks
- **The document-per-file shape** is simple but coarse: a whole file is rewritten for one change. It's fine for one
  studio; measure before more studios join, then split the busiest documents into proper tables.
- **Hosting costs creep up.** Start on the smallest plans, with spending alerts.
