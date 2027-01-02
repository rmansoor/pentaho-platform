/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.security.userroledao.DefaultTenantedPrincipleNameResolver;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.jcr.SimpleCredentials;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

/** The credentials carry the request's roles, so the session pool keeps sessions with other roles apart. */
public class PentahoSessionCredentialsStrategyTest {

  private final PentahoSessionCredentialsStrategy strategy =
    new PentahoSessionCredentialsStrategy( "token", new DefaultTenantedPrincipleNameResolver() );

  @Before
  public void setUp() {
    PentahoSessionHolder.setSession( new StandaloneSession( "suzy" ) );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
    PentahoSessionHolder.removeSession();
  }

  private static void signedInWith( String... roles ) {
    SecurityContextHolder.getContext().setAuthentication( new UsernamePasswordAuthenticationToken( "suzy", null,
      Arrays.stream( roles ).map( SimpleGrantedAuthority::new ).toList() ) );
  }

  private Object roles() {
    return ( (SimpleCredentials) strategy.getCredentials() ).getAttribute(
      PentahoSessionCredentialsStrategy.ATTR_ROLES );
  }

  @Test
  public void theRolesAreTheAuthenticationsInOneOrder() {
    signedInWith( "Finance", "Authenticated" );
    Object first = roles();
    signedInWith( "Authenticated", "Finance" );
    assertEquals( "Authenticated\nFinance", first );
    assertEquals( first, roles() );
  }

  @Test
  public void otherRolesGiveOtherCredentials() {
    signedInWith( "Authenticated", "Finance" );
    Object before = roles();
    signedInWith( "Authenticated" );
    assertNotEquals( before, roles() );
  }

  @Test
  public void noAuthenticationNoRoles() {
    assertNull( roles() );
  }
}
