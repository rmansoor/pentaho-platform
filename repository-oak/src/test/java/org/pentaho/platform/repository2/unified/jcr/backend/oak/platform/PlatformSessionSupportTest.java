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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.platform;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAccessEvaluator;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoAce;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.security.PentahoMagicAces;
import org.pentaho.platform.security.userroledao.DefaultTenantedPrincipleNameResolver;

@SuppressWarnings( "nls" )
public class PlatformSessionSupportTest {

  private static final String ADMIN = "admin-/pentaho/acme";

  private final List<List<String>> lookups = new ArrayList<>();

  private PlatformSessionSupport support() throws Exception {
    return new PlatformSessionSupport( PentahoMagicAces.loadRules(), new DefaultTenantedPrincipleNameResolver(),
      new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER ),
      ( tenant, runtimeRoles ) -> {
        lookups.add( new ArrayList<>( runtimeRoles ) );
        return runtimeRoles.contains( "Administrator" )
          ? new HashSet<>( Arrays.asList( "org.pentaho.security.administerSecurity" ) )
          : Collections.emptySet();
      } ) {
      @Override
      protected String currentTenantId() {
        return "/pentaho/acme";
      }
    };
  }

  @Test
  public void ownersAreQualifiedWithTheUsersTenant() throws Exception {
    PlatformSessionSupport support = support();
    assertEquals( "tiffany-/pentaho/acme", support.ownerPrincipal( "tiffany", ADMIN ) );
    assertEquals( "tiffany-/pentaho/duff", support.ownerPrincipal( "tiffany-/pentaho/duff", ADMIN ) );
  }

  @Test
  public void magicAcesUseTheBoundLogicalRolesLookedUpWhenTheSessionIsSetUp() throws Exception {
    PentahoAccessEvaluator.MagicAceSource magic = support().magicAces( ADMIN,
      new LinkedHashSet<>( Arrays.asList( "Administrator_/pentaho/acme", "everyone" ) ) );
    // before any decision, as Jackrabbit 2 did: platform code asking the role binding DAO afterwards finds them
    // cached (CWBA-124)
    assertEquals( "runtime roles, without their tenant and without everyone",
      Arrays.asList( Arrays.asList( "Administrator" ) ), lookups );

    List<PentahoAce> aces = magic.magicAces( "/pentaho/acme/home/suzy", null );
    assertEquals( 1, aces.size() );
    assertEquals( ADMIN, aces.get( 0 ).getPrincipal() );
    assertEquals( Collections.singleton( "jcr:all" ), aces.get( 0 ).getPrivileges() );

    magic.magicAces( "/pentaho/acme/public", null );
    assertEquals( "looked up once per session", 1, lookups.size() );
  }

  @Test
  public void noLogicalRolesNoMagicAces() throws Exception {
    PentahoAccessEvaluator.MagicAceSource magic = support().magicAces( "suzy-/pentaho/acme",
      new LinkedHashSet<>( Arrays.asList( "Authenticated_/pentaho/acme", "everyone" ) ) );
    assertTrue( magic.magicAces( "/pentaho/acme/home/tiffany", null ).isEmpty() );
  }

  /**
   * As PentahoEntryCollector#getRuntimeRoleNames: the thread's Spring Security authorities decide, also for a session
   * set up under another authentication (SecurityHelper#runAsSystem reusing a session bound to the thread).
   */
  @Test
  public void magicAcesFollowTheThreadsAuthentication() throws Exception {
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
      new org.springframework.security.authentication.UsernamePasswordAuthenticationToken( "admin", null,
        Arrays.asList( new org.springframework.security.core.authority.SimpleGrantedAuthority( "Admin" ) ) ) );
    try {
      PentahoAccessEvaluator.MagicAceSource magic = support().magicAces( ADMIN,
        new LinkedHashSet<>( Arrays.asList( "Admin_/pentaho/acme", "everyone" ) ) );
      Object before = magic.version();
      assertTrue( "Admin is bound to nothing", magic.magicAces( "/pentaho/acme/home/suzy", null ).isEmpty() );

      org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
        new org.springframework.security.authentication.UsernamePasswordAuthenticationToken( "admin", null,
          Arrays.asList( new org.springframework.security.core.authority.SimpleGrantedAuthority( "Authenticated" ),
            new org.springframework.security.core.authority.SimpleGrantedAuthority( "Administrator" ) ) ) );
      assertTrue( "another authentication: decisions made before are stale", magic.version() != before );
      List<PentahoAce> aces = magic.magicAces( "/pentaho/acme/home/suzy", null );
      assertEquals( Collections.singleton( "jcr:all" ), aces.get( 0 ).getPrivileges() );
      assertEquals( Arrays.asList( "Authenticated", "Administrator" ), lookups.get( lookups.size() - 1 ) );
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }

  /**
   * Security review: another user's authentication on the thread does not give this session that user's roles
   * (Jackrabbit 2 gave magic ACEs to the current Pentaho user's principal only).
   */
  @Test
  public void anotherUsersAuthenticationDoesNotLendItsRoles() throws Exception {
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
      new org.springframework.security.authentication.UsernamePasswordAuthenticationToken( "tiffany", null,
        Arrays.asList( new org.springframework.security.core.authority.SimpleGrantedAuthority( "Administrator" ) ) ) );
    try {
      PentahoAccessEvaluator.MagicAceSource magic = support().magicAces( "suzy-/pentaho/acme",
        new LinkedHashSet<>( Arrays.asList( "Authenticated_/pentaho/acme", "everyone" ) ) );
      assertTrue( "suzy's session keeps suzy's roles", magic.magicAces( "/pentaho/acme/home/tiffany", null ).isEmpty() );
      assertEquals( Arrays.asList( "Authenticated" ), lookups.get( lookups.size() - 1 ) );
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }
}
