

package org.pentaho.platform.web.http.security.cors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Aggregates all registered CORS request sets, and resolves the CORS configuration which applies to a request.
 * <p>
 * The request set named {@link #ROOT_NAME} is the root; all others are children. For a request, the first enabled
 * child whose matcher matches is used; otherwise the root is used, if it is enabled and not abstract. Values which a
 * child leaves unset (including whether it is enabled) are taken from the root.
 */
public class AggregatedCorsConfiguration implements CorsConfigurationSource {

  public static final String ROOT_NAME = "root";

  private static final List<String> DEFAULT_METHODS = List.of( "GET", "HEAD", "POST" );

  private List<CorsRequestSetConfiguration> requestSetConfigurations = Collections.emptyList();

  public List<CorsRequestSetConfiguration> getRequestSetConfigurations() {
    return requestSetConfigurations;
  }

  public void setRequestSetConfigurations( List<CorsRequestSetConfiguration> requestSetConfigurations ) {
    this.requestSetConfigurations = requestSetConfigurations == null
      ? Collections.emptyList()
      : new ArrayList<>( requestSetConfigurations );
  }

  private CorsRequestSetConfiguration getRoot() {
    for ( CorsRequestSetConfiguration set : requestSetConfigurations ) {
      if ( ROOT_NAME.equals( set.getName() ) ) {
        return set;
      }
    }
    return null;
  }

  /**
   * Indicates whether CORS is enabled, in principle: the root request set is enabled.
   * <p>
   * Further restrictions apply to a specific request.
   */
  public boolean isEnabled() {
    CorsRequestSetConfiguration root = getRoot();
    return root != null && Boolean.TRUE.equals( root.getEnabled() );
  }

  /**
   * Gets the CORS configuration of a request, or {@code null} if CORS is not allowed for it.
   */
  @Override
  public CorsConfiguration getCorsConfiguration( HttpServletRequest request ) {
    CorsRequestSetConfiguration root = getRoot();

    for ( CorsRequestSetConfiguration set : requestSetConfigurations ) {
      if ( set == root || set.getRequestMatcher() == null ) {
        continue;
      }
      if ( isEnabled( set, root ) && set.getRequestMatcher().test( request ) ) {
        return toCorsConfiguration( set, root );
      }
    }

    if ( root != null && Boolean.TRUE.equals( root.getEnabled() ) && !root.isAbstract()
      && ( root.getRequestMatcher() == null || root.getRequestMatcher().test( request ) ) ) {
      return toCorsConfiguration( root, root );
    }

    return null;
  }

  private static boolean isEnabled( CorsRequestSetConfiguration set, CorsRequestSetConfiguration root ) {
    Boolean enabled = set.getEnabled();
    if ( enabled == null && root != null ) {
      enabled = root.getEnabled();
    }
    return Boolean.TRUE.equals( enabled );
  }

  private static CorsConfiguration toCorsConfiguration( CorsRequestSetConfiguration set,
                                                        CorsRequestSetConfiguration root ) {
    CorsConfiguration config = new CorsConfiguration();

    config.setAllowedOrigins( first( set.getAllowedOrigins(), root == null ? null : root.getAllowedOrigins() ) );

    List<String> methods = first( set.getAllowedMethods(), root == null ? null : root.getAllowedMethods() );
    config.setAllowedMethods( methods != null ? methods : DEFAULT_METHODS );

    config.setAllowedHeaders( first( set.getAllowedHeaders(), root == null ? null : root.getAllowedHeaders() ) );
    config.setExposedHeaders( first( set.getExposedHeaders(), root == null ? null : root.getExposedHeaders() ) );
    config.setAllowCredentials(
      first( set.getAllowCredentials(), root == null ? null : root.getAllowCredentials() ) );
    config.setMaxAge( first( set.getMaxAge(), root == null ? null : root.getMaxAge() ) );

    return config;
  }

  private static <T> T first( T value, T fallback ) {
    return value != null ? value : fallback;
  }
}
