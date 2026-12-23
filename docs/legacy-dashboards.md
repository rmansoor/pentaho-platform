# Legacy dashboards (CDF, CDE, CDA and CGG)

Helix has one dashboard product: **Studio Dashboards**. The Pentaho community dashboard tools are no longer part of
the server (CWBA-773):

| Plugin id | What it is |
|---|---|
| `pentaho-cdf` | Community Dashboard Framework: `.xcdf` dashboards |
| `cda` | Community Data Access: `.cda` queries for CDF and CDE dashboards |
| `cgg` | Community Graphics Generator: chart images for CDE's chart export and its CGG components |
| `pentaho-cdf-dd` | Community Dashboard Editor (CDE): `.wcdf` dashboards. Needs the other three. |

They are four optional Plugin Manager packages, together called **Legacy dashboards**. They are for sites upgrading
from Pentaho that still have CDF or CDE dashboards. They get security fixes only; no new features. Make new dashboards
in Studio Dashboards.

## What a new server has

- None of the four plugins, and none of their samples. The `plugin-samples.zip` default content and the
  `pentaho-solutions/plugin-samples` folder are gone.
- The CSRF exemptions for CDF, CDE and CDA requests stay in `system.properties`, but each one names its plugin
  (`cda:^/plugin/cda/api/doQuery`) and holds only while that plugin is installed. Without the packages, those
  paths are checked like any other.
- `common-ui` stays in the server: the console, the report viewer and the scheduler use it.

## Installing them

Install the four packages in this order: `pentaho-cdf`, `cda`, `cgg`, then `pentaho-cdf-dd`. CDE needs the other
three already installed, not just waiting for the next start. So CDE goes in after they are in place.

- **Administration > Plugins > Install or upgrade…:**
  1. Install the first three packages.
  2. Restart.
  3. Install `pentaho-cdf-dd`.
  4. Restart again.
- **The command line**, with the server stopped. `apply` puts the first three in place without a start:

  ```
  ./helix-plugins.sh install pentaho-cdf-<version>.hpk
  ./helix-plugins.sh install cda-<version>.hpk
  ./helix-plugins.sh install cgg-<version>.hpk
  ./helix-plugins.sh apply
  ./helix-plugins.sh install pentaho-cdf-dd-<version>.hpk
  ./start-pentaho.sh
  ```

At the next start, each package's samples are imported into the repository under `/public/plugin-samples/`. They are
imported once. A newer package imports them again only if its sample zip changed. The record of what was imported is
in `system/.plugin-manager/imported-default-content.properties`.

Until package signing is set up, the packages are CI builds without a signature. A server accepts them only with
`allow-unsigned=true` in `system/.plugin-manager/plugin-manager.properties`.

## Removing them

Remove `pentaho-cdf-dd` first. The other three can be removed once it is gone, not just waiting for the next start.
In the console, that means removing CDE, restarting, then removing the other three and restarting again. On the
command line, with the server stopped:

```
./helix-plugins.sh remove pentaho-cdf-dd
./helix-plugins.sh apply
./helix-plugins.sh remove cgg
./helix-plugins.sh remove cda
./helix-plugins.sh remove pentaho-cdf
```

After the next start, CDF and CDE dashboards no longer open. The
dashboards and the samples stay in the repository, because users may have changed or copied them. Delete the
`/public/plugin-samples` folder yourself if you no longer want it.

## Upgrading a Pentaho server

A server upgraded from Pentaho may still have `pentaho-cdf`, `pentaho-cdf-dd`, `cda` or `cgg` copied into
`pentaho-solutions/system`. On the Plugins page they show as added outside the Plugin Manager. To keep using CDF or CDE
dashboards:

1. Stop the server.
2. Move the old folders out of `pentaho-solutions/system`.
3. Install the four packages as described above.

From then on, the Plugin Manager can upgrade them and roll them back. If no one uses those dashboards, remove the
folders and don't install the packages.
