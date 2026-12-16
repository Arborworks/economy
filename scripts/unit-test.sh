#!/usr/bin/env bash
# Unit checks that need no game: compiles the mod, then runs test/**/*Test.java (plain main(), no JUnit)
# against arbor's api classes. JAVA_HOME=<jdk 25> [ARBOR_REPO=<arbor checkout>] scripts/unit-test.sh
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
ARBOR_REPO="${ARBOR_REPO:-../arbor}"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO=../mc-arbor
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
./gradlew --offline --max-workers=2 --console=plain -q -ParborRepo="$ARBOR_REPO" classes
out="$(mktemp -d)"; cp_="build/classes/java/main:$ARBOR_REPO/api/build/classes/java/main"
"$JAVA_HOME/bin/javac" -d "$out" -cp "$cp_" $(find test -name '*.java')
# the last release's classes (git HEAD), for the crash tests that run the same script against both versions
released_ref="${ECONOMY_RELEASED_REF:-4525b01}"   # release 0.2.0; override when a newer release exists
old_src="$(mktemp -d)"; trap 'rm -rf "$out" "$old_src"' EXIT
mkdir -p "$old_src/src" "$out/old"
for f in Economy Purse; do git show "$released_ref:src/dev/danielstephenson/arbor/economy/$f.java" > "$old_src/src/$f.java"; done
"$JAVA_HOME/bin/javac" -d "$out/old" -cp "$ARBOR_REPO/api/build/classes/java/main" "$old_src"/src/*.java
for t in $(cd test && find . -name '*Test.java' | sed 's|^\./||; s|\.java$||; s|/|.|g'); do
  "$JAVA_HOME/bin/java" -Dold.classes="$out/old" -cp "$out:$cp_" "$t"
done
