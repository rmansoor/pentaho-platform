/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.jackrabbit.security;

import org.apache.jackrabbit.api.security.principal.GroupPrincipal;
import org.junit.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.security.Principal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SpringSecurityRolePrincipalTest {

  @Test
  public void isAGroupPrincipal() {
    Object role = new SpringSecurityRolePrincipal( "Administrator" );
    assertTrue( role instanceof GroupPrincipal );
    assertTrue( role instanceof Principal );
  }

  @Test
  public void nameEqualsHashAndToStringFollowTheName() {
    SpringSecurityRolePrincipal a = new SpringSecurityRolePrincipal( "Authenticated" );
    SpringSecurityRolePrincipal b = new SpringSecurityRolePrincipal( new SimpleGrantedAuthority( "Authenticated" ) );
    assertEquals( "Authenticated", a.getName() );
    assertEquals( a, b );
    assertEquals( a.hashCode(), b.hashCode() );
    assertNotEquals( a, new SpringSecurityRolePrincipal( "Other" ) );
    assertNotEquals( a, null );
    assertNotEquals( a, "Authenticated" );
    assertEquals( "SpringSecurityRolePrincipal[name=Authenticated]", a.toString() );
  }

  @Test
  public void membershipMethodsBehaveAsBefore() {
    SpringSecurityRolePrincipal role = new SpringSecurityRolePrincipal( "r" );
    Principal user = () -> "u";
    try {
      role.isMember( user );
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    try {
      role.members();
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    try {
      role.addMember( user );
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    try {
      role.removeMember( user );
      fail();
    } catch ( UnsupportedOperationException expected ) {
      // as before
    }
    assertFalse( role.equals( user ) );
  }
}
