# Phase 1: untangle the rules from storage and globals

**Status: done (2026-11-29).** Slices 1–6 are committed on `Migration`; the studio isolation check and the
compatibility check run with every build.

**Goal:** the same rules can run for many studios at once, with their data stored anywhere, while the desktop app keeps
working exactly as it does today. The studio sees no change. **Effort:** about 3–5 sessions.

## Done when
- One program can open two studios at once (two data folders) and each sees only its own data. A test proves it.
- Data is read and written through a store interface. Today's files are one implementation, and the database (Phase 2)
  will be another.
- No program-wide variable holds a studio's data or its logged-in admin (checked with a search, listed in the PR).
- The desktop app behaves the same: every existing check and the compatibility check pass, and a smoke test by hand of
  check-in, a schedule change, a payment and a printout.

## What's there today
- `EntityMapper.get(X.class)` (222 calls) hands out one shared copy of each registry, built from one data folder.
- `FilePaths` (32 references) holds data-folder locations as fixed values worked out once at start-up.
- `Session` (30 references) holds one logged-in admin for the whole program.
- Storage goes through `DB.java`: only 2 places create a `DB` and 2 list folders (attendance months). The rest of the
  file access (53 `new File(...)`) builds paths, or handles files the user picks, like PDFs and the logo.
- Data isn't only registries: attendance is one file per day, each student has a file, and each production has a folder.

## Design
- **Studio context:** a small object holding a studio's data location, its loaded registries and the signed-in admin.
- **Which studio is current:** the server binds one per request with a `ScopedValue` (built into Java 25 and later; it
  can't leak between requests). When nothing is bound, the desktop's single studio is used, so the 222 calls to
  `EntityMapper.get` stay exactly as they are and simply return the current studio's copy.
- **Locations:** `FilePaths` values become small methods that work from the current studio's location (32 edits).
- **Store:** `DB.java` reads and writes through a `Store` with read, write, exists, list and delete by path *within the
  studio*. `FileStore` is today's behavior. Paths stay the same as today's file layout, so the database version
  (Phase 2) can keep one record per current file, and data moves across unchanged.
- **Signed-in admin:** `Session`'s methods keep their names but read and write the current context.
- **User-picked files** (saving a PDF, choosing a logo) stay outside the store: the desktop keeps the OS dialogs, and the
  server will stream them instead.

## Slices (each one committed and checked on its own)
1. **Studio context + desktop default.** `EntityMapper` keeps one set of registries per context. Desktop unchanged.
2. **Locations from the context.** Convert `FilePaths`, then check that no data path is fixed at start-up any more.
3. **Store interface.** Route the 2 `new DB(...)` and the attendance folder listing through `FileStore`.
4. **Admin per context.** Move `Session` into the context.
5. **Find other program-wide state.** Search for `static` fields holding studio data (the caches inside registries, the
   open report presets in `Printing`, the login-attempt counter) and move each into the context or justify it.
6. **Two-studio proof.** A test opens two copies of the compatibility sample in separate contexts, changes one, and checks
   the other didn't move. It also runs both at once on different threads.

## Backwards compatibility
Nothing about the saved files changes in this phase; the compatibility check must pass after every slice.

## Security
- A context can only see paths inside its own studio location: the store refuses `..` and absolute paths. A test
  tries to escape.
- One studio's data can never be read through another's context. The slice 6 test covers this.

## Risks
- **Hidden program-wide state** that the search misses would leak between studios on the server. Slice 5 plus the
  two-thread test guard against it.
- **Swing's background threads** (screens load on worker threads) must see the desktop's default studio. The desktop
  default covers every thread, so this holds.
