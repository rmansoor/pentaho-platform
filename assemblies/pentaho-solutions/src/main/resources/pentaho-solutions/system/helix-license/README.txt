Helix license folder

.helix-license            the installed license (written by Helix; do not edit)
.helix-license.seen       the latest time this server has seen (to notice a clock set back)
.helix-license.revisions  the license revisions already accepted
*.helixact                an activation file dropped here is installed at the next license check

Helix checks license signatures with the licence key its crosswalk-license library ships with; no file in this folder
or setting changes it.

To keep the license somewhere else, start the server with -Dhelix.license.file=<file> or set HELIX_LICENSE_FILE.

Administration > License shows the license Helix has read.
