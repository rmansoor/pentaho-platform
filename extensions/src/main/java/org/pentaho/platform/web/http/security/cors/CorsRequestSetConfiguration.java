/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.cors;

import org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher;

import java.util.List;

/**
 * A set of CORS settings which applies to the requests selected by a request matcher.
 * <p>
 * Values which return {@code null} are "unset", and are taken from the root request set (see
 * {@link AggregatedCorsConfiguration}).
 */
public interface CorsRequestSetConfiguration {

  /**
   * Gets the name of the request set. The root request set is named {@link AggregatedCorsConfiguration#ROOT_NAME}.
   */
  String getName();

  /**
   * Gets the matcher which selects the requests of this set.
   */
  HttpRequestMatcher getRequestMatcher();

  /**
   * Gets whether CORS is enabled for this set, or {@code null} when unset.
   */
  Boolean getEnabled();

  /**
   * Gets whether this set is abstract, in which case it only provides values to other sets and does not itself allow
   * CORS requests. Only meaningful for the root request set.
   */
  boolean isAbstract();

  List<String> getAllowedOrigins();

  List<String> getAllowedMethods();

  List<String> getAllowedHeaders();

  List<String> getExposedHeaders();

  Boolean getAllowCredentials();

  Long getMaxAge();
}
