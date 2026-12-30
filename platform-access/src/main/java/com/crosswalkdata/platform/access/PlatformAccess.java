/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: Apache-2.0 */

package com.crosswalkdata.platform.access;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.ILogoutListener;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoObjectReference;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;

/**
 * The platform's services, the current session and run-as, for plugins and our own modules, through the platform API
 * interfaces only (CWBA-1286).
 *
 * <p>Every method answers what the platform call it stands for answers, {@code null} results included. The calls go
 * to the one {@link PlatformBridge} on the class path, found with {@link ServiceLoader} on first use. The server
 * ships it in {@code platform-access-bridge}. Without exactly one bridge, every call fails with an
 * {@link IllegalStateException} that says why, instead of answering {@code null}.</p>
 *
 * <p>Unit tests call {@link #install(PlatformBridge)} with their own bridge (for example {@code MapBridge} from this
 * module's test jar) and {@link #reset()} afterwards.</p>
 *
 * <p>This jar ships once, in the web application's {@code WEB-INF/lib}. A plugin must not bundle it in its
 * {@code lib/}: with an overriding class loader it would get a second {@code PlatformBridge} class, and no bridge.</p>
 */
public final class PlatformAccess {

  private static final Log LOG = LogFactory.getLog( PlatformAccess.class );

  private static volatile PlatformBridge bridge;

  private PlatformAccess() {
  }

  // ---- services

  /** {@link PlatformBridge#get(Class)}. */
  public static <T> T get( Class<T> type ) {
    return bridge().get( type );
  }

  /** {@link PlatformBridge#get(Class, IPentahoSession)}. */
  public static <T> T get( Class<T> type, IPentahoSession session ) {
    return bridge().get( type, session );
  }

  /** {@link PlatformBridge#get(Class, String, IPentahoSession)}. */
  public static <T> T get( Class<T> type, String key, IPentahoSession session ) {
    return bridge().get( type, key, session );
  }

  /** {@link PlatformBridge#get(Class, IPentahoSession, Map)}. */
  public static <T> T get( Class<T> type, IPentahoSession session, Map<String, String> properties ) {
    return bridge().get( type, session, properties );
  }

  /** {@link PlatformBridge#getAll(Class)}. */
  public static <T> List<T> getAll( Class<T> type ) {
    return bridge().getAll( type );
  }

  /** {@link PlatformBridge#getAll(Class, IPentahoSession)}. */
  public static <T> List<T> getAll( Class<T> type, IPentahoSession session ) {
    return bridge().getAll( type, session );
  }

  /** {@link PlatformBridge#getAll(Class, IPentahoSession, Map)}. */
  public static <T> List<T> getAll( Class<T> type, IPentahoSession session, Map<String, String> properties ) {
    return bridge().getAll( type, session, properties );
  }

  /** {@link PlatformBridge#getObjectReference(Class, IPentahoSession)}. */
  public static <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session ) {
    return bridge().getObjectReference( type, session );
  }

  /** {@link PlatformBridge#getObjectReference(Class, IPentahoSession, Map)}. */
  public static <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session,
                                                                   Map<String, String> properties ) {
    return bridge().getObjectReference( type, session, properties );
  }

  /** {@link PlatformBridge#objectFactory()}. */
  public static IPentahoObjectFactory objectFactory() {
    return bridge().objectFactory();
  }

  /** {@link PlatformBridge#applicationContext()}. */
  public static IApplicationContext applicationContext() {
    return bridge().applicationContext();
  }

  /** {@link PlatformBridge#systemSetting(String, String, String)}. */
  public static String systemSetting( String path, String name, String fallback ) {
    return bridge().systemSetting( path, name, fallback );
  }

  /** {@link PlatformBridge#systemSetting(String, String)}. */
  public static String systemSetting( String name, String fallback ) {
    return bridge().systemSetting( name, fallback );
  }

  /** {@link PlatformBridge#cacheManager(IPentahoSession)}. */
  public static ICacheManager cacheManager( IPentahoSession session ) {
    return bridge().cacheManager( session );
  }

  /** {@link PlatformBridge#ready()}. */
  public static boolean ready() {
    return bridge().ready();
  }

  /** {@link PlatformBridge#addLogoutListener(ILogoutListener)}. */
  public static void addLogoutListener( ILogoutListener listener ) {
    bridge().addLogoutListener( listener );
  }

  // ---- the session of the current thread

  /** {@link PlatformBridge#session()}. */
  public static IPentahoSession session() {
    return bridge().session();
  }

  /** {@link PlatformBridge#setSession(IPentahoSession)}. */
  public static void setSession( IPentahoSession session ) {
    bridge().setSession( session );
  }

  /** {@link PlatformBridge#removeSession()}. */
  public static void removeSession() {
    bridge().removeSession();
  }

  // ---- run-as

  /** {@link PlatformBridge#security()}: {@code runAsSystem}, {@code runAsUser}, {@code getAuthentication}. */
  public static ISecurityHelper security() {
    return bridge().security();
  }

  // ---- tests

  /**
   * Uses {@code testBridge} for every call until {@link #reset()}. For unit tests only; the server finds its bridge
   * by itself.
   */
  public static void install( PlatformBridge testBridge ) {
    if ( testBridge == null ) {
      throw new IllegalArgumentException( "Give a bridge, or call reset()" );
    }
    synchronized ( PlatformAccess.class ) {
      bridge = testBridge;
    }
  }

  /** Forgets the bridge in use; the next call looks for one on the class path again. */
  public static void reset() {
    synchronized ( PlatformAccess.class ) {
      bridge = null;
    }
  }

  // ---- finding the bridge

  static PlatformBridge bridge() {
    PlatformBridge found = bridge;
    if ( found != null ) {
      return found;
    }
    synchronized ( PlatformAccess.class ) {
      if ( bridge == null ) {
        bridge = load( PlatformAccess.class.getClassLoader() );
        LOG.info( "Platform access uses " + bridge.getClass().getName() );
      }
      return bridge;
    }
  }

  /** The one bridge {@code loader} offers; fails closed with the reason when there is none, or more than one. */
  static PlatformBridge load( ClassLoader loader ) {
    List<String> names = new ArrayList<>();
    PlatformBridge first = null;
    try {
      Iterator<PlatformBridge> it = ServiceLoader.load( PlatformBridge.class, loader ).iterator();
      while ( it.hasNext() ) {
        PlatformBridge b = it.next();
        names.add( b.getClass().getName() );
        if ( first == null ) {
          first = b;
        }
      }
    } catch ( ServiceConfigurationError e ) {
      throw new IllegalStateException( "No platform bridge: the one on the class path can't be loaded ("
        + e.getMessage() + ")", e );
    }
    if ( first == null ) {
      throw new IllegalStateException( "No platform bridge: platform-access-bridge isn't on the class path" );
    }
    if ( names.size() > 1 ) {
      throw new IllegalStateException( "More than one platform bridge on the class path: " + names );
    }
    return first;
  }
}
