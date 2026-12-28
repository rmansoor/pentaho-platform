/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources.services;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.AccountChange;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.core.system.SystemSessions;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.plugin.services.importer.UserImportPaths;
import org.pentaho.platform.repository2.userroledao.jackrabbit.security.DefaultPentahoPasswordEncoder;
import org.pentaho.platform.security.userroledao.UserAccountChangeInterceptor;
import org.pentaho.platform.web.http.api.resources.User;
import org.springframework.aop.framework.ProxyFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CWBA-836: the REST services and user import change accounts through the user and role store, so the account-change
 * listeners hear about those changes too.
 */
public class UserAccountChangePathsTest {

  static final class Recorder implements IUserAccountListener {
    final List<AccountChange> heard = new CopyOnWriteArrayList<>();

    @Override
    public void accountChanged( AccountChange change ) {
      heard.add( change );
    }

    String said() {
      List<String> out = new ArrayList<>();
      heard.forEach( c -> out.add( c.getChange() + ":" + c.getUser() + ":" + ( c.getActor() == null ? "-" : c.getActor() )
        + ( c.isOwn() ? ":own" : "" ) ) );
      return String.join( ",", out );
    }
  }

  private Recorder recorder;
  private IUserRoleDao target;
  private UserRoleDaoService rest;

  @Before
  public void setUp() throws java.io.IOException {
    org.pentaho.platform.engine.security.UserAccountChanges.useCountFile(
      java.nio.file.Files.createTempDirectory( "account-changes" ).resolve( "count" ) );
    PentahoSystem.init();
    // runs the work the way the real runAsSystem does for sessions: in a marked system session that keeps the caller
    ISecurityHelper helper = mock( ISecurityHelper.class );
    try {
      when( helper.runAsSystem( any() ) ).thenAnswer( inv -> {
        IPentahoSession caller = PentahoSessionHolder.getSession();
        PentahoSessionHolder.setSession( SystemSessions.markFor( new StandaloneSession( "admin" ), caller ) );
        try {
          return ( (java.util.concurrent.Callable<?>) inv.getArgument( 0 ) ).call();
        } finally {
          PentahoSessionHolder.setSession( caller );
        }
      } );
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
    SecurityHelper.setMockInstance( helper );
    recorder = new Recorder();
    PentahoSystem.registerObject( recorder );

    target = mock( IUserRoleDao.class );
    ProxyFactory f = new ProxyFactory( target );
    f.setInterfaces( IUserRoleDao.class );
    f.addAdvice( new UserAccountChangeInterceptor() );
    PentahoSystem.registerObject( f.getProxy(), IUserRoleDao.class );

    Properties props = new Properties();
    props.setProperty( UserRoleDaoService.PUC_USER_PASSWORD_LENGTH, "0" );
    props.setProperty( UserRoleDaoService.PUC_USER_PASSWORD_REQUIRE_SPECIAL_CHARACTER, "false" );
    IConfiguration config = mock( IConfiguration.class );
    try {
      when( config.getProperties() ).thenReturn( props );
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
    ISystemConfig sysConfig = mock( ISystemConfig.class );
    when( sysConfig.getConfiguration( "security" ) ).thenReturn( config );
    rest = new UserRoleDaoService();
    rest.setSystemConfig( sysConfig );
  }

  @After
  public void tearDown() {
    org.pentaho.platform.engine.security.UserAccountChanges.useCountFile( null );
    PentahoSessionHolder.removeSession();
    PentahoSystem.clearObjectFactory();
    PentahoSystem.shutdown();
  }

  private void signedInAs( String name, boolean administrator ) {
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.getName() ).thenReturn( name );
    PentahoSessionHolder.setSession( session );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( administrator );
    PentahoSystem.registerObject( policy );
  }

  private void userWithPassword( String name, String password ) {
    IPentahoUser u = mock( IPentahoUser.class );
    when( u.getUsername() ).thenReturn( name );
    when( u.getPassword() ).thenReturn( new DefaultPentahoPasswordEncoder().encode( password ) );
    doReturn( u ).when( target ).getUser( nullable( ITenant.class ), eq( name ) );
  }

  @Test
  public void anAdministratorsPasswordResetOverRestFires() throws Exception {
    signedInAs( "admin", true );
    userWithPassword( "ana", "old" );
    rest.updatePassword( new User( "ana", "brand-new" ) );
    assertEquals( "PASSWORD_SET:ana:admin", recorder.said() );
  }

  @Test
  public void aUsersOwnPasswordChangeOverRestIsMarkedOwn() throws Exception {
    signedInAs( "ana", false );
    userWithPassword( "ana", "old" );
    rest.changeUserPassword( "ana", "brand-new", "old" );
    assertEquals( "PASSWORD_SET:ana:ana:own", recorder.said() );
  }

  @Test
  public void rolesGivenOverRestFire() throws Exception {
    signedInAs( "admin", true );
    when( target.getUserRoles( nullable( ITenant.class ), eq( "ana" ) ) ).thenReturn( new ArrayList<>() );
    rest.assignRolesToUser( "ana", "Power User" );
    assertEquals( "ROLES_CHANGED:ana:admin", recorder.said() );
  }

  @Test
  public void userImportFiresForNewAndOverwrittenUsers() throws Exception {
    // an import runs as the platform: no user behind it, so the changes count as an administrator's
    PentahoSessionHolder.removeSession();
    String said = UserImportPaths.importTwoUsersOneExisting( target );
    assertTrue( said, said.isEmpty() );
    assertEquals( "CREATED:bo:-,ROLES_CHANGED:cy:-,PASSWORD_SET:cy:-", recorder.said() );
    assertFalse( recorder.heard.get( 0 ).isOwn() );
  }
}
