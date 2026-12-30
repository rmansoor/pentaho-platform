/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.core.mt.Tenant;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.userrole.ws.DefaultUserRoleListWebService;

/** CWBA-952: the SOAP user and role lists follow the REST rule: those who manage security only. */
public class UserRoleListWebServiceListsTest {

  private IUserRoleListService lists;

  private IAuthorizationPolicy policy;

  private IPentahoObjectRegistration registration;

  private DefaultUserRoleListWebService service;

  @Before
  public void setUp() {
    lists = mock( IUserRoleListService.class );
    when( lists.getAllUsers() ).thenReturn( Arrays.asList( "admin", "suzy" ) );
    when( lists.getAllRoles() ).thenReturn( Arrays.asList( "Administrator", "Report Author" ) );
    policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    registration = PentahoSystem.registerObject( policy );
    service = new DefaultUserRoleListWebService( lists );
  }

  @After
  public void tearDown() {
    registration.remove();
  }

  @Test
  public void thoseWhoManageSecurityGetTheLists() {
    assertEquals( Arrays.asList( "admin", "suzy" ), service.getAllUsers() );
    assertEquals( Arrays.asList( "Administrator", "Report Author" ), service.getAllRoles() );
    assertEquals( Arrays.asList( "admin", "suzy" ), service.getUserRoleInfo().getUsers() );
  }

  @Test
  public void othersAreRefusedAndNothingIsRead() {
    when( policy.isAllowed( AdministerSecurityAction.NAME ) ).thenReturn( false );
    Tenant tenant = new Tenant( "/pentaho/tenant0", true );
    for ( Supplier<List<String>> call : Arrays.<Supplier<List<String>>>asList( service::getAllUsers,
      service::getAllRoles, () -> service.getUsersInRole( "Administrator" ), () -> service.getRolesForUser( "suzy" ),
      () -> service.getAllUsersForTenant( tenant ), () -> service.getAllRolesForTenant( tenant ),
      () -> service.getUserRoleInfo().getUsers() ) ) {
      try {
        call.get();
        fail( "a list for someone who doesn't manage security" );
      } catch ( SecurityException e ) {
        assertEquals( PrincipalLists.LIST_REFUSED, e.getMessage() );
      }
    }
    verifyNoInteractions( lists );
  }
}
