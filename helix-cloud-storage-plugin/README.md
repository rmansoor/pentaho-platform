# Helix cloud storage plugin

Optional server plugin (CWBA-573): VFS connections to Amazon S3 (and S3-compatible stores), Azure Storage and Google
Cloud Storage, which datasets read from and scheduled reports write to. It used to be part of data-access.

Installed as `system/helix-cloud-storage/`. It provides:

- the platform's `IVfsConnectionService` and `ICloudOutputTarget`, published in `PentahoSystem` only when none is
  registered yet (an older data-access still registers its own);
- `/plugin/helix-cloud-storage/api/v1/connections`: the administrators' connections (Administer Security), with the
  same requests and answers as data-access's former `/settings/vfs-connections`;
- `/plugin/helix-cloud-storage/api/v1/output`: the schedule dialog's output targets and folders.

## Where the connections are kept

Nothing moves. The connections stay in the repository at `/etc/datasets/secure/vfs-connections.json`, in the same
format, with their secrets encrypted by data-access's key. The plugin reaches that one file through the secure settings
handle data-access grants it (`ISecureSettingsProvider.forPlugin("helix-cloud-storage")`): it reads and writes the file
and seals or opens a secret of a connection in it, but never sees the key. Without data-access, or with one that grants
no handle, there are no connections and nothing can be saved.

Which datasets read from a connection (checked before a rename or delete), and the names PDI file connections already
take, come from data-access's `IVfsConnectionUsage`.

## Build

    mvn -pl helix-cloud-storage-plugin -am install

gives `target/helix-cloud-storage-plugin-<version>.zip`. CI (`.github/workflows/helix-cloud-storage.yml`) also builds
the Plugin Manager package (`.hpk`), unsigned, as an artifact.
