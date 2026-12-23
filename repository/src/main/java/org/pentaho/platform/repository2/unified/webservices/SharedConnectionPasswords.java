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

package org.pentaho.platform.repository2.unified.webservices;

import org.apache.commons.io.FilenameUtils;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.webservices.DataNodeDto;
import org.pentaho.platform.api.repository2.unified.webservices.DataPropertyDto;
import org.pentaho.platform.api.repository2.unified.webservices.NodeRepositoryFileDataDto;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.policy.rolebased.actions.UseSharedConnectionsAction;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The passwords of the shared database connections ({@code /etc/pdi/databases}) and slave servers
 * ({@code /etc/pdi/slaveServers}) as the repository web service hands them out and takes them back. Users with the
 * "use shared connections" permission, administrators and the system get them as stored. Others get them without
 * their password, and without the connection's attributes, pooling properties and extra options whose names say they
 * hold a password, secret, token, credential or key; when they save one without those values, the stored ones are
 * kept. Code on the server reads connections directly and is not affected.
 */
class SharedConnectionPasswords {
  static final String DATABASES = "/etc/pdi/databases";
  static final String SLAVE_SERVERS = "/etc/pdi/slaveServers";
  /** The property PDI keeps a connection's or slave server's password in. */
  static final String PASSWORD = "PASSWORD";
  /** The nodes in which PDI keeps a connection's attributes, pooling properties and extra options, by name. */
  static final List<String> OPTIONS = List.of( "attributes", "poolProps", "extraOptions" );
  /** The names of options that hold secrets, such as {@code EXTRA_OPTION_MYSQL.password} or {@code sslKeyPassword}. */
  private static final Pattern SECRET = Pattern.compile(
    "(?i).*(password|passwd|pwd|secret|token|credential|private.?key|api.?key|access.?key).*" );
  /** How PDI writes an empty password. */
  private static final String EMPTY_ENCODED = "Encrypted";

  private final IUnifiedRepository repository;
  private final NodeRepositoryFileDataAdapter adapter = new NodeRepositoryFileDataAdapter();

  SharedConnectionPasswords( IUnifiedRepository repository ) {
    this.repository = repository;
  }

  /** The data of a file as it may go out: a shared connection without its secrets, unless the user may use it. */
  NodeRepositoryFileDataDto out( Serializable fileId, NodeRepositoryFileDataDto data ) {
    if ( data == null || data.getNode() == null || mayUse() || !isConnection( fileId ) ) {
      return data;
    }
    DataNodeDto root = data.getNode();
    remove( root, PASSWORD::equals );
    for ( DataNodeDto options : options( root ) ) {
      remove( options, SharedConnectionPasswords::isSecret );
    }
    return data;
  }

  /**
   * The data of a file as it is stored: a shared connection saved without its secrets by a user who didn't get them
   * keeps the stored ones. A secret that is sent is stored.
   */
  NodeRepositoryFileDataDto in( Serializable fileId, NodeRepositoryFileDataDto data ) {
    if ( fileId == null || data == null || data.getNode() == null || mayUse() || !isConnection( fileId ) ) {
      return data;
    }
    NodeRepositoryFileData stored = repository.getDataForRead( fileId, NodeRepositoryFileData.class );
    DataNodeDto storedRoot = stored == null ? null : adapter.marshal( stored ).getNode();
    if ( storedRoot == null ) {
      return data;
    }
    DataNodeDto root = data.getNode();
    keep( root, property( storedRoot, PASSWORD ) );
    for ( DataNodeDto storedOptions : options( storedRoot ) ) {
      List<DataPropertyDto> secrets = properties( storedOptions ).stream()
        .filter( p -> isSecret( p.getName() ) && hasValue( p ) ).toList();
      if ( !secrets.isEmpty() ) {
        DataNodeDto options = child( root, storedOptions.getName() );
        secrets.forEach( secret -> keep( options, secret ) );
      }
    }
    return data;
  }

  /** Administrators and the system, which has every right, may use them too. */
  static boolean mayUse() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null
      && ( policy.isAllowed( UseSharedConnectionsAction.NAME ) || policy.isAllowed( AdministerSecurityAction.NAME ) );
  }

  boolean isConnection( Serializable fileId ) {
    RepositoryFile file = repository.getFileById( fileId );
    if ( file == null || file.isFolder() || file.getPath() == null ) {
      return false;
    }
    String path = FilenameUtils.normalizeNoEndSeparator( file.getPath(), true );
    return path != null && ( path.startsWith( DATABASES + RepositoryFile.SEPARATOR )
      || path.startsWith( SLAVE_SERVERS + RepositoryFile.SEPARATOR ) );
  }

  static boolean isSecret( String name ) {
    return name != null && SECRET.matcher( name ).matches();
  }

  /** Keeps the stored value when the one sent is missing, blank or PDI's empty password. */
  private static void keep( DataNodeDto node, DataPropertyDto stored ) {
    if ( stored == null || hasValue( property( node, stored.getName() ) ) ) {
      return;
    }
    List<DataPropertyDto> properties = new ArrayList<>( properties( node ) );
    properties.removeIf( p -> stored.getName().equals( p.getName() ) );
    properties.add( stored );
    node.setChildProperties( properties );
  }

  private static boolean hasValue( DataPropertyDto property ) {
    String value = property == null ? null : property.getValue();
    return value != null && !value.isBlank() && !EMPTY_ENCODED.equals( value.trim() );
  }

  private static void remove( DataNodeDto node, Predicate<String> names ) {
    if ( node.getChildProperties() != null ) {
      List<DataPropertyDto> kept = new ArrayList<>( node.getChildProperties() );
      kept.removeIf( property -> names.test( property.getName() ) );
      node.setChildProperties( kept );
    }
  }

  private static List<DataNodeDto> options( DataNodeDto root ) {
    return root.getChildNodes() == null ? List.of()
      : root.getChildNodes().stream().filter( n -> OPTIONS.contains( n.getName() ) ).toList();
  }

  /** The node of that name under the root, added when the save has none. */
  private static DataNodeDto child( DataNodeDto root, String name ) {
    for ( DataNodeDto node : options( root ) ) {
      if ( name.equals( node.getName() ) ) {
        return node;
      }
    }
    DataNodeDto node = new DataNodeDto();
    node.setName( name );
    node.setChildProperties( new ArrayList<>() );
    List<DataNodeDto> nodes = root.getChildNodes() == null ? new ArrayList<>() : new ArrayList<>( root.getChildNodes() );
    nodes.add( node );
    root.setChildNodes( nodes );
    return node;
  }

  private static List<DataPropertyDto> properties( DataNodeDto node ) {
    return node == null || node.getChildProperties() == null ? List.of() : node.getChildProperties();
  }

  private static DataPropertyDto property( DataNodeDto node, String name ) {
    return properties( node ).stream().filter( p -> name.equals( p.getName() ) ).findFirst().orElse( null );
  }
}
