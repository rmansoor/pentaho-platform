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
