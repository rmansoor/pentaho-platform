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

package org.pentaho.platform.web.http.api.resources;

import org.junit.Test;
import org.pentaho.platform.web.http.security.AuthenticationMethod;

import jakarta.ws.rs.core.Response;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AuthenticationMethodsResourceTest {

  private final AuthenticationMethod keycloak =
    new AuthenticationMethod( "keycloak", "oidc", "Company sign-in", "oauth2/authorization/keycloak" );

  @Test
  public void formOnlyWithoutPlugins() throws Exception {
    Response response = new AuthenticationMethodsResource( List::of ).getMethods();
    assertEquals( 200, response.getStatus() );
    assertEquals( "[{\"id\":\"form\",\"type\":\"form\",\"url\":\"j_spring_security_check\"}]", response.getEntity() );
    assertTrue( response.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
  }

  @Test
  public void publishedMethodsFollowTheForm() {
    assertEquals( List.of( AuthenticationMethod.FORM, keycloak ),
      new AuthenticationMethodsResource( () -> List.of( keycloak ) ).methods() );
  }

  @Test
  public void invalidAndDuplicateMethodsAreIgnored() {
    List<AuthenticationMethod> published = Arrays.asList(
      null,
      new AuthenticationMethod( "evil", "oidc", "x", "https://evil.example/login" ),
      new AuthenticationMethod( "evil2", "oidc", "x", "//evil.example/login" ),
      new AuthenticationMethod( "up", "oidc", "x", "../Login" ),
      new AuthenticationMethod( "form", "oidc", "x", "oauth2/authorization/form" ),
      new AuthenticationMethod( "bad id", "oidc", "x", "oauth2/authorization/x" ),
      keycloak,
      new AuthenticationMethod( "keycloak", "oidc", "Again", "oauth2/authorization/keycloak2" ) );
    assertEquals( List.of( AuthenticationMethod.FORM, keycloak ),
      new AuthenticationMethodsResource( () -> published ).methods() );
  }

  @Test
  public void lookupFailureListsTheFormOnly() {
    assertEquals( List.of( AuthenticationMethod.FORM ), new AuthenticationMethodsResource( () -> {
      throw new IllegalStateException( "not ready" );
    } ).methods() );
  }
}
