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
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference;

import java.util.HashMap;

/**
 * Registers {@link CloudRunActionInvoker} at start-up (CWBA-377), after the plugins, and only when both
 * the scheduler plugin's own invoker could be loaded and a cloud output provider exists. Otherwise it
 * registers nothing, so scheduled runs work exactly as before, and cloud targets answer that cloud
 * output isn't available (a cloud run that isn't watched writes nothing). It never stops the start-up.
 */
public class CloudRunInvokerRegistrar implements IPentahoSystemListener {
  private static final Log logger = LogFactory.getLog( CloudRunInvokerRegistrar.class );
  static final String DELEGATE = "org.pentaho.platform.scheduler2.action.DefaultActionInvoker";
  /** The default (0): PentahoSystem never returns a reference ranked below 0. */
  static final int PRIORITY = 0;

  @Override
  public boolean startup( IPentahoSession session ) {
    try {
      IScheduler scheduler = PentahoSystem.get( IScheduler.class, "IScheduler2", null );
      if ( scheduler != null ) {
        new CloudSchedules( scheduler ).removeLeftovers();
      }
      install( scheduler, PentahoSystem.get( ICloudOutputTarget.class ) );
    } catch ( Throwable t ) {
      logger.warn( "Scheduled output to cloud connections is off: " + t.getMessage() );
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
      logger.warn( "Scheduled output to cloud connections is off: another action invoker is registered ("
        + others.get( 0 ).getClass().getName() + ")" );
      return false;
    }
    CloudRunActionInvoker invoker = create( scheduler, target );
    if ( invoker == null ) {
      return false;
    }
    register( invoker );
    logger.info( "Scheduled output to cloud connections is on: failed uploads fail their runs" );
    return true;
  }

  /**
   * Publishes it as an IActionInvoker, by name: a reference typed IActionInvoker published "as its
   * interfaces" would be published as the interfaces of IActionInvoker, which are none.
   */
  static void register( CloudRunActionInvoker invoker ) {
    PentahoSystem.registerReference( new SingletonPentahoObjectReference<>( IActionInvoker.class, invoker,
      new HashMap<>(), PRIORITY ), IActionInvoker.class );
  }

  /** The invoker to register, or null (with the reason logged) when it mustn't be. */
  static CloudRunActionInvoker create( IScheduler scheduler, ICloudOutputTarget target ) {
    if ( target == null ) {
      logger.info( "Scheduled output to cloud connections is off: no cloud output provider" );
      return null;
    }
    if ( scheduler == null ) {
      logger.info( "Scheduled output to cloud connections is off: no scheduler" );
      return null;
    }
    try {
      Class<?> type = Class.forName( DELEGATE, true, scheduler.getClass().getClassLoader() );
      Object delegate = type.getDeclaredConstructor().newInstance();
      if ( !( delegate instanceof IActionInvoker invoker ) ) {
        logger.warn( "Scheduled output to cloud connections is off: " + DELEGATE + " isn't an action invoker" );
        return null;
      }
      return new CloudRunActionInvoker( invoker );
    } catch ( Throwable t ) {
      logger.warn( "Scheduled output to cloud connections is off: the scheduler's invoker couldn't be loaded ("
        + t.getMessage() + ")" );
      return null;
    }
  }

  @Override
  public void shutdown() {
    // nothing held
  }
}
