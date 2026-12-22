/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.security;

import java.util.List;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;

/**
 * One address rule of {@link RequestAccessManager} (CWBA-719): the requests it takes and the access attributes they
 * need, comma-separated (roles, {@code Anonymous}, {@code Authenticated}, {@code Nobody}, or a permission as
 * {@code VOTE_AUTHZ_POLICY_<action>}).
 *
 * <p>Requests are taken either by a regular expression ({@link #setPattern}, matched case-insensitively against the
 * servlet path, the path info and the query, as {@code request-matcher="ciRegex"} did), optionally for one HTTP
 * method, or by a request matcher bean ({@link #setMatcher}).</p>
 */
public class RequestAccessRule {

  private String pattern;
  private String method;
  private RequestMatcher matcher;
  private String access;
  private volatile RequestMatcher built;

  public String getPattern() {
    return pattern;
  }

  public void setPattern( String pattern ) {
    this.pattern = pattern;
  }

  public String getMethod() {
    return method;
  }

  public void setMethod( String method ) {
    this.method = method;
  }

  public void setMatcher( RequestMatcher matcher ) {
    this.matcher = matcher;
  }

  public String getAccess() {
    return access;
  }

  public void setAccess( String access ) {
    this.access = access;
  }

  /** The attributes, in their order. */
  public List<String> attributes() {
    if ( access == null ) {
      throw new IllegalArgumentException( "An address rule needs its access" );
    }
    return java.util.Arrays.stream( StringUtils.commaDelimitedListToStringArray( access ) ).map( String::trim ).toList();
  }

  /** What the rule takes. */
  public RequestMatcher matcher() {
    RequestMatcher m = built;
    if ( m == null ) {
      if ( ( matcher == null ) == ( pattern == null ) ) {
        throw new IllegalArgumentException( "An address rule needs a pattern or a matcher, not both: " + this );
      }
      if ( matcher != null ) {
        if ( method != null ) {
          throw new IllegalArgumentException( "An address rule with a matcher can't name a method: " + this );
        }
        m = matcher;
      } else {
        m = new RegexRequestMatcher( pattern, method == null ? null : HttpMethod.valueOf( method ).name(), true );
      }
      built = m;
    }
    return m;
  }

  @Override
  public String toString() {
    return ( pattern != null ? pattern : String.valueOf( matcher ) ) + ( method == null ? "" : " " + method ) + " => " + access;
  }
}
