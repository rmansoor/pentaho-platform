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

import org.pentaho.platform.security.tokens.AccessTokenStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;

import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AccessTokensResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final AccessTokenStore store = new AccessTokenStore( new InMemoryTokens(),
    new FederatedUserStoreTest.MutableClock(), new SecureRandom() );
  private Authentication signedIn = UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() );
  private boolean admin;

  private AccessTokensResource resource( Properties extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.tokens.max-per-user", "2" );
    p.setProperty( "sso.tokens.max-days", "30" );
    p.putAll( extra );
    return new AccessTokensResource( store, new SsoSettings( p, n -> null ), () -> signedIn, () -> admin );
  }

  private AccessTokensResource resource() {
    return resource( new Properties() );
  }

  private static JsonNode body( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  @Test
  public void makeListAndRevokeYourOwnTokens() throws Exception {
    Response made = resource().create( "{\"name\":\"Spoon on my laptop\",\"days\":7}" );
    assertEquals( 201, made.getStatus() );
    JsonNode token = body( made );
    assertTrue( token.get( "token" ).asText().startsWith( "hlx_" ) );
    String id = token.get( "id" ).asText();

    JsonNode mine = body( resource().mine() );
    assertEquals( 30, mine.get( "maxDays" ).asInt() );
    assertEquals( 1, mine.get( "tokens" ).size() );
    assertEquals( "Spoon on my laptop", mine.get( "tokens" ).get( 0 ).get( "name" ).asText() );
    assertFalse( "the value is never listed", mine.toString().contains( "hlx_" ) );

    assertEquals( 204, resource().revoke( id ).getStatus() );
    assertEquals( 0, body( resource().mine() ).get( "tokens" ).size() );
  }

  @Test
  public void aTokenCanBeMadeForRunningSchedulesOnly() throws Exception {
    assertEquals( "[\"scheduler:run-now\"]", body( resource().mine() ).get( "scopes" ).toString() );
    Response made = resource().create( "{\"name\":\"Airflow\",\"days\":7,\"scopes\":[\"scheduler:run-now\"]}" );
    assertEquals( 201, made.getStatus() );
    assertEquals( "[\"scheduler:run-now\"]", body( made ).get( "scopes" ).toString() );
    assertEquals( List.of( "scheduler:run-now" ), store.get( body( made ).get( "id" ).asText() ).getScopes() );
    JsonNode listed = body( resource().mine() ).get( "tokens" ).get( 0 );
    assertEquals( "[\"scheduler:run-now\"]", listed.get( "scopes" ).toString() );

    Response full = resource().create( "{\"name\":\"Spoon\",\"days\":7,\"scopes\":[]}" );
    assertEquals( 201, full.getStatus() );
    assertEquals( "[]", body( full ).get( "scopes" ).toString() );
  }

  @Test
  public void onlyKnownScopesAreAccepted() throws Exception {
    assertEquals( 400, resource().create( "{\"name\":\"x\",\"days\":7,\"scopes\":[\"plugin-manager\"]}" ).getStatus() );
    assertEquals( 400, resource().create( "{\"name\":\"x\",\"days\":7,\"scopes\":[\"admin\"]}" ).getStatus() );
    assertEquals( 400, resource().create( "{\"name\":\"x\",\"days\":7,\"scopes\":\"scheduler:run-now\"}" ).getStatus() );
    assertEquals( 400, resource().create( "{\"name\":\"x\",\"days\":7,\"scopes\":[1]}" ).getStatus() );
    assertEquals( 0, store.tokensOf( "alice" ).size() );
  }

  @Test
  public void aTokenCannotMakeTokens() throws Exception {
    UsernamePasswordAuthenticationToken viaToken = UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() );
    viaToken.setDetails( Map.of( AccessTokenAuthenticationProvider.DETAIL_TOKEN, "t1" ) );
    signedIn = viaToken;
    assertEquals( 403, resource().create( "{\"name\":\"chained\",\"days\":7}" ).getStatus() );
  }

  @Test
  public void limitsAndBadRequests() throws Exception {
    assertEquals( 400, resource().create( "{\"name\":\"\",\"days\":7}" ).getStatus() );
    assertEquals( 400, resource().create( "{\"name\":\"x\",\"days\":31}" ).getStatus() );
    assertEquals( 400, resource().create( "not json" ).getStatus() );
    assertEquals( 201, resource().create( "{\"name\":\"a\"}" ).getStatus() );
    assertEquals( 201, resource().create( "{\"name\":\"b\",\"days\":1}" ).getStatus() );
    assertEquals( 409, resource().create( "{\"name\":\"c\",\"days\":1}" ).getStatus() );
  }

  @Test
  public void someoneElsesTokenLooksMissingUnlessYouAreAnAdministrator() throws Exception {
    String carols = store.create( "carol", "Pan", java.time.Duration.ofDays( 1 ) ).token.getId();
    assertEquals( 404, resource().revoke( carols ).getStatus() );
    assertEquals( 403, resource().all( null ).getStatus() );
    admin = true;
    assertEquals( "carol", body( resource().all( "carol" ) ).get( "tokens" ).get( 0 ).get( "user" ).asText() );
    assertEquals( 204, resource().revoke( carols ).getStatus() );
  }

  @Test
  public void anonymousAndDisabled() throws Exception {
    signedIn = new AnonymousAuthenticationToken( "k", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) );
    assertEquals( 401, resource().mine().getStatus() );
    signedIn = UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() );
    Properties off = new Properties();
    off.setProperty( "sso.tokens.enabled", "false" );
    assertEquals( 404, resource( off ).mine().getStatus() );
    assertEquals( 404, resource( off ).create( "{\"name\":\"x\"}" ).getStatus() );
  }

  @Test
  public void anSsoUsersTokenIsBoundToTheirIdentityProviderAccount() throws Exception {
    FederatedUserStore users = new FederatedUserStore( new InMemoryPersistence(), null, true, java.time.Clock.systemUTC() );
    users.record( "alice", List.of( "Authenticated" ), "keycloak", "sub-1", null );
    AccessTokensResource resource = resource();
    resource.setFederatedUsers( users );
    String id = body( resource.create( "{\"name\":\"Spoon\",\"days\":1}" ) ).get( "id" ).asText();
    assertEquals( "keycloak|sub-1", store.get( id ).getBinding() );
  }
}
