# oak-shaded-guava 2.8.0 with Guava 33.7.2 (CWBA-666)

`pom.xml` is Apache Jackrabbit Oak's `oak-shaded-guava/pom.xml` from the tag `jackrabbit-oak-2.8.0`, with one change:
`shaded.guava.version` is `33.7.2-jre` instead of `33.6.0-jre` (CVE-2026-102554 is fixed in Guava 33.7.2). The parent's
`relativePath` is emptied so that `oak-parent` 2.8.0 comes from Maven Central; that changes nothing in the jar.

The patched-libraries workflow builds it (`.github/patched-libraries-oak-shaded-guava.sh`) and publishes it as
`org.pentaho.helix.patched:oak-shaded-guava:2.8.0`. The build is reproducible: the same sources give the same jar.

Drop this patch, and go back to `org.apache.jackrabbit:oak-shaded-guava`, once an Oak release ships Guava 33.7.2 or
newer.
