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
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Turns the identity provider's user into a Pentaho user: the name comes from the configured claim
 * (default {@code preferred_username}), the roles from the groups claim through the {@link RoleMapper},
 * and every sign-in is recorded in the {@link FederatedUserStore}.
 * <p>
 * The sign-in is refused, never silently changed, when the name claim is missing, when the name is
 * reserved for a local account (see {@link SsoSettings#isReservedUserName}), or when it cannot be
 * used as a repository user name.
 */
public class HelixOidcUserService extends OidcUserService {

  public static final String MISSING_USER_NAME = "missing_user_name";
  public static final String RESERVED_USER_NAME = "reserved_user_name";
  public static final String INVALID_USER_NAME = "invalid_user_name";

  private static final Log logger = LogFactory.getLog( HelixOidcUserService.class );

  private final SsoSettings settings;
  private final RoleMapper roleMapper;
  private final FederatedUserStore store;

  public HelixOidcUserService( SsoSettings settings, RoleMapper roleMapper, FederatedUserStore store ) {
    this.settings = settings;
    this.roleMapper = roleMapper;
    this.store = store;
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

    Set<String> roles = roleMapper.map( groups( user ) );
    List<GrantedAuthority> authorities = new ArrayList<>();
    for ( String role : roles ) {
      authorities.add( new SimpleGrantedAuthority( role ) );
    }

    store.record( name, roles, registrationId, user.getEmail() );
    return new DefaultOidcUser( authorities, user.getIdToken(), user.getUserInfo(), nameClaim );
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
