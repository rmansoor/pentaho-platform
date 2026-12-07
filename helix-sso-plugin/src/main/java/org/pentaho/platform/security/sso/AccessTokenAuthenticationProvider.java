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

import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Map;
import java.util.function.Function;

/**
 * Signs in desktop and command-line tools with a personal access token sent as the Basic password
 * ({@code <user>:hlx_...}). Published into the platform's authentication-provider slot.
 * <ul>
 *   <li>Passwords without the {@code hlx_} prefix are not looked at (abstain), so ordinary passwords
 *   go to the configured provider as before.</li>
 *   <li>The token must belong to the user name sent and must not be expired.</li>
 *   <li>Roles come from the user's current lookup (the federated store for SSO users), so a group
 *   change at the identity provider, or an administrator removing the user, applies to tokens too.</li>
 *   <li>The result is marked ({@link #DETAIL_TOKEN} in its details), so a token cannot make tokens.</li>
 * </ul>
 */
public class AccessTokenAuthenticationProvider implements AuthenticationProvider {

  public static final String DETAIL_TOKEN = "helix.sso.token";

  private final AccessTokenStore tokens;
  private final Function<String, UserDetails> users;

  public AccessTokenAuthenticationProvider( AccessTokenStore tokens ) {
    this( tokens, name -> {
      UserDetailsService service = PentahoSystem.get( UserDetailsService.class );
      if ( service == null ) {
        throw new UsernameNotFoundException( "No user-details service" );
      }
      return service.loadUserByUsername( name );
    } );
  }

  AccessTokenAuthenticationProvider( AccessTokenStore tokens, Function<String, UserDetails> users ) {
    this.tokens = tokens;
    this.users = users;
  }

  @Override
  public Authentication authenticate( Authentication authentication ) throws AuthenticationException {
    Object credentials = authentication.getCredentials();
    if ( !( credentials instanceof String presented ) || !presented.startsWith( AccessTokenStore.PREFIX ) ) {
      return null; // not a token: leave it to the other providers
    }
    String user = authentication.getName();
    AccessToken token = tokens.authenticate( user, presented );
    if ( token == null ) {
      throw new BadCredentialsException( "Unknown, expired or someone else's access token" );
    }
    UserDetails details;
    try {
      details = users.apply( user );
    } catch ( UsernameNotFoundException e ) {
      throw new BadCredentialsException( "The access token's user no longer exists" );
    }
    if ( details == null ) {
      throw new BadCredentialsException( "The access token's user no longer exists" );
    }
    if ( !details.isEnabled() ) {
      throw new DisabledException( "The access token's user is disabled" );
    }
    // A fresh principal without the stored (unusable) password.
    User principal = new User( details.getUsername(), "", details.getAuthorities() );
    UsernamePasswordAuthenticationToken result =
      UsernamePasswordAuthenticationToken.authenticated( principal, null, details.getAuthorities() );
    result.setDetails( Map.of( DETAIL_TOKEN, token.getId() ) );
    return result;
  }

  @Override
  public boolean supports( Class<?> authentication ) {
    return UsernamePasswordAuthenticationToken.class.isAssignableFrom( authentication );
  }

  /** True when this sign-in was made with an access token. */
  public static boolean signedInWithToken( Authentication authentication ) {
    return authentication != null && authentication.getDetails() instanceof Map<?, ?> m && m.containsKey( DETAIL_TOKEN );
  }
}
