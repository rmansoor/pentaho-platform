# Helix cloud storage plugin

Optional server plugin (CWBA-573): VFS connections to Amazon S3 (and S3-compatible stores), Azure Storage and Google
Cloud Storage, which datasets read from and scheduled reports write to. It used to be part of data-access.

Installed as `system/helix-cloud-storage/`. It provides:

- the platform's `IVfsConnectionService` and `ICloudOutputTarget`, published in `PentahoSystem` only when none is
  registered yet (an older data-access still registers its own);
- `/plugin/helix-cloud-storage/api/v1/connections`: the administrators' connections (Administer Security), with the
  same requests and answers as data-access's former `/settings/vfs-connections`;
- `/plugin/helix-cloud-storage/api/v1/output`: the schedule dialog's output targets and folders.
- `/plugin/helix-cloud-storage/api/v1/shared`: the connections shared with the caller, as `[{id, name, type, access}]`
  (CWBA-785), for the console's Connections and models page. Never a setting, bucket, path or secret.

## Where the connections are kept

Nothing moves. The connections stay in the repository at `/etc/datasets/secure/vfs-connections.json`, in the same
format, with their secrets encrypted by data-access's key. The plugin reaches that one file through the secure settings
handle data-access grants it (`ISecureSettingsProvider.forPlugin("helix-cloud-storage")`): it reads and writes the file
and seals or opens a secret of a connection in it, but never sees the key. Without data-access, or with one that grants
no handle, there are no connections and nothing can be saved.

Which datasets read from a connection (checked before a rename or delete), and the names PDI file connections already
take, come from data-access's `IVfsConnectionUsage`.

## Why the manifest doesn't require data-access

`helix-plugin.json` has no `requires.plugins: data-access`. data-access is not a managed package (it has no
`helix-plugin.json`), so the Plugin Manager could never satisfy that requirement and would refuse this plugin
everywhere. Two guards stand in for it: the plugin doesn't register its service or output target when another one is
registered already (an older data-access), and without the handle from a data-access that grants it there are no
connections and nothing can be saved.

## Build

    mvn -pl helix-cloud-storage-plugin -am install

gives `target/helix-cloud-storage-plugin-<version>.zip`. CI (`.github/workflows/helix-cloud-storage.yml`) also builds
the Plugin Manager package (`.hpk`), unsigned, as an artifact.
