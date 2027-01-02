# Releasing the platform's release units (CWBA-1313)

The units are `helix-platform-parent`, `helix-platform-api`, `helix-platform-server` and `helix-security-web`
(see `versions/README.md`). Each is released on its own with the workflow **release-unit** (`.github/workflows/release-unit.yml`).
Nothing is released by a pull request or a merge. A real release needs the written yes of the user for that release and the
approval of the `release` environment's reviewer.

## What a release does
1. `prepare` works out the version. Without an input it is the unit's `VERSION` without `-SNAPSHOT` for the first release, and
   later the unit's last tag `<unit>/vX.Y.Z` raised by the highest `bump:*` label of the pull requests merged since that touched
   the unit's paths (`scripts/next-version.sh <unit>`; `bump:none` never produces a version; a merged pull request without exactly
   one bump label stops a real run). It checks that the tag is free, that the coordinates do not exist on Maven Central or in this
   repository's packages, and that the `release` environment has a required reviewer.
2. `build` builds and tests the unit with its sibling units pinned to their released versions (`scripts/version.sh pin <unit>`).
3. `publish` waits for the approval of the environment `release`, then commits "Release <unit> X.Y.Z", tags `<unit>/vX.Y.Z`,
   deploys the unit's jars and poms to this repository's GitHub Packages (`https://maven.pkg.github.com/rmansoor/pentaho-platform`),
   puts the snapshot values back (`version.sh set <unit> <next>` and `sync`), pushes both commits and the tag in one atomic push
   and creates the GitHub release with the jars and their `.sha256`.

A real run starts only from `helix-10.1`. Order: `helix-platform-parent`, then `helix-platform-api`, then `helix-platform-server`
and `helix-security-web`, then `helix-bom`. A unit cannot be released before the units it names have a release: `pin` fails
with the name of the missing one.

**The parent unit is prepare only for now**: a real run of it is refused; run it with `dry-run`. Until that changes no other unit
can be released either, because they all pin the parent.

## Dry run
Run the workflow with `dry-run` checked (any branch). Nothing is committed, tagged, deployed or released and the environment is not
used. The summary shows the version, the next snapshot, what `pin` would do, and the existence checks; a `rehearsal` job builds the
unit once at its release version with the tests skipped and keeps the jars and poms it would upload, with their sha256, as an
artifact for 7 days.

## Pinning
The root pom holds `<unit>.version` properties that name a unit's artifacts in other units, and every module names the platform
parent. `scripts/version.sh pin <unit>` writes the latest released versions of the units it depends on into those places, in the
release commit only. The next commit runs `sync`, which writes the snapshot values back from the `VERSION` files. `check` fails
on a pinned tree by design: it runs before `pin`.

| Command | Use |
|---|---|
| `version.sh last-release <unit>` | latest `<unit>/vX.Y.Z` tag, without a pre-release |
| `version.sh modules <unit>` | module directories for `mvn -pl` (`.` for the parent unit) |
| `version.sh paths <unit>` | the paths whose change counts for the unit |
| `version.sh artifacts <unit>` | artifactIds that a release publishes |
| `version.sh pin <unit>` | the release commit's pins |

## The owner's steps
- `RELEASE_DEPLOY_KEY` (a deploy key with write access and the secret) is needed only if a ruleset on `helix-10.1` ever refuses
  `GITHUB_TOKEN`. Today there is none; without the secret the checkout uses the token.
- `release` environment with a required reviewer: exists.
- Bump labels and a bump-label check on pull requests: not set up in this repository yet. The first release of a unit does not need
  them; a second one does.
