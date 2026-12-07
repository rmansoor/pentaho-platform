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
package org.pentaho.platform.security.sso;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.NoOpPasswordEncoder;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FederatedUserStoreTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private String file() {
    return folder.getRoot().toPath().resolve( "data/users.properties" ).toString();
  }

  @Test
  public void rolesAreReplacedAtEachSignInAndSurviveRestart() {
    FederatedUserStore store = new FederatedUserStore( file() );
    store.record( "alice", List.of( "Business Analyst", "Authenticated" ), "kc", "sub-" + "alice", "a@example.test" );
    store.record( "alice", List.of( "Report Author", "Authenticated" ), "kc", "sub-" + "alice", "a@example.test" );
    store.record( "carol", List.of( "Administrator", "Authenticated" ), "kc", "sub-" + "carol", null );

    FederatedUserStore reloaded = new FederatedUserStore( file() );
    assertEquals( List.of( "Report Author", "Authenticated" ), reloaded.rolesFor( "alice" ) );
    assertEquals( List.of( "alice", "carol" ), reloaded.allUsers() );
    assertEquals( List.of( "alice" ), reloaded.usersInRole( "Report Author" ) );
    assertFalse( reloaded.knows( "bob" ) );
    assertEquals( List.of(), reloaded.rolesFor( "bob" ) );
  }

  @Test
  public void federatedUsersCannotSignInWithAPassword() {
    FederatedUserStore store = new FederatedUserStore( file() );
    store.record( "alice", List.of( "Authenticated" ), "kc", "sub-" + "alice", null );
    FederatedUserDetailsService users = new FederatedUserDetailsService( store );
    UserDetails alice = users.loadUserByUsername( "alice" );
    assertTrue( alice.getPassword().startsWith( "{sso-no-password}" ) );

    // Worst case: a provider that compares passwords as plain text (the JDBC provider does).
    DaoAuthenticationProvider form = new DaoAuthenticationProvider( users );
    form.setPasswordEncoder( NoOpPasswordEncoder.getInstance() );
    for ( String password : List.of( "", "alice-idp-password", "{sso-no-password}" ) ) {
      try {
        form.authenticate( new UsernamePasswordAuthenticationToken( "alice", password ) );
        fail( "password sign-in must fail for a federated user" );
      } catch ( BadCredentialsException expected ) {
        // refused
      }
    }
    // The value is random per start-up, never stored: another start-up has another one.
    assertNotEquals( alice.getPassword(),
      new FederatedUserDetailsService( store ).loadUserByUsername( "alice" ).getPassword() );
    assertTrue( alice.getPassword().length() > 64 );
  }

  @Test( expected = UsernameNotFoundException.class )
  public void unknownUsersAreNotFound() {
    new FederatedUserDetailsService( new FederatedUserStore( file() ) ).loadUserByUsername( "bob" );
  }
}
