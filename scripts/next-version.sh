#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# The next release version of one release unit from the bump labels (CWBA-1313, after CWBA-1312). Reads the pull requests
# merged into the checked-out branch since the unit's last release tag (<unit>/vX.Y.Z, no pre-release) that changed one of the
# unit's paths, takes the highest bump:* label (major > minor > patch; bump:none never produces a version) and raises the last
# tag by it. Read-only: it changes nothing.
#
#   scripts/next-version.sh <unit>
#
# Run it in a checkout of the release branch with full history and tags (fetch-depth: 0). Needs gh (GH_TOKEN) and git.
# Output, one KEY=VALUE per line on stdout (and a table in the job summary when GITHUB_STEP_SUMMARY is set):
#   last_tag=v0.8.0        the last release tag, empty when the repository has none
#   part=minor             major | minor | patch | none (only bump:none PRs, or no PR at all) ; empty when there is no tag
#   version=0.9.0          the release version that follows, empty when part is none or empty
#   unlabeled=0            merged PRs without exactly one bump:* label (they are listed; a real release should fix them first)
#   direct=0               commits on the default branch that belong to no PR (release bot commits are not counted)
#   Only commits that changed the unit's paths (`version.sh paths <unit>`) are looked at.
# Exit code 0 unless git or gh fail.
set -euo pipefail
repo="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is required}"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"
here="$(cd "$(dirname "$0")" && pwd)"
unit="${1:?usage: next-version.sh <unit>}"
prefix="$unit/v"
paths=(); while IFS= read -r p; do paths+=("$p"); done < <("$here/version.sh" paths "$unit")

last_tag=""; last_ver="$("$here/version.sh" last-release "$unit")"; [ -z "$last_ver" ] || last_tag="$prefix$last_ver"
if [ -z "$last_tag" ]; then
  { echo "### Next version from the bump labels"; echo; echo "No release tag of $unit yet: the first release uses its VERSION."; } >> "$summary"
  printf 'last_tag=\npart=\nversion=\nunlabeled=0\ndirect=0\n'
  exit 0
fi

rank() { case "$1" in major) echo 3;; minor) echo 2;; patch) echo 1;; *) echo 0;; esac; }
best=0; unlabeled=0; direct=0; rows=""
seen=" "
for sha in $(git rev-list --first-parent "$last_tag"..HEAD -- "${paths[@]}"); do
  subject="$(git log -1 --format=%s "$sha")"; author="$(git log -1 --format=%an "$sha")"
  case "$subject" in "Release "*|"Next development version"*) [ "$author" = "github-actions[bot]" ] && continue ;; esac
  found=0
  while IFS=$'\t' read -r number title labels; do
    [ -n "$number" ] || continue
    found=1
    case "$seen" in *" $number "*) continue ;; esac
    seen="$seen$number "
    bumps=(); for l in ${labels//,/ }; do case "$l" in bump:*) bumps+=("${l#bump:}") ;; esac; done
    if [ "${#bumps[@]}" -ne 1 ]; then
      unlabeled=$((unlabeled + 1)); rows="$rows| #$number | ${title//|/\\|} | **${#bumps[@]} bump labels** |"$'\n'
    else
      rows="$rows| #$number | ${title//|/\\|} | bump:${bumps[0]} |"$'\n'
      r="$(rank "${bumps[0]}")"; [ "$r" -le "$best" ] || best="$r"
    fi
  done < <(gh api "repos/$repo/commits/$sha/pulls" --jq '.[]|select(.merged_at != null)|[.number,.title,([.labels[].name]|join(","))]|@tsv' 2>/dev/null || true)
  if [ "$found" -eq 0 ]; then
    direct=$((direct + 1)); rows="$rows| (commit ${sha:0:9}) | ${subject//|/\\|} | no pull request |"$'\n'
  fi
done

case "$best" in 3) part=major;; 2) part=minor;; 1) part=patch;; *) part=none;; esac
version=""
if [ "$part" != none ]; then
  IFS=. read -r ma mi pa <<< "$last_ver"
  case "$part" in patch) version="$ma.$mi.$((pa + 1))" ;; minor) version="$ma.$((mi + 1)).0" ;; major) version="$((ma + 1)).0.0" ;; esac
fi
{
  echo "### Next version from the bump labels"; echo
  echo "Unit \`$unit\`, last release: \`$last_tag\`. Highest bump since: **$part**${version:+, so the next release is **$version**}."
  [ "$part" != none ] || echo "No merged pull request asks for a release (only bump:none, or none at all)."
  [ "$unlabeled" -eq 0 ] || echo "**$unlabeled pull request(s) without exactly one bump label**: fix them before a real release."
  [ "$direct" -eq 0 ] || echo "$direct commit(s) on the default branch belong to no pull request."
  echo; echo "| PR | Title | Label |"; echo "|---|---|---|"; printf '%s' "$rows"
} >> "$summary"
printf 'last_tag=%s\npart=%s\nversion=%s\nunlabeled=%s\ndirect=%s\n' "$last_tag" "$part" "$version" "$unlabeled" "$direct"
