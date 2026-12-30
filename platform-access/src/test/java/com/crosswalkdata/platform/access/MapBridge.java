/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: Apache-2.0 */

package com.crosswalkdata.platform.access;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.ILogoutListener;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoObjectReference;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;

/**
 * A bridge for unit tests, in this module's test jar: lookups come from what the test put in, and the session is one
 * per thread. Use it instead of {@code PentahoSystem.registerObject} and {@code SecurityHelper.setMockInstance}:
 *
 * <pre>
 *   MapBridge platform = new MapBridge().with( IUnifiedRepository.class, repo ).security( mockHelper );
 *   PlatformAccess.install( platform );
 *   ...
 *   PlatformAccess.reset();
 * </pre>
 *
 * <p>Named lookups ({@code get(type, key, session)}) look up by key first, then by type. Lookups with properties
 * ignore the properties. A type nothing was put in for answers {@code null}, or an empty list, as the platform
 * does.</p>
 */
public class MapBridge implements PlatformBridge {

  private final Map<Class<?>, List<Object>> byType = new HashMap<>();
  private final Map<String, Object> byKey = new HashMap<>();
  private final Map<String, String> settings = new HashMap<>();
  private final ThreadLocal<IPentahoSession> sessions = new ThreadLocal<>();
  private final List<ILogoutListener> logoutListeners = new CopyOnWriteArrayList<>();
  private ISecurityHelper security;
  private IApplicationContext applicationContext;
  private IPentahoObjectFactory objectFactory;
  private ICacheManager cacheManager;
  private boolean ready = true;

  /** Answers {@code object} for {@code type}; a second object of the same type is added for {@code getAll}. */
  public <T> MapBridge with( Class<T> type, T object ) {
    byType.computeIfAbsent( type, t -> new ArrayList<>() ).add( object );
    return this;
  }

  /** Answers {@code object} for the key {@code key}. */
  public MapBridge with( String key, Object object ) {
    byKey.put( key, object );
    return this;
  }

  /** Answers {@code value} for the setting {@code name}, in any file. */
  public MapBridge setting( String name, String value ) {
    settings.put( name, value );
    return this;
  }

  public MapBridge security( ISecurityHelper helper ) {
    this.security = helper;
    return this;
  }

  public MapBridge applicationContext( IApplicationContext context ) {
    this.applicationContext = context;
    return this;
  }

  public MapBridge objectFactory( IPentahoObjectFactory factory ) {
    this.objectFactory = factory;
    return this;
  }

  public MapBridge cacheManager( ICacheManager manager ) {
    this.cacheManager = manager;
    return this;
  }

  public MapBridge ready( boolean isReady ) {
    this.ready = isReady;
    return this;
  }

  /** The listeners added with {@code addLogoutListener}. */
  public List<ILogoutListener> logoutListeners() {
    return Collections.unmodifiableList( logoutListeners );
  }

  @Override
  public <T> T get( Class<T> type ) {
    List<T> all = getAll( type );
    return all.isEmpty() ? null : all.get( 0 );
  }

  @Override
  public <T> T get( Class<T> type, IPentahoSession session ) {
    return get( type );
  }

  @Override
  public <T> T get( Class<T> type, String key, IPentahoSession session ) {
    if ( key != null && type.isInstance( byKey.get( key ) ) ) {
      return type.cast( byKey.get( key ) );
    }
    return get( type );
  }

  @Override
  public <T> T get( Class<T> type, IPentahoSession session, Map<String, String> properties ) {
    return get( type );
  }

  @Override
  public <T> List<T> getAll( Class<T> type ) {
    List<T> out = new ArrayList<>();
    for ( Object o : byType.getOrDefault( type, List.of() ) ) {
      out.add( type.cast( o ) );
    }
    return out;
  }

  @Override
  public <T> List<T> getAll( Class<T> type, IPentahoSession session ) {
    return getAll( type );
  }

  @Override
  public <T> List<T> getAll( Class<T> type, IPentahoSession session, Map<String, String> properties ) {
    return getAll( type );
  }

  /** Not offered: tests that need references use a mocked {@link IPentahoObjectFactory}. */
  @Override
  public <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session ) {
    return null;
  }

  @Override
  public <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session,
                                                            Map<String, String> properties ) {
    return null;
  }

  @Override
  public IPentahoObjectFactory objectFactory() {
    return objectFactory;
  }

  @Override
  public IApplicationContext applicationContext() {
    return applicationContext;
  }

  @Override
  public String systemSetting( String path, String name, String fallback ) {
    return settings.getOrDefault( name, fallback );
  }

  @Override
  public String systemSetting( String name, String fallback ) {
    return settings.getOrDefault( name, fallback );
  }

  @Override
  public ICacheManager cacheManager( IPentahoSession session ) {
    return cacheManager;
  }

  @Override
  public boolean ready() {
    return ready;
  }

  @Override
  public void addLogoutListener( ILogoutListener listener ) {
    logoutListeners.add( listener );
  }

  @Override
  public IPentahoSession session() {
    return sessions.get();
  }

  @Override
  public void setSession( IPentahoSession session ) {
    sessions.set( session );
  }

  @Override
  public void removeSession() {
    sessions.remove();
  }

  @Override
  public ISecurityHelper security() {
    return security;
  }
}
