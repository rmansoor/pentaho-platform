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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.HashMap;
import java.util.Map;

/**
 * Spring's OIDC callback filter, with its result turned into a plain platform sign-in: a
 * {@link UsernamePasswordAuthenticationToken} whose principal is a Spring {@link User}
 * ({@code UserDetails}) holding the mapped roles.
 * <p>
 * Why: the repository's {@code SpringSecurityPrincipalProvider} trusts a {@code UserDetails} principal
 * of the signed-in user and otherwise asks the {@code UserDetailsService}, which does not know an
 * IdP-only user, so the JCR session is refused ("Workspace access denied"). It also keeps classes
 * from this plugin's classloader out of the HTTP session. The registration id and ID token (for
 * sign-out) ride along as plain strings in the token's details.
 */
public class HelixOidcLoginFilter extends OAuth2LoginAuthenticationFilter {

  public static final String DETAIL_REGISTRATION = "helix.sso.registration";
  public static final String DETAIL_ID_TOKEN = "helix.sso.id_token";

  public HelixOidcLoginFilter( ClientRegistrationRepository registrations,
                               OAuth2AuthorizedClientRepository authorizedClients, String processesUrl ) {
    super( registrations, authorizedClients, processesUrl );
  }

  @Override
  public Authentication attemptAuthentication( HttpServletRequest request, HttpServletResponse response )
    throws AuthenticationException {
    OAuth2AuthenticationToken oidc = (OAuth2AuthenticationToken) super.attemptAuthentication( request, response );
    User principal = new User( oidc.getName(), "", oidc.getAuthorities() );
    UsernamePasswordAuthenticationToken result =
      UsernamePasswordAuthenticationToken.authenticated( principal, null, oidc.getAuthorities() );
    Map<String, String> details = new HashMap<>();
    details.put( DETAIL_REGISTRATION, oidc.getAuthorizedClientRegistrationId() );
    if ( oidc.getPrincipal() instanceof OidcUser user ) {
      details.put( DETAIL_ID_TOKEN, user.getIdToken().getTokenValue() );
    }
    result.setDetails( details );
    return result;
  }
}
