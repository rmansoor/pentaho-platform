#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-661: the Jackrabbit 2 -> Oak migration tool is its own download, helix-repository-migration-<version>.zip, not
# part of the server zip. Checks, against the server zip it goes with:
#   1. the server zip has neither the tool nor Apache's oak-upgrade fat jar;
#   2. the tool zip unzips into the server folder as documented, and its jars carry no other library's classes;
#   3. the tool starts on the server's own libraries: migrate-repository.sh --check on the fresh server says there is
#      nothing to migrate and exits 3;
#   4. the migration tests (a Jackrabbit 2 repository copied into Oak's both stores, verified) pass on the classpath the
#      script builds: migrate-repository/lib, then the server's WEB-INF/lib and tomcat/lib. Not Maven's classpath.
# Usage: ci-migration-tool.sh <server zip> <tool zip> <work dir>
# Run from the repository root after a build that compiled repository-oak-migration's tests (-DskipTests is fine).
set -euo pipefail
SERVER_ZIP=${1:?server zip}; TOOL_ZIP=${2:?tool zip}; WORK=${3:?work dir}
fail() { echo "::error::$*"; exit 1; }

echo "== 1. the server zip has no migration tool"
if unzip -Z1 "$SERVER_ZIP" | grep -E 'migrate-repository|oak-upgrade'; then
  fail "the server zip still carries the migration tool or oak-upgrade (above); it is a separate download (CWBA-661)"
fi

echo "== 2. the tool zip, unzipped into the server folder"
rm -rf "$WORK"; mkdir -p "$WORK"
unzip -q "$SERVER_ZIP" -d "$WORK"
SRV="$WORK/pentaho-server"
[ -f "$SRV/set-pentaho-env.sh" ] || fail "no pentaho-server/set-pentaho-env.sh in $SERVER_ZIP"
unzip -q -n "$TOOL_ZIP" -d "$SRV"
for f in migrate-repository.sh migrate-repository.bat migrate-repository/README.md migrate-repository/log4j2.xml; do
  [ -f "$SRV/$f" ] || fail "the tool zip has no $f at the place the README gives"
done
[ -x "$SRV/migrate-repository.sh" ] || fail "migrate-repository.sh is not executable"
LIB="$SRV/migrate-repository/lib"
ls -l "$LIB"
! ls "$LIB" | grep -q '^oak-upgrade-' || fail "the tool zip still has Apache's oak-upgrade jar"
for j in "$LIB"/pentaho-platform-*.jar; do
  other=$(unzip -Z1 "$j" | grep '\.class$' | grep -vE '^(org/pentaho/|com/crosswalkdata/|org/apache/jackrabbit/oak/upgrade/)' | head -5 || true)
  [ -z "$other" ] || fail "$(basename "$j") carries other libraries' classes: $other"
done

echo "== 3. the tool starts on the server's libraries"
set +e
out=$(cd "$SRV" && ./migrate-repository.sh --check 2>&1 </dev/null)
code=$?
set -e
echo "$out" | tail -40
echo "exit code $code"
if grep -qE 'NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|LinkageError|SLF4J\(W\): No SLF4J' <<< "$out"; then
  fail "migrate-repository.sh --check: a class is missing or clashes on the server's classpath"
fi
# a new server has no Jackrabbit 2 repository: one clear line and exit code 3 (nothing to migrate), no stack trace
[ "$code" -eq 3 ] || fail "migrate-repository.sh --check on a new server ended with $code, not 3 (nothing to migrate)"
grep -q 'No Jackrabbit 2 repository in .*nothing to migrate' <<< "$out" \
  || fail "migrate-repository.sh --check on a new server did not say there is nothing to migrate"
! grep -q 'Exception' <<< "$out" || fail "migrate-repository.sh --check on a new server printed an exception"

echo "== 4. the migration tests on that classpath"
mod=repository-oak-migration
[ -d "$mod/target/test-classes" ] || fail "no $mod/target/test-classes: build with the tests compiled"
.github/ci-mvn.sh -B -ntp -q -o -pl "$mod" dependency:build-classpath -Dmdep.includeScope=test \
  -Dmdep.outputFile="$WORK/maven-cp.txt" >/dev/null
# test-only libraries: JUnit, H2 (a target database in the tests) and the Jackrabbit 2 fixtures; everything else comes
# from the tool and the server
extra=$(tr ':' '\n' < "$WORK/maven-cp.txt" \
  | grep -E '/(junit|hamcrest-core|h2|pentaho-platform-repository-jackrabbit2)-[0-9][^/]*\.jar$' | paste -sd: -)
CP="$LIB/*:$SRV/tomcat/webapps/pentaho/WEB-INF/lib/*:$SRV/tomcat/lib/*:$mod/target/test-classes:$extra"
tests=$(cd "$mod/target/test-classes" && find . -name '*Test.class' ! -name '*$*' | sed 's|^\./||;s|\.class$||;s|/|.|g' | sort)
[ -n "$tests" ] || fail "no test classes in $mod/target/test-classes"
echo "$tests"
# shellcheck disable=SC2086
java -Xmx2g -Dlog4j2.configurationFile="$SRV/migrate-repository/log4j2.xml" -cp "$CP" org.junit.runner.JUnitCore $tests
echo "Migration tool checks passed: separate download, starts and migrates on the server's own libraries"
