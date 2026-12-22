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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.platform.api.repository.datasource.DatasourceMgmtServiceException;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

/**
 * Which saved connections use the connectors of a plugin (CWBA-632), so the Plugin Manager can refuse to remove a
 * plugin whose connectors are in use. Removing a plugin never deletes connections.
 */
public final class ConnectorUse {

  private static final ObjectMapper JSON = new ObjectMapper();
  /** A descriptor bigger than this is not read: a connector.json is a few KB. */
  private static final long MAX_DESCRIPTOR = 1024 * 1024;

  private ConnectorUse() {
  }

  /** Whether the plugin in {@code pluginFolder} has connectors at all. */
  public static boolean hasConnectors( Path pluginFolder ) {
    return Files.isDirectory( pluginFolder.resolve( ConnectorDescriptor.FOLDER ), LinkOption.NOFOLLOW_LINKS );
  }

  /**
   * The ids of the connectors the plugin in {@code pluginFolder} carries, read from their descriptors whether or not
   * they loaded (a turned-off plugin's connectors don't load). Sorted.
   */
  public static Set<String> connectorIds( Path pluginFolder ) throws IOException {
    Set<String> ids = new TreeSet<>();
    Path dir = pluginFolder.resolve( ConnectorDescriptor.FOLDER );
    if ( !Files.isDirectory( dir, LinkOption.NOFOLLOW_LINKS ) ) {
      return ids;
    }
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( dir ) ) {
      for ( Path c : s ) {
        Path json = c.resolve( "connector.json" );
        String id = c.getFileName().toString();
        if ( Files.isRegularFile( json, LinkOption.NOFOLLOW_LINKS ) && Files.size( json ) <= MAX_DESCRIPTOR ) {
          try ( InputStream in = Files.newInputStream( json ) ) {
            JsonNode node = JSON.readTree( in );
            if ( node != null && node.path( "id" ).isTextual() ) {
              id = node.path( "id" ).asText();
            }
          } catch ( IOException e ) {
            // a descriptor that can't be read: its folder's name is the id the registry asks for
          }
        }
        ids.add( id );
      }
    }
    return ids;
  }

  /** The names of the connections whose type is one of {@code connectorIds}'s, sorted. */
  public static List<String> connectionsUsing( Collection<String> connectorIds,
                                               Collection<IDatabaseConnection> connections ) {
    Set<String> types = new TreeSet<>();
    connectorIds.forEach( id -> types.add( ConnectorDialect.shortName( id ) ) );
    Set<String> names = new TreeSet<>( String.CASE_INSENSITIVE_ORDER );
    for ( IDatabaseConnection c : connections ) {
      if ( c != null && c.getName() != null && c.getDatabaseType() != null && types.contains( c.getDatabaseType().getShortName() ) ) {
        names.add( c.getName() );
      }
    }
    return new ArrayList<>( names );
  }

  /** All saved connections, read with system rights (CWBA-704): never returned to a caller, only counted. */
  public static List<IDatabaseConnection> allConnections() throws Exception {
    IDatasourceMgmtService service = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( service == null ) {
      throw new DatasourceMgmtServiceException( "no data source service" );
    }
    return SecurityHelper.getInstance().runAsSystem( service::getDatasources );
  }

  /**
   * The saved connections, read as the caller. For code that already runs as the system, such as a system listener at
   * start-up, where {@link #allConnections()} must not be used (CWBA-704).
   */
  public static List<IDatabaseConnection> connectionsAsCaller() throws DatasourceMgmtServiceException {
    IDatasourceMgmtService service = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( service == null ) {
      throw new DatasourceMgmtServiceException( "no data source service" );
    }
    return service.getDatasources();
  }

  /**
   * {@link #list(List, int)}, and then "N you can't see" for {@code hidden} connections the caller may not read
   * (CWBA-704).
   */
  public static String list( List<String> names, int max, int hidden ) {
    if ( hidden <= 0 ) {
      return list( names, max );
    }
    String more = hidden + ( hidden == 1 ? " connection you can't see" : " connections you can't see" );
    if ( names.isEmpty() ) {
      return more;
    }
    if ( names.size() > max ) {
      return String.join( ", ", names.subList( 0, max ) ) + ", " + ( names.size() - max ) + " more and " + more;
    }
    return String.join( ", ", names ) + " and " + more;
  }

  /** "a, b and c", at most {@code max} names then "and N more". */
  public static String list( List<String> names, int max ) {
    if ( names.size() > max ) {
      return String.join( ", ", names.subList( 0, max ) ) + " and " + ( names.size() - max ) + " more";
    }
    if ( names.size() <= 1 ) {
      return String.join( "", names );
    }
    return String.join( ", ", names.subList( 0, names.size() - 1 ) ) + " and " + names.get( names.size() - 1 );
  }
}
