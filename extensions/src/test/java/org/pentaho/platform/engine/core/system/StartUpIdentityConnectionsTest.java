/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
    // CWBA-1285: the platform marks its sessions through the registered ISystemSessions
    org.pentaho.platform.api.engine.IPentahoObjectRegistration marks = PentahoSystem.registerObject(
      new com.crosswalkdata.platform.security.SystemSessions.Provider(), org.pentaho.platform.api.engine.ISystemSessions.class );
    try {
      check();
    } finally {
      marks.remove();
    }
  }

  private void check() throws Exception {
    ConnectorException refused = PentahoSystem.asSystem( "admin", "Admin", null, () -> {
      assertEquals( "admin", PentahoSessionHolder.getSession().getName() );
      return assertThrows( ConnectorException.class,
        () -> new ServerConnectionResolver().resolve( "h2", "warehouse" ) );
    } );
    assertEquals( ConnectorException.Reason.AUTH, refused.reason() );
  }
}
