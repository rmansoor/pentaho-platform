/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.matcher;

import jakarta.servlet.http.HttpServletRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A request matcher which matches when at least one of its matchers matches. An empty list never matches.
 */
public class OrRequestMatcher implements HttpRequestMatcher {

  private final List<HttpRequestMatcher> matchers;

  public OrRequestMatcher( List<? extends HttpRequestMatcher> matchers ) {
    if ( matchers == null ) {
      throw new IllegalArgumentException( "matchers is required" );
    }
    this.matchers = Collections.unmodifiableList( new ArrayList<>( matchers ) );
  }

  public List<HttpRequestMatcher> getMatchers() {
    return matchers;
  }

  @Override
  public boolean test( HttpServletRequest request ) {
    for ( HttpRequestMatcher matcher : matchers ) {
      if ( matcher.test( request ) ) {
        return true;
      }
    }
    return false;
  }
}
