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

import com.nimbusds.jwt.JWTParser;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Checks an identity provider's access token (a JWT) sent as {@code Authorization: Bearer} to the REST
 * API, and turns it into a platform sign-in (CWBA-294).
 * <ul>
 *   <li>Only for identity providers with {@code bearer-audience} set. The provider is chosen by the
 *   token's issuer; the token is then verified against that provider's published keys (JWKS, from its
 *   discovery document) and must carry the configured audience, the provider's issuer and a valid
 *   time window. Unsigned tokens are refused.</li>
 *   <li>A client-credentials token of a client listed under {@code service-account.<client id>} acts as
 *   that Helix user, with that user's current roles. A token is treated as a client's own when it
 *   names no user, or names Keycloak's service-account user for the client.</li>
 *   <li>Any other token must name a user (the configured user-name claim) who has signed in to Helix
 *   through this provider before, with the same subject: bearer tokens never create users or claim
 *   names. Roles come from the token's groups through the role map, as at sign-in.</li>
 * </ul>
 * The result is marked ({@link #DETAIL_BEARER}) so it cannot make personal access tokens.
 */
public class BearerTokenAuthenticator {

  public static final String DETAIL_BEARER = "helix.sso.bearer";

  /** Builds the verifying decoder for an identity provider. */
  public interface Decoders {
    JwtDecoder decoderFor( SsoSettings.Registration registration );
  }

  private final SsoSettings settings;
  private final RoleMapper roleMapper;
  private final FederatedUserStore store;
  private final Function<String, UserDetails> users;
  private final Decoders decoders;

  public BearerTokenAuthenticator( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store ) {
    this( settings, roleMapper, store, BearerTokenAuthenticator::platformUser, new CachingDecoders() );
  }

  BearerTokenAuthenticator( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store,
                            Function<String, UserDetails> users, Decoders decoders ) {
    this.settings = settings;
    this.roleMapper = roleMapper;
    this.store = store;
    this.users = users;
    this.decoders = decoders;
  }

  /** True when at least one identity provider accepts bearer tokens. */
  public boolean enabled() {
    return settings.registrations().stream().anyMatch( r -> r.bearerAudience != null );
  }

  public Authentication authenticate( String token ) throws AuthenticationException {
    SsoSettings.Registration registration = registrationFor( issuerOf( token ) );
    Jwt jwt;
    try {
      jwt = decoders.decoderFor( registration ).decode( token );
    } catch ( JwtException e ) {
      throw new BadCredentialsException( "The bearer token is not valid: " + e.getMessage() );
    }

    String client = jwt.getClaimAsString( "client_id" ) != null ? jwt.getClaimAsString( "client_id" ) : jwt.getClaimAsString( "azp" );
    String named = Claims.string( jwt.getClaims(), registration.userNameClaim );
    String user;
    Collection<? extends GrantedAuthority> authorities;
    if ( client != null && registration.serviceAccounts.containsKey( client )
      && ( named == null || named.equals( "service-account-" + client ) ) ) {
      user = registration.serviceAccounts.get( client );
      UserDetails details;
      try {
        details = users.apply( user );
      } catch ( UsernameNotFoundException e ) {
        details = null;
      }
      if ( details == null ) {
        throw new BadCredentialsException( "Service account '" + client + "' acts as '" + user + "', who does not exist" );
      }
      if ( !details.isEnabled() ) {
        throw new DisabledException( "Service account '" + client + "' acts as a disabled user" );
      }
      authorities = details.getAuthorities();
    } else {
      if ( named == null || named.isBlank() ) {
        throw new BadCredentialsException( "The bearer token names no user and its client is not a service account" );
      }
      // the browser sign-in's rules, applied again: a later-tightened allow list also cuts off API access
      try {
        SignInRules.check( registration, jwt.getClaims(), jwt.getClaims(), named );
      } catch ( SignInRules.Refused e ) {
        throw new BadCredentialsException( "The bearer token is refused: " + e.getMessage() );
      }
      user = signedInUser( registration, jwt, named );
      if ( user == null ) {
        throw new BadCredentialsException( "'" + named + "' has not signed in to Helix through '" + registration.id
          + "' with this account; sign in once in the browser first" );
      }
      if ( settings.isReservedUserName( user ) || !HelixOidcUserService.isUsableUserName( user ) ) {
        throw new BadCredentialsException( "The bearer token's user name '" + user + "' is not allowed" );
      }
      List<GrantedAuthority> mapped = new ArrayList<>();
      // one tenant only: SsoSettings refuses bearer-audience with several. Lifting that needs TenantRoles.rolesFor here.
      for ( String role : roleMapper.map( registration.id, Claims.strings( jwt.getClaims(), registration.groupsClaim ) ) ) {
        mapped.add( new SimpleGrantedAuthority( role ) );
      }
      authorities = mapped;
    }
    User principal = new User( user, "", authorities );
    UsernamePasswordAuthenticationToken result = UsernamePasswordAuthenticationToken.authenticated( principal, null, authorities );
    result.setDetails( Map.of( DETAIL_BEARER, registration.id ) );
    return result;
  }

  /**
   * The Helix user the token's person is bound to by a browser sign-in, or null. For Microsoft Entra
   * ID that is the user of their {@code tid} and {@code oid}, whatever name the token carries. Never
   * makes or changes a binding.
   */
  private String signedInUser( SsoSettings.Registration registration, Jwt jwt, String named ) {
    if ( registration.entra() ) {
      EntraIdentity who;
      try {
        who = EntraIdentity.of( jwt.getClaims() );
      } catch ( SignInRules.Refused e ) {
        throw new BadCredentialsException( "The bearer token is refused: " + e.getMessage() );
      }
      FederatedUser known = EntraIdentity.find( store, registration, who, jwt.getSubject(), named );
      return known == null ? null : known.getName();
    }
    FederatedUserStore.Binding bound = store.binding( named );
    return bound != null && registration.id.equals( bound.idp ) && bound.sub != null && bound.sub.equals( jwt.getSubject() )
      ? named : null;
  }

  /** True when this sign-in was made with an identity provider's bearer token. */
  public static boolean signedInWithBearer( Authentication authentication ) {
    return authentication != null && authentication.getDetails() instanceof Map<?, ?> m && m.containsKey( DETAIL_BEARER );
  }

  private static String issuerOf( String token ) {
    try {
      String issuer = JWTParser.parse( token ).getJWTClaimsSet().getIssuer();
      if ( issuer == null ) {
        throw new BadCredentialsException( "The bearer token has no issuer" );
      }
      return issuer;
    } catch ( java.text.ParseException e ) {
      throw new BadCredentialsException( "The bearer token is not a JWT" );
    }
  }

  private SsoSettings.Registration registrationFor( String issuer ) {
    for ( SsoSettings.Registration r : settings.registrations() ) {
      if ( r.bearerAudience != null && sameIssuer( r.issuerUri, issuer ) ) {
        return r;
      }
    }
    throw new BadCredentialsException( "No identity provider accepts bearer tokens from issuer " + issuer );
  }

  static boolean sameIssuer( String a, String b ) {
    return strip( a ).equals( strip( b ) );
  }

  private static String strip( String s ) {
    return s.endsWith( "/" ) ? s.substring( 0, s.length() - 1 ) : s;
  }

  private static UserDetails platformUser( String name ) {
    UserDetailsService service = PentahoSystem.get( UserDetailsService.class );
    if ( service == null ) {
      throw new UsernameNotFoundException( "No user-details service" );
    }
    return service.loadUserByUsername( name );
  }

  /** The audience check: the token's "aud" must include the configured audience. */
  static OAuth2TokenValidator<Jwt> audience( String expected ) {
    return jwt -> jwt.getAudience() != null && jwt.getAudience().contains( expected )
      ? OAuth2TokenValidatorResult.success()
      : OAuth2TokenValidatorResult.failure( new OAuth2Error( "invalid_token", "The token is not meant for " + expected, null ) );
  }

  /** Decoders from each provider's discovery document, made on first use and kept; a failure is retried. */
  static final class CachingDecoders implements Decoders {
    /** Kept with the settings each was built from: saved settings (a new audience, say) make new ones. */
    private final Map<String, Map.Entry<SsoSettings.Registration, JwtDecoder>> decoders = new ConcurrentHashMap<>();

    @Override
    public JwtDecoder decoderFor( SsoSettings.Registration r ) {
      Map.Entry<SsoSettings.Registration, JwtDecoder> cached = decoders.get( r.id );
      if ( cached != null && cached.getKey() == r ) {
        return cached.getValue();
      }
      JwtDecoder decoder;
      try {
        decoder = JwtDecoders.fromIssuerLocation( r.issuerUri );
      } catch ( RuntimeException e ) {
        throw new BadCredentialsException( "Cannot reach identity provider '" + r.id + "' to check the bearer token" );
      }
      if ( decoder instanceof NimbusJwtDecoder nimbus ) {
        nimbus.setJwtValidator( new DelegatingOAuth2TokenValidator<>( JwtValidators.createDefaultWithIssuer( r.issuerUri ),
          audience( r.bearerAudience ) ) );
      }
      decoders.put( r.id, Map.entry( r, decoder ) );
      return decoder;
    }
  }
}
