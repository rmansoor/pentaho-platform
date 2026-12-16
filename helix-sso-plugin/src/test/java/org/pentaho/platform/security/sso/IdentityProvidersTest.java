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

import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Provider presets, per-provider claims and sign-in restrictions in sso.properties. */
public class IdentityProvidersTest {

  private static final String TENANT = "72f988bf-86f1-41af-91ab-2d7cd011db47";

  private static Properties one( String... keyValues ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "idp" );
    p.setProperty( "sso.registration.idp.client-id", "helix" );
    for ( int i = 0; i < keyValues.length; i += 2 ) {
      p.setProperty( keyValues[ i ].startsWith( "sso." ) ? keyValues[ i ] : "sso.registration.idp." + keyValues[ i ],
        keyValues[ i + 1 ] );
    }
    return p;
  }

  private static SsoSettings.Registration registration( String... keyValues ) {
    return new SsoSettings( one( keyValues ), n -> null ).registration( "idp" );
  }

  private static void assertRefused( String messagePart, String... keyValues ) {
    try {
      registration( keyValues );
      fail( "expected a configuration error mentioning " + messagePart );
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( messagePart ) );
    }
  }

  @Test
  public void entraSingleTenant() {
    for ( String name : List.of( "entra", "azure", "Azure-AD" ) ) {
      SsoSettings.Registration r = registration( "provider", name, "tenant", TENANT );
      assertEquals( IdentityProviders.Kind.ENTRA, r.kind );
      assertEquals( "https://login.microsoftonline.com/" + TENANT + "/v2.0", r.issuerUri );
      assertEquals( "preferred_username", r.userNameClaim );
      assertEquals( "groups", r.groupsClaim );
      assertFalse( r.entraMultiTenant() );
    }
    assertEquals( "https://login.microsoftonline.us/contoso.onmicrosoft.com/v2.0",
      registration( "provider", "entra", "tenant", "contoso.onmicrosoft.com", "authority-host", "login.microsoftonline.us" ).issuerUri );
    assertRefused( "sso.registration.idp.tenant is required", "provider", "entra" );
    assertRefused( "tenant may only use", "provider", "entra", "tenant", "a/b" );
    assertRefused( "authority-host must be a host name", "provider", "entra", "tenant", TENANT, "authority-host", "https://evil/x" );
  }

  @Test
  public void entraMultiTenantNeedsTheAllowedTenants() {
    assertRefused( "allowed-tenants is required", "provider", "entra", "tenant", "organizations" );
    assertRefused( "allowed-tenants is required", "issuer-uri", "https://login.microsoftonline.com/common/v2.0" );
    SsoSettings.Registration r = registration( "provider", "entra", "tenant", "organizations",
      "allowed-tenants", TENANT.toUpperCase() + ", " + "0000aaaa-0000-0000-0000-000000000000" );
    assertTrue( r.entraMultiTenant() );
    assertEquals( Set.of( TENANT, "0000aaaa-0000-0000-0000-000000000000" ), r.allowedTenants );
    assertTrue( registration( "provider", "entra", "tenant", "common", "allowed-tenants", "*" ).entraMultiTenant() );
    assertEquals( "api://helix", registration( "provider", "entra", "tenant", "organizations",
      "allowed-tenants", "*", "bearer-audience", "api://helix" ).bearerAudience );
  }

  @Test
  public void googleAuth0OktaCognitoKeycloak() {
    SsoSettings.Registration google = registration( "provider", "google", "allowed-domains", "example.com" );
    assertEquals( "https://accounts.google.com", google.issuerUri );
    assertEquals( "email", google.userNameClaim );

    SsoSettings.Registration auth0 = registration( "provider", "auth0", "domain", "example.eu.auth0.com" );
    assertEquals( "https://example.eu.auth0.com/", auth0.issuerUri );
    assertEquals( "email", auth0.userNameClaim );

    assertEquals( "https://example.okta.com", registration( "provider", "okta", "domain", "example.okta.com" ).issuerUri );
    assertEquals( "https://example.okta.com/oauth2/default",
      registration( "provider", "okta", "domain", "example.okta.com", "authorization-server", "default" ).issuerUri );
    assertRefused( "domain must be a host name", "provider", "okta", "domain", "https://example.okta.com/" );

    SsoSettings.Registration cognito = registration( "provider", "cognito", "user-pool-id", "eu-west-1_AbCdEf123" );
    assertEquals( "https://cognito-idp.eu-west-1.amazonaws.com/eu-west-1_AbCdEf123", cognito.issuerUri );
    assertEquals( "cognito:username", cognito.userNameClaim );
    assertEquals( "cognito:groups", cognito.groupsClaim );
    assertRefused( "user-pool-id must look like", "provider", "cognito", "user-pool-id", "AbCdEf123" );

    assertEquals( "https://sso.example.com/auth/realms/helix",
      registration( "provider", "keycloak", "base-url", "https://sso.example.com/auth/", "realm", "helix" ).issuerUri );
    assertRefused( "realm is required", "provider", "keycloak", "base-url", "https://sso.example.com" );
  }

  @Test
  public void explicitSettingsWinOverThePreset() {
    SsoSettings.Registration r = registration( "provider", "google", "issuer-uri", "https://accounts.example.test",
      "user-name-claim", "sub", "groups-claim", "https://helix.example/groups" );
    assertEquals( "https://accounts.example.test", r.issuerUri );
    assertEquals( "sub", r.userNameClaim );
    assertEquals( "https://helix.example/groups", r.groupsClaim );
  }

  @Test
  public void theGlobalClaimsApplyWhereThePresetHasNone() {
    Properties p = one( "issuer-uri", "https://idp.example/x", "sso.user-name-claim", "upn", "sso.groups-claim", "roles" );
    p.setProperty( "sso.registrations", "idp,g" );
    p.setProperty( "sso.registration.g.provider", "google" );
    p.setProperty( "sso.registration.g.client-id", "helix" );
    p.setProperty( "sso.registration.g.allowed-domains", "example.com" );
    SsoSettings s = new SsoSettings( p, n -> null );
    assertEquals( "upn", s.registration( "idp" ).userNameClaim );
    assertEquals( "roles", s.registration( "idp" ).groupsClaim );
    assertEquals( IdentityProviders.Kind.OIDC, s.registration( "idp" ).kind );
    // Google sends no preferred_username (nor upn): its preset's email wins over the global default
    assertEquals( "email", s.registration( "g" ).userNameClaim );
    assertEquals( "roles", s.registration( "g" ).groupsClaim );
  }

  @Test
  public void googleNeedsTheAllowedDomains() {
    // one issuer for every Google account: without a list, anyone with a Google account would sign in
    assertRefused( "allowed-domains is required for Google sign-in", "provider", "google" );
    assertRefused( "allowed-domains is required for Google sign-in", "issuer-uri", "https://accounts.google.com/" );
    assertEquals( Set.of( "*" ), registration( "provider", "google", "allowed-domains", "*" ).allowedDomains );
    // other providers' issuers belong to one organization: the list stays optional
    assertTrue( registration( "provider", "okta", "domain", "example.okta.com" ).allowedDomains.isEmpty() );
    assertTrue( IdentityProviders.isGoogle( "https://accounts.google.com" ) );
    assertFalse( IdentityProviders.isGoogle( "https://accounts.google.com.evil.example" ) );
  }

  @Test
  public void mistakesAreNamed() {
    assertRefused( "provider must be one of", "provider", "github" );
    assertRefused( "sso.registration.idp.issuer-uri is required" );
    assertRefused( "allowed-domains: 'not a domain' is not a domain name", "provider", "google", "allowed-domains", "not a domain" );
    assertEquals( Set.of( "example.com", "example.org" ),
      registration( "provider", "google", "allowed-domains", "Example.com, @example.org" ).allowedDomains );
  }

  @Test
  public void entraIssuerHelpers() {
    assertEquals( "organizations", IdentityProviders.entraTenant( "https://login.microsoftonline.com/organizations/v2.0" ) );
    assertNull( IdentityProviders.entraTenant( "https://login.microsoftonline.com.evil.test/organizations/v2.0" ) );
    assertNull( IdentityProviders.entraTenant( "https://accounts.google.com" ) );
    assertEquals( "https://login.microsoftonline.com/" + TENANT + "/v2.0",
      IdentityProviders.entraIssuerFor( "https://login.microsoftonline.com/organizations/v2.0", TENANT ) );
  }

  @Test
  public void claimsAreReadLiterallyThenAsAPath() {
    Map<String, Object> claims = Map.of(
      "cognito:groups", List.of( "admins" ),
      "https://helix.example/groups", List.of( "auth0-admins" ),
      "realm_access", Map.of( "roles", List.of( "kc-admins" ) ),
      "email_verified", "true" );
    assertEquals( List.of( "admins" ), Claims.strings( claims, "cognito:groups" ) );
    assertEquals( List.of( "auth0-admins" ), Claims.strings( claims, "https://helix.example/groups" ) );
    assertEquals( List.of( "kc-admins" ), Claims.strings( claims, "realm_access.roles" ) );
    assertEquals( List.of(), Claims.strings( claims, "realm_access.missing" ) );
    assertTrue( Claims.isTrue( claims, "email_verified" ) );
    assertFalse( Claims.isTrue( claims, "other" ) );
  }
}
