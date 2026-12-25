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
| 5 Kiosk student sign-in | ✅ (web kiosk) | Students sign in with their name and a 4-digit PIN, kept only as a hash, with attempts limited per student and per kiosk (Phase 4). The desktop kiosk still uses name + birth date until it's retired. |
| 6 Input / injection | ✅ | No database queries or shell commands built from input. The updater only downloads from this repo's release URLs. |
| 7 Uploads | ✅ | The studio logo is copied into the app's data folder. |
| 10 Supply chain | ✅ | Built with Gradle, with every version pinned in lockfiles and the wrapper checked in CI (Phase 2). Turn on Dependabot alerts in the repo's settings (`docs/LAUNCH_CHECKLIST.md` section 7). |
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

## Phase 6 (2026-11-30): subscriptions, sign-up, embeds, card payments, parents

| Section | Status | Notes |
|---|---|---|
| 4 Parent sign-in | ✅ | Parents sign in with email and password (PBKDF2, at least 10 characters), limited like admins: 5 misses lock for 30 s, doubling to 15 min, per account and per address. A wrong password and an unknown email get the same message. Sign-up links are 256-bit random, kept only as hashes, single use, 7 days. |
| 4 Sign-up limits | ✅ | Every sign-up counts toward a per-address limit (5, then a growing wait). |
| 5 Parent invitations | ✅ | Making a parent link needs both Students and Finances (parents see tuition, and a new link replaces a parent's password); every link made is logged. |
| 5 Parent access | ✅ | Each parent page checks the child is linked to the signed-in parent; anything else is a 404. A parent's session opens no admin page and means nothing at another studio. Parents edit only contact details and medical notes; every change is logged with the parent's name and date. Tested. |
| 5 Read-only when unpaid | ✅ | Enforced in the one place every studio request passes (and the kiosk API), not in the pages. Sign-in, sign-out and fixing billing stay open. Tested. |
| 6 Input | ✅ | Every public form checks types and lengths; email and phone use the desktop's rules. Database queries take parameters only. |
| 7 Uploads | ✅ | Sign-up's .zip: up to 50 MB, at most 50 MB unpacked (10 MB per file, as each is read whole) and 50,000 files, one upload unpacked at a time, entries leaving the folder refused (tested), unpacked into a temporary folder that's always deleted, then checked by the importer (PointeHQ data, no links). Never served back. |
| 8 Webhooks | ✅ | Stripe signatures checked (HMAC-SHA256, constant-time, 5-minute window against replays); unsigned or old events refused and logged. Each subscription event applies the status Stripe reports at that moment, so repeats and late arrivals change nothing; a bank debit still clearing doesn't open a studio; a paid Checkout for a missing studio answers 500 and is logged, so Stripe retries. The page security policy lets forms redirect only to Stripe's own pages. A card payment is recorded once (its Checkout ID is kept on the entry) and only when it comes from the studio's own connected account. Access is granted only from these events. Tested with a stand-in Stripe. |
| 8 Card data | ✅ | Never on our server: parents pay on Stripe's own page, into the studio's own account. |
| 9 Framing | ✅ | Only the two embeds (turned on by the studio) may be framed by other sites; they set no cookie and show no student data. Everything else keeps `frame-ancestors 'none'`. |
| 13 Privacy: data at rest | ✅ | Every studio document is encrypted (AES-256-GCM) with the studio's own key, bound to the studio and the document's path, so a copied row can't be read as another. Studio keys live in a separate database with 7-day backups, encrypted with a master key from the server's settings. Documents saved before this are encrypted at start-up. Tested. The desktop keeps relying on FileVault or BitLocker. |
| 7 Uploads: forms and medical documents | ✅ | PDF (forms) or PDF/JPG/PNG/HEIC (medical), up to 10 MB, type read from the file's first bytes (a renamed web page is refused, tested). Encrypted with the studio's key and bound to the student and the file's fingerprint. Sent only as downloads with `Content-Security-Policy: sandbox`, never shown inside the site. Names cleaned to letters, digits and `._-`. |
| 5 Medical documents | ✅ | Staff see them only with the new Medical documents permission (on for the top role and roles that count as teachers); parents only for their own children; adult students only for themselves. Every upload, opening and removal is logged. Tested, including staff without the permission and other families. |
| 5 Signatures | ✅ | A parent signs for their child, or a student at or over the studio's adult age (18 by default) for themself; a form tied to a production's cast can only be signed for that cast. Each record keeps the PDF's fingerprint and version, the typed name, time, IP address and device (those encrypted). The database refuses to change or remove a signature or a form's PDF (only erasing the whole studio may). Each record's fingerprint covers the one before it; the form page checks the whole chain. Signers get a receipt with the fingerprints. Tested, including tampering. |
| 4 Ledger | ✅ | Each studio's books are double-entry in integer cents. The database refuses unbalanced entries (checked at commit, even for SQL by hand), any change or removal of entries and lines, and lines on another studio's accounts. Entry IDs come from the caller, so a retried event posts once; mistakes are undone by one reversing entry. Notes are encrypted; amounts are plain so the database can check them. On the server the tuition file is a view of the ledger (no stored copy); its entries can't be changed. Families and the books need the Finances permission. Tested, including 2,000 generated entries. |
| 11 Monitoring | ✅ | Every severe log line is counted in `server_errors` (repeats within 15 minutes on one row) and sent once to a Google Chat webhook (only Google Chat addresses are accepted). Only the error's kind, where in the code, and our own log line are kept, with IDs and numbers blanked; exception messages are never sent or stored. A failed send is only a warning, so alerts can't loop. Tested with a stand-in Chat. |
| 5 Pilot reports and the operator's page | ✅ | Staff and parents report from inside their studio; the text is encrypted with the studio's key; the page kept is checked to be a path on the site; the role is kept, never the name. Chat hears only that a report came in. The operator's page exists only with `OPS_PASSWORD`, only on the bare domain, with sign-in limits, a new session on sign-in and the form token on every action. Tested. |
| 13 Deletion | ✅ | Only the top role can delete a studio or download all its data (both logged). The subscription is cancelled at once; the studio is read-only for 30 days and can be restored; then its key is destroyed first, then its data, row and Stripe customer. Backups keep only encrypted copies, unreadable once the key's own backups expire (7 days). Tested. |
| 13 Privacy | ❗ | The privacy policy and terms on the public site are drafts; have them reviewed before launch (`docs/LAUNCH_CHECKLIST.md` section 7). Parents see their children's medical notes, as decided. |

## Setup before payment (2026-12-24)

| Section | Status | Notes |
|---|---|---|
| 5 Unpaid studios | ✅ | Checked in the one place every studio request passes, as a list of what's allowed: signed out, only the sign-in pages answer; signed in, pages can be read and setup, schedule and price forms saved. Students, invites, emails, card payments, kiosks, embeds and public pages are refused (402) until the first payment. The kiosk API answers 402. Tested, posts to unknown paths included. |
| 4 From sign-up into the studio | ✅ | A random link that works once, for 2 minutes, only in the studio just made and only while it's unpaid. Kept in memory. Once the studio is paid, that session must set up two-step before anything else opens. Tested. |
| 4 Emails before payment | ✅ | At most three reminders, to the address typed at sign-up (not verified). Sign-ups are limited per address, and names holding a web address are refused, so they can't carry a link to a stranger. Tested. |
| 7 Logo | ✅ | JPG or PNG by its first bytes, at most 50 million pixels (read before opening), redrawn here as a PNG: the uploaded file itself is never kept or served. Admins & Settings only. It is public, as it's on the sign-in page. Tested. |
| 7 Student lists | ✅ | Encrypted with the studio's key; only the top role sends one, only the signed-in operator downloads it (as an attachment, logged), and marking the students as moved over deletes it. Tested. |
| 13 Deletion | ✅ | An unpaid studio is deleted 30 days after sign-up, and only once Stripe confirms its Checkout is closed; one that may have been paid stays. Tested. |
