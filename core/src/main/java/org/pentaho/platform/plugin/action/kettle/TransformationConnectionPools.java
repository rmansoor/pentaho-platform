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

package org.pentaho.platform.plugin.action.kettle;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.data.DBDatasourceServiceException;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.PooledDatasourceHelper;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Pools for the pooled connections a transformation run in the server defines itself. The shared data source cache
 * holds the saved connections' pools, keyed by connection name, and only a saved connection updates it. A
 * transformation's connection uses the saved connection's pool when it is the same connection (same settings) and the
 * caller may read the saved connection; otherwise it gets a pool of its own, kept here by name and settings, and the
 * shared pool is left as it is.
 */
public final class TransformationConnectionPools {
  private static final Log log = LogFactory.getLog( TransformationConnectionPools.class );

  private static final Map<String, DataSource> POOLS = new HashMap<>();

  private TransformationConnectionPools() {
  }

  /** The pool for {@code connection}, a transformation's pooled connection; {@code service} resolves saved ones. */
  public static DataSource pool( IDBDatasourceService service, IDatabaseConnection connection )
    throws DBDatasourceServiceException {
    DataSource saved = savedPool( service, connection );
    if ( saved != null ) {
      return saved;
    }
    String key = key( connection.getName(), connection.calculateHash() );
    synchronized ( POOLS ) {
      DataSource own = POOLS.get( key );
      if ( own instanceof PoolingManagedDataSource && ( (PoolingManagedDataSource) own ).isExpired() ) {
        own = null;
      }
      if ( own == null ) {
        own = PooledDatasourceHelper.setupPooledDataSource( connection, false );
        POOLS.put( key, own );
      }
      return own;
    }
  }

  /** Forgets the transformation pools of connections called {@code name} (a new one is made on next use). */
  public static void clear( String name ) {
    String prefix = key( name, "" );
    synchronized ( POOLS ) {
      for ( Iterator<Map.Entry<String, DataSource>> i = POOLS.entrySet().iterator(); i.hasNext(); ) {
        Map.Entry<String, DataSource> e = i.next();
        if ( e.getKey().startsWith( prefix ) ) {
          if ( e.getValue() instanceof PoolingManagedDataSource ) {
            ( (PoolingManagedDataSource) e.getValue() ).expire();
          }
          i.remove();
        }
      }
    }
  }

  /**
   * The saved connection's pool, when the caller may read a saved connection of this name (the service checks) and it
   * has the same settings; otherwise null.
   */
  private static DataSource savedPool( IDBDatasourceService service, IDatabaseConnection connection ) {
    if ( connection.getName() == null ) {
      return null;
    }
    try {
      DataSource ds = service.getDataSource( connection.getName() );
      if ( ds instanceof PoolingManagedDataSource ) {
        PoolingManagedDataSource pool = (PoolingManagedDataSource) ds;
        if ( !pool.isExpired() && pool.hasSameConfig( connection.calculateHash() ) ) {
          return pool;
        }
      }
    } catch ( DBDatasourceServiceException | RuntimeException e ) {
      log.debug( "No saved connection to share for " + connection.getName(), e );
    }
    return null;
  }

  private static String key( String name, String hash ) {
    return String.valueOf( name ) + '\u0000' + hash;
  }
}
