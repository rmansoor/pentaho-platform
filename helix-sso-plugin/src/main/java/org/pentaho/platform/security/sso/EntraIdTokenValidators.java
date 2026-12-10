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

import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

import java.util.Locale;
import java.util.function.Function;

/**
 * How ID tokens are checked at sign-in. For every provider this is Spring's own check (time window,
 * issuer, audience, authorized party). A multi-tenant Microsoft Entra ID registration
 * ({@code tenant=organizations} or {@code common}) has no single issuer: each token's issuer names the
 * user's tenant ({@code https://login.microsoftonline.com/<tid>/v2.0}). For those the token's issuer
 * must be exactly that, built from the token's own {@code tid}, and the tenant must be in the
 * registration's {@code allowed-tenants}; Spring's check then runs against that issuer.
 */
public class EntraIdTokenValidators implements Function<ClientRegistration, OAuth2TokenValidator<Jwt>> {

  private final SsoSettings settings;

  public EntraIdTokenValidators( SsoSettings settings ) {
    this.settings = settings;
  }

  /** The decoder factory for {@code OidcAuthorizationCodeAuthenticationProvider}, using these validators. */
  public static OidcIdTokenDecoderFactory decoderFactory( SsoSettings settings ) {
    OidcIdTokenDecoderFactory factory = new OidcIdTokenDecoderFactory();
    factory.setJwtValidatorFactory( new EntraIdTokenValidators( settings ) );
    return factory;
  }

  @Override
  public OAuth2TokenValidator<Jwt> apply( ClientRegistration client ) {
    SsoSettings.Registration r = settings.registration( client.getRegistrationId() );
    if ( r == null || !r.entraMultiTenant() ) {
      return new DelegatingOAuth2TokenValidator<>( new JwtTimestampValidator(), new OidcIdTokenValidator( client ) );
    }
    JwtTimestampValidator time = new JwtTimestampValidator();
    return jwt -> {
      // read the registration at each use: allowed-tenants saved from the console apply at once
      SsoSettings.Registration now = settings.registration( client.getRegistrationId() );
      if ( now == null ) {
        return failure( "The identity provider is no longer configured" );
      }
      String tid = jwt.getClaimAsString( "tid" );
      if ( tid == null || !tid.matches( "[0-9a-fA-F-]{36}" ) ) {
        return failure( "The ID token names no tenant (tid)" );
      }
      if ( !now.allowedTenants.contains( "*" ) && !now.allowedTenants.contains( tid.toLowerCase( Locale.ROOT ) ) ) {
        return failure( "Tenant " + tid + " is not in sso.registration." + now.id + ".allowed-tenants" );
      }
      String expected = IdentityProviders.entraIssuerFor( now.issuerUri, tid );
      String issuer = jwt.getClaimAsString( "iss" );
      if ( !expected.equals( issuer ) ) {
        return failure( "The ID token's issuer " + issuer + " is not its tenant's (" + expected + ")" );
      }
      ClientRegistration forTenant = ClientRegistration.withClientRegistration( client )
        .providerConfigurationMetadata( client.getProviderDetails().getConfigurationMetadata() )
        .issuerUri( expected ).build();
      return new DelegatingOAuth2TokenValidator<>( time, new OidcIdTokenValidator( forTenant ) ).validate( jwt );
    };
  }

  private static OAuth2TokenValidatorResult failure( String message ) {
    return OAuth2TokenValidatorResult.failure( new OAuth2Error( "invalid_id_token", message, null ) );
  }
}
