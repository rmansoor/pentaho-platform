/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.security.tokens.AccessTokenStore;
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
import java.util.Set;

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
  private final FederatedUserStoreTest.MutableClock clock = new FederatedUserStoreTest.MutableClock();
  private final Map<String, String> bindings = new java.util.HashMap<>();
  private boolean basic = true;
  private final AccessTokenAuthenticationProvider provider = new AccessTokenAuthenticationProvider( store, name -> {
    UserDetails u = users.get( name );
    if ( u == null ) {
      throw new UsernameNotFoundException( name );
    }
    return u;
  }, bindings::get, () -> new AccessTokenAuthenticationProvider.ApiRequest() {
    @Override
    public boolean basic() {
      return basic;
    }

    @Override
    public String address() {
      return "10.0.0.7";
    }
  }, clock );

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
  public void aScopedTokenCarriesItsScopeAndAnOrdinaryOneNone() throws Exception {
    String scoped = store.create( "alice", "Airflow", Duration.ofDays( 1 ), null, List.of( "scheduler:run-now" ) ).secret;
    Map<?, ?> details = (Map<?, ?>) provider.authenticate( basic( "alice", scoped ) ).getDetails();
    assertEquals( List.of( "scheduler:run-now" ), details.get( AccessTokenAuthenticationProvider.DETAIL_SCOPES ) );
    assertEquals( "scheduler:run-now", details.get( com.crosswalkdata.platform.security.ScopedSignIn.DETAIL_SCOPE ) );
    assertTrue( details.containsKey( AccessTokenAuthenticationProvider.DETAIL_TOKEN ) );

    String full = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    Authentication ordinary = provider.authenticate( basic( "alice", full ) );
    assertEquals( Set.of( AccessTokenAuthenticationProvider.DETAIL_TOKEN ), ( (Map<?, ?>) ordinary.getDetails() ).keySet() );
    assertNull( com.crosswalkdata.platform.security.ScopedSignIn.scopeOf( ordinary ) );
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

  @Test
  public void aTokenTypedIntoTheBrowserFormIsNotAccepted() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    basic = false;
    assertNull( provider.authenticate( basic( "alice", secret ) ) );
  }

  @Test
  public void repeatedFailuresAreBlockedForAWhile() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    for ( int i = 0; i < AccessTokenAuthenticationProvider.MAX_FAILURES; i++ ) {
      assertRefused( basic( "alice", "hlx_wrong" + i ), BadCredentialsException.class );
    }
    // even the right token is refused while blocked
    assertRefused( basic( "alice", secret ), org.springframework.security.authentication.LockedException.class );
    clock.advance( AccessTokenAuthenticationProvider.WINDOW.plusSeconds( 1 ) );
    assertTrue( provider.authenticate( basic( "alice", secret ) ).isAuthenticated() );
  }

  /** How many user and address pairs the provider is keeping failures for. */
  private int trackedFailures() throws Exception {
    java.lang.reflect.Field field = AccessTokenAuthenticationProvider.class.getDeclaredField( "failures" );
    field.setAccessible( true );
    Object failures = field.get( provider );
    java.lang.reflect.Method size = failures.getClass().getMethod( "size" );
    size.setAccessible( true );
    return (Integer) size.invoke( failures );
  }

  @Test
  public void failuresThatHavePassedAreForgotten() throws Exception {
    for ( int i = 0; i < 50; i++ ) {
      assertRefused( basic( "nobody" + i, "hlx_wrong" ), BadCredentialsException.class );
    }
    clock.advance( AccessTokenAuthenticationProvider.WINDOW.plusSeconds( 1 ) );
    assertRefused( basic( "someone", "hlx_wrong" ), BadCredentialsException.class );
    assertEquals( 1, trackedFailures() );
  }

  @Test
  public void manyDifferentNamesKeepTheFailuresBounded() throws Exception {
    for ( int i = 0; i < 20_000; i++ ) {
      assertRefused( basic( "made-up-" + i + "-" + "x".repeat( 200 ), "hlx_wrong" ), BadCredentialsException.class );
    }
    assertTrue( "kept " + trackedFailures(), trackedFailures() <= 10_000 );
  }

  @Test
  public void aBlockStaysWhileOtherNamesFail() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ) ).secret;
    for ( int i = 0; i < AccessTokenAuthenticationProvider.MAX_FAILURES; i++ ) {
      assertRefused( basic( "alice", "hlx_wrong" + i ), BadCredentialsException.class );
    }
    for ( int i = 0; i < 1_000; i++ ) {
      assertRefused( basic( "other" + i, "hlx_wrong" ), BadCredentialsException.class );
    }
    assertRefused( basic( "alice", secret ), org.springframework.security.authentication.LockedException.class );
    // a success forgets that name's earlier failures
    clock.advance( AccessTokenAuthenticationProvider.WINDOW.plusSeconds( 1 ) );
    for ( int i = 0; i < AccessTokenAuthenticationProvider.MAX_FAILURES - 1; i++ ) {
      assertRefused( basic( "alice", "hlx_wrong" + i ), BadCredentialsException.class );
    }
    assertTrue( provider.authenticate( basic( "alice", secret ) ).isAuthenticated() );
    assertRefused( basic( "alice", "hlx_wrong" ), BadCredentialsException.class );
    assertTrue( provider.authenticate( basic( "alice", secret ) ).isAuthenticated() );
  }

  @Test
  public void aTokenStopsWhenTheNameIsBoundToAnotherIdentityProviderAccount() throws Exception {
    String secret = store.create( "alice", "Spoon", Duration.ofDays( 1 ), "keycloak|sub-1" ).secret;
    bindings.put( "alice", "keycloak|sub-1" );
    assertTrue( provider.authenticate( basic( "alice", secret ) ).isAuthenticated() );
    bindings.put( "alice", "keycloak|sub-2" );
    assertRefused( basic( "alice", secret ), BadCredentialsException.class );
    bindings.remove( "alice" );
    assertRefused( basic( "alice", secret ), BadCredentialsException.class );
  }

  @Test
  public void failuresNeverCarryTheToken() throws Exception {
    try {
      provider.authenticate( basic( "alice", "hlx_secretvalue" ) );
      fail( "expected a refusal" );
    } catch ( BadCredentialsException e ) {
      assertTrue( !e.getMessage().contains( "hlx_" ) );
    }
  }
}
