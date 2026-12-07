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

import org.junit.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AccessTokenAuthenticationProviderTest {

  private final AccessTokenStore store = new AccessTokenStore( new InMemoryTokens(),
    new FederatedUserStoreTest.MutableClock(), new SecureRandom() );
  private final Map<String, UserDetails> users = new java.util.HashMap<>( Map.of(
    "alice", User.withUsername( "alice" ).password( "{sso-no-password}x" ).authorities( "Business Analyst", "Authenticated" ).build(),
    "dora", User.withUsername( "dora" ).password( "x" ).authorities( "Authenticated" ).disabled( true ).build() ) );
  private final AccessTokenAuthenticationProvider provider = new AccessTokenAuthenticationProvider( store, name -> {
    UserDetails u = users.get( name );
    if ( u == null ) {
      throw new UsernameNotFoundException( name );
    }
    return u;
  } );

  private static Authentication basic( String user, String password ) {
    return new UsernamePasswordAuthenticationToken( user, password );
  }

  private void assertRefused( Authentication request, Class<? extends Exception> expected ) {
    try {
      provider.authenticate( request );
      fail( "expected " + expected.getSimpleName() );
    } catch ( Exception e ) {
      assertEquals( expected, e.getClass() );
    }
  }

  @Test
  public void ordinaryPasswordsAreLeftToTheOtherProviders() {
    assertNull( provider.authenticate( basic( "alice", "alice-password" ) ) );
  }

  @Test
  public void aValidTokenSignsInWithTheUsersCurrentRoles() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    Authentication result = provider.authenticate( basic( "alice", secret ) );
    assertTrue( result.isAuthenticated() );
    assertEquals( "alice", result.getName() );
    assertEquals( List.of( "Authenticated", "Business Analyst" ),
      result.getAuthorities().stream().map( GrantedAuthority::getAuthority ).sorted().toList() );
    assertEquals( "", ( (UserDetails) result.getPrincipal() ).getPassword() );
    assertTrue( AccessTokenAuthenticationProvider.signedInWithToken( result ) );
  }

  @Test
  public void wrongUnknownAndBorrowedTokensAreRefused() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    assertRefused( basic( "carol", secret ), BadCredentialsException.class );
    assertRefused( basic( "alice", "hlx_" + "x".repeat( 43 ) ), BadCredentialsException.class );
  }

  @Test
  public void aRemovedOrDisabledUsersTokensStopWorking() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    users.remove( "alice" );
    assertRefused( basic( "alice", secret ), BadCredentialsException.class );
    String doras = store.create( "dora", "Pan", Duration.ofDays( 1 ) ).secret;
    assertRefused( basic( "dora", doras ), DisabledException.class );
  }

  @Test
  public void passwordSignInsAreNotTokenSignIns() {
    assertTrue( !AccessTokenAuthenticationProvider.signedInWithToken(
      UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() ) ) );
  }
}
