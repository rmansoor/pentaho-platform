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

import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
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

  /** Reads a discovery document (used for multi-tenant Microsoft Entra ID); null or throws when it cannot. */
  private final Function<URI, Map<String, Object>> discovery;
  private final ClientKeys keys;

  public LazyClientRegistrationRepository( SsoSettings settings, ClientKeys keys ) {
    this( settings, LazyClientRegistrationRepository::fetchDiscovery, keys );
  }

  LazyClientRegistrationRepository( SsoSettings settings, Function<URI, Map<String, Object>> discovery ) {
    this( settings, discovery, new ClientKeys( settings ) );
  }

  LazyClientRegistrationRepository( SsoSettings settings, Function<URI, Map<String, Object>> discovery, ClientKeys keys ) {
    this.keys = keys;
    this.settings = settings;
    this.discovery = discovery;
  }

  @Override
  public ClientRegistration findByRegistrationId( String registrationId ) {
    SsoSettings.Registration r = settings.registration( registrationId );
    if ( r == null ) {
      resolved.remove( registrationId );
      return null;
    }
    if ( r.clientKey != null && keys.keyFor( r ) == null ) {
      return null; // unavailable, and ClientKeys logged why: better than a refusal after the provider's own page
    }
    Resolved cached = resolved.get( registrationId );
    if ( cached != null && cached.from() == r ) {
      return cached.registration();
    }
    try {
      ClientRegistration.Builder builder = ( r.entraMultiTenant() ? multiTenant( r ) : ClientRegistrations.fromIssuerLocation( r.issuerUri ) )
        .registrationId( r.id )
        .clientName( r.displayName )
        .clientId( r.clientId )
        .authorizationGrantType( AuthorizationGrantType.AUTHORIZATION_CODE )
        .redirectUri( "{baseUrl}/login/oauth2/code/{registrationId}" )
        .scope( r.scopes )
        // sub is always there; the user name claim is checked, with a clear refusal, by HelixOidcUserService
        .userNameAttributeName( "sub" );
      if ( r.clientKey != null ) {
        builder.clientAuthenticationMethod( ClientAuthenticationMethod.PRIVATE_KEY_JWT );
      } else if ( r.clientSecret == null ) {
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

  /**
   * Microsoft Entra ID with {@code organizations} or {@code common}: the discovery document names the
   * issuer as a template ({@code https://login.microsoftonline.com/{tenantid}/v2.0}), which Spring's
   * issuer lookup refuses because it is not the address asked. The document is read here instead and
   * its issuer checked against the template; {@link EntraIdTokenValidators} then checks each ID token's
   * issuer against the user's own tenant.
   */
  private ClientRegistration.Builder multiTenant( SsoSettings.Registration r ) {
    return ClientRegistrations.fromOidcConfiguration( multiTenantConfiguration( r, discovery ) );
  }

  /** Where the keys are that sign the tokens of every tenant. */
  static String multiTenantKeys( SsoSettings.Registration r ) {
    return String.valueOf( multiTenantConfiguration( r, LazyClientRegistrationRepository::fetchDiscovery ).get( "jwks_uri" ) );
  }

  private static Map<String, Object> multiTenantConfiguration( SsoSettings.Registration r, Function<URI, Map<String, Object>> discovery ) {
    String base = r.issuerUri.endsWith( "/" ) ? r.issuerUri.substring( 0, r.issuerUri.length() - 1 ) : r.issuerUri;
    Map<String, Object> config = discovery.apply( URI.create( base + "/.well-known/openid-configuration" ) );
    if ( config == null ) {
      throw new IllegalStateException( "no discovery document" );
    }
    String expected = IdentityProviders.entraIssuerFor( base, IdentityProviders.ENTRA_TENANT_PLACEHOLDER );
    if ( !expected.equals( config.get( "issuer" ) ) ) {
      throw new IllegalStateException( "the discovery document names issuer " + config.get( "issuer" )
        + ", not " + expected );
    }
    // the template is not a valid URL (braces): the registration keeps the configured issuer, and each
    // ID token is checked against its own tenant's issuer
    Map<String, Object> usable = new HashMap<>( config );
    usable.put( "issuer", base );
    return usable;
  }

  @SuppressWarnings( "unchecked" )
  private static Map<String, Object> fetchDiscovery( URI uri ) {
    SsoSettingsResource.Fetched fetched = SsoSettingsResource.httpGet( uri );
    if ( fetched.json() == null || !fetched.json().isObject() ) {
      throw new IllegalStateException( fetched.problem() != null ? fetched.problem() : "the answer is not a JSON object" );
    }
    return JSON.convertValue( fetched.json(), Map.class );
  }

  private static final ObjectMapper JSON = new ObjectMapper();
}
