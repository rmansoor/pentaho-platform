# CI Maven repository

Three artifacts the build needs that aren't on Maven Central and that GitHub Packages' Maven
registry won't accept, because their coordinates contain capital letters. The `pentaho-server-ce`
workflow adds this folder as a file-based repository next to the GitHub Packages registry
(CWBA-173). Local builds don't use it.

| Coordinates | Licence, as far as the files show |
|---|---|
| `GWT-FX:GWT-FX:0.5.0` | Not declared in the jar or its POM |
| `luciddb:LucidDbClient-minimal:0.9.4` | LGPL 2.1 (`COPYING` inside the jar) |
| `wkhtmltopdf:wkhtmltoimage-OSX:0.10.0_rc2-static` (tar.bz2) | Not declared in the archive; wkhtmltopdf is an LGPL project |

These are the same files Pentaho's own builds have always pulled. Their licences weren't
re-verified beyond what's noted above.

## Stand-ins for POMs that don't exist

Three of our dependencies' POMs name versions that were never published to Maven Central:
`javax.xml.bind:jaxb-api:2.3.0-b161121.1438`, `com.sun.istack:istack-commons-runtime:3.0.6` and
`com.sun.xml.fastinfoset:FastInfoset:1.2.14`. Maven ignores a missing POM (404) and no build uses the jars, but every
build asked Central for them. When Central answered 429 (too many requests) instead, the build failed, with or without a
cached repository. The POMs here are empty stand-ins, so the question never reaches Central.
