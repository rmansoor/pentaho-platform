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

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Objects;

/**
 * A way to sign in, as listed by {@code GET /api/auth/methods} for the sign-in screens. The platform
 * always lists {@link #FORM}; a sign-in plugin publishes one bean per identity provider, e.g.
 * <pre>{@code
 * <bean class="org.pentaho.platform.web.http.security.AuthenticationMethod">
 *   <constructor-arg value="keycloak"/>                         <!-- id -->
 *   <constructor-arg value="oidc"/>                             <!-- type -->
 *   <constructor-arg value="Company sign-in"/>                  <!-- display name -->
 *   <constructor-arg value="oauth2/authorization/keycloak"/>    <!-- start URL -->
 *   <pen:publish as-type="CLASSES"/>
 * </bean>
 * }</pre>
 * The start URL is relative to the web application (no scheme, host or leading slash), so a sign-in
 * screen can never be sent to another site by a misconfigured method.
 */
@JsonInclude( JsonInclude.Include.NON_NULL )
public class AuthenticationMethod {

  public static final String TYPE_FORM = "form";

  /** The password form, always available (the break-glass path when SSO is on). */
  public static final AuthenticationMethod FORM =
    new AuthenticationMethod( TYPE_FORM, TYPE_FORM, null, "j_spring_security_check" );

  private final String id;
  private final String type;
  private final String displayName;
  private final String url;

  public AuthenticationMethod( String id, String type, String displayName, String url ) {
    this.id = id;
    this.type = type;
    this.displayName = displayName;
    this.url = url;
  }

  public String getId() {
    return id;
  }

  public String getType() {
    return type;
  }

  public String getDisplayName() {
    return displayName;
  }

  public String getUrl() {
    return url;
  }

  /**
   * True when the method can be listed: an id and type made of letters, digits, '.', '_' or '-', and
   * a start URL relative to the web application.
   */
  @JsonIgnore
  public boolean isValid() {
    return isToken( id ) && isToken( type ) && isRelativeUrl( url );
  }

  static boolean isToken( String value ) {
    return value != null && value.matches( "[A-Za-z0-9._-]{1,64}" );
  }

  static boolean isRelativeUrl( String value ) {
    return value != null
      && !value.isEmpty()
      && value.matches( "[A-Za-z0-9._~/?=&%-]+" )
      && !value.startsWith( "/" )
      && !value.contains( "//" )
      && !value.contains( ".." );
  }

  @Override
  public boolean equals( Object o ) {
    if ( this == o ) {
      return true;
    }
    if ( !( o instanceof AuthenticationMethod ) ) {
      return false;
    }
    AuthenticationMethod that = (AuthenticationMethod) o;
    return Objects.equals( id, that.id ) && Objects.equals( type, that.type )
      && Objects.equals( displayName, that.displayName ) && Objects.equals( url, that.url );
  }

  @Override
  public int hashCode() {
    return Objects.hash( id, type, displayName, url );
  }

  @Override
  public String toString() {
    return "AuthenticationMethod{id='" + id + "', type='" + type + "', url='" + url + "'}";
  }
}
