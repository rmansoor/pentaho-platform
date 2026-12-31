# pentaho-samples: the demo businesses' sample content

The samples of the three demo businesses (Meridian Health, Flowboard SaaS, Retail): reports, analyses, a dashboard and a
pipeline each, with their metadata models, Mondrian schemas and data sources. They are in
`src/main/resources/samples`, as a repository export (`exportManifest.xml` and the files).

This module builds them in two forms:

| Build | What | Used by |
|---|---|---|
| `pentaho-samples-<version>.zip` | all three as one export | nothing in the server since CWBA-1124 (it was the first-start import, `system/default-content/samples.zip`); an administrator can still import it by hand |
| `pentaho-samples-<version>-packages.zip` | the layout of the **samples packages**, one per business (CWBA-1118) | `.github/workflows/sample-packages.yml`, which makes `samples-<business>-<version>.hpk` of each |

## The samples packages

Design: Confluence page 7799913 ("Design: Samples as installable packages (CWBA-1111)"). A package is a Helix plugin
package with no code. Its `server/plugin.xml` is a bare `<plugin name="<id>" title="..."/>`, as the connector-only
packages have: the server registers the plugin with nothing in it, so the Plugin Manager's health check sees it load
after an install or upgrade, lists it, and can turn it off. Its `server/samples/` folder holds:

- `samples.json`: the index the samples importer reads (CWBA-1119): the groups and the content type each needs, every
  piece (file, metadata model, Mondrian catalog, data source) with its SHA-256, and the SHA-256 of every earlier version
  of each file, catalog and metadata model (`earlierVersions`; a catalog's key is `catalog:<name>`, a model's
  `domain:<id>`), for adopting what servers imported from `samples.zip`;
- one repository export zip per group: `shared.zip` (the business folder, its data source, models and schemas),
  `reports.zip` (`.prpt`), `analyses.zip` (`.xview`), `dashboards.zip` (`.xboard`), `pipelines.zip` (`.ktr`). Each
  has an `exportManifest.xml` with only its own entries, copied from the module's.

`src/main/packages/packages.properties` says which folder, data sources and metadata models each package has; a
Mondrian catalog goes with its data source. `src/main/tools/SamplePackages.java` (the JDK alone) writes the layout. It
stops the build when the samples and the packages disagree: a file without a manifest entry or the other way round, a
kind of file no group takes, a model, catalog or data source in no package or in two. Its output is the same bytes for
the same input. `.github/check-sample-packages.py` checks the layout and the built packages against the samples, without
the tool's code.

## When you change the samples

1. Change the files and `exportManifest.xml` as before (`assemblies/pentaho-data/tools/sample-data` makes most of them).
2. A new business, or a model or data source moving: edit `src/main/packages/packages.properties`.
3. After the change is committed, run `src/main/tools/earlier-versions.sh` and commit `earlier-versions.txt` it writes
   (the build's checkout has no history to read it from).
4. `java src/main/tools/SamplePackages.java src/main/resources/samples src/main/packages /tmp/layout` and
   `python3 .github/check-sample-packages.py /tmp/layout` check it in seconds; `mvn -pl assemblies/pentaho-samples
   package` builds both zips.
5. Write the 1.0 business samples manifest again (CWBA-1124), which the Legacy samples dialog reads:
   `python3 .github/business-samples-manifest.py /tmp/layout extensions/src/main/resources/com/crosswalkdata/helix/samples/business-samples-1.0-manifest.json`,
   and commit it. CI fails when it is out of date.

## On a server: the samples importer (notes for administrators)

At each start, after the plugins' default content, the server imports the samples packages the Plugin Manager
installed (CWBA-1119; `com.crosswalkdata.helix.samples.SamplePackages`). The test plan is on Confluence page 9437346.

- **Which packages.** Only those the Plugin Manager installed. Unsigned ones get in only where the server allows them
  (`allow-unsigned=true`). A folder copied into `system/` by hand is ignored, and so is a package that is turned off.
- **Nothing is overwritten.** A piece that is already there is handled in one of two ways:
  - **Adopted:** the piece is the package's version, or an earlier one. For a data source, adopted means the same type,
    host, database, user and access. The port and the password are never compared.
  - **Kept, "kept user version":** anything else. The piece is left as it is, with a `kept` audit line.
- **Pipelines** (`.ktr`, `.kjb`) that are already there are "kept user version", with one exception. The repository
  keeps them as nodes, not as files, so their content can't be compared with the package's. The exception (CWBA-1431):
  a pipeline at a path an earlier `samples.zip` shipped (it has `earlierVersions`) that nobody saved after the server
  imported it (last changed within 5 seconds of its creation) is adopted. This is the rule the 1.0 samples clean-up
  uses for "as imported, never saved since". A later package version doesn't update
  them, and **Restore samples** (CWBA-1127) doesn't either: it brings back only missing pieces. To have the package's
  version, delete the pipeline, then use Restore samples (CWBA-1343).
- **Deleted samples stay deleted.** Each package has a record, `/etc/samples/<id>.json`, of what it wrote. A piece in
  the record is never touched again. The repository's REST API doesn't serve `/etc`. With the logger
  `com.crosswalkdata.helix.samples` at `DEBUG`, each start logs the record. It holds no secret.
- **Only with their engine** (CWBA-1120). A group of samples (reports, analyses, dashboards, pipelines) is imported
  only when the server serves its content type (`prpt`, `xview`, `xboard`, `ktr`). The record's `waiting` lists what a
  group waits for. A group is imported at the first start after its engine is installed. When an engine is turned off
  or removed, the next start handles that group's samples as follows:
  - unchanged ones are deleted, and come back with the engine;
  - ones a user changed are kept, as "kept user version";
  - ones a schedule runs are kept, as "kept: scheduled", so the schedule doesn't break;
  - ones a user deleted stay deleted.

  When the schedules can't be checked, nothing is deleted until a start that can check them.
- **Upgrades and removal** (CWBA-1121). After an upgrade, the next start handles each sample the new version changed:
  - unchanged ones are replaced;
  - ones a user changed are kept;
  - ones a user deleted stay deleted;
  - a sample a schedule runs is replaced only in place, as the same file, and is kept when that isn't possible.

  Samples the new version no longer has, and all samples of a package removed with the Plugin Manager, are handled
  as follows:
  - unchanged ones are removed;
  - ones a user changed, or a schedule runs, are kept and are no longer the package's;
  - then the empty folders go;
  - then the catalogs, models and the connection go, each only when unchanged and when nothing left uses it.

  A connection whose password was changed after the import is kept. The record holds only a salted hash of the
  package's own sample password, never a user's. A package that is only turned off is left alone.
- **No samples at the first start** (CWBA-1124). A new server has no business samples until a samples package is
  installed. A server that imported the 1.0 samples (`samples.zip`) keeps them. Installing the package adopts the
  unchanged ones. Without the package, **Administration > Maintenance > 1.0 business samples** previews them and removes
  the unchanged ones by the Old samples dialog's rules. The sample databases stay with the server until CWBA-1122.
- **Failures.** A package that fails never stops the others or the start. It is tried again at the next start. After 3
  failed starts in a row of the same version, it is stopped, and the log says so at every start. Install another
  version of the package to try again. A console action to clear a package's record is planned (CWBA-1193).
- **Logs.** `com.crosswalkdata.helix.samples` (what was imported, adopted and kept, and failures), and the audit lines
  `helix.audit.samples` (`import`, `kept`, `failed`, `stopped`).

## Versions and signing

`src/main/packages/VERSION` is the packages' own version. CI builds them as `<VERSION>-ci.<run>`: no build here is a
release. They are signed (decision A5, CWBA-615) only on a push to `helix-rebrand`, and only when the repository
variables `AWS_SIGNING_ROLE_ARN`, `AWS_SIGNING_KEY` and `AWS_REGION` are set. Otherwise they are unsigned, and a server
installs them only with `allow-unsigned=true`.
