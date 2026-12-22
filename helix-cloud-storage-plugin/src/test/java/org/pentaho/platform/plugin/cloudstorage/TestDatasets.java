/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.plugin.cloudstorage;

import org.pentaho.platform.api.vfs.IVfsConnectionUsage.VfsConnectionUse;

import java.util.ArrayList;
import java.util.List;

/**
 * Stands in for data-access's datasets when the admin asks which read from a connection: by its id when one is kept,
 * else by name (ignoring case); PDI connections never. data-access tests the real matching.
 */
final class TestDatasets {
  private record Remote( String id, String connection, String connectionId, String kind ) {
  }

  private final List<Remote> remotes = new ArrayList<>();

  void add( String id, String connection, String connectionId, String kind ) {
    remotes.add( new Remote( id, connection, connectionId, kind ) );
  }

  List<VfsConnectionUse> uses( String connectionId, String connectionName ) {
    List<VfsConnectionUse> out = new ArrayList<>();
    for ( Remote r : remotes ) {
      if ( "pdi".equals( r.kind() ) ) {
        continue;
      }
      if ( r.connectionId() != null ? r.connectionId().equals( connectionId )
        : r.connection().equalsIgnoreCase( connectionName ) ) {
        out.add( new VfsConnectionUse( r.id(), "D " + r.id(), "suzy", r.connectionId() != null ) );
      }
    }
    return out;
  }
}
