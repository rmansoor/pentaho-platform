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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client registrations built from each issuer's discovery document on first use, not at plugin
 * start, so the server still starts when an identity provider is down. A failed lookup is retried
 * on the next sign-in.
 */
public class LazyClientRegistrationRepository implements ClientRegistrationRepository {

  private static final Log logger = LogFactory.getLog( LazyClientRegistrationRepository.class );

  private final SsoSettings settings;
  /** Keyed by id, kept with the settings it was built from: saved settings make new ones. */
  private final Map<String, Resolved> resolved = new ConcurrentHashMap<>();

  private record Resolved( SsoSettings.Registration from, ClientRegistration registration ) {
  }

  public LazyClientRegistrationRepository( SsoSettings settings ) {
    this.settings = settings;
  }

  @Override
  public ClientRegistration findByRegistrationId( String registrationId ) {
    SsoSettings.Registration r = settings.registration( registrationId );
    if ( r == null ) {
      resolved.remove( registrationId );
      return null;
    }
    Resolved cached = resolved.get( registrationId );
    if ( cached != null && cached.from() == r ) {
      return cached.registration();
    }
    try {
      ClientRegistration.Builder builder = ClientRegistrations.fromIssuerLocation( r.issuerUri )
        .registrationId( r.id )
        .clientName( r.displayName )
        .clientId( r.clientId )
        .authorizationGrantType( AuthorizationGrantType.AUTHORIZATION_CODE )
        .redirectUri( "{baseUrl}/login/oauth2/code/{registrationId}" )
        .scope( r.scopes )
        .userNameAttributeName( settings.userNameClaim() );
      if ( r.clientSecret == null ) {
        // A public client: no secret, PKCE protects the code exchange.
        builder.clientAuthenticationMethod( ClientAuthenticationMethod.NONE );
      } else {
        builder.clientSecret( r.clientSecret );
      }
      ClientRegistration registration = builder.build();
      resolved.put( registrationId, new Resolved( r, registration ) );
      logger.info( "SSO registration '" + r.id + "' resolved from " + r.issuerUri );
      return registration;
    } catch ( RuntimeException e ) {
      logger.error( "SSO registration '" + r.id + "': could not read the issuer at " + r.issuerUri
        + " (" + e.getMessage() + "); will retry at the next sign-in" );
      logger.debug( "Issuer lookup failure", e );
      return null;
    }
  }
}
