#!/usr/bin/env bash
# Builds the standalone app for the system it runs on (jpackage can't build for another one), with Java inside, so the
# person you send it to installs nothing else:
#   macOS   -> build/dist/PointeHQ-<version>.dmg
#   Windows -> build/dist/PointeHQ-<version>.exe, an installer (run from Git Bash, with the WiX toolset)
# Old saved data must still open, and studios must stay apart, so those two checks run first and stop the build if they fail.
# Usage: packaging/build.sh [version]        (needs JDK 26)
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION="${1:-1.0.0}"
NAME="PointeHQ"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) OS=windows; SEP=";" ;; Darwin) OS=mac; SEP=":" ;; *) OS=linux; SEP=":" ;; esac

rm -rf build && mkdir -p build/classes build/compat build/input build/dist
find src -name '*.java' > build/sources.txt
javac -nowarn -encoding UTF-8 -d build/classes -cp "lib/*" @build/sources.txt
javac -nowarn -encoding UTF-8 -d build/compat -cp "build/classes${SEP}lib/*" compat/CompatCheck.java compat/StudioIsolationCheck.java
java -cp "build/compat${SEP}build/classes${SEP}lib/*" CompatCheck compat/data-v1
java -cp "build/compat${SEP}build/classes${SEP}lib/*" CompatCheck compat/data-v2
java -cp "build/compat${SEP}build/classes${SEP}lib/*" StudioIsolationCheck compat/data-v1

jar --create --file build/input/PointeHQ.jar --main-class control.Main -C build/classes .
cp lib/*.jar build/input/
jars=$(ls build/input/*.jar | tr '\n' "$SEP")
# only the parts of Java the app uses, plus Spanish dates (localedata) and screen-reader support (accessibility)
modules="$(jdeps --print-module-deps --ignore-missing-deps --multi-release 26 --class-path "$jars" build/input/PointeHQ.jar),jdk.localedata,jdk.accessibility"

common=(--name "$NAME" --app-version "$VERSION" --input build/input --main-jar PointeHQ.jar --main-class control.Main
	--add-modules "$modules" --description "Studio management for ballet schools" --dest build/dist)
if [ "$OS" = mac ]; then
	jpackage "${common[@]}" --type dmg --icon packaging/icon.icns --mac-package-identifier com.balletlogistics.center
elif [ "$OS" = windows ]; then
	# the upgrade UUID must never change: it's how a new installer replaces the old version instead of installing beside it
	jpackage "${common[@]}" --type exe --icon packaging/icon.ico --win-per-user-install --win-menu --win-shortcut \
		--win-upgrade-uuid 4B19E475-64CE-4AE8-8891-9053F1D7EDC5
else
	jpackage "${common[@]}" --type app-image
fi
ls build/dist
