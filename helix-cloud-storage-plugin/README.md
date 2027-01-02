# Helix cloud storage plugin

Optional server plugin (CWBA-573): VFS connections to Amazon S3 (and S3-compatible stores), Azure Storage, Google
Cloud Storage and Windows or Samba shares (SMB, CWBA-1046), which datasets read from and scheduled reports write to. It
used to be part of data-access.

Installed as `system/helix-cloud-storage/`. It provides:

- the platform's `IVfsConnectionService` and `ICloudOutputTarget`, published in `PentahoSystem` only when none is
  registered yet (an older data-access still registers its own);
- `/plugin/helix-cloud-storage/api/v1/connections`: the administrators' connections (Administer Security), with the
  same requests and answers as data-access's former `/settings/vfs-connections`;
- `/plugin/helix-cloud-storage/api/v1/output`: the schedule dialog's output targets and folders.
- `/plugin/helix-cloud-storage/api/v1/shared`: the connections shared with the caller, as `[{id, name, type, access}]`
  (CWBA-785), for the console's Connections and models page. Never a setting, bucket, path or secret.

## Windows and Samba shares (SMB)

The library's `vfs-smb` provider (rmansoor/vfs, on smbj): SMB 2 and 3 only, a domain or local account with its password
(NTLM), read and write. The container is the share, `\\server\share` or `//server/share`; the prefix a folder in it.
Changing the server or the port asks for the password again; another share on the same server doesn't.

- **Bouncy Castle.** NTLM needs MD4, which the JDK doesn't have, so smbj takes it from Bouncy Castle 1.79 or later. The
  plugin doesn't bring a copy: it uses the webapp's (`WEB-INF/lib/bcprov-jdk15to18-1.85.x.jar` on Helix). At start-up
  the plugin checks it; with none, or an older one, SMB isn't offered and the log says why
  (`Cloud storage doesn't offer SMB ...`).
- **Samba shares need two settings.** Samba follows a symbolic link on the server itself and shows every client the file
  it leads to, so no client can tell a link from a file, and a link in the share could lead outside the connection's
  folder. Set, on every Samba share a connection uses:

      follow symlinks = no
      wide links = no

  Windows shares need no setting: the provider checks Windows symbolic links itself and refuses one that leads out.
- **Workers.** Tray and Carte runs reach SMB connections through their run grant: the server makes the SMB call, so a
  worker needs no SMB client, no Bouncy Castle and no password.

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
