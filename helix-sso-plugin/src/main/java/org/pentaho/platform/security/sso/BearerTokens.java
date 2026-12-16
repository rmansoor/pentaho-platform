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

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What each identity provider puts in the tokens it issues for an API (CWBA-356): which issuer, where the
 * audience is, which client asked, and whether the token is a person's or the client's own.
 */
final class BearerTokens {

  private BearerTokens() {
  }

  /** The tenant a token says it is from, lower case, or null when it names none or not a GUID. */
  static String tenant( Map<String, Object> claims ) {
    String tid = Claims.string( claims, "tid" );
    return EntraIdentity.isGuid( tid ) ? tid.toLowerCase( Locale.ROOT ) : null;
  }

  /** True when this provider issues tokens under {@code issuer}; with several Entra tenants, for the token's own. */
  static boolean issues( SsoSettings.Registration r, String issuer, String tenant ) {
    if ( issuer == null ) {
      return false;
    }
    if ( r.entraMultiTenant() ) {
      return tenant != null && ( issuer.equals( IdentityProviders.entraIssuerFor( r.issuerUri, tenant ) )
        || issuer.equals( IdentityProviders.entraV1Issuer( r.issuerUri, tenant ) )
        || r.bearerIssuers.stream().anyMatch( i -> issuer.equals( i.replace( IdentityProviders.ENTRA_TENANT_PLACEHOLDER, tenant ) ) ) );
    }
    if ( BearerTokenAuthenticator.sameIssuer( r.issuerUri, issuer )
      || r.bearerIssuers.stream().anyMatch( i -> BearerTokenAuthenticator.sameIssuer( i, issuer ) ) ) {
      return true;
    }
    String own = r.entra() ? IdentityProviders.entraTenant( r.issuerUri ) : null;
    return EntraIdentity.isGuid( own ) && issuer.equals( IdentityProviders.entraV1Issuer( r.issuerUri, own.toLowerCase( Locale.ROOT ) ) );
  }

  /** True when the token was issued for {@code bearer-audience}. */
  static boolean meantForHelix( SsoSettings.Registration r, Map<String, Object> claims ) {
    Object aud = claims.get( "aud" );
    boolean none = aud == null || aud instanceof Collection<?> c && c.isEmpty();
    if ( none && r.cognito() ) {
      // an access token names the app client instead
      return r.bearerAudience.equals( Claims.string( claims, "client_id" ) );
    }
    return Claims.strings( claims, "aud" ).contains( r.bearerAudience );
  }

  /** Everything about a token but its signature and dates. */
  static OAuth2TokenValidator<Jwt> validator( SsoSettings.Registration r ) {
    return jwt -> {
      Map<String, Object> claims = jwt.getClaims();
      String tenant = tenant( claims );
      if ( !issues( r, Claims.string( claims, "iss" ), tenant ) ) {
        return failure( "The token's issuer is not one of '" + r.id + "'" );
      }
      if ( !meantForHelix( r, claims ) ) {
        return failure( "The token is not meant for " + r.bearerAudience );
      }
      if ( r.entraMultiTenant() && !r.allowedTenants.contains( "*" ) && !r.allowedTenants.contains( tenant ) ) {
        return failure( "Tenant " + tenant + " is not in sso.registration." + r.id + ".allowed-tenants" );
      }
      // ID tokens tell an application who signed in; they are not for calling an API
      if ( r.entra() && client( r, claims ) == null ) {
        return failure( "It is not an access token: it names no client (azp or appid)" );
      }
      if ( r.cognito() && !"access".equals( Claims.string( claims, "token_use" ) ) ) {
        return failure( "It is not an access token (token_use)" );
      }
      return OAuth2TokenValidatorResult.success();
    };
  }

  private static OAuth2TokenValidatorResult failure( String message ) {
    return OAuth2TokenValidatorResult.failure( new OAuth2Error( "invalid_token", message, null ) );
  }

  /** The id of the client that got the token, or null. */
  static String client( SsoSettings.Registration r, Map<String, Object> claims ) {
    for ( String claim : r.entra() ? List.of( "azp", "appid" ) : List.of( "client_id", "azp", "cid" ) ) {
      String client = Claims.string( claims, claim );
      if ( client != null && !client.isBlank() ) {
        return client;
      }
    }
    return null;
  }

  /** The user name, as in the provider's ID tokens, or null. */
  static String userName( SsoSettings.Registration r, Map<String, Object> claims ) {
    String name = Claims.string( claims, r.userNameClaim );
    if ( name == null && r.cognito() && IdentityProviders.Kind.COGNITO.userNameClaim.equals( r.userNameClaim ) ) {
      return Claims.string( claims, "username" );
    }
    return name;
  }

  /**
   * True when the token is the client's own (client credentials), not that of a person who used the client.
   * Said only by what the provider puts in such tokens: a user name that is missing proves nothing, since
   * a person's access token often has none.
   */
  static boolean isClientsOwn( SsoSettings.Registration r, Map<String, Object> claims, String client ) {
    if ( client == null ) {
      return false;
    }
    if ( r.entra() ) {
      // scp is in every token got for a person, and only there; idtyp, where the application asks for it, says it outright
      String type = Claims.string( claims, "idtyp" );
      // and a service is its own subject, while a person's sub is made for each application
      String oid = Claims.string( claims, "oid" );
      String sub = Claims.string( claims, "sub" );
      return claims.get( "scp" ) == null && ( type == null || type.equals( "app" ) ) && ( oid == null || sub == null || oid.equals( sub ) );
    }
    String subject = Claims.string( claims, "sub" );
    if ( client.equals( subject ) || ( client + "@clients" ).equals( subject ) ) {
      return true; // Cognito, Google service accounts, Okta; Auth0
    }
    // Keycloak gives each such client a user of its own
    return !r.cognito() && !r.google() && ( "service-account-" + client ).equals( Claims.string( claims, r.userNameClaim ) );
  }
}
