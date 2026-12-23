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
import org.pentaho.platform.web.http.security.AuthenticationProviderSlot;
import org.springframework.security.authentication.AnonymousAuthenticationProvider;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class LocalAdministratorCheckTest {

  static AuthenticationProvider accepting( List<String> asked, String name ) {
    return new AuthenticationProvider() {
      @Override
      public Authentication authenticate( Authentication a ) {
        asked.add( name );
        return new UsernamePasswordAuthenticationToken( a.getPrincipal(), null, List.of() );
      }

      @Override
      public boolean supports( Class<?> c ) {
        return true;
      }
    };
  }

  static AuthenticationProvider refusing( List<String> asked ) {
    return new AuthenticationProvider() {
      @Override
      public Authentication authenticate( Authentication a ) {
        asked.add( "refusing" );
        throw new BadCredentialsException( "no" );
      }

      @Override
      public boolean supports( Class<?> c ) {
        return true;
      }
    };
  }

  @Test
  public void ssoTokensAndAnonymousAreNotAsked() {
    List<String> asked = new ArrayList<>();
    AuthenticationProvider local = accepting( asked, "local" );
    List<AuthenticationProvider> kept = LocalAdministratorCheck.localProviders( List.of(
      new AuthenticationProviderSlot(), local, new AnonymousAuthenticationProvider( "key" ) ) );
    assertEquals( List.of( local ), kept );
  }

  @Test
  public void aRefusalEndsItAndTheFirstResultWins() {
    List<String> asked = new ArrayList<>();
    assertNull( LocalAdministratorCheck.authenticate( List.of( refusing( asked ), accepting( asked, "local" ) ),
      "admin", "pw" ) );
    assertEquals( List.of( "refusing" ), asked );
    asked.clear();
    assertNotNull( LocalAdministratorCheck.authenticate( List.of( accepting( asked, "a" ), accepting( asked, "b" ) ),
      "admin", "pw" ) );
    assertEquals( List.of( "a" ), asked );
  }

  @Test
  public void emptyAnswersNeverPass() {
    assertFalse( new LocalAdministratorCheck().passes( "", "pw" ) );
    assertFalse( new LocalAdministratorCheck().passes( "admin", "" ) );
    assertFalse( new LocalAdministratorCheck().passes( null, null ) );
  }
}
