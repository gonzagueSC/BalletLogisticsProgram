# BalletLogisticsProgram
A program that I am developing that solves most ballet studios' data management nightmares. Using this repo to prove I built it. Started a little late into the development, but still want to have it here

## PointeHQ (formerly Ballet Logistics Center): sending it to someone
Download the file for their computer from the repo's Releases page:
- **Mac (Apple Silicon, M1 or newer):** `PointeHQ-<version>-mac-apple-silicon.dmg`
- **Mac (Intel):** `...-mac-intel.dmg`
- **Windows:** `PointeHQ-<version>.exe` (installer).

Nothing else needs installing; Java is inside. The app isn't signed yet, so the first time:
- **Mac:** open the .dmg, drag the app to Applications, then right-click it → **Open** → **Open**. (Or System Settings → Privacy & Security → **Open Anyway**.)
- **Windows:** if SmartScreen says "Windows protected your PC", click **More info** → **Run anyway**.

On first launch it asks to create the first admin account. The app keeps student records (including medical notes) on the computer itself, so turn on the computer's disk encryption: FileVault on a Mac (System Settings → Privacy & Security), BitLocker or Device Encryption on Windows. Each computer keeps its own studio data; updating to a newer version keeps it.

After that, updates come by themselves: when a newer release is out, the app offers it on start-up, then downloads it, installs it and reopens. The version is shown at the bottom of the main menu.
