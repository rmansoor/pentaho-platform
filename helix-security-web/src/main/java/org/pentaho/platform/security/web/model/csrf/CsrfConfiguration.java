/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.security.web.model.csrf;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Effective CSRF protection state for the server.
 * <p>
 * Clean-room replacement for {@code com.hitachivantara.security.web.model.csrf.CsrfConfiguration}.
 */
public interface CsrfConfiguration {

  /** Whether CSRF protection is enabled at all. */
  boolean isEnabled();

  /** Whether CSRF protection applies to this specific request (enabled AND some request set matches). */
  boolean isEnabled( HttpServletRequest request );
}
