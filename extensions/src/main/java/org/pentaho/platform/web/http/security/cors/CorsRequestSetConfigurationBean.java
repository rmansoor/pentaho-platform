

package org.pentaho.platform.web.http.security.cors;

import org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A plain bean implementation of {@link CorsRequestSetConfiguration}, meant to be configured in Spring XML.
 * <p>
 * List values are set as comma separated strings, e.g. {@code "GET, POST"}. Blank strings result in an empty list,
 * while values which are never set stay {@code null}, meaning "unset".
 */
public class CorsRequestSetConfigurationBean implements CorsRequestSetConfiguration {

  private String name;
  private HttpRequestMatcher requestMatcher;
  private Boolean enabled;
  private boolean isAbstract;
  private List<String> allowedOrigins;
  private List<String> allowedMethods;
  private List<String> allowedHeaders;
  private List<String> exposedHeaders;
  private Boolean allowCredentials;
  private Long maxAge;

  @Override
  public String getName() {
    return name;
  }

  public void setName( String name ) {
    this.name = name;
  }

  @Override
  public HttpRequestMatcher getRequestMatcher() {
    return requestMatcher;
  }

  public void setRequestMatcher( HttpRequestMatcher requestMatcher ) {
    this.requestMatcher = requestMatcher;
  }

  @Override
  public Boolean getEnabled() {
    return enabled;
  }

  public void setEnabled( Boolean enabled ) {
    this.enabled = enabled;
  }

  @Override
  public boolean isAbstract() {
    return isAbstract;
  }

  public void setAbstract( boolean isAbstract ) {
    this.isAbstract = isAbstract;
  }

  @Override
  public List<String> getAllowedOrigins() {
    return allowedOrigins;
  }

  public void setAllowedOrigins( String allowedOrigins ) {
    this.allowedOrigins = split( allowedOrigins );
  }

  @Override
  public List<String> getAllowedMethods() {
    return allowedMethods;
  }

  public void setAllowedMethods( String allowedMethods ) {
    this.allowedMethods = split( allowedMethods );
  }

  @Override
  public List<String> getAllowedHeaders() {
    return allowedHeaders;
  }

  public void setAllowedHeaders( String allowedHeaders ) {
    this.allowedHeaders = split( allowedHeaders );
  }

  @Override
  public List<String> getExposedHeaders() {
    return exposedHeaders;
  }

  public void setExposedHeaders( String exposedHeaders ) {
    this.exposedHeaders = split( exposedHeaders );
  }

  @Override
  public Boolean getAllowCredentials() {
    return allowCredentials;
  }

  public void setAllowCredentials( Boolean allowCredentials ) {
    this.allowCredentials = allowCredentials;
  }

  @Override
  public Long getMaxAge() {
    return maxAge;
  }

  public void setMaxAge( Long maxAge ) {
    this.maxAge = maxAge;
  }

  private static List<String> split( String value ) {
    if ( value == null ) {
      return null;
    }
    List<String> result = new ArrayList<>();
    for ( String item : value.split( "," ) ) {
      String trimmed = item.trim();
      if ( !trimmed.isEmpty() ) {
        result.add( trimmed );
      }
    }
    return Collections.unmodifiableList( result );
  }

  @Override
  public String toString() {
    return "CorsRequestSetConfigurationBean[name=" + name + "]";
  }
}
