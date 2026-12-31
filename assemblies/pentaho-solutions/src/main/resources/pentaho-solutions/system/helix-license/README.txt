Helix license folder

.helix-license            the installed license (written by Helix; do not edit)
.helix-license.seen       the latest time this server has seen (to notice a clock set back)
.helix-license.revisions  the license revisions already accepted
*.helixact                an activation file dropped here is installed at the next license check
license-public-key.der    the public key Helix trusts license signatures from. The package ships the production key
                          (SHA-256 1d29ff2ad69b76631f36055228fa9bd24f78461e523b74a9340692ac5666cbc0); an upgrade puts it
                          back. To test with licenses signed by another key, replace this file or use the setting below.

To keep the license somewhere else, start the server with -Dhelix.license.file=<file> or set HELIX_LICENSE_FILE.
To trust another key file, use -Dcrosswalk.license.publicKeyFile=<file> or CROSSWALK_LICENSE_PUBLIC_KEY_FILE.

Administration > License shows the license Helix has read.
