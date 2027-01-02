#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# Semantic versioning of the platform's release units (CWBA-1305). Each unit has its own VERSION file
# (versions/<unit>/VERSION, X.Y.Z-SNAPSHOT on the default branch); this script copies it into every pom of the unit and
# checks that they agree. Same commands as the plugin repositories' version.sh, with the unit as first argument.
#
#   scripts/version.sh units                    list the units and their versions
#   scripts/version.sh get <unit>               print the unit's version
#   scripts/version.sh set <unit> 0.2.0         set VERSION and every pom of the unit (X.Y.Z[-pre], e.g. 0.2.0-rc.1)
#   scripts/version.sh sync [unit]              copy each VERSION into its poms (all units without an argument)
#   scripts/version.sh check [unit]             exit 1 when a pom disagrees with its unit's VERSION (all units without an argument)
#   scripts/version.sh valid 0.2.0              exit 1 unless the argument is a semantic version
#   scripts/version.sh release <unit>           print the release version: the unit's version without -SNAPSHOT
#   scripts/version.sh next <unit> minor        print the next development version (patch|minor|major)
#   scripts/version.sh last-release <unit>      print the version of the unit's latest release tag <unit>/vX.Y.Z (empty when none)
#   scripts/version.sh modules <unit>           print the module directories of the unit for `mvn -pl` ('.' for the parent unit)
#   scripts/version.sh paths <unit>             print the paths whose change counts for the unit (its modules and versions/<unit>)
#   scripts/version.sh artifacts <unit>         print the artifactId of every module of the unit that a release publishes
#   scripts/version.sh pin <unit>               release commit only (CWBA-1313): name the units this unit depends on at their latest
#                                               release (root-pom properties, and the platform parent in the unit's poms); fails
#                                               when one has no release tag yet. `sync` puts the snapshot values back.
#
# Units:
#   helix-platform-parent   the parent pom and every module that is in no other unit (assemblies, user-console, console, ...)
#   helix-platform-api      api
#   helix-platform-server   core, repository*, mondrian-jakarta, extensions
#   helix-security-web      helix-security-web, helix-security-web-plugin
# What the script writes, per pom: the project's own <version> (the first one after </parent>), and, in the parent
# unit's modules and in every module's <parent>, the version of pentaho-platform-ce-parent or pentaho-platform-assemblies.
# In the root pom it also writes the properties <unit>.version, which modules of another unit use to name the unit's
# artifacts (inside one unit a module uses ${project.version}). `check` also fails for a pom that no unit lists and for a
# dependency on a module of another unit that uses ${project.version}. Upstream coordinates (pentaho-ce-jar-parent-pom,
# the registry artifacts) are never touched. The default branch carries X.Y.Z-SNAPSHOT; see RELEASING.md.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SEMVER='^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?$'
UNITS=(helix-platform-parent helix-platform-api helix-platform-server helix-security-web)

die() { echo "version.sh: $*" >&2; exit 1; }

unit_poms() {
  case "$1" in
    helix-platform-parent)
      echo pom.xml build-utils/pom.xml assemblies/pom.xml assemblies/pentaho-data/pom.xml assemblies/pentaho-plugin-samples/pom.xml \
        assemblies/pentaho-samples/pom.xml assemblies/pentaho-server-manual/pom.xml assemblies/pentaho-server/pom.xml \
        assemblies/pentaho-solutions/pom.xml assemblies/pentaho-style/pom.xml assemblies/pentaho-user-console/pom.xml \
        assemblies/pentaho-war/pom.xml platform-access/pom.xml platform-access-bridge/pom.xml helix-sso-plugin/pom.xml \
        tomcat-logs/pom.xml user-console/pom.xml helix-console/pom.xml ;;
    helix-platform-api) echo api/pom.xml ;;
    helix-platform-server)
      echo core/pom.xml repository/pom.xml repository-jackrabbit2/pom.xml repository-oak/pom.xml repository-oak-upgrade/pom.xml \
        repository-oak-migration/pom.xml mondrian-jakarta/pom.xml extensions/pom.xml ;;
    helix-security-web) echo helix-security-web/pom.xml helix-security-web-plugin/pom.xml ;;
    *) die "unknown unit '$1' (units: ${UNITS[*]})" ;;
  esac
}
version_file() { echo "$ROOT/versions/$1/VERSION"; }
current() { local f; f="$(version_file "$1")"; [[ -f "$f" ]] || die "no $f"; tr -d ' \t\r\n' < "$f"; }
valid() { [[ "$1" =~ $SEMVER ]] || die "'$1' is not a semantic version (X.Y.Z or X.Y.Z-prerelease)"; }
prop_of() { echo "$1.version"; }

# The project's own version: the first <version> after </parent> and the artifactId.
own_version() { perl -0ne 'print $1 if m{</parent>\s*(?:<groupId>[^<]*</groupId>\s*)?<artifactId>[^<]*</artifactId>\s*<version>\s*([^<\s]+)\s*</version>}' "$1"; }
set_own_version() {
  V="$2" perl -0pi -e 's{(</parent>\s*(?:<groupId>[^<]*</groupId>\s*)?<artifactId>[^<]*</artifactId>\s*<version>)\s*[^<\s]+\s*(</version>)}{$1$ENV{V}$2}' "$1"
}
# The version of the platform parent a pom names (pentaho-platform-ce-parent, or pentaho-platform-assemblies for the assemblies' modules).
parent_version() {
  perl -0ne 'if (m{<parent>((?:(?!</parent>).)*)</parent>}s) { my $b = $1; print $1 if $b =~ m{<artifactId>(?:pentaho-platform-ce-parent|pentaho-platform-assemblies)</artifactId>}s && $b =~ m{<version>\s*([^<\s]+)\s*</version>}; }' "$1"
}
set_parent_version() {
  V="$2" perl -0pi -e 's{(<parent>)((?:(?!</parent>).)*)(</parent>)}{ my ($o, $b, $c) = ($1, $2, $3); $b =~ s{(<version>)\s*[^<\s]+\s*(</version>)}{$1$ENV{V}$2} if $b =~ m{<artifactId>(?:pentaho-platform-ce-parent|pentaho-platform-assemblies)</artifactId>}; $o.$b.$c }se' "$1"
}
root_prop() { perl -0ne "print \$1 if m{<$1>\\s*([^<\\s]+)\\s*</$1>}" "$ROOT/pom.xml" 2>/dev/null; }
set_root_prop() { P="$1" V="$2" perl -0pi -e 's{(<$ENV{P}>)\s*[^<\s]+\s*(</$ENV{P}>)}{$1$ENV{V}$2}' "$ROOT/pom.xml"; }


# --- releases (CWBA-1313) -------------------------------------------------------------------------------------------
# A unit's releases are the tags <unit>/vX.Y.Z (no pre-release part). Needs the tags: fetch-depth 0 in CI.
last_release() {
  git -C "$ROOT" tag --list "$1/v[0-9]*" --sort=-v:refname | sed "s#^$1/v##" | { grep -v -- '-' || true; } | sed -n 1p
}
unit_modules() {
  local u="$1" p out=()
  unit_poms "$u" >/dev/null
  # the parent unit publishes its root pom only: the assemblies, wars and consoles are product, not library
  [[ "$u" != helix-platform-parent ]] || { echo .; return; }
  for p in $(unit_poms "$u"); do out+=("$(dirname "$p")"); done
  local IFS=,; echo "${out[*]}"
}
unit_artifacts() {
  local u="$1" p
  unit_poms "$u" >/dev/null
  if [[ "$u" == helix-platform-parent ]]; then p=pom.xml; else p="$(unit_poms "$u")"; fi
  for p in $p; do perl -0ne 'print "$1\n" if m{(?:</parent>\s*(?:<groupId>[^<]*</groupId>\s*)?|<modelVersion>[^<]*</modelVersion>\s*<groupId>[^<]*</groupId>\s*)<artifactId>([^<]*)</artifactId>}' "$ROOT/$p"; done
}
unit_paths() {
  local u="$1" p
  unit_poms "$u" >/dev/null
  for p in $(unit_poms "$u"); do [[ "$p" == pom.xml ]] && echo pom.xml || dirname "$p"; done | sort -u
  echo "versions/$u"
}
# The units whose root-pom property <unit>.version a unit's poms use, and the parent unit for every unit but the parent.
unit_depends_on() {
  local u="$1" d p
  [[ "$u" != helix-platform-parent ]] || return 0   # the parent pom only holds the properties; see `pin`
  echo helix-platform-parent
  for d in "${UNITS[@]}"; do
    [[ "$d" != "$u" && "$d" != helix-platform-parent ]] || continue
    for p in $(unit_poms "$u"); do
      if grep -q "\${$(prop_of "$d")}" "$ROOT/$p" 2>/dev/null; then echo "$d"; break; fi
    done
  done
}
pin_unit() {
  local u="$1" d r p missing=() pinned=() deps
  deps="$(unit_depends_on "$u")"
  for d in $deps; do
    r="$(last_release "$d")"
    [[ -n "$r" ]] || { missing+=("$d"); continue; }
    pinned+=("$d=$r")
  done
  [[ ${#missing[@]} -eq 0 ]] || die "cannot pin $u: no release tag $(printf '%s/v* ' "${missing[@]}")yet (release ${missing[*]} first)"
  for d in $deps; do
    r="$(last_release "$d")"
    if [[ "$d" == helix-platform-parent ]]; then
      for p in $(unit_poms "$u"); do set_parent_version "$ROOT/$p" "$r"; done
    else
      set_root_prop "$(prop_of "$d")" "$r"
    fi
  done
  if [[ "$u" == helix-platform-parent ]]; then
    echo "note: the parent pom's properties for the other units stay at their snapshot values (it holds them for its modules only)" >&2
  fi
  echo "pinned $u: ${pinned[*]:-(nothing to pin)}"
}

sync_unit() {
  local u="$1" v p pv; v="$(current "$u")"; valid "$v"; pv="$(current helix-platform-parent)"
  for p in $(unit_poms "$u"); do
    set_own_version "$ROOT/$p" "$v"
    # every module names the platform parent; the root pom's own parent is upstream and is left alone
    [[ "$p" == pom.xml ]] || set_parent_version "$ROOT/$p" "$pv"
  done
  [[ "$u" == helix-platform-parent ]] || set_root_prop "$(prop_of "$u")" "$v"
}

check_unit() {
  local u="$1" v p pv found bad=0; v="$(current "$u")"; valid "$v"; pv="$(current helix-platform-parent)"
  for p in $(unit_poms "$u"); do
    found="$(own_version "$ROOT/$p")"
    [[ "$found" == "$v" ]] || { echo "$p has version ${found:-(none)}, versions/$u/VERSION has $v" >&2; bad=1; }
    if [[ "$p" != pom.xml ]]; then
      found="$(parent_version "$ROOT/$p")"
      [[ "$found" == "$pv" ]] || { echo "$p names parent version ${found:-(none)}, versions/helix-platform-parent/VERSION has $pv" >&2; bad=1; }
    fi
  done
  if [[ "$u" != helix-platform-parent ]]; then
    found="$(root_prop "$(prop_of "$u")")"
    [[ "$found" == "$v" ]] || { echo "pom.xml property $(prop_of "$u") is ${found:-(missing)}, versions/$u/VERSION has $v" >&2; bad=1; }
  fi
  return $bad
}

# Every pom belongs to exactly one unit, and no module uses ${project.version} for a module of another unit.
check_structure() {
  python3 - "$ROOT" "$(for u in "${UNITS[@]}"; do for p in $(unit_poms "$u"); do echo "$u $p"; done; done)" <<'PY'
import sys, os, subprocess, xml.etree.ElementTree as ET
root, table = sys.argv[1], sys.argv[2]
NS = '{http://maven.apache.org/POM/4.0.0}'
unit_of = {}
bad = 0
for line in table.splitlines():
    u, p = line.split()
    if p in unit_of:
        print(f"{p} is listed in two units ({unit_of[p]}, {u})", file=sys.stderr); bad = 1
    unit_of[p] = u
try:
    files = subprocess.run(['git', '-C', root, 'ls-files', '*pom.xml'], capture_output=True, text=True, check=True).stdout.split()
except Exception:
    files = [os.path.relpath(os.path.join(d, f), root) for d, _, fs in os.walk(root) for f in fs if f == 'pom.xml']
for f in files:
    if 'node_modules/' in f or f.startswith('helix-console/') and f != 'helix-console/pom.xml':
        continue
    if f.endswith('pom.xml') and f not in unit_of:
        print(f"{f} is in no unit: list it in unit_poms() of scripts/version.sh", file=sys.stderr); bad = 1
art = {}
for p, u in unit_of.items():
    fp = os.path.join(root, p)
    if os.path.exists(fp):
        art[ET.parse(fp).getroot().find(NS + 'artifactId').text] = u
for p, u in unit_of.items():
    fp = os.path.join(root, p)
    if not os.path.exists(fp):
        print(f"{p} (unit {u}) does not exist", file=sys.stderr); bad = 1; continue
    for d in ET.parse(fp).getroot().iter(NS + 'dependency'):
        a, v = d.find(NS + 'artifactId'), d.find(NS + 'version')
        if a is not None and v is not None and a.text in art and art[a.text] != u and v.text and 'project.version' in v.text:
            print(f"{p}: {a.text} belongs to unit {art[a.text]}; use ${{{art[a.text]}.version}}, not {v.text}", file=sys.stderr); bad = 1
sys.exit(bad)
PY
}

cmd="${1:-units}"; [[ $# -eq 0 ]] || shift
case "$cmd" in
  units) for u in "${UNITS[@]}"; do echo "$u $(current "$u")"; done ;;
  get) [[ $# -eq 1 ]] || die "usage: get <unit>"; current "$1" ;;
  valid) [[ $# -eq 1 ]] || die "usage: valid <version>"; valid "$1" ;;
  set)
    [[ $# -eq 2 ]] || die "usage: set <unit> <version>"; unit_poms "$1" >/dev/null; valid "$2"
    echo "$2" > "$(version_file "$1")"; sync_unit "$1"
    # a new parent version also goes into every module's <parent>
    [[ "$1" != helix-platform-parent ]] || for u in "${UNITS[@]}"; do sync_unit "$u"; done ;;
  sync)
    if [[ $# -ge 1 ]]; then unit_poms "$1" >/dev/null; sync_unit "$1"; else for u in "${UNITS[@]}"; do sync_unit "$u"; done; fi ;;
  check)
    bad=0
    if [[ $# -ge 1 ]]; then unit_poms "$1" >/dev/null; check_unit "$1" || bad=1
    else for u in "${UNITS[@]}"; do check_unit "$u" || bad=1; done; check_structure || bad=1; fi
    [[ $bad -eq 0 ]] || exit 1
    [[ $# -ge 1 ]] && current "$1" || echo "all units agree" ;;
  release) [[ $# -eq 1 ]] || die "usage: release <unit>"; v="$(current "$1")"; echo "${v%-SNAPSHOT}" ;;
  next)
    [[ $# -eq 2 ]] || die "usage: next <unit> patch|minor|major"; v="$(current "$1")"; v="${v%-SNAPSHOT}"; valid "$v"
    IFS=. read -r ma mi pa <<< "${v%%-*}"
    case "$2" in
      patch) echo "$ma.$mi.$((pa + 1))-SNAPSHOT" ;;
      minor) echo "$ma.$((mi + 1)).0-SNAPSHOT" ;;
      major) echo "$((ma + 1)).0.0-SNAPSHOT" ;;
      *) die "next needs patch, minor or major" ;;
    esac ;;
  last-release) [[ $# -eq 1 ]] || die "usage: last-release <unit>"; unit_poms "$1" >/dev/null; last_release "$1" ;;
  modules) [[ $# -eq 1 ]] || die "usage: modules <unit>"; unit_modules "$1" ;;
  artifacts) [[ $# -eq 1 ]] || die "usage: artifacts <unit>"; unit_artifacts "$1" ;;
  paths) [[ $# -eq 1 ]] || die "usage: paths <unit>"; unit_paths "$1" ;;
  pin) [[ $# -eq 1 ]] || die "usage: pin <unit>"; unit_poms "$1" >/dev/null; pin_unit "$1" ;;
  *) die "unknown command '$cmd'" ;;
esac
