# Release units

Each unit has its own version in `versions/<unit>/VERSION` (`X.Y.Z-SNAPSHOT` on `helix-10.1`). `scripts/version.sh` copies it
into the poms of the unit and checks that they agree (CI job `version check`). Nothing is tagged or released by this.

| Unit | Modules |
|---|---|
| `helix-platform-parent` | the parent pom and every module in no other unit: `build-utils`, `assemblies/*`, `platform-access`, `platform-access-bridge`, `helix-sso-plugin`, `tomcat-logs`, `user-console`, `helix-console` |
| `helix-platform-api` | `api` |
| `helix-platform-server` | `core`, `repository`, `repository-jackrabbit2`, `repository-oak`, `repository-oak-upgrade`, `repository-oak-migration`, `mondrian-jakarta`, `extensions` |
| `helix-security-web` | `helix-security-web`, `helix-security-web-plugin` |

- Inside a unit a module names its siblings with `${project.version}`. A module of another unit names a unit's artifacts with
  `${helix-platform-api.version}`, `${helix-platform-server.version}` or `${helix-security-web.version}` (properties in the root
  pom, written by `version.sh`). `check` fails for `${project.version}` on a module of another unit.
- `${helix.upstream.version}` (root pom) is the old `10.1.0.0-SNAPSHOT` that the assemblies still name for a few upstream
  artifacts (Pentaho reporting, Kettle plugins, mongodb). It is not a unit's version; `version.sh` does not touch it.
- A new module must be listed in `unit_poms()` of `scripts/version.sh`; `check` fails for a pom that no unit lists.
- Change a version with `scripts/version.sh set <unit> X.Y.Z-SNAPSHOT`. The release workflow, tags (`<unit>/vX.Y.Z`) and
  the BOM come in later stories.

## The Helix BOM (CWBA-1309)

`assemblies` and `helix-console` import `com.crosswalkdata.helix:helix-bom` (repository `crosswalk-helix/helix-bom`) at the
root pom's `helix-bom.version`. The versions of the platform units' artifacts and of the registry artifacts in the server come
from it; the assemblies' poms name none of them. The BOM is not published yet, so install it before a build (Maven reads every
module's pom, so every build needs it, also one that builds only `api`):

    scripts/helix-bom.sh install                      # from GitHub, branch main
    scripts/helix-bom.sh install --from ../helix-bom  # from a local checkout
    scripts/helix-bom.sh install -- -Dmaven.repo.local=/path/to/m2

`install` first checks that the BOM is the declared version and that its platform unit versions are this checkout's
`versions/<unit>/VERSION`; when a unit's version changes here, `platform-units.txt` in the BOM changes with it
(`scripts/bom.py update-from-platform`). CI installs it with `.github/actions/helix-bom`.
