/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: Apache-2.0 */

package com.crosswalkdata.platform.access;

import java.util.List;
import java.util.Map;

import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.ILogoutListener;
import org.pentaho.platform.api.engine.IPentahoObjectFactory;
import org.pentaho.platform.api.engine.IPentahoObjectReference;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;

/**
 * What {@link PlatformAccess} calls. The server provides one implementation, found with {@link java.util.ServiceLoader};
 * unit tests install their own with {@link PlatformAccess#install(PlatformBridge)}.
 *
 * <p>Each method has the meaning of the platform call of the same purpose, including its {@code null} results:
 * a lookup of a type nothing provides answers {@code null} (or an empty list), and a {@code null} session means the
 * current one.</p>
 */
public interface PlatformBridge {

  /** The object the platform provides for {@code type}, for the current session, or {@code null}. */
  <T> T get( Class<T> type );

  /** The object the platform provides for {@code type}, for {@code session} (current if {@code null}), or {@code null}. */
  <T> T get( Class<T> type, IPentahoSession session );

  /** The object named {@code key} of {@code type} ({@code key} may be {@code null}), or {@code null}. */
  <T> T get( Class<T> type, String key, IPentahoSession session );

  /** The object of {@code type} whose registration has the given properties, or {@code null}. */
  <T> T get( Class<T> type, IPentahoSession session, Map<String, String> properties );

  /** Every object of {@code type}, for the current session. */
  <T> List<T> getAll( Class<T> type );

  /** Every object of {@code type}, for {@code session} (current if {@code null}). */
  <T> List<T> getAll( Class<T> type, IPentahoSession session );

  /** Every object of {@code type} whose registration has the given properties. */
  <T> List<T> getAll( Class<T> type, IPentahoSession session, Map<String, String> properties );

  /** A reference to the object of {@code type}, without creating it, or {@code null}. */
  <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session );

  /** A reference to the object of {@code type} with the given properties, or {@code null}. */
  <T> IPentahoObjectReference<T> getObjectReference( Class<T> type, IPentahoSession session,
                                                     Map<String, String> properties );

  /** The platform's object factory. */
  IPentahoObjectFactory objectFactory();

  /** The application context: solution path, server URL and the like. */
  IApplicationContext applicationContext();

  /** A setting from a settings file under the solution's system folder, or {@code fallback}. */
  String systemSetting( String path, String name, String fallback );

  /** A setting from the server's main settings file, or {@code fallback}. */
  String systemSetting( String name, String fallback );

  /** The cache manager. */
  ICacheManager cacheManager( IPentahoSession session );

  /** Whether the platform started without errors. */
  boolean ready();

  /** Tells {@code listener} about each sign-out. */
  void addLogoutListener( ILogoutListener listener );

  /** The session of the current thread, or {@code null}. */
  IPentahoSession session();

  /** Makes {@code session} the session of the current thread. */
  void setSession( IPentahoSession session );

  /** Clears the session of the current thread. */
  void removeSession();

  /** Run-as and the authentication of the current thread. */
  ISecurityHelper security();
}
