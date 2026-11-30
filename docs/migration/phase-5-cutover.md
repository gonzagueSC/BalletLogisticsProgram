# Phase 5: cutover

**Progress (2026-11-30):**
- ✅ Desktop stop: a `movedTo` file in the desktop's data folder (holding the studio's address) makes the app say
  "PointeHQ has moved to …" with a button to open it, before it reads or saves anything. Deleting the file turns it back
  on. The importer never copies that file. (Instead of a read-only browse mode: the web already shows everything, and
  this way nothing on the desktop can write by accident.)
- ✅ Way back: `server.Exporter <studio> <new folder>` writes a studio from the database as a desktop data folder,
  including everything entered on the web; checked by exporting, importing again and comparing.
- ✅ `Dockerfile` for the hosting platform.
- ⏳ The rehearsal and switch day: steps in `docs/LAUNCH_CHECKLIST.md`.

**Goal:** the studio switches from the desktop app to the web in one planned move, with nothing lost and a way back.
**Effort:** about 1–2 sessions, plus a dress rehearsal and a training session.

## Ready to switch when (all of these)
- Every feature on the studio's own list (Phase 3) is marked web parity and signed off by them.
- The kiosk works on their actual hardware (Phase 4).
- The full pre-launch audit in `security-guidelines.md` section 15 is done: secret search, every endpoint checked for
  sign-in + studio + role + input checks, cross-studio attempts refused, requests without a session refused, debug off,
  dependencies audited, spending alerts set.
- A restore from backup has worked within the last month.
- The customer agreement and privacy policy are reviewed and signed.

## The rehearsal (a week or two before)
1. Copy their data folder and import it into staging.
2. Compare: student count, balances, this week's schedule, recent attendance and a few printouts, desktop vs web.
3. Fix anything that differs, then rehearse again until it matches.

## Switch day
1. Choose a quiet day: no classes, or after the last class.
2. Put the desktop app in read-only mode (a new release that stops saving and says "PointeHQ has moved to
   `<studio>.pointehq.com`").
3. Copy their data folder and import it into production. Compare the same numbers as in the rehearsal.
4. Pair the kiosk, and give each admin their sign-in.
5. A short training session: the five sections, printing, the kiosk.
6. Watch the logs and error alerts closely for the first week.

## Way back
- Their original data folder is never changed. For about two weeks, going back means turning off read-only on the desktop.
- Because the server keeps one record per original file, it can write the data back out as a desktop data folder,
  including anything entered on the web since the switch.

## Risks
- **A missed difference** between desktop and web shows up after the switch. The rehearsal comparison and the way back
  limit the damage.
- **People keep using the desktop by habit.** Read-only mode, with a clear message, prevents data going to the wrong place.
