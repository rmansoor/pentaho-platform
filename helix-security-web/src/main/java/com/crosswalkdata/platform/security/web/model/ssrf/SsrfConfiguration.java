/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.model.ssrf;

import java.net.URI;
import java.util.Set;

/**
 * SSRF protection state &mdash; the set of origins the server is allowed to consider "itself" when it
 * reflects request-supplied host information into a server-side fetch.
 * <p>
 * Clean-room replacement for {@code com.hitachivantara.security.web.model.ssrf.SsrfConfiguration}.
 */
public interface SsrfConfiguration {

  boolean isEnabled();

  Set<URI> getAllowedOrigins();
}
