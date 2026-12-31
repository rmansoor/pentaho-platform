/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.model.csrf;

import com.crosswalkdata.platform.security.web.model.matcher.RequestMatcher;

/**
 * One contributed set of CSRF-protected requests. The system and each plugin may publish any number of
 * these; {@link CsrfConfiguration} aggregates them.
 * <p>
 * Clean-room replacement for {@code com.hitachivantara.security.web.model.csrf.CsrfRequestSetConfiguration}.
 */
public interface CsrfRequestSetConfiguration {

  RequestMatcher getRequestMatcher();
}
