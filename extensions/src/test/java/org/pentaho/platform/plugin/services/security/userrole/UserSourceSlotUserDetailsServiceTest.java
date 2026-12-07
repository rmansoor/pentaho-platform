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

package org.pentaho.platform.plugin.services.security.userrole;

import org.junit.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.List;

import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class UserSourceSlotUserDetailsServiceTest {

  private final UserDetails alice = User.withUsername( "alice" ).password( "{noop}x" ).authorities( "Authenticated" ).build();

  @Test( expected = UsernameNotFoundException.class )
  public void emptySlotFindsNobody() {
    new UserSourceSlotUserDetailsService( List::of ).loadUserByUsername( "alice" );
  }

  @Test
  public void firstSourceThatKnowsTheUserAnswers() {
    UserDetailsService unknown = mock( UserDetailsService.class );
    when( unknown.loadUserByUsername( anyString() ) ).thenThrow( new UsernameNotFoundException( "no" ) );
    UserDetailsService known = mock( UserDetailsService.class );
    when( known.loadUserByUsername( "alice" ) ).thenReturn( alice );
    assertSame( alice, new UserSourceSlotUserDetailsService( () -> List.of( unknown, known ) ).loadUserByUsername( "alice" ) );
  }

  @Test
  public void failingSourceIsSkipped() {
    UserDetailsService broken = mock( UserDetailsService.class );
    when( broken.loadUserByUsername( anyString() ) ).thenThrow( new IllegalStateException( "down" ) );
    UserDetailsService known = mock( UserDetailsService.class );
    when( known.loadUserByUsername( "alice" ) ).thenReturn( alice );
    assertSame( alice, new UserSourceSlotUserDetailsService( () -> List.of( broken, known ) ).loadUserByUsername( "alice" ) );
  }

  @Test( expected = UsernameNotFoundException.class )
  public void lookupFailureFindsNobody() {
    new UserSourceSlotUserDetailsService( () -> {
      throw new IllegalStateException( "not ready" );
    } ).loadUserByUsername( "alice" );
  }
}
