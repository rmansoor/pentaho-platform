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

import org.pentaho.platform.api.scheduler2.IConnectorRowTarget;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * A schedule whose report writes its rows to a table of a connector connection (CWBA-729) instead of a file. It is
 * stored in the job like {@link CloudOutputStreamProvider}: its output path, as the scheduler sees it, is the owner's
 * home folder, which the scheduler plugin leaves as it is; nothing is ever written there.
 * {@link ConnectorRunActionInvoker} runs the report's main query and writes the rows instead of running the report, so
 * {@link #getOutputStream()} is never used by a run it watches, and refuses anything else.
 *
 * <p>Its string form names the real target, {@code outputFile = connector:<connection>/<table>?mode=<mode>}, which is
 * what the console reads back. The connection's name and the table are URL-encoded there, so neither "/" nor "?" in
 * them can be misread.</p>
 */
public class ConnectorOutputStreamProvider extends RepositoryFileStreamProvider {
  private static final long serialVersionUID = 7290172906281729001L;

  private String connectionId;
  private String table;
  private String mode;
  private String scheduleName;

  public ConnectorOutputStreamProvider( String inputFilePath, String ownerHomeOutputPath, String connectionId, String table,
                                        IConnectorRowTarget.Mode mode, String scheduleName ) {
    super( inputFilePath, ownerHomeOutputPath, false );
    this.connectionId = connectionId;
    this.table = table;
    this.mode = ( mode == null ? IConnectorRowTarget.Mode.APPEND : mode ).name();
    this.scheduleName = scheduleName;
  }

  public ConnectorOutputStreamProvider() {
  }

  public String getConnectionId() {
    return connectionId;
  }

  public String getTable() {
    return table;
  }

  public IConnectorRowTarget.Mode getMode() {
    return IConnectorRowTarget.Mode.valueOf( mode );
  }

  public String getScheduleName() {
    return scheduleName;
  }

  /** {@code connector:<connection>/<table>?mode=<mode>}, as a schedule request names it. */
  public String getTarget() {
    return target( connectionId, table, getMode() );
  }

  public static String target( String connectionId, String table, IConnectorRowTarget.Mode mode ) {
    return IConnectorRowTarget.SCHEME + encode( connectionId ) + "/" + encode( table ) + "?mode=" + mode.name();
  }

  /** A connector target read from an {@code outputFile}. */
  public record Target( String connectionId, String table, IConnectorRowTarget.Mode mode ) {
  }

  /**
   * The connection, table and mode of a {@code connector:<connection>/<table>[?mode=APPEND|REPLACE]} output; null when
   * {@code outputFile} doesn't name a connector target. The mode is APPEND when not given.
   *
   * @throws IllegalArgumentException when it names one but can't be read: no connection or table, or another mode
   */
  public static Target parseTarget( String outputFile ) {
    if ( outputFile == null || !outputFile.trim().startsWith( IConnectorRowTarget.SCHEME ) ) {
      return null;
    }
    String rest = outputFile.trim().substring( IConnectorRowTarget.SCHEME.length() );
    IConnectorRowTarget.Mode mode = IConnectorRowTarget.Mode.APPEND;
    int q = rest.indexOf( '?' );
    if ( q >= 0 ) {
      String query = rest.substring( q + 1 );
      rest = rest.substring( 0, q );
      for ( String part : query.split( "&" ) ) {
        if ( part.isEmpty() ) {
          continue;
        }
        if ( !part.toLowerCase( Locale.ROOT ).startsWith( "mode=" ) ) {
          throw new IllegalArgumentException( "A connector table output takes only a mode, APPEND or REPLACE." );
        }
        String m = decode( part.substring( 5 ) ).trim().toUpperCase( Locale.ROOT );
        try {
          mode = IConnectorRowTarget.Mode.valueOf( m );
        } catch ( IllegalArgumentException e ) {
          throw new IllegalArgumentException( "The mode of a connector table output is APPEND or REPLACE." );
        }
      }
    }
    int slash = rest.indexOf( '/' );
    String id = decode( slash < 0 ? rest : rest.substring( 0, slash ) ).trim();
    String table = slash < 0 ? "" : decode( rest.substring( slash + 1 ) ).trim();
    if ( id.isEmpty() ) {
      throw new IllegalArgumentException( "Choose the connector connection for the output." );
    }
    if ( table.isEmpty() ) {
      throw new IllegalArgumentException( "Choose the table the rows go to." );
    }
    return new Target( id, table, mode );
  }

  private static String encode( String s ) {
    return URLEncoder.encode( s == null ? "" : s, StandardCharsets.UTF_8 ).replace( "+", "%20" );
  }

  private static String decode( String s ) {
    try {
      return URLDecoder.decode( s.replace( "+", "%2B" ), StandardCharsets.UTF_8 );
    } catch ( IllegalArgumentException e ) {
      throw new IllegalArgumentException( "The connector table output isn't one the server can read." );
    }
  }

  /** Never used for a run {@link ConnectorRunActionInvoker} watches: anything else writes nothing. */
  @Override
  public OutputStream getOutputStream() throws Exception {
    throw new IOException( "This schedule writes rows to the table " + table + " of a connector connection, not a file,"
      + " and this server can't run it that way, so nothing was written." );
  }

  @Override
  public String getMimeType() {
    return "text/plain";
  }

  @Override
  public String toString() {
    return "input file = " + getInputFilePath() + ":outputFile = " + getTarget();
  }
}
