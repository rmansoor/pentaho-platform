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

/**
 * The passwords of the shared database connections ({@code /etc/pdi/databases}) as the repository web service hands
 * them out and takes them back. Users with the "use shared connections" permission, administrators and the system get
 * them as stored. Others get the connection without its password, and when they save it without a password, the
 * stored one is kept. Code on the server reads connections directly and is not affected.
 */
class SharedConnectionPasswords {
  static final String DATABASES = "/etc/pdi/databases";
  /** The property PDI keeps a connection's password in. */
  static final String PASSWORD = "PASSWORD";
  /** How PDI writes an empty password. */
  private static final String EMPTY_ENCODED = "Encrypted";

  private final IUnifiedRepository repository;
  private final NodeRepositoryFileDataAdapter adapter = new NodeRepositoryFileDataAdapter();

  SharedConnectionPasswords( IUnifiedRepository repository ) {
    this.repository = repository;
  }

  /** The data of a file as it may go out: a shared connection without its password, unless the user may use it. */
  NodeRepositoryFileDataDto out( Serializable fileId, NodeRepositoryFileDataDto data ) {
    if ( data == null || data.getNode() == null || mayUse() || !isConnection( fileId ) ) {
      return data;
    }
    List<DataPropertyDto> properties = data.getNode().getChildProperties();
    if ( properties != null ) {
      List<DataPropertyDto> kept = new ArrayList<>( properties );
      kept.removeIf( property -> PASSWORD.equals( property.getName() ) );
      data.getNode().setChildProperties( kept );
    }
    return data;
  }

  /**
   * The data of a file as it is stored: a shared connection saved without a password by a user who didn't get it
   * keeps the stored one.
   */
  NodeRepositoryFileDataDto in( Serializable fileId, NodeRepositoryFileDataDto data ) {
    if ( fileId == null || data == null || data.getNode() == null || hasPassword( data.getNode() ) || mayUse()
      || !isConnection( fileId ) ) {
      return data;
    }
    NodeRepositoryFileData stored = repository.getDataForRead( fileId, NodeRepositoryFileData.class );
    DataPropertyDto storedPassword = stored == null ? null : password( adapter.marshal( stored ).getNode() );
    if ( storedPassword != null ) {
      List<DataPropertyDto> properties = data.getNode().getChildProperties() == null ? new ArrayList<>()
        : new ArrayList<>( data.getNode().getChildProperties() );
      properties.removeIf( property -> PASSWORD.equals( property.getName() ) );
      properties.add( storedPassword );
      data.getNode().setChildProperties( properties );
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
    return path != null && path.startsWith( DATABASES + RepositoryFile.SEPARATOR );
  }

  private static boolean hasPassword( DataNodeDto node ) {
    DataPropertyDto password = password( node );
    String value = password == null ? null : password.getValue();
    return value != null && !value.isBlank() && !EMPTY_ENCODED.equals( value.trim() );
  }

  private static DataPropertyDto password( DataNodeDto node ) {
    if ( node == null || node.getChildProperties() == null ) {
      return null;
    }
    return node.getChildProperties().stream().filter( p -> PASSWORD.equals( p.getName() ) ).findFirst().orElse( null );
  }
}
