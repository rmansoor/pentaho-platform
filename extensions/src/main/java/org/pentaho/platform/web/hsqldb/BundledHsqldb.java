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
package org.pentaho.platform.web.hsqldb;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The bundled HSQLDB server's port, set once in {@code WEB-INF/web.xml} ({@code hsqldb-port}, CWBA-341), and
 * the rule everything that connects to it follows: the webapp's JNDI data sources ({@code META-INF/context.xml}),
 * and the repository's connections to the bundled sample databases (SampleData, Healthcare, SaaS), both when the
 * samples are imported and when the port later changes.
 * <p>
 * Only connections to this server are moved: HSQLDB, on {@code localhost} or {@code 127.0.0.1}, to one of the
 * databases it serves ({@code hsqldb-databases}). Anything else is left as it is.
 */
public final class BundledHsqldb {

  private static final Pattern LOCAL_URL =
    Pattern.compile( "(?i)(jdbc:hsqldb:hsql://(?:localhost|127\\.0\\.0\\.1)):(\\d+)/([A-Za-z0-9_]+)(.*)" );

  private static volatile int port = -1;
  private static volatile Set<String> databases = Set.of();

  private BundledHsqldb() {
  }

  /** Called by the startup listener once it knows the port and the databases the server will serve. */
  public static void configure( int serverPort, Collection<String> databaseNames ) {
    Set<String> names = new LinkedHashSet<>();
    for ( String name : databaseNames ) {
      names.add( name.toLowerCase( Locale.ROOT ) );
    }
    databases = Set.copyOf( names );
    port = serverPort;
  }

  static void reset() {
    port = -1;
    databases = Set.of();
  }

  /** The configured port, or -1 when this webapp runs no bundled HSQLDB. */
  public static int port() {
    return port;
  }

  public static boolean serves( String databaseName ) {
    return databaseName != null && databases.contains( databaseName.trim().toLowerCase( Locale.ROOT ) );
  }

  /**
   * The port a repository connection should use instead of its own, or null when it is not a connection to the
   * bundled server or already uses the right port.
   *
   * @param type the connection's database type (its short name, {@code HYPERSONIC}, or its name)
   */
  public static String portFor( String type, String host, String connectionPort, String databaseName ) {
    int current = port;
    if ( current < 0 || type == null || host == null ) {
      return null;
    }
    String t = type.trim();
    if ( !t.equalsIgnoreCase( "HYPERSONIC" ) && !t.equalsIgnoreCase( "Hypersonic" ) ) {
      return null;
    }
    String h = host.trim();
    if ( !h.equalsIgnoreCase( "localhost" ) && !h.equals( "127.0.0.1" ) ) {
      return null;
    }
    if ( !serves( databaseName ) ) {
      return null;
    }
    String wanted = Integer.toString( current );
    return wanted.equals( connectionPort == null ? null : connectionPort.trim() ) ? null : wanted;
  }

  /**
   * A JDBC URL to the bundled server ({@code jdbc:hsqldb:hsql://localhost:<port>/<database>}) on the configured
   * port, or null when the URL is not one or already uses it.
   */
  public static String urlFor( String url ) {
    int current = port;
    if ( current < 0 || url == null ) {
      return null;
    }
    Matcher m = LOCAL_URL.matcher( url.trim() );
    if ( !m.matches() || !serves( m.group( 3 ) ) || m.group( 2 ).equals( Integer.toString( current ) ) ) {
      return null;
    }
    return m.group( 1 ) + ":" + current + "/" + m.group( 3 ) + m.group( 4 );
  }
}
