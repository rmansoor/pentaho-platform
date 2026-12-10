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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * CWBA-341: when the bundled HSQLDB's port ({@code web.xml hsqldb-port}) changed since the repository's
 * connections to it were made, moves them to the new port at start-up (SampleData, Healthcare, SaaS, and any
 * other connection to a database the bundled server serves). A fresh install's sample connections get the port
 * as they are imported ({@code SolutionImportHandler}); this covers a port changed afterwards.
 */
public class BundledHsqldbConnectionsSystemListener implements IPentahoSystemListener {

  private static final Log logger = LogFactory.getLog( BundledHsqldbConnectionsSystemListener.class );

  @Override
  public boolean startup( IPentahoSession session ) {
    if ( BundledHsqldb.port() < 0 ) {
      return true;
    }
    IDatasourceMgmtService service = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( service == null ) {
      return true;
    }
    try {
      SecurityHelper.getInstance().runAsSystem( () -> follow( service ) );
    } catch ( Exception e ) {
      // never stops the server: the connections can still be edited by hand
      logger.warn( "Could not move the repository's connections to the bundled HSQLDB port " + BundledHsqldb.port()
        + ": " + e.getMessage(), e );
    }
    return true;
  }

  /** Moves every connection to the bundled server that uses another port; returns their names. */
  static List<String> follow( IDatasourceMgmtService service ) throws Exception {
    List<String> moved = new ArrayList<>();
    for ( IDatabaseConnection c : service.getDatasources() ) {
      String port = BundledHsqldb.portFor( c.getDatabaseType() == null ? null : c.getDatabaseType().getShortName(),
        c.getHostname(), c.getDatabasePort(), c.getDatabaseName() );
      if ( port != null ) {
        String was = c.getDatabasePort();
        c.setDatabasePort( port );
        service.updateDatasourceByName( c.getName(), c );
        moved.add( c.getName() );
        logger.info( "Connection '" + c.getName() + "' moved from HSQLDB port " + was + " to " + port
          + " (web.xml hsqldb-port)" );
      }
    }
    return moved;
  }

  @Override
  public void shutdown() {
    // nothing to release
  }
}
