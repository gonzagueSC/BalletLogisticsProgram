# Launch checklist: what you do before PointeHQ goes live

The code for Phases 2–5 is written and checked (`gradle check`). What's left needs your accounts, money, signatures or
hands on real devices. Work top to bottom; each section needs the ones above it.

## 1. Decisions and approvals (no money yet)
- [ ] Approve the server's base image `eclipse-temurin:26-jre` / `26-jdk` (in `Dockerfile`; the same Java the checks use).
- [ ] Approve or decline `org.slf4j:slf4j-jdk14` (sends the web server's own messages to the log; without it, Javalin's
      startup and error messages are dropped and only PointeHQ's own log lines show).
- [ ] Push `master` and `Migration`, and tag `v1.0.1` (builds the installers). Then install 1.0.0 on a Windows PC and
      check that it offers 1.0.1 and upgrades without losing data.
- [ ] Check the name: search "PointeHQ" on the USPTO trademark search (tmsearch.uspto.gov), class 9 and 42.

## 2. Accounts to open
- [ ] **Domain:** buy `pointehq.com` at Cloudflare Registrar (at cost, and DNS lives in the same place).
- [ ] **Hosting:** a managed platform that runs a Docker image, supports a wildcard custom domain (`*.pointehq.com`) and
      has managed PostgreSQL 17 with daily backups (Render, Railway or Fly). Create two environments: `staging` and
      `production`, each with its own database and its own secrets.
- [ ] **Spending alerts** on the hosting account (and on Cloudflare if you add paid features), at a number that would
      surprise you.
- [ ] **GitHub:** turn on secret scanning and push protection for the repository (Settings > Code security).
- [ ] **2-step sign-in** on Cloudflare, the hosting account and GitHub.

## 3. Database (in each environment)
- [ ] Create the database, then an app user that can only use it (not the admin user):
```sql
CREATE ROLE pointehq_app LOGIN PASSWORD '<a long random password>';
GRANT CONNECT ON DATABASE pointehq TO pointehq_app;
GRANT USAGE, CREATE ON SCHEMA public TO pointehq_app;   -- lets the server's migrations create its own tables
```
- [ ] The database is reachable only from the app (private network), not from the internet.
- [ ] Daily backups on, encrypted (the platform's default on all three).

## 4. The server's settings (the platform's environment variables, never in git)
Copy from `server/.env.example`:

| Name | Production value |
|---|---|
| `BASE_DOMAIN` | `pointehq.com` (staging: e.g. `staging.pointehq.com`, so studios are `test.staging.pointehq.com`) |
| `SECURE` | `true` |
| `PORT` | what the platform gives (the image defaults to 8080) |
| `DATABASE_URL` | `jdbc:postgresql://<private host>:5432/pointehq` |
| `DATABASE_USER` / `DATABASE_PASSWORD` | the app user from step 3 |
| `TZ` | the studio's time zone, e.g. `America/Denver`: "today" and online check-in times use the server's clock (offline ones keep the kiosk's). One server serves studios in one time zone until studios get their own zone setting. |

- [ ] Deploy from the repository with the `Dockerfile`. Health check path: `/health`.
- [ ] First start creates the tables (Flyway). Check the log says the server started and shows no errors.

## 5. DNS and HTTPS
- [ ] In Cloudflare DNS: `*.pointehq.com` → the platform's address (CNAME), as the platform's custom-domain page says;
      add `*.staging.pointehq.com` the same way for staging, but set to **DNS only** (grey cloud): Cloudflare's free
      certificate covers one level (`*.pointehq.com`), so the platform issues the staging certificate itself.
- [ ] Add the wildcard domain in the platform so it issues the HTTPS certificate. Open `https://anything.pointehq.com/health`
      and see `ok`.
- [ ] Cloudflare SSL mode "Full (strict)". Don't use studio names `www`, `api`, `admin`, `mail` or `staging`.
- [ ] `pointehq.com` itself shows nothing yet (the public site is Phase 6); a one-page "coming soon" is fine.

## 6. Staging rehearsal (with a copy of the studio's data)
- [ ] On the studio's computer, copy the data folder (the original is never changed):
      macOS `~/Library/Application Support/Data Management App`, Windows `%APPDATA%\Data Management App`.
- [ ] Import it into staging. The database isn't on the internet, so either:
  - from the platform's shell (upload the folder there first; the settings are already set there):
```bash
java -cp "/app/lib/*" server.Importer "<uploaded data folder>" test
```
  - or from this computer, after allowing your own IP to the staging database (remove it after):
```bash
./gradlew :server:installDist
```
```bash
DATABASE_URL=... DATABASE_USER=... DATABASE_PASSWORD=... java -cp "server/build/install/server/lib/*" server.Importer "<copied data folder>" test
```
- [ ] Compare with the desktop: student count, a few balances, this week's schedule, recent attendance, two printouts.
      The importer prints its counts; anything that differs gets fixed and rehearsed again.
- [ ] Sign in at `https://test.staging.pointehq.com` with an admin account from the desktop (same passwords).
- [ ] The studio tries every feature they use on staging and signs off on the list (Phase 3's gate).
- [ ] Practice the way back once: export and open it in the desktop app (see section 9).

## 7. Before switch day
- [ ] Security audit (`security-guidelines.md` section 15): search the repo for secrets, try another studio's pages
      while signed in, try pages signed out, confirm errors show no details, run `./gradlew dependencies` and check
      Dependabot alerts.
- [ ] A restore test: restore last night's staging backup into a new database, point a staging copy at it, sign in.
- [ ] Customer agreement and privacy policy written, reviewed and signed by the studio (what data you hold, where,
      who can see it, how they get it back or deleted).
- [ ] The desktop release with the "moved" stop (this branch, `Main.movedTo`) is built, released, and installed on the
      studio's computer.
- [ ] Kiosk devices chosen and tested against staging (section 8).

## 8. Kiosks (each device)
- [ ] In the web admin: Settings > Kiosks > type a kiosk name > Get a code (good for 15 minutes, once).
- [ ] On the device open `https://<studio>.pointehq.com/kiosk`, enter the code. Revoke a lost device from the same page.
- [ ] Students > Kiosk PINs > Give each of them a PIN: every student without one gets a 4-digit PIN, shown once, so
      print or copy the list then. One student's PIN is changed from their profile (Kiosk PIN).
- [ ] Lock the device to the page:
  - **iPad:** add the page to the Home Screen, open it, turn on Guided Access (Settings > Accessibility).
  - **Android tablet:** add to Home screen, then Screen pinning (Settings > Security), or a kiosk browser app.
  - **Chromebook:** managed kiosk mode (needs Chrome Education/Enterprise), or full screen with a guest profile.
  - **Windows:** Assigned Access with Microsoft Edge in kiosk mode, URL as above.
  - **macOS / Linux:** a browser in kiosk mode (`--kiosk <url>` for Chrome or Edge) on a separate user account that
    opens it at login.
- [ ] Unplug the network, check a student in, plug it back; the check-in appears in attendance with its real time.

## 9. Switch day
- [ ] A quiet day (no classes, or after the last one).
- [ ] On the studio's computer, stop the desktop app from saving: create the `movedTo` file in the data folder.
      macOS:
```bash
echo "elite.pointehq.com" > ~/Library/Application\ Support/Data\ Management\ App/movedTo
```
      Windows (PowerShell):
```powershell
Set-Content "$env:APPDATA\Data Management App\movedTo" "elite.pointehq.com"
```
- [ ] Copy the data folder, import into production (as in section 6, studio name = the subdomain), compare the numbers.
- [ ] Pair the kiosks and give out PINs (section 8). Each admin signs in once.
- [ ] A short training: the five sections, printing, the kiosk.
- [ ] Watch the logs closely for the first week.

**The way back** (first two weeks): delete the `movedTo` file and the desktop works on its untouched folder again. To
keep what was entered on the web, export it and use that folder instead (rename the old folder aside first; the server
and desktop must be the same version, or the desktop asks to update). From the platform's shell use
`java -cp "/app/lib/*" server.Exporter elite "<new folder>"` and download the folder; from this computer (IP allowed as
in section 6):
```bash
DATABASE_URL=... DATABASE_USER=... DATABASE_PASSWORD=... java -cp "server/build/install/server/lib/*" server.Exporter elite "<new folder>"
```
The studio logo isn't on the server; add it again in the desktop's settings.

## 10. Later
- [ ] Stripe for the monthly fee (Phase 6.1), then the public site at `pointehq.com`.
- [ ] Parent login (Phase 6.9), once the web admin is in use.
- [ ] Code signing (Apple developer program, a Windows certificate) if the desktop app is still sent out.
- [ ] Desktop kiosk mode and `/updates/latest`, only if a studio needs kiosks without a browser.
