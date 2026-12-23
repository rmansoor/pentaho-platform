/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.tray.launcher;

import java.nio.file.Path;

/** Where everything is, from the server folder (the one with start-pentaho.sh). */
record Layout( Path server ) {

  static final String WORKER_ID = "helix-bundled-worker";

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

  Path pids() {
    return data().resolve( "pids.properties" );
  }

  Path stopRequest() {
    return data().resolve( "stop.request" );
  }

  Path stopWorkerRequest() {
    return data().resolve( "stop-worker.request" );
  }

  Path logs() {
    return tray().resolve( "logs" );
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

  /** Database drivers an administrator adds for the worker. */
  Path workerDrivers() {
    return tray().resolve( "worker" ).resolve( "drivers" );
  }

  /** The worker's KETTLE_HOME, owner-only: its keys and secret are there. */
  Path workerHome() {
    return data().resolve( "worker-home" );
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
    return solutions().resolve( "system" ).resolve( "kettle" ).resolve( "plugins" );
  }

  Path trayPluginSettings() {
    return solutions().resolve( "system" ).resolve( "helix-tray" ).resolve( "tray.properties" );
  }

  Path pipelinesSettings() {
    return solutions().resolve( "system" ).resolve( "studio-pipelines" ).resolve( "settings.xml" );
  }
}
