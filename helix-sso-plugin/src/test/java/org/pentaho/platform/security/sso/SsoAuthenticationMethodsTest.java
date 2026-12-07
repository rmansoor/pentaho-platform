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
}
