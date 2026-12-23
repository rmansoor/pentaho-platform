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
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.api.pipelines.IPipelineRunEndListener;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.IPipelineServerRuns;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference;
import org.pentaho.platform.plugin.services.pipelines.PipelineActionInvoker;
import org.pentaho.platform.plugin.services.pipelines.PipelineRunAccess;
import org.pentaho.platform.plugin.services.pipelines.ServerRunsPolicy;
import org.pentaho.platform.plugin.services.pipelines.ScheduledRunEndListener;

import java.util.HashMap;

/**
 * Registers the platform's action invoker for scheduled runs at start-up, after the plugins. There is one, in front of
 * the scheduler plugin's own:
 * <ol>
 *   <li>{@link PipelineActionInvoker} hands transformations and jobs to the pipeline run service (CWDI-326), while that
 *   is switched on;</li>
 *   <li>{@link ConnectorRunActionInvoker} writes the rows of schedules whose output is a connector table (CWBA-729),
 *   instead of running the report;</li>
 *   <li>{@link CloudRunActionInvoker} watches output to cloud connections (CWBA-377), when a cloud output provider
 *   exists;</li>
 *   <li>the plugin's invoker runs everything else.</li>
 * </ol>
 * Without the plugin's invoker it registers nothing, so scheduled runs work exactly as before, and cloud targets answer
 * that cloud output isn't available (a cloud run that isn't watched writes nothing). It never stops the start-up. The
 * name is from CWBA-377 and stays, because the systemListeners.xml of installed servers holds it.
 */
public class CloudRunInvokerRegistrar implements IPentahoSystemListener {
  private static final Log logger = LogFactory.getLog( CloudRunInvokerRegistrar.class );
  static final String DELEGATE = "org.pentaho.platform.scheduler2.action.DefaultActionInvoker";
  /** The default (0): PentahoSystem never returns a reference ranked below 0. */
  static final int PRIORITY = 0;

  @Override
  public boolean startup( IPentahoSession session ) {
    // always: runs queued before a restart may end now, whatever the settings are today
    ScheduledRunEndListener ends = new ScheduledRunEndListener();
    register( IPipelineRunEndListener.class, ends );
    register( IPipelineRunLogAccess.class, new PipelineRunAccess() );
    // CWDI-327: one switch for runs inside the server; says so at start when an upgraded server doesn't set it
    ServerRunsPolicy serverRuns = new ServerRunsPolicy();
    register( IPipelineServerRuns.class, serverRuns );
    serverRuns.warnWhenNotSet();
    try {
      ends.start();
      IScheduler scheduler = PentahoSystem.get( IScheduler.class, "IScheduler2", null );
      if ( scheduler != null ) {
        new CloudSchedules( scheduler ).removeLeftovers();
      }
      install( scheduler, PentahoSystem.get( ICloudOutputTarget.class ) );
    } catch ( Throwable t ) {
      logger.warn( "Scheduled output to cloud connections and scheduled runs of pipelines on workers are off: " + t.getMessage() );
    }
    return true;
  }

  /**
   * Registers the invoker when it may be, and says whether it did. Another registered invoker isn't
   * competed with (PentahoSystem can't rank this one below it and still find it): nothing is registered,
   * and cloud runs then fail closed.
   */
  static boolean install( IScheduler scheduler, ICloudOutputTarget target ) {
    java.util.List<IActionInvoker> others = PentahoSystem.getAll( IActionInvoker.class );
    if ( others != null && !others.isEmpty() ) {
      logger.warn( "Scheduled output to cloud connections and scheduled runs of pipelines on workers are off: another action invoker"
        + " is registered (" + others.get( 0 ).getClass().getName() + ")" );
      return false;
    }
    IActionInvoker invoker = create( scheduler, target );
    if ( invoker == null ) {
      return false;
    }
    register( IActionInvoker.class, invoker );
    logger.info( target == null ? "Scheduled output to cloud connections is off: no cloud output provider"
      : "Scheduled output to cloud connections is on: failed uploads fail their runs" );
    return true;
  }

  /**
   * Publishes it as that type, by name: a reference published "as its interfaces" would be published as the interfaces
   * of the type, which are none.
   */
  static <T> void register( Class<T> type, T object ) {
    PentahoSystem.registerReference( new SingletonPentahoObjectReference<>( type, object, new HashMap<>(), PRIORITY ), type );
  }

  /** The invoker to register, or null (with the reason logged) when the scheduler's own can't be wrapped. */
  static IActionInvoker create( IScheduler scheduler, ICloudOutputTarget target ) {
    String off = "Scheduled output to cloud connections and scheduled runs of pipelines on workers are off: ";
    if ( scheduler == null ) {
      logger.info( off + "no scheduler" );
      return null;
    }
    try {
      Class<?> type = Class.forName( DELEGATE, true, scheduler.getClass().getClassLoader() );
      Object delegate = type.getDeclaredConstructor().newInstance();
      if ( !( delegate instanceof IActionInvoker invoker ) ) {
        logger.warn( off + DELEGATE + " isn't an action invoker" );
        return null;
      }
      // CWBA-729: connector table runs never reach the cloud or plugin invokers (without a target, they fail closed)
      return new PipelineActionInvoker( new ConnectorRunActionInvoker(
        target == null ? invoker : new CloudRunActionInvoker( invoker ) ) );
    } catch ( Throwable t ) {
      logger.warn( off + "the scheduler's invoker couldn't be loaded (" + t.getMessage() + ")" );
      return null;
    }
  }

  @Override
  public void shutdown() {
    // nothing held
  }
}
