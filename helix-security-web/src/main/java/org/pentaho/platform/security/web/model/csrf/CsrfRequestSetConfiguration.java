/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.security.web.model.csrf;

import org.pentaho.platform.security.web.model.matcher.RequestMatcher;

/**
 * One contributed set of CSRF-protected requests. The system and each plugin may publish any number of
 * these; {@link CsrfConfiguration} aggregates them.
 * <p>
 * Clean-room replacement for {@code com.hitachivantara.security.web.model.csrf.CsrfRequestSetConfiguration}.
 */
public interface CsrfRequestSetConfiguration {

  RequestMatcher getRequestMatcher();
}
