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

package org.pentaho.platform.web.http.security;

/**
 * The "authentication" slot of {@code filterChainProxy}. It sits in the browser chain after the
 * security-context and Pentaho-session filters (so a sign-in can raise the platform's
 * {@code AuthenticationSuccessEvent} against a live {@code IPentahoSession}) and before the form
 * sign-in filter. Pass-through unless a plugin publishes a {@code jakarta.servlet.Filter} with
 * attribute {@code helix.filter-slot=authentication}, e.g. the Helix SSO plugin's OIDC filters.
 */
public class AuthenticationExtensionFilter extends WebSecurityExtensionFilter {

  public static final String SLOT_AUTHENTICATION = "authentication";

  public AuthenticationExtensionFilter() {
    super( SLOT_AUTHENTICATION );
  }
}
