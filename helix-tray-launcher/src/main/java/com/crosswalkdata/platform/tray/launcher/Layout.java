/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.nio.file.Path;

/** Where everything is, from the server folder (the one with start-pentaho.sh). */
record Layout( Path server ) {

  static final String WORKER_ID = "helix-bundled-worker";
  /** CWDI-652: the second bundled worker, for long runs (long-worker.enabled). */
  static final String LONG_WORKER_ID = "helix-bundled-worker-long";

  Layout {
    server = server.toAbsolutePath().normalize();
  }

  Path tray() {
    return server.resolve( "tray" );
  }

  /** What an administrator sets: mode, ports, memory. */
  Path settings() {
    return tray().resolve( "bundled.properties" );
  }

  /** Why Tray and the worker run or don't; the Tray page shows it. No secrets. */
  Path status() {
    return tray().resolve( "status.properties" );
  }

  /** Owner-only: tokens, Tray's database, process ids, requests to stop. */
  Path data() {
    return tray().resolve( "data" );
  }

  Path secrets() {
    return data().resolve( "secrets.properties" );
  }

  /** CWDI-649: the key Tray encrypts the logs it keeps with; made once, owner-only. */
  Path runLogKey() {
    return data().resolve( "run-log-key" );
  }

  Path pids() {
    return data().resolve( "pids.properties" );
  }

  Path stopRequest() {
    return data().resolve( "stop.request" );
  }

  Path stopWorkerRequest() {
    return data().resolve( "stop-worker.request" );
  }

  /** CWDI-391: the worker stops gracefully when this file appears (TRAY_STOP_FILE); Windows has no SIGTERM. */
  Path workerStop() {
    return data().resolve( "worker.stop" );
  }

  Path logs() {
    return tray().resolve( "logs" );
  }

  /**
   * CWDI-392: the kit of a worker that runs under its own account. {@code env/} is written by the launcher and only
   * read by the worker (its group); {@code state/} is the worker's own, and the launcher never runs anything from it.
   */
  Path workerService() {
    return tray().resolve( "worker-service" );
  }

  Path serviceEnv() {
    return workerService().resolve( "env" );
  }

  /** The worker's settings and the two secrets it needs: the registration token and its Carte password. */
  Path serviceSettings() {
    return serviceEnv().resolve( "worker.properties" );
  }

  /**
   * The worker's keys ({@code tray-run-keys-*}), made by the launcher so Tray knows their fingerprint before the worker
   * first starts. In env/ itself: a sub-folder the launcher made would lose env/'s group, as Java can't keep setgid.
   */
  Path serviceKeys() {
    return serviceEnv();
  }

  /** The server plugins whose connectors the worker loads (HELIX_CONNECTOR_PLUGINS), so it never lists system/. */
  Path serviceConnectorPlugins() {
    return serviceEnv().resolve( "connector-plugins.txt" );
  }

  Path serviceState() {
    return workerService().resolve( "state" );
  }

  Path serviceHome() {
    return serviceState().resolve( "home" );
  }

  Path serviceRun() {
    return serviceState().resolve( "run" );
  }

  Path serviceLogs() {
    return serviceState().resolve( "logs" );
  }

  /** The service's stop request (CWDI-391): systemd sends SIGTERM, Windows' service wrapper writes this file. */
  Path serviceStop() {
    return serviceState().resolve( "worker.stop" );
  }

  Path trayJar() {
    return tray().resolve( "lib" ).resolve( "tray-server.jar" );
  }

  /** Jetty for Carte, which the server's own libraries don't have. */
  Path workerLib() {
    return tray().resolve( "worker" ).resolve( "lib" );
  }

  /** The Tray worker plugin for Kettle. */
  Path workerPlugins() {
    return tray().resolve( "worker" ).resolve( "plugins" );
  }

  /**
   * CWDI-636: the plugin folder the bundled worker keeps in step with Tray, when it is this launcher's child: its own,
   * never the server's {@code system/pipelines/plugins}.
   */
  Path workerSyncedPlugins() {
    return data().resolve( "worker-plugins" );
  }

  /** CWDI-636: the same for the worker service, in the worker's own state/. */
  Path serviceSyncedPlugins() {
    return serviceState().resolve( "plugins" );
  }

  /** CWDI-636: the server's trusted package keys, copied by the launcher for the worker service, which can't read system/. */
  Path serviceTrustedKeys() {
    return serviceEnv().resolve( "trusted-keys.json" );
  }

  /** The Plugin Manager's command line, all its dependencies inside (CWBA-564). */
  Path pluginManagerJar() {
    return server.resolve( "plugin-manager" ).resolve( "lib" ).resolve( "helix-plugins.jar" );
  }

  /** The keys the server trusts packages signed with. */
  Path serverTrustedKeys() {
    return system().resolve( ".plugin-manager" ).resolve( "trusted-keys.json" );
  }

  /** Database drivers an administrator adds for the worker. */
  Path workerDrivers() {
    return tray().resolve( "worker" ).resolve( "drivers" );
  }

  /** The worker's KETTLE_HOME, owner-only: its keys and secret are there. */
  Path workerHome() {
    return data().resolve( "worker-home" );
  }

  /** CWDI-652: the same four for the worker for long runs: its KETTLE_HOME (keys, secret), working folder, stop file, plugins. */
  Path longWorkerHome() {
    return data().resolve( "worker-long-home" );
  }

  Path longWorkerRun() {
    return data().resolve( "worker-long-run" );
  }

  Path longWorkerStop() {
    return data().resolve( "worker-long.stop" );
  }

  Path longWorkerSyncedPlugins() {
    return data().resolve( "worker-long-plugins" );
  }

  /** CWDI-652: the port chosen for the worker for long runs, kept so Tray sees the same address after each start. */
  Path longWorkerPort() {
    return data().resolve( "worker-long.port" );
  }

  /** The worker's working folder (pwd/kettle.pwd, its Carte login). */
  Path workerRun() {
    return data().resolve( "worker-run" );
  }

  Path webInf() {
    return server.resolve( "tomcat" ).resolve( "webapps" ).resolve( "pentaho" ).resolve( "WEB-INF" );
  }

  Path tomcatLib() {
    return server.resolve( "tomcat" ).resolve( "lib" );
  }

  Path solutions() {
    return server.resolve( "pentaho-solutions" );
  }

  /** The server's {@code pentaho-solutions/system}. */
  Path system() {
    return solutions().resolve( "system" );
  }

  Path serverProperties() {
    return solutions().resolve( "system" ).resolve( "server.properties" );
  }

  Path kettlePlugins() {
    return solutions().resolve( "system" ).resolve( "pipelines" ).resolve( "plugins" );
  }

  Path trayPluginSettings() {
    return solutions().resolve( "system" ).resolve( "helix-tray" ).resolve( "tray.properties" );
  }

  Path pipelinesSettings() {
    return solutions().resolve( "system" ).resolve( "studio-pipelines" ).resolve( "settings.xml" );
  }
}
