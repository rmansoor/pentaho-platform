/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.repository2.unified.jcr.jackrabbit.security.SpringSecurityRolePrincipal;

import javax.jcr.Session;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.Privilege;
import java.security.Principal;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class JcrRepositoryFileAclDaoToAceTest {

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

  private static void setStatic( String field, Object value ) {
    try {
      java.lang.reflect.Field f = JcrTenantUtils.class.getDeclaredField( field );
      f.setAccessible( true );
      f.set( null, value );
    } catch ( ReflectiveOperationException e ) {
      throw new IllegalStateException( e );
    }
  }

  private static ITenantedPrincipleNameResolver resolver() {
    ITenantedPrincipleNameResolver r = mock( ITenantedPrincipleNameResolver.class );
    when( r.getPrincipleName( org.mockito.ArgumentMatchers.anyString() ) )
      .thenAnswer( i -> i.getArgument( 0 ) );
    return r;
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
  public void rolePrincipalBecomesRoleSid() throws Exception {
    RepositoryFileAce ace = dao.toAce( session, ace( new SpringSecurityRolePrincipal( "Admin" ) ) );
    assertEquals( RepositoryFileSid.Type.ROLE, ace.getSid().getType() );
    assertEquals( "Admin", ace.getSid().getName() );
  }

  @Test
  public void userPrincipalBecomesUserSid() throws Exception {
    RepositoryFileAce ace = dao.toAce( session, ace( () -> "suzy" ) );
    assertEquals( RepositoryFileSid.Type.USER, ace.getSid().getType() );
    assertEquals( "suzy", ace.getSid().getName() );
  }

  @Test
  public void sameNameRoleAndUserStayApart() throws Exception {
    SpringSecurityRolePrincipal role = new SpringSecurityRolePrincipal( "dev" );
    Principal user = new Principal() {
      @Override public String getName() {
        return "dev";
      }
    };
    RepositoryFileAce roleAce = dao.toAce( session, ace( role ) );
    RepositoryFileAce userAce = dao.toAce( session, ace( user ) );
    assertEquals( RepositoryFileSid.Type.ROLE, roleAce.getSid().getType() );
    assertEquals( RepositoryFileSid.Type.USER, userAce.getSid().getType() );
    assertEquals( "dev", roleAce.getSid().getName() );
    assertEquals( "dev", userAce.getSid().getName() );
    org.junit.Assert.assertNotEquals( roleAce.getSid(), userAce.getSid() );
    org.junit.Assert.assertFalse( role.equals( user ) );
    org.junit.Assert.assertFalse( user.equals( role ) );
  }

  @Test
  public void aclUtilsSameNameRoleAndUserStayApart() throws Exception {
    java.lang.reflect.Method m = JcrRepositoryFileAclUtils.class.getDeclaredMethod( "toAce", Session.class,
      AccessControlEntry.class );
    m.setAccessible( true );
    Principal user = new Principal() {
      @Override public String getName() {
        return "dev";
      }
    };
    RepositoryFileAce roleAce =
      (RepositoryFileAce) m.invoke( null, session, ace( new SpringSecurityRolePrincipal( "dev" ) ) );
    RepositoryFileAce userAce = (RepositoryFileAce) m.invoke( null, session, ace( user ) );
    assertEquals( RepositoryFileSid.Type.ROLE, roleAce.getSid().getType() );
    assertEquals( RepositoryFileSid.Type.USER, userAce.getSid().getType() );
  }
}
