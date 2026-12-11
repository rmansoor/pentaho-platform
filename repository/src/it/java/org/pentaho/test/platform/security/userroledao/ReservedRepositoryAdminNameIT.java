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

package org.pentaho.test.platform.security.userroledao;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.engine.security.userroledao.AlreadyExistsException;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.unified.DefaultUnifiedRepositoryBase;
import org.pentaho.platform.api.repository2.unified.IRepositoryDefaultAclHandler;
import org.pentaho.platform.repository2.unified.IRepositoryFileDao;
import org.pentaho.platform.repository2.unified.jcr.ILockHelper;
import org.pentaho.platform.security.userroledao.jackrabbit.JcrUserRoleDao;
import org.pentaho.platform.security.userroledao.jackrabbit.UserManagerProvider;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.security.core.userdetails.cache.NullUserCache;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * CWBA-366 (follow-up to CWBA-183): the repository admin's name can't be given to a user, checked on the real
 * {@link JcrUserRoleDao} the server wires (the other ITs use MockUserRoleDao). It runs on Jackrabbit 2 here and on Oak
 * under repository-oak's oak-its profile, where the DAO gets Oak's user manager as the server's
 * OakUserRoleDaoConfigurer gives it.
 */
@RunWith( SpringJUnit4ClassRunner.class )
@SuppressWarnings( "nls" )
public class ReservedRepositoryAdminNameIT extends DefaultUnifiedRepositoryBase {

  private static final String OAK_USER_MANAGER_PROVIDER =
    "org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.OakUserManagerProvider";

  private JcrUserRoleDao realDao;

  private final List<IPentahoUser> created = new ArrayList<>();

  private ApplicationContext applicationContext;

  /** Creating a user creates its home folder, which reads one system setting; the ITs have no system config. */
  private IPentahoObjectRegistration systemConfig;

  @Override
  public void setApplicationContext( ApplicationContext applicationContext ) throws BeansException {
    super.setApplicationContext( applicationContext );
    this.applicationContext = applicationContext;
  }

  @Override
  public void setUp() throws Exception {
    super.setUp();
    ISystemConfig config = mock( ISystemConfig.class );
    when( config.getProperty( anyString() ) ).thenReturn( null );
    systemConfig = PentahoSystem.registerObject( config, ISystemConfig.class );
    realDao = new JcrUserRoleDao( (JcrTemplate) applicationContext.getBean( "adminJcrTemplate" ), userNameUtils,
      roleNameUtils, tenantAuthenticatedRoleName, tenantAdminRoleName, repositoryAdminUsername, repositoryFileAclDao,
      (IRepositoryFileDao) applicationContext.getBean( "repositoryFileDao" ), pathConversionHelper,
      (ILockHelper) applicationContext.getBean( "ILockHelper" ),
      (IRepositoryDefaultAclHandler) applicationContext.getBean( "defaultAclHandler" ), new ArrayList<>(),
      new ArrayList<>(), new NullUserCache() );
    UserManagerProvider oak = oakUserManagerProvider();
    if ( oak != null ) {
      realDao.setUserManagerProvider( oak );
    }
    loginAsRepositoryAdmin();
  }

  @Override
  @After
  public void tearDown() throws Exception {
    loginAsRepositoryAdmin();
    for ( IPentahoUser user : created ) {
      txnTemplate.execute( status -> {
        realDao.deleteUser( user );
        return null;
      } );
    }
    systemConfig.remove();
    super.tearDown();
  }

  @Test
  public void theRepositoryAdminNameIsRefusedInAnyCase() {
    String name = repositoryAdminUsername;
    for ( String attempt : new String[] { name, name.toUpperCase(), name.toLowerCase(), " " + name + " " } ) {
      try {
        IPentahoUser user = createUser( attempt );
        created.add( user );
        fail( "created a user named \"" + attempt + "\"" );
      } catch ( AlreadyExistsException expected ) {
        assertTrue( expected.getMessage(), expected.getMessage().contains( "reserved" ) );
      }
      assertNull( "\"" + attempt + "\" was stored", getUser( attempt.trim() ) );
    }
  }

  @Test
  public void otherUsersAreStillCreated() {
    IPentahoUser user = createAllowedUser( "cwba366user" );
    created.add( user );
    assertNotNull( user );
    assertEquals( "cwba366user", getUser( "cwba366user" ).getUsername() );
    // a name that only contains the reserved one is not reserved
    IPentahoUser near = createAllowedUser( repositoryAdminUsername + "2" );
    created.add( near );
    assertNotNull( getUser( repositoryAdminUsername + "2" ) );
  }

  /** As the server calls it: through a JCR transaction (userRoleDaoTxn). */
  private IPentahoUser createUser( String name ) {
    return txnTemplate.execute( status -> realDao.createUser( systemTenant, name, PASSWORD, "", new String[ 0 ] ) );
  }

  /**
   * A user the DAO should accept. On Jackrabbit 2 the test repository resolves principals through TestPrincipalProvider,
   * which reads the ITs' MockUserRoleDao, so the user goes there too, or its home folder's ACL can't name it; on Oak
   * principals come from Oak's user manager and the extra entry is harmless. The base class's tear-down removes it.
   */
  private IPentahoUser createAllowedUser( String name ) {
    userRoleDao.createUser( systemTenant, name, PASSWORD, "", new String[ 0 ] );
    return createUser( name );
  }

  private IPentahoUser getUser( String name ) {
    return txnTemplate.execute( status -> realDao.getUser( systemTenant, name ) );
  }

  /** Oak's user manager when this runs under repository-oak, where its class is on the classpath; else null. */
  private static UserManagerProvider oakUserManagerProvider() throws Exception {
    try {
      return (UserManagerProvider) Class.forName( OAK_USER_MANAGER_PROVIDER ).getDeclaredConstructor().newInstance();
    } catch ( ClassNotFoundException jackrabbit2 ) {
      return null;
    }
  }
}
