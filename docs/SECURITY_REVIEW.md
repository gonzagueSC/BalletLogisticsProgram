# Security review against `security-guidelines.md`

Reviewed 2026-11-29 for the desktop app (v1.0.1) and the web plan in `MIGRATION_PLAN.md`.
✅ done · 🔧 fixed in v1.0.1 · 📋 required in the web phases (tracked in the plan) · ❗ open decision · — doesn't apply

## Desktop app (v1.0.1)

| Section | Status | Notes |
|---|---|---|
| 3 Secrets | ✅ | No keys, tokens or passwords in code or git history (searched). The updater uses no token: it reads public release pages. |
| 3 Secret scanning | ❗ | Turn on GitHub secret scanning and push protection: repo Settings → Code security. Takes a minute, and only the repo owner can do it. |
| 4 Password storage | 🔧 | PBKDF2-HMAC-SHA256, now 600,000 rounds (OWASP's figure; it was 210,000). Older hashes still verify and are re-saved at the new strength on the next login. The compatibility check confirms it. |
| 4 Login attempts | 🔧 | After 5 wrong admin passwords, the form locks for 30 s, then 1 min, 2 min… up to 15 min. This matters on the kiosk computer, where students can reach the admin login. |
| 4 Account-exists hints | ✅ | A wrong username and a wrong password get the same message. |
| 5 Access control | ✅ for now | Roles are checked in the screens. That's acceptable while the data sits on the studio's own computer, which anyone with it can read anyway. On the server, every rule moves server-side (see below). |
| 5 Kiosk student sign-in | ❗ | Students sign in with name + birth date. A classmate who knows both can open someone's inbox and past audition notes. Options: a 4-digit PIN per student set by the studio (recommended, for the web kiosk), or the kiosk showing only check-in and schedule. |
| 6 Input / injection | ✅ | No database queries or shell commands built from input. The updater only downloads from this repo's release URLs. |
| 7 Uploads | ✅ | The studio logo is copied into the app's data folder. |
| 10 Supply chain | 📋 | Jackson 2.21 and OpenPDF 2.0.3 sit as jar files in `lib/`, so nothing watches them for vulnerabilities. Moving the build to Gradle or Maven with pinned versions and Dependabot is part of Phase 2. |
| 10 Update integrity | ✅ / ❗ | Downloads are checked against GitHub's SHA-256 and limited to this repo. The installers aren't code-signed yet (Apple: $99 a year; Windows: a certificate), so the OS warns on first open. Sign when the budget allows. |
| 11 Logging | ✅ | No passwords or codes are logged (searched). Errors go to a local log file. |
| 13 Privacy: data at rest | ❗ | Student data, including minors' medical notes, is plain JSON on the computer. Until the server exists, the studio's computer should have FileVault (Mac) or BitLocker (Windows) turned on; the README says so. |
| 8, 9, 12, 14 | — | No payments, servers, mobile app or AI features in the desktop app. |

## Web phases (added to the plan's security baseline)

- **Secrets (3):** environment variables only, with a `.env.example`; separate development and production keys; spending
  alerts on hosting and email; gitleaks before every commit.
- **Authentication (4):** keep PBKDF2 at 600,000 rounds, or move to Argon2id through a well-known library (naming the
  exact dependency first). Secure session cookies (HttpOnly, Secure, SameSite=Lax), short expiry, revoked on logout and
  password change. Rate-limit login and password reset per account and per address. Single-use reset codes that expire.
- **Access control (5):** every request is scoped to the studio from the subdomain *and* the session, never from form
  fields. Roles are checked on the server for every action. Tests check that studio A gets 404 for studio B's records,
  and that each role is refused what it can't do. Paid access is checked on the server.
- **Input and output (6):** a schema check on every request (types, lengths, ranges; unknown fields rejected); JDBC
  prepared statements only; HTML escaped by the page templates; request size limits. **CSRF protection** on every form,
  since sessions use cookies (a token per form plus SameSite).
- **Uploads (7):** size and type limits, server-chosen file names namespaced by studio, private storage served through
  checked links.
- **Payments (8):** Stripe Checkout (no card data on our server); webhooks verified by signature and safe to receive twice;
  access granted only from verified events.
- **Configuration (9):** HTTPS with HSTS; CORS limited to `*.pointehq.com`; security headers (CSP, X-Content-Type-Options,
  frame-ancestors); no debug output in production; the database unreachable from the internet, with a least-privilege
  user; daily encrypted backups, with a restore test before launch and every few months after.
- **Logging (11):** log sign-ins, failed sign-ins, permission refusals, password resets, kiosk device changes and payment
  events, without passwords, codes or medical notes. Alerts on spikes. Fail closed: if a check errors, deny.
- **Privacy (13):** collect only what the studio uses; medical notes visible only to roles that need them; a privacy policy
  and customer agreement before launch; export and delete a student's data on request. Students are mostly minors: the
  studio collects their data and PointeHQ processes it for them, which the agreement should say (and COPPA applies where
  children under 13 use the kiosk themselves; get it reviewed).
- **Pre-launch audit (15):** the whole checklist runs as the gate before cutover (Phase 5).
