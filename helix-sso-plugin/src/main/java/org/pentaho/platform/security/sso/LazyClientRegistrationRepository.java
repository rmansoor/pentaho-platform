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
  private final Map<String, ClientRegistration> resolved = new ConcurrentHashMap<>();

  public LazyClientRegistrationRepository( SsoSettings settings ) {
    this.settings = settings;
  }

  @Override
  public ClientRegistration findByRegistrationId( String registrationId ) {
    ClientRegistration cached = resolved.get( registrationId );
    if ( cached != null ) {
      return cached;
    }
    SsoSettings.Registration r = settings.registration( registrationId );
    if ( r == null ) {
      return null;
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
      resolved.put( registrationId, registration );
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
