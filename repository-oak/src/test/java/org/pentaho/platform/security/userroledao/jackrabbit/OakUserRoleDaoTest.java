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

package org.pentaho.platform.security.userroledao.jackrabbit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.nullable;
import static org.mockito.Mockito.when;

import java.util.UUID;

import javax.jcr.Session;
import javax.jcr.SimpleCredentials;

import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.jackrabbit.api.security.user.Authorizable;
import org.apache.jackrabbit.api.security.user.Group;
import org.apache.jackrabbit.api.security.user.User;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoRole;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.mt.ITenantedPrincipleNameResolver;
import org.pentaho.platform.core.mt.Tenant;
import org.pentaho.platform.engine.core.system.TenantUtils;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.platform.OakUserManagerProvider;
import org.pentaho.platform.repository2.userroledao.jackrabbit.security.DefaultPentahoPasswordEncoder;
import org.pentaho.platform.security.userroledao.DefaultTenantedPrincipleNameResolver;
import org.springframework.security.core.userdetails.cache.NullUserCache;

/**
 * Pentaho's user and role DAO on Oak (CWBA-121), as AbstractJcrBackedUserRoleDaoTest exercises it on Jackrabbit 2: the
 * DAO's own create, read, delete and password code, with {@link OakUserManagerProvider} in place of Jackrabbit 2's.
 */
@SuppressWarnings( "nls" )
public class OakUserRoleDaoTest {

  private static final ITenant TENANT = new Tenant( "/pentaho/tenant0", true );

  private OakRepositoryBackend backend;

  private Session admin;

  private AbstractJcrBackedUserRoleDao dao;

  private MockedStatic<TenantUtils> tenantUtils;

  @Before
  public void setUp() throws Exception {
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-dao-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    admin = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( backend.start() );

    ITenantedPrincipleNameResolver users = new DefaultTenantedPrincipleNameResolver();
    ITenantedPrincipleNameResolver roles =
      new DefaultTenantedPrincipleNameResolver( DefaultTenantedPrincipleNameResolver.ALTERNATE_DELIMETER );
    dao = mock( AbstractJcrBackedUserRoleDao.class );
    doCallRealMethod().when( dao ).setUserManagerProvider( any() );
    doCallRealMethod().when( dao ).setTenantedUserNameUtils( any() );
    doCallRealMethod().when( dao ).setTenantedRoleNameUtils( any() );
    doCallRealMethod().when( dao ).setUserDetailsCache( any() );
    doCallRealMethod().when( dao ).initUserCache();
    doCallRealMethod().when( dao ).initUserDetailsCache();
    doCallRealMethod().when( dao ).getUserCache();
    doCallRealMethod().when( dao ).setUseJackrabbitUserCache( nullable( boolean.class ) );
    doCallRealMethod().when( dao ).isUseJackrabbitUserCache();
    doCallRealMethod().when( dao ).createUser( any( Session.class ), any(), any(), any(), any(), any() );
    doCallRealMethod().when( dao ).isRepositoryAdminUsername( any() );
    doCallRealMethod().when( dao ).getUser( any( Session.class ), any(), any() );
    doCallRealMethod().when( dao ).deleteUser( any( Session.class ), any() );
    doCallRealMethod().when( dao ).setPassword( any( Session.class ), any(), any(), any() );
    doCallRealMethod().when( dao ).convertToPentahoUser( any() );
    doCallRealMethod().when( dao ).createRole( any( Session.class ), any(), any(), any(), any() );
    doCallRealMethod().when( dao ).getRole( any( Session.class ), any(), any() );
    doCallRealMethod().when( dao ).setRoleMembers( any( Session.class ), any(), any(), any() );
    doCallRealMethod().when( dao ).setUserDescription( any( Session.class ), any(), any(), any() );
    when( dao.createUserHomeFolder( any(), any(), any() ) ).thenReturn( null );
    when( dao.getTenantedUserNameUtils() ).thenReturn( users );
    when( dao.canDeleteUser( any(), any() ) ).thenReturn( true );

    // constructor-only fields (a mock skips the constructor)
    dao.tenantAdminRoleName = "Administrator";
    dao.authenticatedRoleName = "Authenticated";
    dao.repositoryAdminUsername = "pentahoRepoAdmin";
    dao.setUserManagerProvider( new OakUserManagerProvider() );
    dao.setTenantedUserNameUtils( users );
    dao.setTenantedRoleNameUtils( roles );
    dao.setUserDetailsCache( new NullUserCache() );
    dao.initUserCache();
    dao.initUserDetailsCache();
    dao.setUseJackrabbitUserCache( false );

    tenantUtils = mockStatic( TenantUtils.class );
    tenantUtils.when( () -> TenantUtils.isAccessibleTenant( any() ) ).thenReturn( true );
  }

  @After
  public void tearDown() {
    tenantUtils.close();
    admin.logout();
    backend.stop();
  }

  @Test
  public void createsReadsAndDeletesUsersInTheTenantsFolder() throws Exception {
    String hash = new DefaultPentahoPasswordEncoder().encodePassword( "secret", null );
    IPentahoUser created = dao.createUser( admin, TENANT, "suzy", hash, "Suzy", new String[ 0 ] );
    assertNotNull( created );
    assertEquals( "suzy", created.getUsername() );
    assertEquals( created, dao.getUser( admin, TENANT, "suzy" ) );

    Authorizable stored = ( (JackrabbitSession) admin ).getUserManager().getAuthorizable( "suzy-/pentaho/tenant0" );
    assertTrue( "where Jackrabbit 2 kept the tenant's users: " + stored.getPath(),
      stored.getPath().startsWith( OakRepositoryBackend.JACKRABBIT2_USERS_PATH + "/pentaho/tenant0/" ) );

    dao.deleteUser( admin, created );
    assertNull( dao.getUser( admin, TENANT, "suzy" ) );
  }

  /** CWBA-183: Oak would log a user of the repository admin's name in as its admin principal; no user may have it. */
  @Test
  public void refusesTheRepositoryAdminNameAsAUserName() throws Exception {
    for ( String name : new String[] { "pentahoRepoAdmin", "PentahoRepoAdmin" } ) {
      try {
        dao.createUser( admin, TENANT, name, "secret", "", new String[ 0 ] );
        org.junit.Assert.fail( "created " + name );
      } catch ( org.pentaho.platform.api.engine.security.userroledao.AlreadyExistsException expected ) {
        assertTrue( expected.getMessage(), expected.getMessage().contains( "reserved" ) );
      }
    }
    assertNull( ( (JackrabbitSession) admin ).getUserManager().getAuthorizable( "pentahoRepoAdmin-/pentaho/tenant0" ) );
    assertNull( ( (JackrabbitSession) admin ).getUserManager().getAuthorizable( "pentahoRepoAdmin" ) );
  }

  @Test
  public void pentahoHashedPasswordsAreKeptAndStillCheck() throws Exception {
    DefaultPentahoPasswordEncoder encoder = new DefaultPentahoPasswordEncoder();
    String hash = encoder.encodePassword( "secret", null );
    IPentahoUser user = dao.createUser( admin, TENANT, "tiffany", hash, "", new String[ 0 ] );
    assertEquals( "Oak keeps a value that is already a hash as it is", hash, user.getPassword() );
    assertTrue( "Pentaho's encoder checks it", encoder.isPasswordValid( user.getPassword(), "secret", null ) );

    String newHash = encoder.encodePassword( "changed", null );
    dao.setPassword( admin, TENANT, "tiffany", newHash );
    IPentahoUser changed = dao.getUser( admin, TENANT, "tiffany" );
    assertEquals( newHash, changed.getPassword() );
    assertTrue( encoder.isPasswordValid( changed.getPassword(), "changed", null ) );

    // BACKLOG-33914, as on Jackrabbit 2: a re-created user gets the new password
    dao.deleteUser( admin, changed );
    IPentahoUser recreated = dao.createUser( admin, TENANT, "tiffany", encoder.encodePassword( "third", null ), "",
      new String[ 0 ] );
    assertNotEquals( changed.getPassword(), recreated.getPassword() );
  }

  /**
   * Jackrabbit 2's user manager saved each change itself and Pentaho relies on it (setPassword, setUserDescription and
   * others never save, and Oak has no XA transaction to commit them): on Oak the changes must land all the same.
   */
  @Test
  public void changesLandWithoutTheCallerSaving() throws Exception {
    DefaultPentahoPasswordEncoder encoder = new DefaultPentahoPasswordEncoder();
    dao.createUser( admin, TENANT, "george", encoder.encodePassword( "one", null ), "old", new String[ 0 ] );
    String newHash = encoder.encodePassword( "two", null );
    dao.setPassword( admin, TENANT, "george", newHash );
    dao.setUserDescription( admin, TENANT, "george", "new" );

    Session fresh = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( admin.getRepository() );
    try {
      User george = (User) ( (JackrabbitSession) fresh ).getUserManager().getAuthorizable( "george-/pentaho/tenant0" );
      assertEquals( "new", george.getProperty( "description" )[ 0 ].getString() );
      assertEquals( newHash, new OakUserManagerProvider().getStoredPassword( george ) );
      assertTrue( encoder.isPasswordValid( newHash, "two", null ) );
    } finally {
      fresh.logout();
    }
  }

  @Test
  public void createsRolesWithMembers() throws Exception {
    dao.createUser( admin, TENANT, "pat", new DefaultPentahoPasswordEncoder().encodePassword( "x", null ), "",
      new String[ 0 ] );
    IPentahoRole role = dao.createRole( admin, TENANT, "editors", "Editors", new String[] { "pat" } );
    assertNotNull( role );
    assertEquals( "editors", role.getName() );

    Group group = (Group) ( (JackrabbitSession) admin ).getUserManager().getAuthorizable( "editors_/pentaho/tenant0" );
    assertTrue( "where Jackrabbit 2 kept the tenant's roles: " + group.getPath(),
      group.getPath().startsWith( OakRepositoryBackend.JACKRABBIT2_GROUPS_PATH + "/pentaho/tenant0/" ) );
    User pat = (User) ( (JackrabbitSession) admin ).getUserManager().getAuthorizable( "pat-/pentaho/tenant0" );
    assertTrue( "pat is a member", group.isMember( pat ) );
  }
}
