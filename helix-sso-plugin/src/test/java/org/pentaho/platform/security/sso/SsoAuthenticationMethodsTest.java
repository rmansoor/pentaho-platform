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
package org.pentaho.platform.security.sso;

import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.web.http.security.AuthenticationMethod;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

public class SsoAuthenticationMethodsTest {

  @Test
  public void oneMethodPerRegistrationRemovedOnClose() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra" );
    for ( String id : List.of( "kc", "entra" ) ) {
      p.setProperty( "sso.registration." + id + ".issuer-uri", "https://idp.example.com/" + id );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
    }
    p.setProperty( "sso.registration.entra.display-name", "Microsoft" );
    List<AuthenticationMethod> published = new ArrayList<>();
    IPentahoObjectRegistration registration = mock( IPentahoObjectRegistration.class );
    SsoAuthenticationMethods methods = new SsoAuthenticationMethods( new SsoSettings( p, n -> null ), m -> {
      published.add( m );
      return registration;
    } );
    assertEquals( List.of(
      new AuthenticationMethod( "kc", "oidc", "kc", "oauth2/authorization/kc" ),
      new AuthenticationMethod( "entra", "oidc", "Microsoft", "oauth2/authorization/entra" ) ), published );
    assertTrue( published.stream().allMatch( AuthenticationMethod::isValid ) );
    methods.close();
    verify( registration, org.mockito.Mockito.times( 2 ) ).remove();
  }

  private static Properties two() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra" );
    for ( String id : List.of( "kc", "entra" ) ) {
      p.setProperty( "sso.registration." + id + ".issuer-uri", "https://idp.example.com/" + id );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
    }
    return p;
  }

  @Test
  public void aHiddenProviderHasNoButtonButKeepsItsSignInAddress() {
    Properties p = two();
    p.setProperty( "sso.registration.entra.show-on-sign-in", "false" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    assertEquals( List.of( new AuthenticationMethod( "kc", "oidc", "kc", "oauth2/authorization/kc" ) ),
      SsoAuthenticationMethods.methods( settings ) );
    // the provider is still configured: /oauth2/authorization/entra and its bearer tokens work
    assertNotNull( settings.registration( "entra" ) );
    assertEquals( 2, settings.registrations().size() );
    java.util.Map<String, Object> discovery = java.util.Map.of( "issuer", "https://idp.example.com/entra",
      "authorization_endpoint", "https://idp.example.com/a", "token_endpoint", "https://idp.example.com/t",
      "jwks_uri", "https://idp.example.com/k", "response_types_supported", List.of( "code" ),
      "subject_types_supported", List.of( "public" ), "id_token_signing_alg_values_supported", List.of( "RS256" ) );
    assertNotNull( new LazyClientRegistrationRepository( settings, uri -> discovery ).findByRegistrationId( "entra" ) );
  }

  @Test
  public void autoRedirectGoesToTheOnlyShownProvider() {
    Properties p = two();
    p.setProperty( "sso.registration.entra.show-on-sign-in", "false" );
    p.setProperty( "sso.auto-redirect", "true" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    assertTrue( settings.autoRedirect() );
    assertEquals( List.of( new AuthenticationMethod( "kc", "oidc", "kc", "oauth2/authorization/kc", true ) ),
      SsoAuthenticationMethods.methods( settings ) );
  }

  @Test
  public void withNoProviderShownTheSignInPageShowsThePasswordForm() {
    Properties p = two();
    p.setProperty( "sso.registration.kc.show-on-sign-in", "false" );
    p.setProperty( "sso.registration.entra.show-on-sign-in", "FALSE" );
    p.setProperty( "sso.auto-redirect", "true" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    assertFalse( settings.autoRedirect() );
    assertTrue( SsoAuthenticationMethods.methods( settings ).isEmpty() );
  }
}
