/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.model.csrf;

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
