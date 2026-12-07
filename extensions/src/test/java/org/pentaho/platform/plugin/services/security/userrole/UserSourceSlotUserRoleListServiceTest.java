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
import org.pentaho.platform.api.engine.IUserRoleListService;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class UserSourceSlotUserRoleListServiceTest {

  @Test
  public void emptySlotAnswersEmpty() {
    UserSourceSlotUserRoleListService slot = new UserSourceSlotUserRoleListService( List::of );
    assertEquals( List.of(), slot.getRolesForUser( null, "alice" ) );
    assertEquals( List.of(), slot.getAllUsers() );
  }

  @Test
  public void unionOfPublishedSources() {
    IUserRoleListService a = mock( IUserRoleListService.class );
    IUserRoleListService b = mock( IUserRoleListService.class );
    when( a.getRolesForUser( any(), eq( "alice" ) ) ).thenReturn( List.of( "Business Analyst" ) );
    when( b.getRolesForUser( any(), eq( "alice" ) ) ).thenReturn( List.of( "Business Analyst", "Authenticated" ) );
    UserSourceSlotUserRoleListService slot = new UserSourceSlotUserRoleListService( () -> List.of( a, b ) );
    assertEquals( List.of( "Business Analyst", "Authenticated" ), slot.getRolesForUser( null, "alice" ) );
  }

  @Test
  public void lookupFailureAnswersEmpty() {
    UserSourceSlotUserRoleListService slot = new UserSourceSlotUserRoleListService( () -> {
      throw new IllegalStateException( "not started" );
    } );
    assertEquals( List.of(), slot.getAllRoles() );
  }

  @Test
  public void failingSourceIsSkipped() {
    IUserRoleListService broken = mock( IUserRoleListService.class );
    IUserRoleListService good = mock( IUserRoleListService.class );
    when( broken.getAllUsers() ).thenThrow( new IllegalStateException( "down" ) );
    when( good.getAllUsers() ).thenReturn( List.of( "alice" ) );
    UserSourceSlotUserRoleListService slot = new UserSourceSlotUserRoleListService( () -> List.of( broken, good ) );
    assertEquals( List.of( "alice" ), slot.getAllUsers() );
  }

  @Test
  public void systemRolesAreNeverAnswered() {
    IUserRoleListService a = mock( IUserRoleListService.class );
    when( a.getSystemRoles() ).thenReturn( List.of( "Admin" ) );
    assertEquals( List.of(), new UserSourceSlotUserRoleListService( () -> List.of( a ) ).getSystemRoles() );
  }
}
