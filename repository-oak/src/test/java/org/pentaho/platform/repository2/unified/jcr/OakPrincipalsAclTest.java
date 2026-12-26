/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr;

import org.apache.jackrabbit.api.security.principal.GroupPrincipal;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login.PentahoPrincipals;
import org.pentaho.platform.repository2.unified.jcr.jackrabbit.security.SpringSecurityRolePrincipal;

import javax.jcr.Session;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.Privilege;
import java.security.Principal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Oak's role and user principals with the same name stay apart in the ACE-to-sid conversion. */
public class OakPrincipalsAclTest {

  private JcrRepositoryFileAclDao dao;
  private Session session;

  @Before
  public void setUp() {
    setStatic( "userNameUtils", resolver() );
    setStatic( "roleNameUtils", resolver() );
    dao = new JcrRepositoryFileAclDao( null, null, null );
    session = mock( Session.class );
    try {
      when( session.getNamespaceURI( "jcr" ) ).thenReturn( "http://www.jcp.org/jcr/1.0" );
    } catch ( javax.jcr.RepositoryException e ) {
      throw new IllegalStateException( e );
    }
  }

  @After
  public void tearDown() {
    setStatic( "userNameUtils", null );
    setStatic( "roleNameUtils", null );
  }

  private static ITenantedPrincipleNameResolver resolver() {
    ITenantedPrincipleNameResolver r = mock( ITenantedPrincipleNameResolver.class );
    when( r.getPrincipleName( anyString() ) ).thenAnswer( i -> i.getArgument( 0 ) );
    return r;
  }

  private static void setStatic( String field, Object value ) {
    try {
      java.lang.reflect.Field f = JcrTenantUtils.class.getDeclaredField( field );
      f.setAccessible( true );
      f.set( null, value );
    } catch ( ReflectiveOperationException e ) {
      throw new IllegalStateException( e );
    }
  }

  private static AccessControlEntry ace( Principal p ) {
    AccessControlEntry e = mock( AccessControlEntry.class );
    when( e.getPrincipal() ).thenReturn( p );
    Privilege read = mock( Privilege.class );
    when( read.getName() ).thenReturn( "jcr:read" );
    when( e.getPrivileges() ).thenReturn( new Privilege[] { read } );
    return e;
  }

  @Test
  public void oakRoleIsAGroupPrincipalAndARolePrincipal() {
    Principal role = new PentahoPrincipals.Role( "dev" );
    assertTrue( role instanceof GroupPrincipal );
    assertTrue( role instanceof SpringSecurityRolePrincipal );
    Principal user = new PentahoPrincipals.User( "dev" );
    assertFalse( user instanceof GroupPrincipal );
  }

  @Test
  public void sameNameOakRoleAndUserStayApart() throws Exception {
    Principal role = new PentahoPrincipals.Role( "dev" );
    Principal user = new PentahoPrincipals.User( "dev" );
    assertFalse( role.equals( user ) );
    assertFalse( user.equals( role ) );

    RepositoryFileAce roleAce = dao.toAce( session, ace( role ) );
    RepositoryFileAce userAce = dao.toAce( session, ace( user ) );
    assertEquals( RepositoryFileSid.Type.ROLE, roleAce.getSid().getType() );
    assertEquals( RepositoryFileSid.Type.USER, userAce.getSid().getType() );
    assertNotEquals( roleAce.getSid(), userAce.getSid() );
  }
}
