/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
