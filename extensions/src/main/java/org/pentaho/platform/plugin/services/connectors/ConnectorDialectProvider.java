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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.pentaho.database.IDatabaseDialect;
import org.pentaho.database.IDatabaseDialectProvider;
import org.pentaho.database.model.IDatabaseType;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;

/**
 * Adds one connection type per JDBC connector to the platform's dialect service (CWBA-619), found by the service's
 * {@code ServiceLoader} (META-INF/services/org.pentaho.database.IDatabaseDialectProvider). The console's type list, the
 * Data Source Wizard, the repository and the connection pools then know the connector's type with no change of their
 * own.
 */
public class ConnectorDialectProvider implements IDatabaseDialectProvider {

  private static volatile Map<String, ConnectorDialect> dialects;

  /** Drops the dialects made for the previous registry. */
  static void forget() {
    dialects = null;
  }

  static Map<String, ConnectorDialect> dialects() {
    Map<String, ConnectorDialect> d = dialects;
    if ( d == null ) {
      synchronized ( ConnectorDialectProvider.class ) {
        d = dialects;
        if ( d == null ) {
          Map<String, ConnectorDialect> made = new LinkedHashMap<>();
          ConnectorRegistry r = Connectors.registry().orElse( null );
          if ( r != null ) {
            for ( ConnectorRegistry.Connector c : r.connectors() ) {
              if ( c.descriptor().kind() == ConnectorDescriptor.Kind.JDBC ) {
                ConnectorDialect dialect = new ConnectorDialect( c );
                made.put( dialect.getDatabaseType().getShortName(), dialect );
              }
            }
            d = Collections.unmodifiableMap( made );
            dialects = d;
          } else {
            d = Map.of(); // not cached: the connectors may not be loaded yet
          }
        }
      }
    }
    return d;
  }

  @Override
  public Collection<IDatabaseDialect> getDialects( boolean usableOnly ) {
    List<IDatabaseDialect> out = new ArrayList<>();
    for ( ConnectorDialect d : dialects().values() ) {
      if ( !usableOnly || d.isUsable() ) {
        out.add( d );
      }
    }
    return out;
  }

  @Override
  public IDatabaseDialect getDialect( boolean usableOnly, IDatabaseType databaseType ) {
    if ( databaseType == null || databaseType.getShortName() == null ) {
      return null;
    }
    ConnectorDialect d = dialects().get( databaseType.getShortName() );
    return d == null || usableOnly && !d.isUsable() ? null : d;
  }
}
