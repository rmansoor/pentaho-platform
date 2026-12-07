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
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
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
    String nameClaim = settings.userNameClaim();
    String name = user.getClaimAsString( nameClaim );
    if ( name == null || name.isBlank() ) {
      throw refuse( MISSING_USER_NAME, "The identity provider sent no '" + nameClaim + "' claim", registrationId, null );
    }
    if ( settings.isReservedUserName( name ) ) {
      throw refuse( RESERVED_USER_NAME, "'" + name + "' is reserved for a local account", registrationId, name );
    }
    if ( !isUsableUserName( name ) ) {
      throw refuse( INVALID_USER_NAME, "'" + name + "' cannot be used as a user name", registrationId, name );
    }

    checkOwnership( name, registrationId, user.getSubject() );

    Set<String> roles = roleMapper.map( groups( user ) );
    List<GrantedAuthority> authorities = new ArrayList<>();
    for ( String role : roles ) {
      authorities.add( new SimpleGrantedAuthority( role ) );
    }

    store.record( name, roles, registrationId, user.getSubject(), user.getEmail() );
    // The local-account check above may have cached "not found"; cached roles may be stale.
    evict.accept( name );
    return new DefaultOidcUser( authorities, user.getIdToken(), user.getUserInfo(), nameClaim );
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

  private Collection<String> groups( OidcUser user ) {
    Object value = user.getClaims().get( settings.groupsClaim() );
    if ( value instanceof Collection<?> c ) {
      List<String> out = new ArrayList<>();
      for ( Object o : c ) {
        out.add( String.valueOf( o ) );
      }
      return out;
    }
    if ( value instanceof String s ) {
      return List.of( s );
    }
    return List.of();
  }
}
