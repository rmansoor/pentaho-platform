/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.matcher;

import jakarta.servlet.http.HttpServletRequest;

/**
 * A request matcher which matches every request.
 */
public class AllRequestMatcher implements HttpRequestMatcher {

  @Override
  public boolean test( HttpServletRequest request ) {
    return true;
  }
}
