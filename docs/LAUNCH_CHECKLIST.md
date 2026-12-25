# Launch checklist: what you do before PointeHQ goes live

The code for Phases 2–6 is written and checked (`gradle check`, with Stripe played by a stand-in). What's left needs your
accounts, money, signatures or hands on real devices. Work top to bottom; each section needs the ones above it. Phase 6
added no new libraries: Stripe is called over its plain web API.

## 1. Decisions and approvals (no money yet)
- [x] Approve the server's base image `eclipse-temurin:26-jre` / `26-jdk` (in `Dockerfile`; the same Java the checks use).
      Approved 2026-12-07.
- [x] Approve `org.slf4j:slf4j-jdk14` (approved and added 2026-12-01).
- [x] Push `master` and `Migration`, and tag `v1.0.1` (builds the installers).
- [ ] Check the v1.0.1 build finished on GitHub (Actions tab) and the Release has the three files. Then install 1.0.0 on
      a Windows PC and check that it offers 1.0.1 and upgrades without losing data.
- [ ] Check the name: search "PointeHQ" on the USPTO trademark search (tmsearch.uspto.gov), class 9 and 42.

## 2. Accounts to open
- [ ] **Domain:** buy `pointehq.com` at Cloudflare Registrar (at cost, and DNS lives in the same place).
- [ ] **Hosting:** a managed platform that runs a Docker image, supports a wildcard custom domain (`*.pointehq.com`) and
      has managed PostgreSQL 17 with daily backups (Render, Railway or Fly). Create two environments: `staging` and
      `production`, each with its own database and its own secrets.
- [ ] **Spending alerts** on the hosting account (and on Cloudflare if you add paid features), at a number that would
      surprise you.
- [ ] **GitHub:** turn on secret scanning and push protection for the repository (Settings > Code security).
- [ ] **Stripe:** open the account (business details, bank account for payouts). Turn on Connect (Settings > Connect):
      the studios connect their own Standard accounts; set the platform name and logo they'll see.
- [ ] **2-step sign-in** on Cloudflare, the hosting account, GitHub and Stripe.

## 3. Database (in each environment)
- [ ] Create the database, then an app user that can only use it (not the admin user):
```sql
CREATE ROLE pointehq_app LOGIN PASSWORD '<a long random password>';
GRANT CONNECT ON DATABASE pointehq TO pointehq_app;
GRANT USAGE, CREATE ON SCHEMA public TO pointehq_app;   -- lets the server's migrations create its own tables
```
- [ ] The database is reachable only from the app (private network), not from the internet.
- [ ] Daily backups on, encrypted (the platform's default on all three).
- [ ] **The key database:** a second, separate small PostgreSQL (its own instance, not a second database inside the
      first, so its backups are separate). Same private-network rule and its own app user. Keep its backups for
      **7 days only**: a deleted studio's data is unreadable everywhere once its key has left those backups (30 days of
      undo + 7). Keep a standby copy if the platform offers one: losing this database and its backups loses every studio's data.
- [ ] **The master key:** make it once per environment with `openssl rand -base64 32`, put it in `MASTER_KEY`, and keep a
      copy in a password manager that two people can reach. Without it, no studio's data can be read again.

## 4. The server's settings (the platform's environment variables, never in git)
Copy from `server/.env.example`:

| Name | Production value |
|---|---|
| `BASE_DOMAIN` | `pointehq.com` (staging: e.g. `staging.pointehq.com`, so studios are `test.staging.pointehq.com`) |
| `SECURE` | `true` |
| `PORT` | what the platform gives (the image defaults to 8080) |
| `DATABASE_URL` | `jdbc:postgresql://<private host>:5432/pointehq` |
| `DATABASE_USER` / `DATABASE_PASSWORD` | the app user from step 3 |
| `KEYS_DATABASE_URL` / `KEYS_DATABASE_USER` / `KEYS_DATABASE_PASSWORD` | the key database from step 3 (the server won't start without it) |
| `MASTER_KEY` | the master key from step 3 |
| `STRIPE_SECRET_KEY` | Stripe's secret key (`sk_test_…` on staging, `sk_live_…` in production); see section 4b |
| `STRIPE_PRICE` | the monthly plan's tiered Price ID (`price_…`), see section 4b |
| `STRIPE_CAMPUS_PRICE` | the extra-campus Price ID (`price_…`), see section 4b. Unset: extra campuses are free |
| `STRIPE_WEBHOOK_SECRET` / `STRIPE_CONNECT_WEBHOOK_SECRET` | the two webhook endpoints' signing secrets (`whsec_…`) |
| `CHAT_WEBHOOK_URL` | a Google Chat incoming webhook (in the Chat space: Apps & integrations > Webhooks > Add; it starts `https://chat.googleapis.com/`). Server errors and pilot reports post there, with no personal data. Leave unset for no messages. |
| `OPS_PASSWORD` | a long random password (`openssl rand -base64 24`) for the operator's page `https://pointehq.com/ops` (pilot reports and recent errors). Keep it in your password manager. Unset: the page doesn't exist. |
| `RESEND_API_KEY` | Resend's sending key (`re_…`), see section 4c. Unset: emails are recorded at `/ops` but not sent, so password resets and invites don't arrive. |
| `MAIL_FROM` | optional; an address on the domain verified in Resend (defaults to `notices@BASE_DOMAIN`) |
| `TRUST_PROXY` | `render`: take the visitor's address from the header Render's edge sets. Without it every visitor shares Render's proxy address, so one person's wrong passwords lock the whole studio's sign-in |
| `TZ` | the default time zone, e.g. `America/Denver`, for studios that haven't chosen their own (Settings > Time zone and currency). Each studio's "today" and online check-in times follow its own zone (offline ones keep the kiosk's). |

- [ ] Deploy from the repository with the `Dockerfile`. Health check path: `/health`. The web server lives on the
      `Migration` branch: point staging at `Migration`; merge it into `master` before production and point production at `master`.
- [ ] First start creates the tables (Flyway). Check the log says the server started and shows no errors.

## 4b. Stripe (test mode on staging first, then the same in live mode for production)
- [ ] Product "PointeHQ" with one monthly, recurring Price, priced by **volume tiers** with a **flat amount** per tier
      and $0 per unit: 1–100 $40, 101–250 $70, 251–500 $100, 501–1,000 $140, 1,001–3,000 $175, 3,001 and up $205. The
      quantity is the student count, so Stripe charges the whole tier's flat amount. Its ID is `STRIPE_PRICE`. The same
      tiers are on the site's pricing page (`BillingPages.TIERS`): change both together.
- [ ] A second monthly, recurring Price for "Extra campus": standard pricing, **$60 per unit**. Its ID is
      `STRIPE_CAMPUS_PRICE`; the quantity is the campuses past the first. The same $60 is on the pricing page
      (`BillingPages.CAMPUS`): change both together.
- [ ] Upcoming renewal events on (Settings > Billing > Subscriptions and emails: "Send upcoming renewal events", a few
      days ahead). Before each renewal PointeHQ counts the studio's students (all but inactive) and sets the quantity,
      without proration, so the next month is billed at the right tier. It also sets the loyalty discount (a coupon
      `loyalty-2` … `loyalty-20`, made on first use; it replaces any other coupon on the subscription).
- [ ] On staging, run a subscription through a Stripe **test clock** for 7 months: the 4th and 7th invoices show 2% and
      4% off, and the tier still follows the student count.
- [ ] Customer portal (Settings > Billing > Customer portal): allow updating the card, seeing invoices and cancelling.
- [ ] Failed payments (Settings > Billing > Revenue recovery): keep retrying; after the last retry either cancel the
      subscription or mark it unpaid (PointeHQ treats both as unpaid: banner, then read-only after 14 days).
- [ ] Webhook endpoint for **your account**: `https://pointehq.com/stripe/webhook` (staging:
      `https://staging.pointehq.com/stripe/webhook`), events `checkout.session.completed`,
      `checkout.session.async_payment_succeeded`, `checkout.session.async_payment_failed`,
      `customer.subscription.created`, `customer.subscription.updated`,
      `customer.subscription.deleted`, `invoice.upcoming`. Its signing
      secret is `STRIPE_WEBHOOK_SECRET`.
- [ ] Webhook endpoint for **connected accounts** (tuition, autopay, tickets, trials, masterclasses, intensives and
      audition fees): the same URL, events `checkout.session.completed`, `checkout.session.expired` (frees held seats
      and places), `checkout.session.async_payment_succeeded`, `checkout.session.async_payment_failed`,
      `payment_intent.succeeded`, `payment_intent.payment_failed`. Its signing secret is `STRIPE_CONNECT_WEBHOOK_SECRET`.
- [ ] Bank payments (ACH): Settings > Connect > Payment methods, turn on **ACH Direct Debit** (US bank account) for
      connected accounts. Without it, only cards are offered.
- [ ] The key: the secret key works; a restricted key is safer if it can write Checkout Sessions, Customer portal
      sessions, Accounts, Account links and Subscriptions, and read Accounts.
- [ ] Stripe's dashboard > Webhooks > "Send test event" with a made-up signature is refused (400) and shows in the log.

## 4c. Email (Resend): password resets, admin invites, receipts and reminders
- [ ] Open a Resend account (2-step sign-in on) and add the domain `pointehq.com`.
- [ ] Add the DNS records Resend shows (an SPF TXT and MX on its sending subdomain, and a DKIM TXT) in Cloudflare, set to
      **DNS only**, and wait until Resend says Verified. Add a DMARC record too: TXT `_dmarc` → `v=DMARC1; p=none;`.
- [ ] Create an API key with **Sending access** only, restricted to `pointehq.com`. Put it in `RESEND_API_KEY` (one key
      per environment, so a leaked staging key can be revoked alone).
- [ ] On staging: Forgot your password? with your own address arrives, and the link works once.

## 5. DNS and HTTPS
- [ ] On Render: add `pointehq.com` and `*.pointehq.com` as custom domains on the production web service (a wildcard
      only works when the bare domain also points to Render). Render lists the records to add: a CNAME `*` → the
      service's `….onrender.com`, the bare domain the same way, and a CNAME `_acme-challenge` → `….verify.renderdns.com`
      so it can issue the wildcard certificate. Add them in Cloudflare as **DNS only** (grey cloud), as Render advises.
      Staging the same way with `staging.pointehq.com` and `*.staging.pointehq.com` on the staging service.
- [ ] Add the wildcard domain in the platform so it issues the HTTPS certificate. Open `https://anything.pointehq.com/health`
      and see `ok`.
- [ ] Don't use studio names `www`, `api`, `admin`, `mail` or `staging`.
- [ ] `pointehq.com` and `www.pointehq.com` → the platform too (Cloudflare flattens the bare-domain CNAME): they show
      the public site. Open `https://pointehq.com/` and `/pricing`.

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
- [ ] Sign-up end to end on staging, with Stripe test cards: `https://staging.pointehq.com/signup`, pay with
      `4242 4242 4242 4242`; the welcome page turns into "Your studio is ready" and the admin signs in. (Desktop data
      is brought over by hand with the Importer, as in this section.)
- [ ] A failed payment: make that test subscription's next payment fail in Stripe's test mode (Stripe's guide
      "Test subscriptions": the card `4000 0000 0000 0341` declines charges, and a test clock moves time to the renewal).
      The admin pages show the yellow banner with the date. To see read-only without waiting 14 days, on staging only:
      `update studios set unpaid_since = now() - interval '15 days' where subdomain = 'test-signup';` then try to save
      something (refused) and update the card in Settings > Billing (saving works again once Stripe confirms).
- [ ] Card payments: Settings > Card payments > Connect Stripe (test mode), finish Stripe's test setup, Turn on; give a
      test student a balance, invite yourself as a parent (section 8b), pay with `4242…`; the payment appears in the
      student's tuition once.
- [ ] In a real browser, sign-up, Subscribe, Manage, Connect and Pay each land on Stripe's page (the browser's security
      policy allows only Stripe's own addresses; the checks can't see a browser's refusal).

## 7. Before switch day
- [ ] Security audit (`security-guidelines.md` section 15): search the repo for secrets, try another studio's pages
      while signed in, try pages signed out, confirm errors show no details, run `./gradlew dependencies` and check
      Dependabot alerts.
- [ ] A restore test: restore last night's staging backups (both databases) into new ones, point a staging copy at
      them with the same `MASTER_KEY`, sign in.
- [ ] Customer agreement and privacy policy written, reviewed and signed by the studio (what data you hold, where,
      who can see it, how they get it back or deleted). The site has plain-language drafts marked "Draft" at `/privacy`
      and `/terms` (text in `server/src/main/jte/public.jte`): have them reviewed, replace the text, and remove the
      "Draft" lines before production.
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

## 8b. Parents, embeds and card payments (each studio, when it wants them)
- [ ] **Parents** (admins whose role has both Students and Finances, since parents see tuition): a student's page >
      Parents > type the parent's email > Make a link > Email it (opens your own mail
      with the link filled in). The link works once, for 7 days. A parent who forgot their password gets a new link the
      same way ("New sign-in link"). Parents sign in at `https://<studio>.pointehq.com/parent/login`.
- [ ] **Embeds:** Settings > Website embeds > Turn on, then paste the code shown into the studio's website (Wix: Add >
      Embed code > Embed HTML; Squarespace: an Embed or Code block; WordPress: a Custom HTML block). Trial requests show
      under Students > Trial requests and on the home page.
- [ ] **Card payments:** Settings > Card payments > Connect Stripe; the studio finishes Stripe's setup (its own bank
      account), then Turn on (refused until Stripe says the account can take charges). Parents then see "Pay … by card"
      when they owe. Turning it off keeps the account, so payments already made still count.
- [ ] **Their own address** (premium): the studio adds a CNAME `portal.theirstudio.com` → the platform's address at
      their DNS host; you add the domain in the platform; then in the database
      `update studios set custom_domain = 'portal.theirstudio.com' where subdomain = '<studio>';` and open
      `https://portal.theirstudio.com/login`.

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
- [ ] A short training: the five sections, printing, the kiosk, parents and embeds (section 8b).
- [ ] The first studio was imported by hand, so it shows "No subscription on file" under Settings > Billing. When it's
      time to bill them, they press Subscribe there (or keep billing them by arrangement).
- [ ] Watch the logs closely for the first week. Pilot reports and errors arrive in the Google Chat space and at
      `https://pointehq.com/ops`; once a week, copy what was decided into `docs/PILOT_FEEDBACK.md`.
- [ ] An outside uptime check on `https://pointehq.com/health` every few minutes (the host's own health check, or a
      free monitor such as UptimeRobot), alerting you if it stops answering: the Chat alerts can't fire if the server is down.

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
- [x] Send parent sign-in links through Resend (done 2026-12-15: emailed and shown once).
- [x] Per-studio time zone and currency (done 2026-12-15: Settings > Time zone and currency; USD, MXN, CAD, EUR, GBP;
      the currency locks once money is on record; bank payments are US dollars only). For a studio outside the US, its
      own Stripe account must be in that country so it can take that currency.
- [ ] Code signing (Apple developer program, a Windows certificate) if the desktop app is still sent out.
- [ ] Desktop kiosk mode and `/updates/latest`, only if a studio needs kiosks without a browser.
