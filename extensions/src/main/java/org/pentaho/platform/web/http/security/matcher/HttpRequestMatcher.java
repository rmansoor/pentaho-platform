/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.matcher;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.function.Predicate;

/**
 * Decides whether an HTTP request is selected by a rule.
 * <p>
 * The interface is also a Spring Security {@link RequestMatcher}, so the same objects can be used in Spring Security
 * filters.
 */
public interface HttpRequestMatcher extends Predicate<HttpServletRequest>, RequestMatcher {

  /**
   * Tells whether the given request matches.
   *
   * @param request The HTTP request.
   * @return {@code true} if the request matches; {@code false}, otherwise.
   */
  @Override
  boolean test( HttpServletRequest request );

  @Override
  default boolean matches( HttpServletRequest request ) {
    return test( request );
  }
}
