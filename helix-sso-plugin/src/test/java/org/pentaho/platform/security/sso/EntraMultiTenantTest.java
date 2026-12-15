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
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Microsoft Entra ID with tenant=organizations: discovery and the per-tenant ID token issuer. */
public class EntraMultiTenantTest {

  private static final String TENANT = "72f988bf-86f1-41af-91ab-2d7cd011db47";
  private static final String OTHER = "0000aaaa-0000-0000-0000-000000000000";
  private static final String TEMPLATE = "https://login.microsoftonline.com/{tenantid}/v2.0";

  private static SsoSettings settings( String allowed ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "ms,kc" );
    p.setProperty( "sso.registration.ms.provider", "entra" );
    p.setProperty( "sso.registration.ms.tenant", "organizations" );
    p.setProperty( "sso.registration.ms.allowed-tenants", allowed );
    p.setProperty( "sso.registration.ms.client-id", "helix-client" );
    p.setProperty( "sso.registration.ms.client-secret", "s" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/realms/x" );
    p.setProperty( "sso.registration.kc.client-id", "helix-client" );
    return new SsoSettings( p, n -> null, v -> v );
  }

  private static Map<String, Object> discovery( String issuer ) {
    Map<String, Object> d = new HashMap<>();
    d.put( "issuer", issuer );
    d.put( "authorization_endpoint", "https://login.microsoftonline.com/organizations/oauth2/v2.0/authorize" );
    d.put( "token_endpoint", "https://login.microsoftonline.com/organizations/oauth2/v2.0/token" );
    d.put( "jwks_uri", "https://login.microsoftonline.com/organizations/discovery/v2.0/keys" );
    d.put( "end_session_endpoint", "https://login.microsoftonline.com/organizations/oauth2/v2.0/logout" );
    d.put( "response_types_supported", List.of( "code" ) );
    d.put( "subject_types_supported", List.of( "pairwise" ) );
    d.put( "id_token_signing_alg_values_supported", List.of( "RS256" ) );
    d.put( "token_endpoint_auth_methods_supported", List.of( "client_secret_post", "client_secret_basic" ) );
    return d;
  }

  @Test
  public void discoveryAcceptsTheTenantTemplate() {
    List<URI> asked = new ArrayList<>();
    LazyClientRegistrationRepository repo = new LazyClientRegistrationRepository( settings( TENANT ), uri -> {
      asked.add( uri );
      return discovery( TEMPLATE );
    } );
    ClientRegistration r = repo.findByRegistrationId( "ms" );
    assertNotNull( r );
    assertEquals( List.of( URI.create( "https://login.microsoftonline.com/organizations/v2.0/.well-known/openid-configuration" ) ), asked );
    assertEquals( "helix-client", r.getClientId() );
    assertEquals( "https://login.microsoftonline.com/organizations/oauth2/v2.0/authorize", r.getProviderDetails().getAuthorizationUri() );
    assertEquals( "sub", r.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName() );
    assertTrue( r.getProviderDetails().getConfigurationMetadata().containsKey( "end_session_endpoint" ) );
  }

  @Test
  public void discoveryNamingAnotherIssuerIsRefused() {
    LazyClientRegistrationRepository repo = new LazyClientRegistrationRepository( settings( TENANT ),
      uri -> discovery( "https://evil.example/{tenantid}/v2.0" ) );
    assertNull( repo.findByRegistrationId( "ms" ) );
  }

  private static ClientRegistration client() {
    return new LazyClientRegistrationRepository( settings( TENANT ), uri -> discovery( TEMPLATE ) ).findByRegistrationId( "ms" );
  }

  private static Jwt idToken( String issuer, String tid ) {
    Jwt.Builder b = Jwt.withTokenValue( "t" ).header( "alg", "RS256" )
      .issuer( issuer ).subject( "s-1" ).audience( List.of( "helix-client" ) )
      .issuedAt( Instant.now().minusSeconds( 5 ) ).expiresAt( Instant.now().plusSeconds( 300 ) );
    if ( tid != null ) {
      b.claim( "tid", tid );
    }
    return b.build();
  }

  private static String tenantIssuer( String tid ) {
    return "https://login.microsoftonline.com/" + tid + "/v2.0";
  }

  @Test
  public void anIdTokenMustCarryItsOwnTenantsIssuerAndAnAllowedTenant() {
    OAuth2TokenValidator<Jwt> v = new EntraIdTokenValidators( settings( TENANT ) ).apply( client() );
    assertFalse( v.validate( idToken( tenantIssuer( TENANT ), TENANT ) ).hasErrors() );
    // another tenant, even with its own correct issuer
    assertTrue( v.validate( idToken( tenantIssuer( OTHER ), OTHER ) ).hasErrors() );
    // an allowed tid with another tenant's issuer
    assertTrue( v.validate( idToken( tenantIssuer( OTHER ), TENANT ) ).hasErrors() );
    // the template itself, or no tid
    assertTrue( v.validate( idToken( TEMPLATE, TENANT ) ).hasErrors() );
    assertTrue( v.validate( idToken( tenantIssuer( TENANT ), null ) ).hasErrors() );
    // Spring's own checks still run: the audience must be this client
    Jwt otherAudience = Jwt.withTokenValue( "t" ).header( "alg", "RS256" ).issuer( tenantIssuer( TENANT ) ).subject( "s" )
      .audience( List.of( "someone-else" ) ).claim( "tid", TENANT )
      .issuedAt( Instant.now() ).expiresAt( Instant.now().plusSeconds( 60 ) ).build();
    assertTrue( v.validate( otherAudience ).hasErrors() );
  }

  @Test
  public void anyOrganizationWhenSaidExplicitly() {
    OAuth2TokenValidator<Jwt> v = new EntraIdTokenValidators( settings( "*" ) ).apply( client() );
    assertFalse( v.validate( idToken( tenantIssuer( OTHER ), OTHER ) ).hasErrors() );
    assertTrue( v.validate( idToken( tenantIssuer( TENANT ), OTHER ) ).hasErrors() );
    // a tid that is not a GUID, even with an issuer to match
    String dashes = "-".repeat( 36 );
    assertTrue( v.validate( idToken( tenantIssuer( dashes ), dashes ) ).hasErrors() );
  }

  @Test
  public void otherProvidersKeepSpringsIssuerCheck() {
    ClientRegistration kc = ClientRegistration.withRegistrationId( "kc" ).clientId( "helix-client" )
      .authorizationGrantType( org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE )
      .redirectUri( "{baseUrl}/x" ).authorizationUri( "https://idp.example/a" ).tokenUri( "https://idp.example/t" )
      .jwkSetUri( "https://idp.example/k" ).issuerUri( "https://idp.example/realms/x" ).build();
    OAuth2TokenValidator<Jwt> v = new EntraIdTokenValidators( settings( TENANT ) ).apply( kc );
    assertFalse( v.validate( idToken( "https://idp.example/realms/x", null ) ).hasErrors() );
    assertTrue( v.validate( idToken( "https://idp.example/realms/other", null ) ).hasErrors() );
  }
}
