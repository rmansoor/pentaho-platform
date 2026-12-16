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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.User;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * API bearer tokens of a real Keycloak, checked with its published keys. Skipped unless the test identity
 * provider's issuer is given (README.md): {@code -Dsso.keycloak.issuer=http://localhost:8180/realms/helix}.
 */
public class BearerTokensKeycloakTest {

  private final String issuer = System.getProperty( "sso.keycloak.issuer" );
  private final FederatedUserStore store = new FederatedUserStore( new InMemoryPersistence(), null, true, Clock.systemUTC() );

  @Before
  public void onlyWithAKeycloak() {
    Assume.assumeTrue( issuer != null && !issuer.isBlank() );
  }

  private String token( Map<String, String> form ) throws Exception {
    StringBuilder body = new StringBuilder();
    form.forEach( ( k, v ) -> body.append( k ).append( '=' ).append( URLEncoder.encode( v, StandardCharsets.UTF_8 ) ).append( '&' ) );
    HttpResponse<String> answer = HttpClient.newHttpClient().send( HttpRequest.newBuilder( URI.create( issuer + "/protocol/openid-connect/token" ) )
      .header( "Content-Type", "application/x-www-form-urlencoded" ).POST( HttpRequest.BodyPublishers.ofString( body.toString() ) ).build(),
      HttpResponse.BodyHandlers.ofString() );
    assertEquals( "Keycloak's token endpoint", 200, answer.statusCode() );
    return new ObjectMapper().readTree( answer.body() ).path( "access_token" ).asText();
  }

  private BearerTokenAuthenticator authenticator( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", issuer );
    p.setProperty( "sso.registration.kc.client-id", "helix-server" );
    p.setProperty( "sso.registration.kc.bearer-audience", "helix-server" );
    p.setProperty( "sso.role-map.helix-analysts", "Business Analyst" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( "sso.registration.kc." + extra[ i ], extra[ i + 1 ] );
    }
    SsoSettings s = new SsoSettings( p, n -> null );
    return new BearerTokenAuthenticator( s, new TenantRoles( s, new RoleMapper( s ) ), store,
      name -> User.withUsername( name ).password( "x" ).authorities( "Service Role" ).build(), new BearerTokenAuthenticator.CachingDecoders() );
  }

  private static void assertRefused( BearerTokenAuthenticator a, String token, String why ) {
    try {
      a.authenticate( token );
      fail( "expected: " + why );
    } catch ( BadCredentialsException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( why ) );
    }
  }

  @Test
  public void aServiceAndAPersonAreToldApart() throws Exception {
    String secret = Files.readString( Path.of( "src/test/keycloak/.automation-secret" ) ).trim();
    String service = token( Map.of( "grant_type", "client_credentials", "client_id", "helix-automation", "client_secret", secret ) );
    String alice = token( Map.of( "grant_type", "password", "client_id", "helix-cli", "username", "alice", "password", "alice-e2e-pw" ) );

    BearerTokenAuthenticator a = authenticator( "service-account.helix-automation", "svc", "service-account.helix-cli", "svc-cli" );
    assertEquals( "svc", a.authenticate( service ).getName() );
    assertRefused( authenticator(), service, "is not one of" );
    // alice's own token, from a client that is a service account too: never the service
    assertRefused( a, alice, "has not signed in to Helix" );
    String sub = com.nimbusds.jwt.JWTParser.parse( alice ).getJWTClaimsSet().getSubject();
    store.record( "alice", List.of(), "kc", sub, null );
    assertEquals( "alice", a.authenticate( alice ).getName() );
    assertTrue( a.authenticate( alice ).getAuthorities().stream().anyMatch( g -> "Business Analyst".equals( g.getAuthority() ) ) );
    assertRefused( authenticator( "bearer-audience", "another-api" ), alice, "not meant for" );
  }
}
