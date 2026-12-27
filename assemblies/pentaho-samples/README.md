# pentaho-samples: the demo businesses' sample content

The samples of the three demo businesses (Meridian Health, Flowboard SaaS, Retail): reports, analyses, a dashboard and a
pipeline each, with their metadata models, Mondrian schemas and data sources. They are in
`src/main/resources/samples`, as a repository export (`exportManifest.xml` and the files).

This module builds them in two forms:

| Build | What | Used by |
|---|---|---|
| `pentaho-samples-<version>.zip` | all three as one export | the server's first-start import (`system/default-content/samples.zip`), until CWBA-1124 retires it |
| `pentaho-samples-<version>-packages.zip` | the layout of the **samples packages**, one per business (CWBA-1118) | `.github/workflows/sample-packages.yml`, which makes `samples-<business>-<version>.hpk` of each |

## The samples packages

Design: Confluence page 7799913 ("Design: Samples as installable packages (CWBA-1111)"). A package is a Helix plugin
package with no code. Its `server/plugin.xml` is a bare `<plugin name="<id>" title="..."/>`, as the connector-only
packages have: the server registers the plugin with nothing in it, so the Plugin Manager's health check sees it load
after an install or upgrade, lists it, and can turn it off. Its `server/samples/` folder holds:

- `samples.json`: the index the samples importer reads (CWBA-1119): the groups and the content type each needs, every
  piece (file, metadata model, Mondrian catalog, data source) with its SHA-256, and the SHA-256 of every earlier version
  of each file (`earlierVersions`), for adopting what servers imported from `samples.zip`;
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

## Versions and signing

`src/main/packages/VERSION` is the packages' own version. CI builds them as `<VERSION>-ci.<run>`: no build here is a
release. They are signed (decision A5, CWBA-615) only on a push to `helix-rebrand`, and only when the repository
variables `AWS_SIGNING_ROLE_ARN`, `AWS_SIGNING_KEY` and `AWS_REGION` are set. Otherwise they are unsigned, and a server
installs them only with `allow-unsigned=true`.
