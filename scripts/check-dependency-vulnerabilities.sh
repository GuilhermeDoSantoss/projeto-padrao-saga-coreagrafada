#!/usr/bin/env bash
# Checks every dependency resolved at runtime by the Maven reactor against the OSV advisories of the Maven
# ecosystem (https://osv.dev, offline database from storage.googleapis.com).
# Usage: scripts/check-dependency-vulnerabilities.sh [scope]   (default: runtime; also: test)
# Exit: 0 no advisory matches; 1 an advisory matches; 2 the scan could not be done, so nothing is known.
# Needs: network access, curl, unzip, Java 21. Works in a fresh clone: nothing has to be built or installed first.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCOPE="${1:-runtime}"
scan_failed() {
    echo "[FAIL] the scan could not be done: $1. Nothing is known about the $SCOPE dependencies" >&2
    exit 2
}
trap 'scan_failed "a command failed at line $LINENO"' ERR
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

cd "$ROOT"
# the lists of an earlier run must not stand in for a module that is not listed now
rm -f ./*/target/osv-deps.txt
# compile: without it, the reactor does not offer a sibling module, and Maven looks for its jar in the local repository
./mvnw -q compile dependency:list -DincludeScope="$SCOPE" -DoutputFile=target/osv-deps.txt -DappendOutput=false
sed -n 's:.*<module>\(.*\)</module>.*:\1:p' pom.xml > "$WORK/modules.txt"
while read -r module; do
    [[ -s "$module/target/osv-deps.txt" ]] || scan_failed "Maven wrote no dependency list for $module"
    cat "$module/target/osv-deps.txt"
done < "$WORK/modules.txt" > "$WORK/lists.txt"
# the first field of a line is group:artifact:type[:classifier]:version:scope
awk '
    NF == 0 || $1 == "none" || /^The following files have been resolved:/ { next }
    { n = split($1, p, ":") }
    n != 5 && n != 6 { print "unreadable dependency: " $0 > "/dev/stderr"; bad = 1; next }
    { print p[1] ":" p[2] ":" p[n - 1] }
    END { exit bad }
' "$WORK/lists.txt" | sort -u > "$WORK/deps.txt"
echo "[info] $(wc -l < "$WORK/deps.txt") distinct $SCOPE dependencies"

curl -fsSL -o "$WORK/maven.zip" https://storage.googleapis.com/osv-vulnerabilities/Maven/all.zip
mkdir -p "$WORK/db"
unzip -q "$WORK/maven.zip" -d "$WORK/db"
echo "[info] $(find "$WORK/db" -name '*.json' | wc -l) OSV advisories for Maven"

# classpath from the local Maven repository: Jackson 2 to read the JSON, maven-artifact for version ordering
M2="${MAVEN_REPO:-$HOME/.m2/repository}"
./mvnw -q dependency:get -Dartifact=com.fasterxml.jackson.core:jackson-databind:2.20.0 >/dev/null
./mvnw -q dependency:get -Dartifact=org.apache.maven:maven-artifact:3.9.11 >/dev/null
CP="$M2/com/fasterxml/jackson/core/jackson-databind/2.20.0/jackson-databind-2.20.0.jar"
CP="$CP:$M2/com/fasterxml/jackson/core/jackson-core/2.20.0/jackson-core-2.20.0.jar"
CP="$CP:$(find "$M2/com/fasterxml/jackson/core/jackson-annotations" -name 'jackson-annotations-2.20*.jar' | head -1)"
CP="$CP:$M2/org/apache/maven/maven-artifact/3.9.11/maven-artifact-3.9.11.jar"

matched=0
java -cp "$CP" "$ROOT/scripts/tools/OsvMatch.java" "$WORK/deps.txt" "$WORK/db" || matched=$?
case "$matched" in
    0) echo "[ ok ] no known vulnerability in the $SCOPE dependencies" ;;
    3)
        echo "[FAIL] known vulnerabilities above: pin a fixed version (pom.xml dependencyManagement) or document why not"
        exit 1
        ;;
    *) scan_failed "the comparison with the advisories stopped (exit code $matched)" ;;
esac
