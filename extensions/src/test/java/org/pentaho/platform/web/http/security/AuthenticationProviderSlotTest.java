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
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class AuthenticationProviderSlotTest {

  private final Authentication request = new UsernamePasswordAuthenticationToken( "u", "p" );

  private AuthenticationProvider provider( Authentication result, RuntimeException error ) {
    AuthenticationProvider p = mock( AuthenticationProvider.class );
    when( p.supports( any() ) ).thenReturn( true );
    if ( error != null ) {
      when( p.authenticate( any() ) ).thenThrow( error );
    } else {
      when( p.authenticate( any() ) ).thenReturn( result );
    }
    return p;
  }

  @Test
  public void emptySlotAbstains() {
    assertNull( new AuthenticationProviderSlot( List::of ).authenticate( request ) );
  }

  @Test
  public void firstSuccessWins() {
    Authentication ok = new UsernamePasswordAuthenticationToken( "u", null, List.of() );
    AuthenticationProviderSlot slot = new AuthenticationProviderSlot(
      () -> List.of( provider( null, new BadCredentialsException( "no" ) ), provider( ok, null ) ) );
    assertSame( ok, slot.authenticate( request ) );
  }

  @Test( expected = BadCredentialsException.class )
  public void failureIsReportedWhenNoProviderSucceeds() {
    new AuthenticationProviderSlot( () -> List.of( provider( null, new BadCredentialsException( "no" ) ) ) )
      .authenticate( request );
  }

  @Test
  public void accountStatusFailureStopsTheSearch() {
    AuthenticationProvider later = provider( new UsernamePasswordAuthenticationToken( "u", null, List.of() ), null );
    AuthenticationProviderSlot slot = new AuthenticationProviderSlot(
      () -> List.of( provider( null, new LockedException( "locked" ) ), later ) );
    try {
      slot.authenticate( request );
    } catch ( LockedException expected ) {
      verify( later, never() ).authenticate( any() );
      return;
    }
    throw new AssertionError( "LockedException expected" );
  }

  @Test
  public void unsupportedTokensAreSkipped() {
    AuthenticationProvider p = mock( AuthenticationProvider.class );
    when( p.supports( any() ) ).thenReturn( false );
    assertNull( new AuthenticationProviderSlot( () -> List.of( p ) ).authenticate( request ) );
    verify( p, never() ).authenticate( any() );
  }

  @Test
  public void lookupFailureAbstains() {
    assertNull( new AuthenticationProviderSlot( () -> {
      throw new IllegalStateException( "not ready" );
    } ).authenticate( request ) );
  }
}
