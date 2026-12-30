/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.model.csrf;

import com.crosswalkdata.platform.security.web.model.matcher.RequestMatcher;

import java.util.Objects;

/**
 * Plain {@link CsrfRequestSetConfiguration} holder — one contributed set of CSRF-protected requests.
 * <p>
 * Clean-room replacement for {@code com.hitachivantara.security.web.impl.model.csrf.CsrfRequestSetConfigurationPojo}.
 * A no-arg constructor + setter support Spring XML; {@link #equals(Object)}/{@link #hashCode()} let the
 * aggregator de-duplicate.
 */
public class CsrfRequestSetConfigurationPojo implements CsrfRequestSetConfiguration {

  private RequestMatcher requestMatcher;

  public CsrfRequestSetConfigurationPojo() {
  }

  public CsrfRequestSetConfigurationPojo( RequestMatcher requestMatcher ) {
    this.requestMatcher = requestMatcher;
  }

  @Override
  public RequestMatcher getRequestMatcher() {
    return requestMatcher;
  }

  public void setRequestMatcher( RequestMatcher requestMatcher ) {
    this.requestMatcher = requestMatcher;
  }

  @Override
  public boolean equals( Object o ) {
    if ( this == o ) {
      return true;
    }
    if ( !( o instanceof CsrfRequestSetConfigurationPojo ) ) {
      return false;
    }
    return Objects.equals( requestMatcher, ( (CsrfRequestSetConfigurationPojo) o ).requestMatcher );
  }

  @Override
  public int hashCode() {
    return Objects.hashCode( requestMatcher );
  }
}
