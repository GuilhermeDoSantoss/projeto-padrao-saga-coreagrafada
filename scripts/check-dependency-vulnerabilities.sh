#!/usr/bin/env bash
# Checks every dependency resolved at runtime by the Maven reactor against the OSV advisories of the Maven
# ecosystem (https://osv.dev, offline database from storage.googleapis.com). Exit 1 when an advisory matches.
# Usage: scripts/check-dependency-vulnerabilities.sh [scope]   (default: runtime; also: test)
# Needs: the Maven wrapper (dependencies already downloaded), curl, unzip, Java 21. Works offline after the download.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCOPE="${1:-runtime}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

cd "$ROOT"
./mvnw -q dependency:list -DincludeScope="$SCOPE" -DoutputFile=target/osv-deps.txt -DappendOutput=false
cat ./*/target/osv-deps.txt \
    | grep -E '^\s+[A-Za-z0-9._-]+:[^:]+:jar:' \
    | sed -E 's/^\s+//; s/ -- .*//' \
    | awk -F: '{print $1":"$2":"$4}' \
    | sort -u > "$WORK/deps.txt"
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

if java -cp "$CP" "$ROOT/scripts/tools/OsvMatch.java" "$WORK/deps.txt" "$WORK/db"; then
    echo "[ ok ] no known vulnerability in the $SCOPE dependencies"
else
    echo "[FAIL] known vulnerabilities above: pin a fixed version (pom.xml dependencyManagement) or document why not"
    exit 1
fi
