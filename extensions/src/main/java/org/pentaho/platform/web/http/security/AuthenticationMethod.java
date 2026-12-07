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
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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
 * <p>
 * {@code autoRedirect}: the sign-in page goes straight to this method when it is the only one besides
 * the password form ({@code /Login?local=1} still shows the form).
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
  private final Boolean autoRedirect;

  private static final Log logger = LogFactory.getLog( AuthenticationMethod.class );

  public AuthenticationMethod( String id, String type, String displayName, String url ) {
    this( id, type, displayName, url, false );
  }

  public AuthenticationMethod( String id, String type, String displayName, String url, boolean autoRedirect ) {
    this.id = id;
    this.type = type;
    this.displayName = displayName;
    this.url = url;
    this.autoRedirect = autoRedirect ? Boolean.TRUE : null;
  }

  /**
   * The valid sign-in methods plugins publish besides the password form, without duplicate ids, in
   * publication order. Empty when none is installed or the lookup fails.
   */
  public static List<AuthenticationMethod> published() {
    List<AuthenticationMethod> out = new ArrayList<>();
    try {
      List<AuthenticationMethod> all = PentahoSystem.getAll( AuthenticationMethod.class, null );
      Set<String> ids = new LinkedHashSet<>();
      ids.add( FORM.getId() );
      for ( AuthenticationMethod m : all == null ? List.<AuthenticationMethod>of() : all ) {
        if ( m != null && m.isValid() && ids.add( m.getId() ) ) {
          out.add( m );
        }
      }
    } catch ( RuntimeException e ) {
      logger.debug( "Could not look up sign-in methods", e );
    }
    return out;
  }

  /** True when a plugin publishes at least one sign-in method besides the password form (SSO is on). */
  public static boolean ssoAvailable() {
    return !published().isEmpty();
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

  /** True, or null (left out of JSON) when the page should not go straight to this method. */
  public Boolean getAutoRedirect() {
    return autoRedirect;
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
      && Objects.equals( displayName, that.displayName ) && Objects.equals( url, that.url )
      && Objects.equals( autoRedirect, that.autoRedirect );
  }

  @Override
  public int hashCode() {
    return Objects.hash( id, type, displayName, url, autoRedirect );
  }

  @Override
  public String toString() {
    return "AuthenticationMethod{id='" + id + "', type='" + type + "', url='" + url + "'}";
  }
}
