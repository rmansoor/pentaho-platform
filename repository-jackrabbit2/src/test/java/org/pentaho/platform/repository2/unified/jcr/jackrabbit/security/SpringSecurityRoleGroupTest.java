/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.jackrabbit.security;

import org.apache.jackrabbit.api.security.principal.GroupPrincipal;
import org.junit.Test;

import java.security.Principal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SpringSecurityRoleGroupTest {

  @Test
  public void isAnAclGroupAndAGroupPrincipalWithTheSameName() {
    Object role = new SpringSecurityRoleGroup( "Administrator" );
    assertTrue( role instanceof java.security.acl.Group );
    assertTrue( role instanceof GroupPrincipal );
    assertTrue( role instanceof SpringSecurityRolePrincipal );
    assertEquals( "Administrator", ( (Principal) role ).getName() );
  }

  @Test
  public void equalsAPlainRolePrincipalOfTheSameName() {
    SpringSecurityRoleGroup group = new SpringSecurityRoleGroup( "r" );
    SpringSecurityRolePrincipal plain = new SpringSecurityRolePrincipal( "r" );
    assertEquals( plain, group );
    assertEquals( group, plain );
    assertEquals( plain.hashCode(), group.hashCode() );
  }

  @Test
  public void membersBehaveAsBefore() {
    java.security.acl.Group group = new SpringSecurityRoleGroup( "r" );
    Principal user = () -> "u";
    try {
      group.isMember( user );
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    try {
      group.members();
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    try {
      group.addMember( user );
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    try {
      group.removeMember( user );
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
  }

  @Test
  public void sameNameRoleAndUserStayApart() {
    Principal role = new SpringSecurityRoleGroup( "dev" );
    Principal user = new org.apache.jackrabbit.core.security.principal.PrincipalImpl( "dev" );
    assertTrue( role instanceof java.security.acl.Group );
    assertTrue( !( user instanceof java.security.acl.Group ) );
    assertTrue( !( user instanceof GroupPrincipal ) );
    assertTrue( !role.equals( user ) );
    assertTrue( !user.equals( role ) );
  }
}
