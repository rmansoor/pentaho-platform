/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.core.system.objfac.references.SingletonPentahoObjectReference;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-1229: the roles behind a scheduled run's permission check, asked from a thread whose session is gone. */
public class PluginAccessRolesTest {

  /**
   * Like the real services: the tenant comes from the thread's session, and a failure to read it is logged and
   * answered with the extra roles alone.
   */
  private static final class SessionReadingRoles implements IUserRoleListService {
    @Override
    public List<String> getRolesForUser( ITenant tenant, String user ) {
      List<String> roles = new ArrayList<>( List.of( "Authenticated" ) );
      try {
        PentahoSessionHolder.getSession().getAttribute( "tenant" );
        if ( "pat".equals( user ) ) {
          roles.add( "Report Author" );
        }
      } catch ( IllegalStateException destroyed ) {
        // logged and swallowed by the composite service
      }
      return roles;
    }

    // the rest is not asked
    @Override public List<String> getAllRoles() { return List.of(); }
    @Override public List<String> getSystemRoles() { return List.of(); }
    @Override public List<String> getAllRoles( ITenant t ) { return List.of(); }
    @Override public List<String> getAllUsers() { return List.of(); }
    @Override public List<String> getAllUsers( ITenant t ) { return List.of(); }
    @Override public List<String> getUsersInRole( ITenant t, String r ) { return List.of(); }
  }

  private IPentahoSession before;

  @Before
  public void platform() {
    IRoleAuthorizationPolicyRoleBindingDao bindings = mock( IRoleAuthorizationPolicyRoleBindingDao.class );
    when( bindings.getBoundLogicalRoleNames( anyList() ) ).thenAnswer( a -> {
      List<String> roles = a.getArgument( 0 );
      return roles.contains( "Report Author" ) ? List.of( "reporting.use" ) : List.of();
    } );
    PentahoSystem.registerObject( new com.crosswalkdata.platform.security.SystemSessions.Provider(),
      org.pentaho.platform.api.engine.ISystemSessions.class ); // CWBA-1285
    PentahoSystem.registerObject( new SessionReadingRoles(), IUserRoleListService.class );
    PentahoSystem.registerObject( bindings, IRoleAuthorizationPolicyRoleBindingDao.class );
    PentahoSystem.registerReference( new SingletonPentahoObjectReference.Builder<>( String.class ).object( "admin" )
      .attributes( Collections.singletonMap( "id", "singleTenantAdminUserName" ) ).build() );
    before = PentahoSessionHolder.getSession();
  }

  @After
  public void clear() {
    PentahoSessionHolder.setSession( before );
    SecurityContextHolder.clearContext();
    PentahoSystem.clearObjectFactory();
  }

  @Test
  public void aSessionLeftBehindAndDestroyedDoesNotTakeTheRolesAway() {
    StandaloneSession leftBehind = new StandaloneSession( "someone" );
    leftBehind.destroy();
    PentahoSessionHolder.setSession( leftBehind );

    assertEquals( Set.of( "reporting.use" ), new PluginAccess( List::of ).heldBy( "pat" ) );
    assertSame( "the thread keeps its own session", leftBehind, PentahoSessionHolder.getSession() );
  }

  @Test
  public void aUserWithoutTheRoleStillLacksIt() {
    PentahoSessionHolder.setSession( new StandaloneSession( "someone" ) );
    assertEquals( Set.of(), new PluginAccess( List::of ).heldBy( "suzy" ) );
  }
}
