/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.Response;
import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.metastore.api.IMetaStore;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.IOException;

/**
 * What core needs from the Kettle engine, which is in the Pipelines runtime plugin ({@code system/pipelines}, id
 * {@code pipelines}) and not in the web application (CWBA-885). The plugin publishes its implementation to
 * {@link PentahoSystem}; without the plugin there is none and {@link #get()} answers null. Only types of the web
 * application are used here: the JDK, the servlet and JAX-RS APIs, and Kettle's base layer (kettle-core, metastore).
 */
public interface PipelinesRuntime {

  /** The installed Pipelines runtime, or null when the plugin isn't installed or hasn't loaded. */
  static PipelinesRuntime get() {
    try {
      return PentahoSystem.get( PipelinesRuntime.class );
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  /**
   * Takes a finished in-server run out of the server's Carte maps (CWBA-1194). {@code job} and {@code trans} are what
   * the PDI plugin's action ran; either may be null.
   *
   * @return how many entries were removed
   */
  int releaseFinished( Object job, Object trans );

  /** The bowl of a PDI repository object kept in a session's cache, or null when it isn't one. */
  Bowl repositoryBowl( Object repository );

  /** The metastore of the server's own PDI repository, for backup export and import. */
  IMetaStore repositoryMetaStore() throws Exception;

  /** Serves a request for the server's Carte ({@code /kettle/*}), after core's access rules have let it through. */
  void carte( HttpServletRequest request, HttpServletResponse response, ServletConfig config )
    throws IOException, ServletException;

  /** {@code GET /api/helix/pipelines/runs}: this server's runs and their states. */
  Response runStates();

  /** {@code POST /api/helix/pipelines/runs/{kind}/{id}/{action}}: stops, pauses, resumes or removes a run. */
  Response controlRun( String kind, String id, String action, String requestedWith );

  /** {@code GET /api/helix/pipelines/jobs/{id}/details}: the entries of a job run on this server. */
  Response jobDetails( String id );
}
