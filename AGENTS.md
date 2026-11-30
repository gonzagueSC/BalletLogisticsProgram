# AGENTS.md

## Graphify (required on every codebase)
- If `graphify-out/graph.json` is missing, run `graphify update .` and make sure `graphify-out/` is gitignored.
- Run `graphify query "<question>"` before grepping or reading source files.
- Run `graphify update .` after changing code.

## Working with the user
- Before touching the codebase, read the whole prompt and come back with any questions first. Start coding only after they're answered.
- When something looks wrong, don't just state the problem: propose several solutions, each with its tradeoffs.

## Security (required on every change)
Follow `security-guidelines.md`; its section 1 rules apply to every change, and `docs/SECURITY_REVIEW.md` tracks where the
app stands against it. In short: no secrets in code or the app; every rule enforced where the data lives (the server, once
there is one), never only in the screens; validate input; generic errors; name any new dependency before adding it; a test
for every access rule; point out any security concern noticed, even outside the task.

## Backwards compatibility (required from app version 1.0.0 on)
The app is sent to other studios, so data saved by any older version must open in a newer one with nothing lost.
- Never rename or remove a saved field, file or folder. The data folder name ("Data Management App") never changes.
- A new saved field is optional: when it's missing, use the old behavior as its default.
- If a change has to alter how something is saved: raise `Migrations.DATA_VERSION`, add the step that upgrades data
  from the version before to `Migrations.STEPS`, freeze a copy of the old data as `compat/data-v<N>`, and extend
  `compat/CompatCheck.java` to check it.
- `packaging/build.sh` runs the compatibility check before every build; it must pass. Run it after any change to saved data:
  `java -cp "<compiled classes>:lib/*:<compiled CompatCheck>" CompatCheck compat/data-v1`.
- Data stamped by a newer version is refused (the app asks to update) rather than changed.
- `compat/StudioIsolationCheck.java` (also run by the build) proves two studios open at once never see each other's data,
  signed-in admin or files. Studio data is reached only through `Studio`, `EntityMapper.get` and `FilePaths` at the
  moment it's needed, never kept in a static field.
- Say in the commit message when a change touches saved data, and how old data still reads.

## Building the standalone apps
- `packaging/build.sh [version]` builds for the system it runs on: a `.dmg` on macOS; an `.exe` installer on Windows (Git Bash, WiX). Java is bundled.
- The in-app updater (`control/Updates.java`) picks release files by name ending: `-mac-apple-silicon.dmg`, `-mac-intel.dmg`, `.exe`. Keep those names.
- Pushing a tag like `v1.0.1` builds all of them on GitHub Actions (`.github/workflows/build-apps.yml`) and attaches them to a Release.
- The Windows upgrade UUID in `packaging/build.sh` must never change; it lets a new installer replace the old one.
