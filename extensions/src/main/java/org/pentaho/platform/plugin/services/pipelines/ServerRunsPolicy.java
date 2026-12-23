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

package org.pentaho.platform.plugin.services.pipelines;

import java.util.UUID;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.pipelines.IPipelineServerRuns;
import org.pentaho.platform.engine.core.audit.AuditHelper;
import org.pentaho.platform.engine.core.audit.MessageTypes;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;

/**
 * The switch of {@link PipelineRunSettings#serverRuns()} for everybody in the server, plugins included (CWDI-327): one
 * place that says whether a pipeline may run here, and records each one that does.
 */
public class ServerRunsPolicy implements IPipelineServerRuns {

  private static final Log logger = LogFactory.getLog( ServerRunsPolicy.class );

  static final String OBJECT_TYPE = "pipeline run in the server";
  static final String SWITCH_OBJECT_TYPE = "pipeline runs in the server";

  /** The audit record of one run, or of one change of the switch. */
  public interface Audit {
    void write( String user, String what, String objectType, String message, String value );
  }

  /** What the server log and the audit say when the switch isn't set, at start and in this class's answers. */
  static final String NOT_SET = "Pipelines run only on workers, not inside this server, because pipelines/server-runs isn't"
    + " set. Schedules, \"Run\", action sequences, Spoon and the designer hand their runs to Tray's workers. An"
    + " administrator can allow runs inside the server again on the Tray page; see the upgrade notes.";

  /** For the Tray page while the switch isn't set. */
  public static final String NOT_SET_NOTICE = "Since this upgrade, pipelines run only on workers, not inside this server."
    + " Check that a worker is connected, or allow runs inside the server again. The upgrade notes say what changes.";

  private final PipelineRunSettings settings;
  private final Supplier<String> user;
  private final Audit audit;

  public ServerRunsPolicy() {
    this( new PipelineRunSettings() );
  }

  /** With the server's session user and audit. */
  public ServerRunsPolicy( PipelineRunSettings settings ) {
    this( settings, () -> {
      IPentahoSession session = PentahoSessionHolder.getSession();
      return session == null ? null : session.getName();
    }, ( who, what, objectType, message, value ) -> AuditHelper.audit( UUID.randomUUID().toString(), who == null ? "" : who,
      what, objectType, "", MessageTypes.EXECUTION, message, value, 0, null ) );
  }

  public ServerRunsPolicy( PipelineRunSettings settings, Supplier<String> user, Audit audit ) {
    this.settings = settings;
    this.user = user;
    this.audit = audit;
  }

  @Override
  public boolean allowed() {
    return settings.serverRuns().allowed();
  }

  @Override
  public boolean decided() {
    return settings.serverRuns().decided();
  }

  @Override
  public void record( String way, String path ) {
    String who = user.get();
    logger.info( "A pipeline runs inside this server (" + way + "): " + path + ", for " + ( who == null ? "the server" : who ) );
    try {
      audit.write( who, path, OBJECT_TYPE, way, "server" );
    } catch ( RuntimeException e ) {
      logger.warn( "The audit record of a pipeline run inside this server couldn't be written: " + e.getMessage() );
    }
  }

  /** Records an administrator's change of the switch: in the server log and the audit, with the old and new value. */
  public void recordChange( boolean before, boolean after, String by ) {
    logger.info( "Pipeline runs inside this server: " + word( before ) + " -> " + word( after ) + ", by " + by );
    audit.write( by, "pipelines/server-runs", SWITCH_OBJECT_TYPE, word( before ) + " -> " + word( after ), word( after ) );
  }

  /** At start: says so when the switch isn't set. */
  public void warnWhenNotSet() {
    PipelineRunSettings.ServerRuns now = settings.serverRuns();
    if ( !now.decided() ) {
      logger.warn( NOT_SET );
    } else {
      logger.info( "Pipelines " + ( now.allowed() ? "may run inside this server and on workers" : "run only on workers" )
        + " (" + now.source().name().toLowerCase( java.util.Locale.ROOT ).replace( '_', ' ' ) + ")" );
    }
  }

  private static String word( boolean allowed ) {
    return allowed ? "allowed" : "not allowed";
  }
}
