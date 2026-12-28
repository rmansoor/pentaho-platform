/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.connectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.Optional;
import org.junit.After;
import org.junit.Test;
import org.pentaho.helix.plugins.connector.runtime.ConnectorHost;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver.Access;

/** CWBA-624e: native connections outside the server honour the "Usable by workers" setting and never return it. */
public class NativeServerConnectionsTest {

  @After
  public void clear() {
    ConnectorHost.setNativeResolver( null );
  }

  private static void serve( Map<String, String> settings ) {
    ConnectorHost.setNativeResolver( ( name, access ) -> "lake".equals( name )
      ? Optional.of( new NativeConnectionResolver.Resolved( "memkit", settings, Map.of( "token", "t" ) ) )
      : Optional.empty() );
  }

  @Test
  public void noNativeConnectionsHereMeansNone() {
    assertTrue( NativeServerConnections.resolve( "lake", Access.READ ).isEmpty() );
  }

  @Test
  public void theSwitchIsHonouredAndNotPassedOn() {
    serve( Map.of( "store", "s", ServerConnectionResolver.USABLE_BY_WORKERS, "Y" ) );
    NativeConnectionResolver.Resolved r = NativeServerConnections.resolve( "lake", Access.READ ).orElseThrow();
    assertEquals( Map.of( "store", "s" ), r.settings() );
    assertFalse( r.toString().contains( "t}" ) );
    assertTrue( NativeServerConnections.resolve( "other", Access.READ ).isEmpty() );
    for ( String off : new String[] { "N", "n", "false", "FALSE" } ) {
      serve( Map.of( "store", "s", ServerConnectionResolver.USABLE_BY_WORKERS, off ) );
      assertThrows( ServerConnectionResolver.ServerOnlyException.class,
        () -> NativeServerConnections.resolve( "lake", Access.WRITE ) );
    }
    serve( Map.of( "store", "s" ) );
    assertEquals( "memkit", NativeServerConnections.resolve( "lake", Access.WRITE ).orElseThrow().connectorId() );
  }
}
