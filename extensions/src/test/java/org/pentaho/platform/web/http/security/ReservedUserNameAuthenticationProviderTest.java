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

import org.junit.Test;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** CWBA-183: no directory may sign a user in under the repository admin's name. */
public class ReservedUserNameAuthenticationProviderTest {

  private static final ReservedUserNames RESERVED = new ReservedUserNames( "pentahoRepoAdmin" );

  @Test
  public void reservedNameIsMatchedInAnyCaseAndIgnoringSpaces() {
    assertTrue( RESERVED.isReserved( "pentahoRepoAdmin" ) );
    assertTrue( RESERVED.isReserved( "PENTAHOREPOADMIN" ) );
    assertTrue( RESERVED.isReserved( " pentahoRepoAdmin " ) );
    assertFalse( RESERVED.isReserved( "admin" ) );
    assertFalse( RESERVED.isReserved( "pentahoRepoAdmin2" ) );
    assertFalse( RESERVED.isReserved( null ) );
  }

  @Test
  public void abstainsForOtherNames() {
    ReservedUserNameAuthenticationProvider provider = new ReservedUserNameAuthenticationProvider( RESERVED );
    assertNull( provider.authenticate( new UsernamePasswordAuthenticationToken( "suzy", "password" ) ) );
  }

  @Test
  public void theNextProviderIsNeverAskedForTheReservedName() {
    AtomicInteger asked = new AtomicInteger();
    AuthenticationProvider directory = new AuthenticationProvider() {
      @Override
      public Authentication authenticate( Authentication authentication ) {
        asked.incrementAndGet();
        return UsernamePasswordAuthenticationToken.authenticated( authentication.getName(), null, List.of() );
      }

      @Override
      public boolean supports( Class<?> authentication ) {
        return true;
      }
    };
    ProviderManager manager =
      new ProviderManager( List.of( new ReservedUserNameAuthenticationProvider( RESERVED ), directory ) );

    for ( String name : new String[] { "pentahoRepoAdmin", "PentahoRepoAdmin" } ) {
      try {
        manager.authenticate( new UsernamePasswordAuthenticationToken( name, "password" ) );
        fail( "signed in as " + name );
      } catch ( DisabledException expected ) {
        // refused
      }
    }
    assertEquals( 0, asked.get() );

    assertEquals( "suzy",
      manager.authenticate( new UsernamePasswordAuthenticationToken( "suzy", "password" ) ).getName() );
    assertEquals( 1, asked.get() );
  }
}
