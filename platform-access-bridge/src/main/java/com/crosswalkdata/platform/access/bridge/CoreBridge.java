/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: GPL-2.0-only */

package com.crosswalkdata.platform.access.bridge;

import java.util.List;
import java.util.Map;

import com.crosswalkdata.platform.access.PlatformBridge;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.ILogoutListener;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoObjectReference;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

/**
 * The server's {@link PlatformBridge}: each method passes the call to {@link PentahoSystem},
 * {@link PentahoSessionHolder} or {@link SecurityHelper} unchanged (CWBA-1286). Found by
 * {@code PlatformAccess} through {@code META-INF/services}.
 */
public class CoreBridge implements PlatformBridge {

  @Override
  public <T> T get( Class<T> type ) {
    return PentahoSystem.get( type );
  }

  @Override
  public <T> T get( Class<T> type, IPentahoSession session ) {
    return PentahoSystem.get( type, session );
  }

  @Override
  public <T> T get( Class<T> type, String key, IPentahoSession session ) {
    return PentahoSystem.get( type, key, session );
  }

  @Override
  public <T> T get( Class<T> type, IPentahoSession session, Map<String, String> properties ) {
    return PentahoSystem.get( type, session, properties );
  }

  @Override
  public <T> List<T> getAll( Class<T> type ) {
    return PentahoSystem.getAll( type );
  }

  @Override
  public <T> List<T> getAll( Class<T> type, IPentahoSession session ) {
    return PentahoSystem.getAll( type, session );
  }

  @Override
  public <T> List<T> getAll( Class<T> type, IPentahoSession session, Map<String, String> properties ) {
    return PentahoSystem.getAll( type, session, properties );
  }

  @Override
  public <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session ) {
    return PentahoSystem.getObjectReference( type, session );
  }

  @Override
  public <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session,
                                                            Map<String, String> properties ) {
    return PentahoSystem.getObjectReference( type, session, properties );
  }

  @Override
  public IPentahoObjectFactory objectFactory() {
    return PentahoSystem.getObjectFactory();
  }

  @Override
  public IApplicationContext applicationContext() {
    return PentahoSystem.getApplicationContext();
  }

  @Override
  public String systemSetting( String path, String name, String fallback ) {
    return PentahoSystem.getSystemSetting( path, name, fallback );
  }

  @Override
  public String systemSetting( String name, String fallback ) {
    return PentahoSystem.getSystemSetting( name, fallback );
  }

  @Override
  public ICacheManager cacheManager( IPentahoSession session ) {
    return PentahoSystem.getCacheManager( session );
  }

  @Override
  public boolean ready() {
    return PentahoSystem.getInitializedOK();
  }

  @Override
  public void addLogoutListener( ILogoutListener listener ) {
    PentahoSystem.addLogoutListener( listener );
  }

  @Override
  public IPentahoSession session() {
    return PentahoSessionHolder.getSession();
  }

  @Override
  public void setSession( IPentahoSession session ) {
    PentahoSessionHolder.setSession( session );
  }

  @Override
  public void removeSession() {
    PentahoSessionHolder.removeSession();
  }

  @Override
  public ISecurityHelper security() {
    return SecurityHelper.getInstance();
  }
}
