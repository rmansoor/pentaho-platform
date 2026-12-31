/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
 *   that Helix user, with that user's current roles. A token is a client's own only when the provider says
 *   so ({@link BearerTokens#isClientsOwn}), never because it names no user.</li>
 *   <li>Any other token must name a user (the configured user-name claim) who has signed in to Helix
 *   through this provider before, with the same subject: bearer tokens never create users or claim
 *   names. Roles come from the token's groups through the role map, as at sign-in.</li>
 * </ul>
 * The result is marked ({@link #DETAIL_BEARER}) so it cannot make personal access tokens.
 */
public class BearerTokenAuthenticator {

  public static final String DETAIL_BEARER = "helix.sso.bearer";

  /**
   * CWBA-1389: a token of someone whose groups give no role while require-mapped-group is on. The message, with the
   * groups, is for the server log only; {@link BearerTokenFilter} audits the user and provider.
   */
  static final class NoMappedGroup extends BadCredentialsException {
    private static final long serialVersionUID = 1L;
    final String userName;
    final String registrationId;

    NoMappedGroup( String userName, String registrationId, java.util.Collection<String> groups ) {
      super( "the bearer token of '" + userName + "' through '" + registrationId + "' is refused: the groups " + groups
        + " give no role, and sso.registration." + registrationId + ".require-mapped-group is on" );
      this.userName = userName;
      this.registrationId = registrationId;
    }
  }

  /** Builds the verifying decoder for an identity provider. */
  public interface Decoders {
    JwtDecoder decoderFor( SsoSettings.Registration registration );
  }

  private final SsoSettings settings;
  private final TenantRoles tenantRoles;
  private final FederatedUserStore store;
  private final Function<String, UserDetails> users;
  private final Decoders decoders;

  public BearerTokenAuthenticator( SsoSettings settings, TenantRoles tenantRoles, FederatedUserStore store ) {
    this( settings, tenantRoles, store, BearerTokenAuthenticator::platformUser, new CachingDecoders() );
  }

  BearerTokenAuthenticator( SsoSettings settings, TenantRoles tenantRoles, FederatedUserStore store,
                            Function<String, UserDetails> users, Decoders decoders ) {
    this.settings = settings;
    this.tenantRoles = tenantRoles;
    this.store = store;
    this.users = users;
    this.decoders = decoders;
  }

  /** True when at least one identity provider accepts bearer tokens. */
  public boolean enabled() {
    return settings.registrations().stream().anyMatch( r -> r.bearerAudience != null );
  }

  public Authentication authenticate( String token ) throws AuthenticationException {
    SsoSettings.Registration registration = registrationFor( claimsOf( token ) );
    Jwt jwt;
    try {
      jwt = decoders.decoderFor( registration ).decode( token );
    } catch ( JwtException e ) {
      throw new BadCredentialsException( "The bearer token is not valid: " + e.getMessage() );
    }

    Map<String, Object> claims = jwt.getClaims();
    String client = BearerTokens.client( registration, claims );
    String named = BearerTokens.userName( registration, claims );
    String user;
    Collection<? extends GrantedAuthority> authorities;
    if ( BearerTokens.isClientsOwn( registration, claims, client ) ) {
      user = registration.serviceAccounts.get( client );
      if ( user == null ) {
        throw new BadCredentialsException( "Client '" + client + "' is not one of sso.registration." + registration.id + ".service-account" );
      }
      if ( registration.severalTenants() && !registration.names( BearerTokens.tenant( claims ) ) ) {
        throw new BadCredentialsException( "Service account '" + client + "' comes from tenant " + BearerTokens.tenant( claims )
          + ", which sso.registration." + registration.id + ".allowed-tenants does not name" );
      }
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
      if ( ( named == null || named.isBlank() ) && registration.entra() ) {
        named = "oid " + Claims.string( claims, "oid" ); // for messages: the person is found by tid and oid
      }
      if ( named == null || named.isBlank() ) {
        throw new BadCredentialsException( "The bearer token names no user (" + registration.userNameClaim + "), and does not say"
          + " that it is its client's own" );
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
      for ( String role : tenantRoles.rolesFor( registration, BearerTokens.tenant( claims ),
        Claims.strings( claims, registration.groupsClaim ), user ) ) {
        mapped.add( new SimpleGrantedAuthority( role ) );
      }
      // CWBA-1389: the browser sign-in's rule, so API access ends when the groups stop giving a role; a role by name
      // (user-roles) lets them in here too, as it does in the browser
      if ( registration.requireMappedGroup && tenantRoles.onlyDefault( mapped.stream().map( GrantedAuthority::getAuthority )
        .toList() ) && NamedUserRoles.keptFor( registration, user, store ).isEmpty() ) {
        throw new NoMappedGroup( user, registration.id, Claims.strings( claims, registration.groupsClaim ) );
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

  /** The token's claims, not checked yet: only to choose the provider that then checks them. */
  private static Map<String, Object> claimsOf( String token ) {
    try {
      Map<String, Object> claims = JWTParser.parse( token ).getJWTClaimsSet().getClaims();
      if ( Claims.string( claims, "iss" ) == null ) {
        throw new BadCredentialsException( "The bearer token has no issuer" );
      }
      return claims;
    } catch ( java.text.ParseException e ) {
      throw new BadCredentialsException( "The bearer token is not a JWT" );
    }
  }

  /** The provider that issued the token: one it is meant for if there are several, one tenant's before many tenants'. */
  private SsoSettings.Registration registrationFor( Map<String, Object> claims ) {
    String issuer = Claims.string( claims, "iss" );
    return settings.registrations().stream()
      .filter( r -> r.bearerAudience != null && BearerTokens.issues( r, issuer, BearerTokens.tenant( claims ) ) )
      .min( Comparator.comparing( ( SsoSettings.Registration r ) -> !BearerTokens.meantForHelix( r, claims ) )
        .thenComparing( SsoSettings.Registration::entraMultiTenant ) )
      .orElseThrow( () -> new BadCredentialsException( "No identity provider accepts bearer tokens from issuer "
        // not checked by anyone yet: keep it on its own line of the log
        + issuer.replaceAll( "\\p{Cntrl}", "?" ) ) );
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

  /** The checks on a token whose signature is good: dates, issuer, audience and kind. */
  static OAuth2TokenValidator<Jwt> validator( SsoSettings.Registration r ) {
    return new DelegatingOAuth2TokenValidator<>( JwtValidators.createDefault(), BearerTokens.validator( r ) );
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
        // several tenants share their keys; whose a token is, its issuer says (BearerTokens)
        decoder = r.entraMultiTenant() ? NimbusJwtDecoder.withJwkSetUri( LazyClientRegistrationRepository.multiTenantKeys( r ) ).build()
          : JwtDecoders.fromIssuerLocation( r.issuerUri );
      } catch ( RuntimeException e ) {
        throw new BadCredentialsException( "Cannot reach identity provider '" + r.id + "' to check the bearer token" );
      }
      if ( decoder instanceof NimbusJwtDecoder nimbus ) {
        nimbus.setJwtValidator( validator( r ) );
      }
      decoders.put( r.id, Map.entry( r, decoder ) );
      return decoder;
    }
  }
}
