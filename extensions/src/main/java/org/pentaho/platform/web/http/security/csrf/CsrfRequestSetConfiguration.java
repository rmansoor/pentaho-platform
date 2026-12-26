/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher;

/**
 * A set of requests which our CSRF layer protects: the requests selected by a request matcher.
 * <p>
 * The system and each plugin publish their own request sets; {@link AggregatedCsrfConfiguration} gathers them.
 */
public interface CsrfRequestSetConfiguration {

  /**
   * Gets the matcher which selects the protected requests of this set.
   */
  HttpRequestMatcher getRequestMatcher();

  /**
   * Indicates whether protection is enabled for this set. A disabled set protects nothing.
   */
  boolean isEnabled();
}
