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

package org.pentaho.platform.web.http.security;

import org.junit.Test;
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenPersistence;
import org.pentaho.platform.security.tokens.AccessTokenStore;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

public class PluginManagerTokenAuthenticationProviderTest {

  static final class Memory implements AccessTokenPersistence {
    final List<AccessToken> saved = new ArrayList<>();

    @Override
    public List<AccessToken> loadAll() {
      return new ArrayList<>( saved );
    }

    @Override
    public void save( AccessToken token ) {
      saved.removeIf( t -> t.getId().equals( token.getId() ) );
      saved.add( token );
    }

    @Override
    public void delete( String id ) {
      saved.removeIf( t -> t.getId().equals( id ) );
    }
  }

  private final AccessTokenStore store = new AccessTokenStore( new Memory(), "hpm_" );
  private PluginManagerTokenAuthenticationProvider.ApiRequest request =
    new PluginManagerTokenAuthenticationProvider.ApiRequest( true, "/api/plugin-manager/v1/installed", "10.0.0.5" );
  private final PluginManagerTokenAuthenticationProvider provider =
    new PluginManagerTokenAuthenticationProvider( () -> store, "Authenticated", () -> request, Clock.systemUTC() );

  static UsernamePasswordAuthenticationToken basic( String user, String password ) {
    return UsernamePasswordAuthenticationToken.unauthenticated( user, password );
  }

  @Test
  public void aGoodTokenSignsInAScriptAccountScopedToThePluginManager() throws Exception {
    String secret = store.create( "deploy-bot", "CI", Duration.ofDays( 1 ) ).secret;
    Authentication a = provider.authenticate( basic( "deploy-bot", secret ) );
    assertEquals( "script:deploy-bot", a.getName() );
    assertEquals( List.of( "Authenticated" ), a.getAuthorities().stream().map( Object::toString ).toList() );
    assertEquals( ScopedSignIn.PLUGIN_MANAGER, ScopedSignIn.scopeOf( a ) );
    assertEquals( "CI", ( (Map<?, ?>) a.getDetails() ).get( ScopedSignIn.DETAIL_TOKEN_NAME ) );
  }

  @Test
  public void itAbstainsForOtherPasswordsOtherPathsAndTheSignInForm() throws Exception {
    String secret = store.create( "deploy-bot", "CI", Duration.ofDays( 1 ) ).secret;
    assertNull( provider.authenticate( basic( "deploy-bot", "password" ) ) );
    assertNull( provider.authenticate( basic( "admin", "hlx_abc" ) ) );
    for ( String path : new String[] { "/api/repos/files", "/api/plugin-manager", "/api/plugin-manager/v1/../../repos",
      "/plugin/helix-sso/api/tokens", "/api/plugin-manager/v1;x/installed" } ) {
      request = new PluginManagerTokenAuthenticationProvider.ApiRequest( true, path, "10.0.0.5" );
      assertNull( path, provider.authenticate( basic( "deploy-bot", secret ) ) );
    }
    request = new PluginManagerTokenAuthenticationProvider.ApiRequest( false, "/api/plugin-manager/v1/installed", "x" );
    assertNull( provider.authenticate( basic( "deploy-bot", secret ) ) );
  }

  @Test
  public void aWrongTokenOrAnotherAccountsTokenIsRefusedAndRepeatedFailuresLock() throws Exception {
    String secret = store.create( "deploy-bot", "CI", Duration.ofDays( 1 ) ).secret;
    assertThrows( BadCredentialsException.class, () -> provider.authenticate( basic( "other-bot", secret ) ) );
    assertThrows( BadCredentialsException.class, () -> provider.authenticate( basic( "script:deploy-bot", secret ) ) );
    for ( int i = 0; i < PluginManagerTokenAuthenticationProvider.MAX_FAILURES; i++ ) {
      assertThrows( BadCredentialsException.class, () -> provider.authenticate( basic( "deploy-bot", "hpm_wrong" ) ) );
    }
    assertThrows( LockedException.class, () -> provider.authenticate( basic( "deploy-bot", secret ) ) );
  }
}
