/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.scheduler2.IScheduler;

import java.io.IOException;
import java.util.Map;

/**
 * Makes a scheduled run whose output goes to a cloud connection fail when its output wasn't saved
 * (CWBA-377). The scheduler plugin closes a run's output stream quietly after the action has returned,
 * and a cloud upload completes on close, so a failed upload would otherwise leave a run that looks
 * successful with no output.
 *
 * <p>It wraps the plugin's own invoker. A run whose stream provider isn't a
 * {@link CloudOutputStreamProvider} is passed to it as it is: same arguments, same status object or
 * exception, nothing else done. For a cloud run it marks the provider (which refuses to open its stream
 * otherwise, so a run that bypasses this writes nothing), and afterwards fails the run, with the reason,
 * unless the output was opened, written and closed.</p>
 *
 * <p>Registered by {@link CloudRunInvokerRegistrar} only when the plugin's invoker could be loaded and a
 * cloud output provider exists, at a low priority, so that another registered invoker is used instead.</p>
 */
public class CloudRunActionInvoker implements IActionInvoker {
  private static final Log logger = LogFactory.getLog( CloudRunActionInvoker.class );

  private final IActionInvoker delegate;

  public CloudRunActionInvoker( IActionInvoker delegate ) {
    this.delegate = delegate;
  }

  @Override
  public IActionInvokeStatus invokeAction( IAction action, String user, Map<String, Object> params ) throws Exception {
    // read before the call: the plugin's invoker takes the provider out of the parameters
    Object provider = params == null ? null : params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    if ( !( provider instanceof CloudOutputStreamProvider cloud ) ) {
      return delegate.invokeAction( action, user, params );
    }
    cloud.beginRun();
    if ( params != null ) {
      // CWBA-541: a report's HTML as one page whose pictures can be put into it
      cloud.prepareHtmlPage( params );
    }
    IActionInvokeStatus status;
    try {
      status = delegate.invokeAction( action, user, params );
    } catch ( Exception | Error e ) {
      // the run failed: its output, whatever was written, isn't saved
      asRunUser( user, () -> cloud.endRun( false ) );
      throw e;
    }
    // the run's own provider instance, if the plugin made another one
    CloudOutputStreamProvider ran = status != null && status.getStreamProvider() instanceof CloudOutputStreamProvider used
      ? used : cloud;
    boolean succeeded = status != null && status.isExecutionSuccessful() && status.getThrowable() == null;
    String failure = asRunUser( user, () -> ran.endRun( succeeded ) );
    if ( status == null ) {
      // a run with no status (the plugin's "remote" case) can't be confirmed: its output isn't saved
      logger.error( "Schedule run gave no status, so its cloud output wasn't saved"
        + ( failure != null ? ": " + failure : "" ) );
      return null;
    }
    if ( failure == null ) {
      return status;
    }
    logger.error( "Schedule run failed: " + failure );
    status.setExecutionStatus( false );
    if ( status.getThrowable() == null ) {
      status.setThrowable( new IOException( failure ) );
    }
    if ( status.isExecutionSuccessful() ) {
      // a status that can't record a failure: answer one that does
      org.pentaho.platform.action.ActionInvokeStatus failed = new org.pentaho.platform.action.ActionInvokeStatus();
      failed.setStreamProvider( status.getStreamProvider() );
      failed.setRequiresUpdate( status.requiresUpdate() );
      failed.setThrowable( status.getThrowable() );
      failed.setExecutionStatus( false );
      return failed;
    }
    return status;
  }

  /**
   * Saves or drops the output as the run's user, in a session of their own: the run's session is gone by
   * now, and the target checks the user's roles (a connection shared with a role) and audits the write.
   * The thread's session is left as it was found, as the scheduler's invoker runs the action.
   */
  static String asRunUser( String user, java.util.concurrent.Callable<String> endRun ) {
    try {
      return user == null || user.isEmpty() || "system session".equals( user )
        ? org.pentaho.platform.engine.security.SecurityHelper.getInstance().runAsAnonymous( endRun )
        : org.pentaho.platform.engine.security.SecurityHelper.getInstance().runAsUser( user, endRun );
    } catch ( Exception e ) {
      logger.error( "Couldn't finish a cloud output as " + user + ": " + e.getMessage(), e );
      return "its output couldn't be finished as " + user + ": " + e.getMessage();
    }
  }

  @Override
  public boolean isSupportedAction( IAction action ) {
    return delegate.isSupportedAction( action );
  }

  IActionInvoker delegate() {
    return delegate;
  }
}
