#!/usr/bin/env bash
# Regression test of scripts/check-dependency-vulnerabilities.sh with the real Maven reactor and the real matcher, on
# a copy of the versioned files only. The one stand-in is the OSV download, replaced by small local databases.
# The scan runs Maven once; the other cases replay, with changes, the dependency lists that Maven wrote.
#   scripts/test-dependency-scan.sh      (needs Java 21, unzip and the Maven wrapper)
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
copy="$work/repo"
mkdir -p "$copy" "$work/bin" "$work/lists"
(cd "$root" && git ls-files -z | tar --null -T - -cf -) | tar -xf - -C "$copy"
# a version that no local Maven repository has: as in a fresh clone, a sibling module can only come from the reactor
version=0.0.0-dependency-scan-test
for pom in "$copy"/pom.xml "$copy"/*/pom.xml; do
    sed "s/0\.1\.0-SNAPSHOT/$version/" "$pom" >"$work/pom" && cat "$work/pom" >"$pom"
done

real_curl="$(command -v curl)"
cat >"$work/bin/curl" <<STUB
#!/usr/bin/env bash
[[ "\$*" == *osv-vulnerabilities/Maven/all.zip* ]] || exec "$real_curl" "\$@"
[[ -f "\$STUB_OSV" ]] || { echo "curl: (22) The requested URL returned error: 503" >&2; exit 22; }
while [[ "\$1" != -o ]]; do shift; done
cp "\$STUB_OSV" "\$2"
STUB
chmod +x "$work/bin/curl"
export PATH="$work/bin:$PATH"

advisory() { # database, artifact, first fixed version
    mkdir -p "$work/db-$1"
    cat >"$work/db-$1/GHSA-test-${2##*:}.json" <<JSON
{"id": "GHSA-test-${2##*:}", "summary": "test", "aliases": [], "database_specific": {"severity": "HIGH"},
 "affected": [{"package": {"ecosystem": "Maven", "name": "$2"},
  "ranges": [{"type": "ECOSYSTEM", "events": [{"introduced": "0"}, {"fixed": "$3"}]}]}]}
JSON
}
scan() { # database, output file; prints the exit code
    [[ ! -d "$work/db-$1" ]] || jar --create --no-manifest --file "$work/$1.zip" -C "$work/db-$1" .
    local code=0
    STUB_OSV="$work/$1.zip" "$copy/scripts/check-dependency-vulnerabilities.sh" >"$2" 2>&1 || code=$?
    echo "$code"
}
expect() { # description, expected, actual, output of the scan
    if [[ "$2" != "$3" ]]; then
        echo "FAIL: $1: expected [$2], got [$3]" >&2
        sed 's/^/    | /' "$4" >&2
        exit 1
    fi
    echo "ok: $1"
}
verdict() { # what the output tells the reader
    if grep -q 'no known vulnerability' "$1"; then echo clean
    elif grep -q 'known vulnerabilities above' "$1"; then echo vulnerable
    else echo "no verdict"; fi
}
expect_scan() { # description, database, expected exit code, expected verdict
    local out="$work/$2.log" code
    code="$(scan "$2" "$out")"
    expect "$1" "exit $3, $4" "exit $code, $(verdict "$out")" "$out"
}

# --- a fresh clone: no module of this project is in the local Maven repository
advisory harmless org.example:not-a-dependency 999
expect_scan "a clone with nothing installed is scanned to the end" harmless 0 clean

modules=(messaging-support orders-service inventory-service payments-service ops-cli e2e-tests)
for module in "${modules[@]}"; do cp "$copy/$module/target/osv-deps.txt" "$work/lists/$module"; done
expect "the sibling module was resolved from the reactor" 1 \
    "$(grep -c ":messaging-support:jar:$version:compile" "$work/lists/orders-service" || true)" "$work/lists/orders-service"

# --- from here on Maven is replayed: each module gets the list in $work/lists, and a module without one gets nothing
cat >"$copy/mvnw" <<STUB
#!/usr/bin/env bash
[[ "\$*" == *dependency:list* ]] || exit 0
for list in "$work"/lists/*; do cp "\$list" "$copy/\${list##*/}/target/osv-deps.txt"; done
STUB

# --- what the scan must find
advisory in-real-list org.slf4j:slf4j-simple 999
expect_scan "a vulnerable dependency of a module that Maven listed is reported" in-real-list 1 vulnerable

cp -R "$work/lists" "$work/original"
for module in "${modules[@]}"; do
    echo "   org.example:only-in-$module:jar:1.0:compile" >>"$work/lists/$module"
    advisory every-module "org.example:only-in-$module" 2.0
done
expect_scan "vulnerable dependencies are reported" every-module 1 vulnerable
expect "one from each module" "${#modules[@]}" \
    "$(grep -c '^org.example:only-in-.*:1\.0' "$work/every-module.log" || true)" "$work/every-module.log"

echo '   org.example:twice:jar:1.0:compile' >>"$work/lists/orders-service"
echo '   org.example:twice:jar:2.0:compile' >>"$work/lists/payments-service"
advisory two-versions org.example:twice 2.0
expect_scan "the older of two versions of one artifact is not hidden by the newer" two-versions 1 vulnerable

echo '   org.example:native:jar:linux-x86_64:1.0:runtime (optional) -- module org.example' >>"$work/lists/ops-cli"
advisory classifier org.example:native 2.0
expect_scan "a vulnerable artifact with a classifier is reported" classifier 1 vulnerable
expect "with its version, not its classifier" 1 \
    "$(grep -c '^org.example:native:1\.0' "$work/classifier.log" || true)" "$work/classifier.log"

# --- a scan that could not be done is neither "clean" nor "vulnerable"
rm -rf "$work/lists" && cp -R "$work/original" "$work/lists"
expect_scan "the OSV database cannot be downloaded" no-such-database 2 "no verdict"
expect "there is no room for the temporary files" "exit 2" \
    "exit $(TMPDIR="$work/missing" scan harmless "$work/no-room.log")" "$work/no-room.log"

mkdir "$work/db-other-format" && echo '{"id": "GHSA-other", "packages": []}' >"$work/db-other-format/GHSA-other.json"
expect_scan "no advisory of the database names an affected package" other-format 2 "no verdict"

advisory unreadable org.example:not-a-dependency 999
echo '{"id": "GHSA-cut-off", "affected": [' >"$work/db-unreadable/GHSA-cut-off.json"
expect_scan "an advisory cannot be read" unreadable 2 "no verdict"

echo '   org.example:no-version' >>"$work/lists/orders-service"
expect_scan "a line of a dependency list cannot be read" harmless 2 "no verdict"

# the list of an earlier run is still in target: it must not stand in for the one Maven did not write
rm "$work/lists/orders-service" && cp "$work/original/orders-service" "$copy/orders-service/target/osv-deps.txt"
expect_scan "a module was not listed" harmless 2 "no verdict"
expect "and the module is named" 1 "$(grep -c 'orders-service' "$work/harmless.log" || true)" "$work/harmless.log"

echo "all dependency scan tests passed"
