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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class SignInSafetyTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Instant T0 = Instant.parse( "2026-12-22T10:00:00Z" );
  static Clock at( Instant t ) {
    return Clock.fixed( t, ZoneOffset.UTC );
  }

  @Before
  @After
  public void reset() {
    SignInSafety.reset();
  }

  @Test
  public void aTicketIsForOneUseByItsUserWithinTenMinutes() {
    String t = SignInSafety.issue( "admin", at( T0 ) );
    assertFalse( SignInSafety.redeem( t, "suzy", at( T0 ) ) );
    // another user's attempt used it up
    assertFalse( SignInSafety.redeem( t, "admin", at( T0 ) ) );

    String t2 = SignInSafety.issue( "admin", at( T0 ) );
    assertNotEquals( t, t2 );
    assertTrue( SignInSafety.redeem( t2, "admin", at( T0.plusSeconds( 599 ) ) ) );
    assertFalse( SignInSafety.redeem( t2, "admin", at( T0.plusSeconds( 1 ) ) ) );

    String t3 = SignInSafety.issue( "admin", at( T0 ) );
    assertFalse( SignInSafety.redeem( t3, "admin", at( T0.plus( SignInSafety.TICKET_LIFE ) ) ) );
    assertFalse( SignInSafety.redeem( null, "admin", at( T0 ) ) );
    assertFalse( SignInSafety.redeem( "made-up", "admin", at( T0 ) ) );
  }

  @Test
  public void fiveFailuresStopTheCheckForFifteenMinutes() {
    for ( int i = 0; i < SignInSafety.MAX_FAILURES - 1; i++ ) {
      SignInSafety.failed( "admin", at( T0 ) );
    }
    assertFalse( SignInSafety.lockedOut( "admin", at( T0 ) ) );
    SignInSafety.failed( "admin", at( T0 ) );
    assertTrue( SignInSafety.lockedOut( "admin", at( T0.plusSeconds( 60 ) ) ) );
    assertFalse( SignInSafety.lockedOut( "suzy", at( T0 ) ) );
    assertFalse( SignInSafety.lockedOut( "admin", at( T0.plus( SignInSafety.FAILURE_WINDOW ).plusSeconds( 1 ) ) ) );
  }

  @Test
  public void theRuleHoldsForSignInManifestsAndForHelixSsoWithoutOne() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    PluginManagerFolders f = new PluginManagerFolders( system );
    Files.createDirectories( system.resolve( "helix-sso" ) );
    assertTrue( "pre-installed, no manifest", SignInSafety.appliesTo( system, "helix-sso" ) );
    assertFalse( "not installed", SignInSafety.appliesTo( system, "other-sso" ) );

    Files.createDirectories( system.resolve( "other-sso" ) );
    Files.createDirectories( f.manifest( "other-sso" ).getParent() );
    Files.writeString( f.manifest( "other-sso" ), manifest( "other-sso", ",\"safety\":[\"sign-in\"]" ) );
    assertTrue( SignInSafety.appliesTo( system, "other-sso" ) );

    Files.createDirectories( system.resolve( "sales" ) );
    Files.createDirectories( f.manifest( "sales" ).getParent() );
    Files.writeString( f.manifest( "sales" ), manifest( "sales", "" ) );
    assertFalse( SignInSafety.appliesTo( system, "sales" ) );
  }

  static String manifest( String id, String extra ) {
    return "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"" + id + "\",\"version\":\"1.0.0\",\"vendor\":"
      + "\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0\"}" + extra + "}";
  }
}
