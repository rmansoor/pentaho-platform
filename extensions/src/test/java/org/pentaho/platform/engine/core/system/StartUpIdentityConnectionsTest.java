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

package org.pentaho.platform.engine.core.system;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;

/**
 * CWBA-789: the start-up identity (PentahoSystem's system session, which runs the system listeners) is refused
 * connector connections like any system session, although it runs under the administrator's name. In PentahoSystem's
 * package, to reach the start-up path itself.
 */
public class StartUpIdentityConnectionsTest {

  @Test
  public void theStartUpIdentityIsRefusedConnectorConnections() throws Exception {
    ConnectorException refused = PentahoSystem.asSystem( "admin", "Admin", null, () -> {
      assertEquals( "admin", PentahoSessionHolder.getSession().getName() );
      return assertThrows( ConnectorException.class,
        () -> new ServerConnectionResolver().resolve( "h2", "warehouse" ) );
    } );
    assertEquals( ConnectorException.Reason.AUTH, refused.reason() );
  }
}
