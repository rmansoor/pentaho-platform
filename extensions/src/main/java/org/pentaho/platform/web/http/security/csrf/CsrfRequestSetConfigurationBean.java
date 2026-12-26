/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher;

/**
 * A plain bean implementation of {@link CsrfRequestSetConfiguration}, meant to be configured in Spring XML.
 */
public class CsrfRequestSetConfigurationBean implements CsrfRequestSetConfiguration {

  private HttpRequestMatcher requestMatcher;
  private boolean enabled = true;

  public CsrfRequestSetConfigurationBean() {
  }

  public CsrfRequestSetConfigurationBean( HttpRequestMatcher requestMatcher ) {
    this.requestMatcher = requestMatcher;
  }

  @Override
  public HttpRequestMatcher getRequestMatcher() {
    return requestMatcher;
  }

  public void setRequestMatcher( HttpRequestMatcher requestMatcher ) {
    this.requestMatcher = requestMatcher;
  }

  @Override
  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled( boolean enabled ) {
    this.enabled = enabled;
  }
}
