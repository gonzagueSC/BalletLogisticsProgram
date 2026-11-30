# Phase 4: the kiosk talks to the server

**Progress (2026-11-30):**
- ✅ Web kiosk at `<studio>.pointehq.com/kiosk`: pairing code from Settings > Kiosks, a revocable device key, student
  PINs (given out from the student directory), check-in and check-out, the student's week and inbox, an offline queue
  sent later with real times (sent twice counts once), and a service worker so it opens offline. Works in any browser's
  kiosk mode, so it covers every OS. Checked in both folder and database modes.
- ⏳ Desktop kiosk mode and `/updates/latest`: deferred; the web kiosk covers every device until a studio needs them.
- ⏳ Lockdown on real hardware: steps in `docs/LAUNCH_CHECKLIST.md`.

**Goal:** students check in on any hardware (a Windows, Mac or Linux computer, or an iPad, Android tablet or
Chromebook), locked to the kiosk, working through internet drops, and updated from the server. **Effort:** about 4–6
sessions.

## Done when
- A kiosk is paired with a studio in a minute, and the admin can see and revoke it.
- Students can check in and out, see their schedule, inbox, reservations and past auditions, signed in with their name
  and a PIN.
- With the network unplugged, check-ins keep working and appear on the server, with the right times, once it's back.
- Each lockdown guide (Windows, macOS, Linux, iPad, Android, ChromeOS) is followed once on real hardware or a simulator.

## Two forms, one server
- **Desktop kiosk:** the existing app started in kiosk mode, which shows only the kiosk screens full-screen. Leaving it
  needs an admin PIN. Installers for Windows, macOS and Linux (`.deb`) come from the same build.
- **Web kiosk:** a kiosk page for tablets and Chromebooks, installable to the home screen (a PWA), with the same screens.

## Design
- **Pairing:** the admin creates a short pairing code on the web, and the kiosk enters it once. The server then gives the
  kiosk its own device key, revocable from the admin panel. The desktop keeps the key in the OS's protected storage; the
  tablet keeps it in the browser's storage.
- **Student sign-in:** name plus a 4-digit PIN set by the studio. (Today it's name plus birth date, which a classmate
  could know.) PIN attempts are limited per student and per device.
- **API:** check-in and check-out, today's classes, a student's schedule, inbox, reservations and past auditions. Every
  call carries the device key, and the server checks the student belongs to that studio.
- **Offline:** check-ins made without a connection are queued on the kiosk with their real time and a unique id. They're
  sent when the connection returns, and sending one twice changes nothing. The kiosk shows "offline, saved" so students
  aren't confused.
- **Updates:** the desktop kiosk asks `/updates/latest` with its device key (the gate from Phase 2) and updates
  overnight, or when idle, never in the middle of a check-in.

## Lockdown guides
- **Windows:** Assigned Access (Windows Pro), a kiosk account that runs only PointeHQ.
- **macOS:** a dedicated standard user that opens PointeHQ at login, with other apps limited by Screen Time.
- **Linux:** auto-login to a minimal session that starts PointeHQ.
- **iPad:** Guided Access. **Android:** screen pinning or a kiosk-mode app. **ChromeOS:** kiosk mode.

## Security checklist for this phase
- [ ] Device keys are unguessable, stored securely, revocable, and only allowed the kiosk actions.
- [ ] PIN attempts limited; a student's data never shown to another student.
- [ ] The kiosk shows only what students need: no tuition amounts, no medical notes, no other students' details.
- [ ] Queued offline check-ins are kept only until they're sent.

## Risks
- **Tablets clear their storage,** which unpairs the kiosk. Pairing again takes a minute; the guide says how.
- **Clock drift** on a kiosk skews offline times. The server compares them with its own clock and flags big gaps.
