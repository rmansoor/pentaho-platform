Helix license folder

.helix-license            the installed license (written by Helix; do not edit)
.helix-license.seen       the latest time this server has seen (to notice a clock set back)
.helix-license.revisions  the license revisions already accepted
*.helixact                an activation file dropped here is installed at the next license check
license-public-key.der    the public key Helix trusts license signatures from

To keep the license somewhere else, start the server with -Dhelix.license.file=<file> or set HELIX_LICENSE_FILE.
To trust another key file, use -Dcrosswalk.license.publicKeyFile=<file> or CROSSWALK_LICENSE_PUBLIC_KEY_FILE.

Administration > License shows the license Helix has read.
