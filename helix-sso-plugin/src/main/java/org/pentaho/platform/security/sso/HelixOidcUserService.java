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
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Turns the identity provider's user into a Pentaho user: the name comes from the configured claim
 * (default {@code preferred_username}), the roles from the groups claim through the {@link RoleMapper},
 * and every sign-in is recorded in the {@link FederatedUserStore}.
 * <p>
 * The sign-in is refused, never silently changed, when:
 * <ul>
 *   <li>the name claim is missing, or the name cannot be a repository user name;</li>
 *   <li>the name comes from the {@code email} claim and the provider has not verified the address
 *   ({@code email_verified}), unless the registration says {@code trust-unverified-email=true};</li>
 *   <li>the user's Entra tenant ({@code tid}) is not in the registration's {@code allowed-tenants}, or
 *   their domain (Google's {@code hd}, else the verified email's domain) is not in its
 *   {@code allowed-domains};</li>
 *   <li>the name is reserved ({@link SsoSettings#isReservedUserName}), even when linked;</li>
 *   <li>the name already belongs to another identity provider or another subject ({@code sub}):
 *   each federated name is bound to the provider and subject that first signed in with it;</li>
 *   <li>the name belongs to an existing local user (configured provider: JCR, LDAP or JDBC) that an
 *   administrator has not linked to this provider ({@link SsoSettings#isLinked}). The first linked
 *   sign-in binds the account, so no other provider or subject can claim it afterwards.</li>
 * </ul>
 * If the local-user check itself fails, the sign-in is refused (fail closed).
 */
public class HelixOidcUserService extends OidcUserService {

  public static final String MISSING_USER_NAME = "missing_user_name";
  public static final String RESERVED_USER_NAME = "reserved_user_name";
  public static final String INVALID_USER_NAME = "invalid_user_name";
  public static final String LOCAL_USER_NAME = "local_user_name";
  public static final String BOUND_ELSEWHERE = "user_name_bound_elsewhere";
  public static final String CHECK_FAILED = "local_user_check_failed";
  /** Holds the user name when it comes from a nested claim. */
  static final String NAME_ATTRIBUTE = "helix_user_name";
  public static final String UNKNOWN_PROVIDER = "unknown_identity_provider";
  public static final String UNVERIFIED_EMAIL = "unverified_email";
  public static final String TENANT_NOT_ALLOWED = "tenant_not_allowed";
  public static final String DOMAIN_NOT_ALLOWED = "domain_not_allowed";

  /** Whether a name belongs to an existing local (non-federated) account. */
  public interface LocalUsers {
    boolean exists( String name ) throws Exception;
  }

  private static final Log logger = LogFactory.getLog( HelixOidcUserService.class );

  private final SsoSettings settings;
  private final RoleMapper roleMapper;
  private final FederatedUserStore store;
  private final LocalUsers localUsers;
  private final Consumer<String> evict;

  public HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store ) {
    this( settings, roleMapper, store, HelixOidcUserService::platformUserExists, PlatformUserCache::evict );
  }

  HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store, LocalUsers localUsers ) {
    this( settings, roleMapper, store, localUsers, name -> { } );
  }

  HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store, LocalUsers localUsers,
                        Consumer<String> evict ) {
    this.evict = evict;
    this.settings = settings;
    this.roleMapper = roleMapper;
    this.store = store;
    this.localUsers = localUsers;
    for ( String id : settings.linkingAllLocalUsers() ) {
      logger.warn( "sso.link." + id + "=* is on: an SSO sign-in through '" + id + "' may take over ANY existing local"
        + " account of the same name (reserved names excepted). Turn it off once your accounts are linked." );
    }
  }

  /**
   * Asks the platform's user-details chain (the configured provider, the system users and the
   * user-source slot). Federated names are answered by the store before this is asked, so a hit
   * here is a local account.
   */
  static boolean platformUserExists( String name ) {
    UserDetailsService users = PentahoSystem.get( UserDetailsService.class );
    if ( users == null || users instanceof FederatedUserDetailsService ) {
      throw new IllegalStateException( "The platform's user-details service is not available" );
    }
    try {
      return users.loadUserByUsername( name ) != null;
    } catch ( UsernameNotFoundException e ) {
      return false;
    }
  }

  @Override
  public OidcUser loadUser( OidcUserRequest request ) throws OAuth2AuthenticationException {
    return toPentahoUser( super.loadUser( request ), request.getClientRegistration().getRegistrationId() );
  }

  OidcUser toPentahoUser( OidcUser user, String registrationId ) {
    SsoSettings.Registration registration = settings.registration( registrationId );
    if ( registration == null ) {
      throw refuse( UNKNOWN_PROVIDER, "'" + registrationId + "' is no longer a configured identity provider", registrationId, null );
    }
    Map<String, Object> claims = user.getClaims();
    String nameClaim = registration.userNameClaim;
    String name = Claims.string( claims, nameClaim );
    if ( name == null || name.isBlank() ) {
      throw refuse( MISSING_USER_NAME, "The identity provider sent no '" + nameClaim + "' claim", registrationId, null );
    }
    boolean emailTrusted = registration.trustUnverifiedEmail || Claims.isTrue( claims, "email_verified" );
    if ( nameClaim.equals( "email" ) && !emailTrusted ) {
      throw refuse( UNVERIFIED_EMAIL, "the identity provider has not verified the email address '" + name
        + "' (see sso.registration." + registrationId + ".trust-unverified-email)", registrationId, name );
    }
    checkAllowed( registration, claims, emailTrusted, name );
    if ( settings.isReservedUserName( name ) ) {
      throw refuse( RESERVED_USER_NAME, "'" + name + "' is reserved for a local account", registrationId, name );
    }
    if ( !isUsableUserName( name ) ) {
      throw refuse( INVALID_USER_NAME, "'" + name + "' cannot be used as a user name", registrationId, name );
    }

    checkOwnership( name, registrationId, user.getSubject() );

    List<String> groups = Claims.strings( claims, registration.groupsClaim );
    if ( groups.isEmpty() && claims.get( "_claim_names" ) instanceof Map<?, ?> names && names.containsKey( "groups" ) ) {
      // Entra sends no groups when a user is in too many (over 200 in an ID token): it points at Graph instead
      logger.warn( "SSO sign-in as '" + name + "' through '" + registrationId + "': the identity provider left out the"
        + " user's groups because there are too many (Entra group overage); only the default role is given. Send app"
        + " roles or only the groups assigned to the application instead." );
    }
    Set<String> roles = roleMapper.map( groups );
    List<GrantedAuthority> authorities = new ArrayList<>();
    for ( String role : roles ) {
      authorities.add( new SimpleGrantedAuthority( role ) );
    }

    store.record( name, roles, registrationId, user.getSubject(), user.getEmail() );
    // The local-account check above may have cached "not found"; cached roles may be stale.
    evict.accept( name );
    if ( claims.containsKey( nameClaim ) ) {
      return new DefaultOidcUser( authorities, user.getIdToken(), user.getUserInfo(), nameClaim );
    }
    // a nested name claim (realm_access.x): DefaultOidcUser names users by a top-level claim only
    Map<String, Object> info = new HashMap<>( user.getUserInfo() == null ? Map.of() : user.getUserInfo().getClaims() );
    info.put( NAME_ATTRIBUTE, name );
    return new DefaultOidcUser( authorities, user.getIdToken(), new OidcUserInfo( info ), NAME_ATTRIBUTE );
  }

  /** Refuses a name that belongs to another provider or subject, or to an unlinked local account. */
  private void checkOwnership( String name, String registrationId, String sub ) {
    FederatedUserStore.Binding bound = store.binding( name );
    if ( bound != null ) {
      if ( bound.idp != null && !bound.idp.equals( registrationId ) ) {
        throw refuse( BOUND_ELSEWHERE, "'" + name + "' belongs to SSO users of '" + bound.idp + "'", registrationId, name );
      }
      if ( bound.sub != null && !bound.sub.equals( sub ) ) {
        throw refuse( BOUND_ELSEWHERE, "'" + name + "' belongs to another account at the identity provider", registrationId, name );
      }
      return; // the same person again (an older record without sub is bound now)
    }
    boolean local;
    try {
      local = localUsers.exists( name );
    } catch ( Exception e ) {
      logger.error( "SSO sign-in as '" + name + "': could not check for a local account of that name", e );
      throw refuse( CHECK_FAILED, "could not check whether '" + name + "' is a local account", registrationId, name );
    }
    if ( local ) {
      if ( !settings.isLinked( registrationId, name ) ) {
        throw refuse( LOCAL_USER_NAME, "'" + name + "' is an existing local account not linked to '" + registrationId
          + "' (see sso.link." + registrationId + ")", registrationId, name );
      }
      logger.info( "SSO: local account '" + name + "' linked to '" + registrationId + "' (subject " + sub + ")" );
    }
  }

  /**
   * A name becomes a home folder ({@code /home/<name>}) and a key in every permission list: no path
   * separators, no control characters, no leading or trailing spaces, at most 255 characters.
   */
  static boolean isUsableUserName( String name ) {
    if ( name.length() > 255 || !name.equals( name.strip() ) ) {
      return false;
    }
    for ( int i = 0; i < name.length(); i++ ) {
      char c = name.charAt( i );
      if ( c == '/' || c == '\\' || c == ':' || Character.isISOControl( c ) ) {
        return false;
      }
    }
    return !name.equals( "." ) && !name.equals( ".." );
  }

  private OAuth2AuthenticationException refuse( String code, String message, String registrationId, String name ) {
    logger.warn( "SSO sign-in through '" + registrationId + "' refused: " + message );
    return new OAuth2AuthenticationException( new OAuth2Error( code, message, null ) );
  }

  /**
   * The registration's sign-in restrictions: Entra tenants ({@code tid}) and domains (Google's
   * {@code hd}, else the domain of a verified email).
   */
  private void checkAllowed( SsoSettings.Registration r, Map<String, Object> claims, boolean emailTrusted, String name ) {
    if ( !r.allowedTenants.isEmpty() && !r.allowedTenants.contains( "*" ) ) {
      String tenant = Claims.string( claims, "tid" );
      if ( tenant == null || !r.allowedTenants.contains( tenant.toLowerCase( Locale.ROOT ) ) ) {
        throw refuse( TENANT_NOT_ALLOWED, "the user's directory (tenant " + tenant + ") is not in sso.registration."
          + r.id + ".allowed-tenants", r.id, name );
      }
    }
    if ( !r.allowedDomains.isEmpty() && !r.allowedDomains.contains( "*" ) ) {
      // hd: the Google Workspace domain, which Google sets only for Workspace accounts
      String domain = r.kind == IdentityProviders.Kind.GOOGLE ? Claims.string( claims, "hd" ) : null;
      if ( domain == null ) {
        String email = Claims.string( claims, "email" );
        int at = email == null ? -1 : email.lastIndexOf( '@' );
        domain = at > 0 && emailTrusted ? email.substring( at + 1 ) : null;
      }
      if ( domain == null || !r.allowedDomains.contains( domain.toLowerCase( Locale.ROOT ) ) ) {
        throw refuse( DOMAIN_NOT_ALLOWED, "the user's domain (" + ( domain == null ? "none verified" : domain )
          + ") is not in sso.registration." + r.id + ".allowed-domains", r.id, name );
      }
    }
  }

}
