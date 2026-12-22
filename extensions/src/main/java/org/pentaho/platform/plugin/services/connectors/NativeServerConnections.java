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


package org.pentaho.platform.plugin.services.connectors;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.pentaho.helix.plugins.connector.runtime.ConnectorHost;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver;

/**
 * A native connector connection for the "Connector input" and "Connector output" steps outside the server (CWBA-624e):
 * the PDI designer and Tray or Carte workers. The connection comes from the server's native connections (the datasets
 * plugin sets {@link ConnectorHost#setNativeResolver}), as the calling user, for the access the step needs, which the
 * connection must be shared for. A connection whose "Usable by workers" setting is off stays on the server.
 */
public final class NativeServerConnections {

  private NativeServerConnections() {
  }

  /**
   * @return empty when there is no such connection the current user may use for {@code access}, or no native
   * connections on this server
   * @throws ServerConnectionResolver.ServerOnlyException when it is kept on the server
   */
  public static Optional<NativeConnectionResolver.Resolved> resolve( String name, NativeConnectionResolver.Access access ) {
    Optional<NativeConnectionResolver> resolver = ConnectorHost.nativeResolver();
    if ( resolver.isEmpty() ) {
      return Optional.empty();
    }
    Optional<NativeConnectionResolver.Resolved> r = resolver.get().resolve( name, access );
    if ( r.isEmpty() ) {
      return r;
    }
    Map<String, String> settings = new LinkedHashMap<>( r.get().settings() );
    String usable = settings.remove( ServerConnectionResolver.USABLE_BY_WORKERS );
    if ( usable != null && ( "N".equalsIgnoreCase( usable.trim() ) || "false".equals( usable.trim().toLowerCase(
      Locale.ROOT ) ) ) ) {
      throw new ServerConnectionResolver.ServerOnlyException();
    }
    return Optional.of( new NativeConnectionResolver.Resolved( r.get().connectorId(), settings, r.get().secrets() ) );
  }

  /** The answer's body: {@code {"connector": id, "settings": {...}, "secrets": {...}}}. */
  public static Map<String, Object> body( NativeConnectionResolver.Resolved r ) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "connector", r.connectorId() );
    out.put( "settings", r.settings() );
    out.put( "secrets", r.secrets() );
    return out;
  }

  /** {@code READ} or {@code WRITE}, or null. */
  public static NativeConnectionResolver.Access access( String s ) {
    try {
      return s == null ? null : NativeConnectionResolver.Access.valueOf( s.trim().toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }
}
