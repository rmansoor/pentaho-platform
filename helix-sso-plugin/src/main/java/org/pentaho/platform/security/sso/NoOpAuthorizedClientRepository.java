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
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;

/**
 * Sign-in only: the server never calls APIs with the user's access token after the sign-in
 * ({@link GraphGroups} uses it during one), so it is not kept
 * (nothing from this plugin's classloader goes into the HTTP session).
 */
public class NoOpAuthorizedClientRepository implements OAuth2AuthorizedClientRepository {

  @Override
  public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient( String registrationId, Authentication principal,
                                                                    HttpServletRequest request ) {
    return null;
  }

  @Override
  public void saveAuthorizedClient( OAuth2AuthorizedClient client, Authentication principal,
                                    HttpServletRequest request, HttpServletResponse response ) {
    // not kept
  }

  @Override
  public void removeAuthorizedClient( String registrationId, Authentication principal, HttpServletRequest request,
                                      HttpServletResponse response ) {
    // nothing kept
  }
}
