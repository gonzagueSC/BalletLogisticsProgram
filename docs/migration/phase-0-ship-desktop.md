# Phase 0: ship the desktop app and prepare

**Goal:** the studio runs a stable desktop app that updates itself, while the name, domain and paperwork get ready for
the web. **Effort:** about 1 session, plus your own errands.

## Done when
- v1.0.1 (PointeHQ) is released and installed at the studio, and its updater sees later releases.
- `pointehq.com` is registered and the social handles are claimed.
- GitHub secret scanning and push protection are on.
- A customer agreement and a privacy policy are drafted.

## Steps
1. ✅ Rename to PointeHQ, stronger passwords, login limit, rename-safe updates (committed on `master`).
2. Push `master` and `Migration`, then tag `v1.0.1`. GitHub Actions builds the Mac and Windows installers.
3. **First Windows test:** install `PointeHQ-1.0.1.exe` on a Windows computer and check that it opens. Then make a small
   `v1.0.2` and confirm the app offers it, installs it and reopens. This is the only real test of the Windows updater.
4. Hand v1.0.1 to the studio once (v1.0.0 has no updater). From then on, updates arrive by themselves.
5. Search the USPTO for "PointeHQ" in software (classes 9 and 42); buy `pointehq.com` at Cloudflare Registrar.
6. Turn on secret scanning and push protection: repo Settings → Code security.
7. Draft the agreement and privacy policy from a reputable template. A lawyer reviews them before any money or real data
   reaches the server (Phase 5).
8. Tell the studio the plan: after your guesting, the web version comes, and their data moves over for them.

## Rules for this phase
- `master` only receives fixes. New features go to `Migration`.
- Any fix to saved data follows AGENTS.md (backwards compatibility) and passes the compatibility check.

## Risks
- **The Windows updater fails on first try.** If so, the studio installs the next version by hand once while it's fixed.
  Test step 3 before handing anything to the studio.
- **Someone registers the domain first.** Buy it soon.
