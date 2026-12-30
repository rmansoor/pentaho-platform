/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.client.csrf;

/**
 * A CSRF token as returned by the server's token endpoint: the value plus the header/parameter names
 * to send it back in.
 * <p>
 * Clean-room replacement for
 * {@code com.hitachivantara.security.web.impl.client.csrf.jaxrsv3.CsrfToken}.
 */
public final class CsrfToken {

  private final String headerName;
  private final String parameterName;
  private final String token;

  public CsrfToken( String headerName, String parameterName, String token ) {
    this.headerName = headerName;
    this.parameterName = parameterName;
    this.token = token;
  }

  public String getHeaderName() {
    return headerName;
  }

  public String getParameterName() {
    return parameterName;
  }

  public String getToken() {
    return token;
  }
}
