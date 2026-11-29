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
      } );
  }

  @Test
  public void ownersAreQualifiedWithTheUsersTenant() throws Exception {
    PlatformSessionSupport support = support();
    assertEquals( "tiffany-/pentaho/acme", support.ownerPrincipal( "tiffany", ADMIN ) );
    assertEquals( "tiffany-/pentaho/duff", support.ownerPrincipal( "tiffany-/pentaho/duff", ADMIN ) );
  }

  @Test
  public void magicAcesUseTheBoundLogicalRolesLookedUpOnFirstUse() throws Exception {
    PentahoAccessEvaluator.MagicAceSource magic = support().magicAces( ADMIN,
      new LinkedHashSet<>( Arrays.asList( "Administrator_/pentaho/acme", "everyone" ) ) );
    assertTrue( "nothing looked up while the session is set up", lookups.isEmpty() );

    List<PentahoAce> aces = magic.magicAces( "/pentaho/acme/home/suzy", null );
    assertEquals( "runtime roles, without their tenant and without everyone",
      Arrays.asList( Arrays.asList( "Administrator" ) ), lookups );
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
}
