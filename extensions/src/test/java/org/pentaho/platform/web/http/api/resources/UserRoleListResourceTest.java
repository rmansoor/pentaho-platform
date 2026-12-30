/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.web.http.api.resources;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.web.http.api.resources.services.UserRoleListService;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.crosswalkdata.platform.security.PrincipalLists;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

public class UserRoleListResourceTest {

  UserRoleListService userRoleListServiceMock;
  UserRoleListResource userRoleListResource;

  private IAuthorizationPolicy policy;

  private org.pentaho.platform.api.engine.IPentahoObjectRegistration registration;

  @Before
  public void setup() {
    userRoleListServiceMock = mock( UserRoleListService.class );
    userRoleListResource = spy( new UserRoleListResource( userRoleListServiceMock ) );
    // signed in, managing security, unless a test says otherwise
    policy = mock( IAuthorizationPolicy.class );
    org.mockito.Mockito.when( policy.isAllowed( org.mockito.ArgumentMatchers.anyString() ) ).thenReturn( true );
    registration = PentahoSystem.registerObject( policy );
    IPentahoSession session = mock( IPentahoSession.class );
    org.mockito.Mockito.when( session.isAuthenticated() ).thenReturn( true );
    PentahoSessionHolder.setSession( session );
  }

  @After
  public void teardown() {
    userRoleListResource = null;
    registration.remove();
    PentahoSessionHolder.removeSession();
  }

  private void notManagingSecurity() {
    org.mockito.Mockito.when( policy.isAllowed( AdministerSecurityAction.NAME ) ).thenReturn( false );
  }

  /** CWBA-952: the full lists need Administer Security; the reason comes with the 403. */
  @Test
  public void fullListsAreForThoseWhoManageSecurity() {
    notManagingSecurity();
    for ( Runnable list : java.util.Arrays.<Runnable>asList( userRoleListResource::getUsers,
      userRoleListResource::getPermissionUsers, () -> userRoleListResource.getRoles( null ),
      () -> userRoleListResource.getAllRoles( false ), () -> {
        try {
          userRoleListResource.getPermissionRoles();
        } catch ( jakarta.ws.rs.WebApplicationException e ) {
          throw e;
        } catch ( Exception e ) {
          throw new AssertionError( e );
        }
      } ) ) {
      try {
        list.run();
        org.junit.Assert.fail( "a full list for someone who doesn't manage security" );
      } catch ( jakarta.ws.rs.WebApplicationException e ) {
        assertEquals( 403, e.getResponse().getStatus() );
        assertTrue( String.valueOf( e.getResponse().getEntity() ).contains( "/api/userrolelist/search" ) );
      }
    }
    org.mockito.Mockito.verifyNoInteractions( userRoleListServiceMock );
  }

  @Test
  public void searchFindsAFewNamesByTheirStart() {
    notManagingSecurity();
    java.util.List<String> many = new ArrayList<>( java.util.Arrays.asList( "suzy", "Sue", "bob", "superman" ) );
    for ( int i = 0; i < 30; i++ ) {
      many.add( "sun" + i );
    }
    doReturn( new UserListWrapper( many ) ).when( userRoleListServiceMock ).getUsers();
    doReturn( new RoleListWrapper( java.util.Arrays.asList( "Report Author", "Power User", "Authenticated" ) ) )
      .when( userRoleListServiceMock ).getPermissionRoles();

    java.util.List<String> su = ( (UserListWrapper) userRoleListResource.search( "su", "user" ) ).getUsers();
    assertEquals( PrincipalLists.MAX_RESULTS, su.size() );
    assertTrue( su.stream().allMatch( n -> n.toLowerCase().startsWith( "su" ) ) );
    assertEquals( "Sue", su.get( 0 ) );

    assertTrue( "too short", ( (UserListWrapper) userRoleListResource.search( "s", "user" ) ).getUsers().isEmpty() );
    assertTrue( ( (UserListWrapper) userRoleListResource.search( null, null ) ).getUsers().isEmpty() );
    assertEquals( java.util.Collections.singletonList( "Report Author" ),
      ( (RoleListWrapper) userRoleListResource.search( "re", "role" ) ).getRoles() );
  }

  @Test
  public void thoseWhoManageSecuritySearchWithAnyQuery() {
    doReturn( new UserListWrapper( java.util.Arrays.asList( "suzy", "bob" ) ) ).when( userRoleListServiceMock ).getUsers();
    assertEquals( java.util.Arrays.asList( "bob", "suzy" ),
      ( (UserListWrapper) userRoleListResource.search( "", "user" ) ).getUsers() );
  }

  @Test
  public void searchNeedsASignedInUserAndAKnownType() {
    try {
      userRoleListResource.search( "su", "group" );
      org.junit.Assert.fail();
    } catch ( jakarta.ws.rs.WebApplicationException e ) {
      assertEquals( 400, e.getResponse().getStatus() );
    }
    PentahoSessionHolder.removeSession();
    try {
      userRoleListResource.search( "su", "user" );
      org.junit.Assert.fail();
    } catch ( jakarta.ws.rs.WebApplicationException e ) {
      assertEquals( 403, e.getResponse().getStatus() );
    }
  }

  @Test
  public void testGetRolesForUser() throws Exception {
    String user = "user";
    String role1 = "role_1";
    String role2 = "role_2";

    List<String> listRoles = new ArrayList<>();
    listRoles.add( role1 );
    listRoles.add( role2 );
    doReturn( listRoles ).when( userRoleListServiceMock ).doGetRolesForUser( user );

    RolesWrapper rolesWrapper = userRoleListResource.getRolesForUser( user );

    assertEquals( listRoles.size(), rolesWrapper.getRoles().size() );
    assertEquals( listRoles.get( 0 ), rolesWrapper.getRoles().get( 0 ) );
    assertEquals( listRoles.get( 1 ), rolesWrapper.getRoles().get( 1 ) );

    verify( userRoleListServiceMock, times( 1 ) ).doGetRolesForUser( user );
  }

  @Test
  public void testGetUsers() throws Exception {
    UserListWrapper mockWrapper = mock( UserListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getUsers();

    UserListWrapper testWrapper = userRoleListResource.getUsers();
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListServiceMock, times( 1 ) ).getUsers();
  }

  @Test
  public void testGetPermissionUsers() throws Exception {
    UserListWrapper mockWrapper = mock( UserListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListResource ).getUsers();

    UserListWrapper testWrapper = userRoleListResource.getPermissionUsers();
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListResource, times( 1 ) ).getUsers();
  }

  @Test
  public void testGetUsersInRole() throws Exception {
    String role = "role";
    String user1 = "user_1";
    String user2 = "user_2";

    List<String> listUsers = new ArrayList<>();
    listUsers.add( user1 );
    listUsers.add( user2 );
    doReturn( listUsers ).when( userRoleListServiceMock ).doGetUsersInRole( role );

    UsersWrapper usersWrapper = userRoleListResource.getUsersInRole( role );

    assertEquals( listUsers.size(), usersWrapper.getUsers().size() );
    assertEquals( listUsers.get( 0 ), usersWrapper.getUsers().get( 0 ) );
    assertEquals( listUsers.get( 1 ), usersWrapper.getUsers().get( 1 ) );

    verify( userRoleListServiceMock, times( 1 ) ).doGetUsersInRole( role );
  }

  @Test
  public void testGetRoles() throws Exception {
    RoleListWrapper mockWrapper = mock( RoleListWrapper.class );
    boolean includeExtraRoles = true;
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getRoles( includeExtraRoles );

    RoleListWrapper testWrapper = userRoleListResource.getRoles( "true" );
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListServiceMock, times( 1 ) ).getRoles( includeExtraRoles );
  }

  @Test
  public void testGetAllRoles() {
    RoleListWrapper mockWrapper = mock( RoleListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getAllRoles( false );

    RoleListWrapper testWrapper = userRoleListResource.getAllRoles( false );
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListServiceMock, times( 1 ) ).getAllRoles( false );
  }

  @Test
  public void testGetAllRolesWithoutAnonymous() {
    RoleListWrapper mockWrapper = mock( RoleListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getAllRoles( true );

    RoleListWrapper testWrapper = userRoleListResource.getAllRoles( true );
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListServiceMock, times( 1 ) ).getAllRoles( true );
  }

  @Test
  public void testGetSystemRoles() throws Exception {
    RoleListWrapper mockWrapper = mock( RoleListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getSystemRoles();

    RoleListWrapper testWrapper = userRoleListResource.getSystemRoles();
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListServiceMock, times( 1 ) ).getSystemRoles();
  }

  @Test
  public void testGetExtraRoles() throws Exception {
    RoleListWrapper mockWrapper = mock( RoleListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getExtraRolesList();

    RoleListWrapper testWrapper = userRoleListResource.getExtraRoles();
    assertEquals( mockWrapper, testWrapper );

    verify( userRoleListServiceMock, times( 1 ) ).getExtraRolesList();
  }

  @Test
  public void testGetPermissionRoles() throws Exception {
    String adminRole = "adminRole";
    doReturn( adminRole ).when( userRoleListServiceMock ).getAdminRole();

    RoleListWrapper mockWrapper = mock( RoleListWrapper.class );
    doReturn( mockWrapper ).when( userRoleListServiceMock ).getPermissionRoles();

    RoleListWrapper testWrapper = userRoleListResource.getPermissionRoles();
    assertEquals( mockWrapper, testWrapper );
  }

  @Test
  public void testGetAdminRole() {
    String adminRole = "adminRole";
    doReturn( adminRole ).when( userRoleListServiceMock ).getAdminRole();

    String result = userRoleListResource.getAdminRole();
    assertEquals( adminRole, result );
  }
}
