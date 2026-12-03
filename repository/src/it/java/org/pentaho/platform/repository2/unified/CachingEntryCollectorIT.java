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

package org.pentaho.platform.repository2.unified;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.io.FileUtils;
import org.apache.jackrabbit.core.security.authorization.acl.CachingPentahoEntryCollector;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.SimpleMapCacheManager;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * Runs authorization checks with the caching ACL entry collector on, as shipped
 * (<code>system.cachingEntryCollector=true</code>). The other repository ITs share a context in which no system
 * config is present, so they run with the non-caching collector.
 */
@RunWith( SpringJUnit4ClassRunner.class )
@ContextConfiguration( inheritLocations = false, locations = { "classpath:/repository.spring.xml",
  "classpath:/repository-test-override.spring.xml", "classpath:/repository-caching-acl-override.spring.xml" } )
@SuppressWarnings( "nls" )
public class CachingEntryCollectorIT extends DefaultUnifiedRepositoryBase {

  private static final ICacheManager CACHE_MANAGER = new SessionKeyedCacheManager();

  private static final List<IPentahoObjectRegistration> REGISTRATIONS = new ArrayList<>();

  public CachingEntryCollectorIT() throws Exception {
    super();
  }

  /** Runs before the Spring context starts the repository, which reads both settings once. */
  @BeforeClass
  public static void turnOnCachingEntryCollector() throws Exception {
    FileUtils.deleteDirectory( new File( "/tmp/repository-future/jackrabbit-test-caching-acl" ) );
    ISystemConfig systemConfig = mock( ISystemConfig.class );
    when( systemConfig.getProperty( anyString() ) ).thenReturn( null );
    when( systemConfig.getProperty( "system.cachingEntryCollector" ) ).thenReturn( "true" );
    REGISTRATIONS.add( PentahoSystem.registerObject( systemConfig, ISystemConfig.class ) );
    REGISTRATIONS.add( PentahoSystem.registerObject( CACHE_MANAGER, ICacheManager.class ) );
  }

  /** PentahoSystem is static: keep these settings out of the shared context other ITs start after this class. */
  @AfterClass
  public static void removeRegistrations() {
    REGISTRATIONS.forEach( IPentahoObjectRegistration::remove );
    REGISTRATIONS.clear();
  }

  @Override
  @Before
  public void setUp() throws Exception {
    super.setUp();
    IRepositoryVersionManager versionManager = mock( IRepositoryVersionManager.class );
    when( versionManager.isVersioningEnabled( anyString() ) ).thenReturn( false );
    when( versionManager.isVersionCommentEnabled( anyString() ) ).thenReturn( false );
    JcrRepositoryFileUtils.setRepositoryVersionManager( versionManager );
  }

  /**
   * Revoking a user's access on a folder must apply to files inside it that the user already read in their current
   * (still logged-in) session, not only to new sessions. The entry cache is kept per Pentaho session and keyed by the
   * node that was checked, so a file that inherits its folder's ACL is cached under the file's own id.
   */
  @Test
  public void testRevokedFolderAccessAppliesToOpenSession() throws Exception {
    loginAsSysTenantAdmin();
    ITenant tenantAcme =
      tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName, tenantAuthenticatedRoleName,
        ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( tenantAcme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, tenantAcme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    userRoleDao.createUser( tenantAcme, USERNAME_SUZY, PASSWORD, "", null );
    userRoleDao.createUser( tenantAcme, USERNAME_TIFFANY, PASSWORD, "", null );

    // tiffany shares a folder with suzy; the file in it inherits the folder's ACL
    login( USERNAME_TIFFANY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );
    RepositoryFile tiffanyHome = repo.getFile( ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_TIFFANY ) );
    RepositoryFile shared =
      repo.createFolder( tiffanyHome.getId(), new RepositoryFile.Builder( "shared" ).folder( true ).build(), null );
    final String filePath = createSampleFile( shared.getPath(), "report.sample", "x", true, 1 ).getPath();
    RepositoryFileSid suzySid = new RepositoryFileSid( userNameUtils.getPrincipleId( tenantAcme, USERNAME_SUZY ) );
    repo.updateAcl( new RepositoryFileAcl.Builder( repo.getAcl( shared.getId() ) ).entriesInheriting( false )
      .ace( suzySid, RepositoryFilePermission.READ ).build() );

    // suzy reads the file, then stays logged in
    login( USERNAME_SUZY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );
    IPentahoSession suzySession = PentahoSessionHolder.getSession();
    Authentication suzyAuth = SecurityContextHolder.getContext().getAuthentication();
    assertNotNull( repo.getFile( filePath ) );
    if ( isJackrabbit2() ) {
      // Oak (-Poak-its) has no entry cache: there the test checks that the revoke applies to the open session
      assertNotNull( "the caching entry collector is not in use",
        CACHE_MANAGER.getFromSessionCache( suzySession, CachingPentahoEntryCollector.ENTRY_COLLECTOR ) );
    }

    // tiffany takes the share back
    login( USERNAME_TIFFANY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );
    repo.updateAcl( new RepositoryFileAcl.Builder( repo.getAcl( shared.getId() ) ).clearAces()
      .entriesInheriting( false ).build() );

    // a new suzy session is denied (login() names sessions after the user, so give this one its own id)
    login( USERNAME_SUZY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );
    StandaloneSession newSession = new StandaloneSession( USERNAME_SUZY, USERNAME_SUZY + "-second-login" );
    newSession.setAuthenticated( tenantAcme.getId(), USERNAME_SUZY );
    newSession.setAttribute( IPentahoSession.TENANT_ID_KEY, tenantAcme.getId() );
    PentahoSessionHolder.setSession( newSession );
    assertNull( "the revoke did not take effect at all", repo.getFile( filePath ) );

    // and so is the session that read the file before the revoke
    PentahoSessionHolder.setSession( suzySession );
    SecurityContextHolder.getContext().setAuthentication( suzyAuth );
    assertNull( "file still readable in the session that read it before access was revoked",
      repo.getFile( filePath ) );
  }

  /**
   * Taking a logical role away from a runtime role must apply to sessions that are already open. Logical roles grant
   * "magic" ACEs (administerSecurity gives full access to the tenant), which the entry cache stores with the rest of a
   * node's entries, so a binding change has to clear it just as an ACL change does.
   */
  @Test
  public void testRemovedRoleBindingAppliesToOpenSession() throws Exception {
    loginAsSysTenantAdmin();
    ITenant tenantAcme =
      tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName, tenantAuthenticatedRoleName,
        ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( tenantAcme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, tenantAcme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    userRoleDao.createUser( tenantAcme, USERNAME_TIFFANY, PASSWORD, "", null );
    userRoleDao.createUser( tenantAcme, USERNAME_PAT, PASSWORD, "", null );
    userRoleDao.createRole( tenantAcme, "auditors", "", new String[] { USERNAME_PAT } );
    roleBindingDao.setRoleBindings( tenantAcme, "auditors", Arrays.asList( AdministerSecurityAction.NAME ) );

    // a file only tiffany can read, through her home folder's ACL
    login( USERNAME_TIFFANY, tenantAcme, new String[] { tenantAuthenticatedRoleName } );
    final String filePath =
      createSampleFile( ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_TIFFANY ), "private.sample", "x", true,
        1 ).getPath();

    // pat can read it only through the auditors role's administerSecurity binding, and stays logged in
    login( USERNAME_PAT, tenantAcme, new String[] { tenantAuthenticatedRoleName, "auditors" } );
    IPentahoSession patSession = PentahoSessionHolder.getSession();
    Authentication patAuth = SecurityContextHolder.getContext().getAuthentication();
    assertNotNull( "administerSecurity did not grant access, so this test proves nothing", repo.getFile( filePath ) );

    // the admin takes administerSecurity away from auditors
    login( USERNAME_ADMIN, tenantAcme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    roleBindingDao.setRoleBindings( tenantAcme, "auditors", Collections.<String>emptyList() );

    PentahoSessionHolder.setSession( patSession );
    SecurityContextHolder.getContext().setAuthentication( patAuth );
    assertNull( "file still readable in a session opened before the role binding was removed",
      repo.getFile( filePath ) );
  }

  /**
   * Keeps session-cache keys the way the shipped cache manager does (<code>sessionId + "\t" + key</code>, listed by
   * <code>getAllKeysFromRegionCache(SESSION)</code>), which is what the entry collector's invalidation looks for. The
   * fallback <code>SimpleMapCacheManager</code> stores them differently, so invalidation would never match.
   */
  private static class SessionKeyedCacheManager extends SimpleMapCacheManager {
    private final Map<Object, Object> sessionRegion = new ConcurrentHashMap<>();

    private static String key( IPentahoSession session, String key ) {
      return session.getId() + "\t" + key;
    }

    @Override public void putInSessionCache( IPentahoSession session, String key, Object value ) {
      sessionRegion.put( key( session, key ), value );
    }

    @Override public Object getFromSessionCache( IPentahoSession session, String key ) {
      return sessionRegion.get( key( session, key ) );
    }

    @Override public void removeFromSessionCache( IPentahoSession session, String key ) {
      sessionRegion.remove( key( session, key ) );
    }

    @Override public void killSessionCache( IPentahoSession session ) {
      sessionRegion.keySet().removeIf( k -> k.toString().startsWith( session.getId() + "\t" ) );
    }

    @Override public Set getAllKeysFromRegionCache( String region ) {
      return SESSION.equals( region ) ? sessionRegion.keySet() : super.getAllKeysFromRegionCache( region );
    }

    @Override public Object getFromRegionCache( String region, Object key ) {
      return SESSION.equals( region ) ? sessionRegion.get( key ) : super.getFromRegionCache( region, key );
    }
  }

  private boolean isJackrabbit2() {
    return !"Apache Jackrabbit Oak".equals( testJcrTemplate.execute(
      session -> session.getRepository().getDescriptor( javax.jcr.Repository.REP_NAME_DESC ) ) );
  }
}
