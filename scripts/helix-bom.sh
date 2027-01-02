#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# The Helix bill of materials (crosswalk-helix/helix-bom, CWBA-1308) that assemblies and helix-console import (CWBA-1309).
# The BOM is not published to a Maven repository yet, so a build installs it into the local Maven repository first:
#
#   scripts/helix-bom.sh declared                        print the BOM version this checkout imports (root pom, helix-bom.version)
#   scripts/helix-bom.sh fetch [--ref REF] [--from DIR]  write the BOM's pom.xml to target/helix-bom/pom.xml and print its path:
#                                                         from a helix-bom checkout (--from), or from GitHub at REF (default main)
#   scripts/helix-bom.sh check POM                       the thin check: the BOM's version is the declared one, and each platform
#                                                         unit's artifacts are at the unit's versions/<unit>/VERSION (exit 1 if not)
#   scripts/helix-bom.sh install [--ref REF] [--from DIR] [-- MAVEN ARGS]
#                                                         fetch, check, then install the pom into the local Maven repository
#                                                         (only local: nothing is deployed). Maven args go to that one mvn call,
#                                                         for example -- -Dmaven.repo.local=/path/m2
#
# Every Maven run on this reactor reads the assemblies' and helix-console's poms, so it needs the BOM installed once (and again
# after the BOM changes): run `scripts/helix-bom.sh install` before the first build. CI does it with .github/actions/helix-bom.
# HELIX_BOM_REF in the environment sets the default ref.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPO=crosswalk-helix/helix-bom
die() { echo "helix-bom: $*" >&2; exit 1; }

declared() {
  perl -0ne 'print $1 if m{<helix-bom\.version>\s*([^<\s]+)\s*</helix-bom\.version>}' "$ROOT/pom.xml"
}

fetch() {
  local ref="${HELIX_BOM_REF:-main}" from="" out="$ROOT/target/helix-bom"
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --ref) ref="$2"; shift 2 ;;
      --from) from="$2"; shift 2 ;;
      *) die "fetch: unknown argument '$1'" ;;
    esac
  done
  mkdir -p "$out"
  if [[ -n "$from" ]]; then
    [[ -f "$from/pom.xml" ]] || die "no pom.xml in $from"
    cp "$from/pom.xml" "$out/pom.xml"
    echo "helix-bom: pom.xml from $from ($(git -C "$from" rev-parse --short HEAD 2>/dev/null || echo 'not a git checkout'))" >&2
  else
    # A public repository: no token is needed.
    curl -fsSL --retry 3 -o "$out/pom.xml" "https://raw.githubusercontent.com/$REPO/$ref/pom.xml" \
      || die "could not download pom.xml of $REPO at '$ref'"
    echo "helix-bom: pom.xml from $REPO at $ref" >&2
  fi
  echo "$out/pom.xml"
}

check() {
  local pom="${1:?check needs the BOM pom}" want
  want="$(declared)"
  [[ -n "$want" ]] || die "the root pom declares no helix-bom.version"
  python3 - "$ROOT" "$pom" "$want" <<'PY'
import os, re, subprocess, sys, xml.etree.ElementTree as ET
root, pom, want = sys.argv[1:4]
NS = '{http://maven.apache.org/POM/4.0.0}'
p = ET.parse(pom).getroot()
# the BOM may name a unit's version through its property helix.<unit>.version (CWBA-1310); -D overrides are not applied here
props = {e.tag[len(NS):]: e.text for e in (p.find(NS + 'properties') if p.find(NS + 'properties') is not None else [])}
resolve = lambda v: re.sub(r'\$\{([^}]+)\}', lambda m: props.get(m.group(1), m.group(0)), v or '')
bad = 0
coord = '%s:%s' % (p.findtext(NS + 'groupId'), p.findtext(NS + 'artifactId'))
have = p.findtext(NS + 'version')
if coord != 'com.crosswalkdata.helix:helix-bom':
    print(f'helix-bom: {pom} is {coord}, not com.crosswalkdata.helix:helix-bom', file=sys.stderr); bad = 1
if have != want:
    print(f'helix-bom: the BOM is version {have}, but the root pom imports helix-bom.version {want}. Fetch the BOM at the ref '
          f'that has {want}, or change helix-bom.version in the root pom.', file=sys.stderr); bad = 1
# artifactId -> unit, from the units' poms (scripts/version.sh units / unit_poms)
units = subprocess.run([os.path.join(root, 'scripts/version.sh'), 'units'], capture_output=True, text=True, check=True).stdout.split('\n')
version_of = dict(l.split() for l in units if l.strip())
unit_of = {}
for u in version_of:
    poms = subprocess.run([os.path.join(root, 'scripts/version.sh'), 'poms', u], capture_output=True, text=True, check=True).stdout.split()
    for f in poms:
        a = ET.parse(os.path.join(root, f)).getroot().findtext(NS + 'artifactId')
        unit_of[a] = u
n = 0
for d in p.iter(NS + 'dependency'):
    a, v = d.findtext(NS + 'artifactId'), resolve(d.findtext(NS + 'version'))
    if a in unit_of:
        n += 1
        u = unit_of[a]
        if v != version_of[u]:
            print(f'helix-bom: the BOM has {a} at {v}, but unit {u} is {version_of[u]} here (versions/{u}/VERSION). Update '
                  f'platform-units.txt in {"crosswalk-helix/helix-bom"} (scripts/bom.py update-from-platform), or build the '
                  f'server with the unit overridden.', file=sys.stderr); bad = 1
if n == 0:
    print('helix-bom: the BOM lists no artifact of a platform unit', file=sys.stderr); bad = 1
if not bad:
    print(f'helix-bom: {coord}:{have} is the declared version; its {n} platform unit artifacts match versions/*/VERSION')
sys.exit(bad)
PY
}

install() {
  local fargs=()
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --ref|--from) fargs+=("$1" "$2"); shift 2 ;;
      --) shift; break ;;
      *) die "install: unknown argument '$1'" ;;
    esac
  done
  local pom
  pom="$(fetch "${fargs[@]+"${fargs[@]}"}")"
  check "$pom"
  # Outside the reactor (in the pom's folder), so Maven does not read this project's poms, which need the BOM.
  (cd "$(dirname "$pom")" && mvn -B -q -ntp "$@" org.apache.maven.plugins:maven-install-plugin:3.1.2:install-file \
      -Dfile=pom.xml -DpomFile=pom.xml -Dpackaging=pom) || die "mvn install-file failed"
  echo "helix-bom: installed com.crosswalkdata.helix:helix-bom:$(declared) into the local Maven repository"
}

cmd="${1:-}"; [[ $# -eq 0 ]] || shift
case "$cmd" in
  declared) declared; echo ;;
  fetch) fetch "$@" ;;
  check) check "$@" ;;
  install) install "$@" ;;
  *) sed -n '5,20p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
