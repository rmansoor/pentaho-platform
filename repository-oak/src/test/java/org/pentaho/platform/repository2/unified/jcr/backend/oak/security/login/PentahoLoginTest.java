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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.jcr.LoginException;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;

import org.apache.jackrabbit.api.security.JackrabbitAccessControlList;
import org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;

/**
 * Pentaho's pre-authenticated login on the Oak backend (CWBA-121), with the credentials Pentaho sends
 * (PentahoSessionCredentialsStrategy): the tenant-qualified user, any password, and the token attribute.
 */
@SuppressWarnings( "nls" )
public class PentahoLoginTest {

  private static final String TOKEN = "ZchBOvP8q9FQ";

  private static final String SUZY = "suzy-/pentaho/acme";

  private static final String AUTHENTICATED = "Authenticated_/pentaho/acme";

  private OakRepositoryBackend backend;

  private Repository repository;

  /** Pentaho's users and roles, as Spring Security would report them. */
  private static final class InMemorySource implements PentahoPrincipalSource {
    final Map<String, Set<String>> users = new HashMap<>();

    @Override
    public Kind kind( String name ) {
      if ( users.containsKey( name ) ) {
        return Kind.USER;
      }
      return name.contains( "_/" ) ? Kind.ROLE : Kind.UNKNOWN;
    }

    @Override
    public Set<String> roles( String user ) {
      return users.getOrDefault( user, Collections.emptySet() );
    }
  }

  @Before
  public void setUp() throws Exception {
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-login-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    InMemorySource source = new InMemorySource();
    source.users.put( SUZY, new HashSet<>( Arrays.asList( AUTHENTICATED ) ) );
    backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    backend.setPrincipalSource( source );
    backend.setPreAuthenticationTokens( " other-app ," + TOKEN );
    repository = backend.start();

    // set up as the repository admin, logging in the way Pentaho does (ConstantCredentialsStrategy)
    Session admin = pentahoLogin( OakRepositoryBackend.DEFAULT_ADMIN_ID, TOKEN );
    try {
      admin.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
      admin.getRootNode().addNode( "shared", "nt:unstructured" );
      admin.getRootNode().addNode( "private", "nt:unstructured" );
      admin.save();
      AccessControlManager acm = admin.getAccessControlManager();
      acl( acm, "/shared", "org.pentaho.jcr:admin-/pentaho/acme:false", AUTHENTICATED, "jcr:read" );
      acl( acm, "/private", "org.pentaho.jcr:admin-/pentaho/acme:false", null, null );
      admin.save();
    } finally {
      admin.logout();
    }
  }

  @After
  public void tearDown() {
    backend.stop();
  }

  private Session pentahoLogin( String user, String token ) throws Exception {
    SimpleCredentials creds = new SimpleCredentials( user, "ingnored".toCharArray() );
    creds.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE, token );
    return repository.login( creds );
  }

  @Test
  public void userGetsItsRolesAndPentahoDecisionsApply() throws Exception {
    Session suzy = pentahoLogin( SUZY, TOKEN );
    try {
      assertEquals( SUZY, suzy.getUserID() );
      assertTrue( "readable through the role", suzy.nodeExists( "/shared" ) );
      assertFalse( "nothing grants suzy anything here", suzy.nodeExists( "/private" ) );
    } finally {
      suzy.logout();
    }
  }

  @Test
  public void repositoryAdminHasFullAccess() throws Exception {
    Session admin = pentahoLogin( OakRepositoryBackend.DEFAULT_ADMIN_ID, TOKEN );
    try {
      assertTrue( admin.nodeExists( "/private" ) );
      assertTrue( admin.hasPermission( "/private/x", Session.ACTION_ADD_NODE ) );
    } finally {
      admin.logout();
    }
  }

  @Test
  public void wrongTokenIsRejected() throws Exception {
    expectLoginFailure( () -> pentahoLogin( SUZY, "guess" ) );
    expectLoginFailure( () -> pentahoLogin( OakRepositoryBackend.DEFAULT_ADMIN_ID, "" ) );
  }

  @Test
  public void unknownUserIsRejected() throws Exception {
    expectLoginFailure( () -> pentahoLogin( "mallory-/pentaho/acme", TOKEN ) );
    expectLoginFailure( () -> pentahoLogin( AUTHENTICATED, TOKEN ) );
  }

  @Test
  public void withoutTokenOakLoginApplies() throws Exception {
    // a Pentaho user is not an Oak user: no token, no trust
    expectLoginFailure( () -> repository.login( new SimpleCredentials( SUZY, "ingnored".toCharArray() ) ) );
    // Oak's own admin has no password (CWBA-124): the well-known admin/admin is no way in
    expectLoginFailure( () -> repository.login( new SimpleCredentials( "admin", "admin".toCharArray() ) ) );
  }

  /** Security review: password hashes and other users are for administrators only, as are users in general. */
  @Test
  public void usersAreReadableByAdministratorsOnly() throws Exception {
    Session system = backend.loginAsSystem();
    String path = ( (org.apache.jackrabbit.api.JackrabbitSession) system ).getUserManager()
      .createUser( "tiffany-/pentaho/acme", "secret" ).getPath();
    system.save();
    system.logout();
    Session suzy = pentahoLogin( SUZY, TOKEN );
    try {
      assertFalse( suzy.nodeExists( "/rep:security" ) );
      assertFalse( suzy.nodeExists( path ) );
      assertFalse( suzy.propertyExists( path + "/rep:password" ) );
    } finally {
      suzy.logout();
    }
    Session admin = pentahoLogin( OakRepositoryBackend.DEFAULT_ADMIN_ID, TOKEN );
    try {
      assertTrue( admin.propertyExists( path + "/rep:password" ) );
    } finally {
      admin.logout();
    }
  }

  /** Review of #15: the user store's ACL is enforced on every start, whatever it held (e.g. after a migration). */
  @Test
  public void theUserStoreAclIsEnforcedOnEveryStart() throws Exception {
    Session system = backend.loginAsSystem();
    javax.jcr.security.AccessControlManager acm = system.getAccessControlManager();
    org.apache.jackrabbit.api.security.JackrabbitAccessControlList acl =
      org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils.getAccessControlList( acm,
        "/rep:security" );
    acl.addEntry( org.apache.jackrabbit.oak.spi.security.principal.EveryonePrincipal.getInstance(),
      new javax.jcr.security.Privilege[] { acm.privilegeFromName( javax.jcr.security.Privilege.JCR_READ ) }, true );
    acm.setPolicy( "/rep:security", acl );
    system.save();
    system.logout();
    Session suzy = pentahoLogin( SUZY, TOKEN );
    assertTrue( "everyone may read before the restart", suzy.nodeExists( "/rep:security" ) );
    suzy.logout();

    backend.stop();
    repository = backend.start();
    suzy = pentahoLogin( SUZY, TOKEN );
    try {
      assertFalse( "administrators only again", suzy.nodeExists( "/rep:security" ) );
    } finally {
      suzy.logout();
    }
  }

  /** Security review: no guest (anonymous) sessions, no logins as Oak's own users or with Oak login tokens. */
  @Test
  public void onlyPentahoLoginsAreAccepted() throws Exception {
    expectLoginFailure( () -> repository.login( new javax.jcr.GuestCredentials() ) );
    expectLoginFailure( () -> repository.login( new SimpleCredentials( "anonymous", new char[ 0 ] ) ) );
    expectLoginFailure( () -> repository.login( new javax.jcr.SimpleCredentials( "admin", "admin".toCharArray() ) ) );
    // no credentials outside a system login: no anonymous session through Oak's guest login module (review of #15)
    expectLoginFailure( () -> repository.login() );
    expectLoginFailure( () -> repository.login( (javax.jcr.Credentials) null, null ) );
    // Oak's own system sessions still work (maintenance, the backend itself)
    backend.loginAsSystem().logout();
  }

  /**
   * Review of #15: a JAAS configuration with Oak's guest login module (Oak's documented default chain) must not open
   * an anonymous session for a credential-less login; only Oak's system subject may log in without credentials.
   */
  @Test
  public void aGuestLoginModuleInTheJaasConfigurationOpensNoAnonymousSession() throws Exception {
    javax.security.auth.login.Configuration previous = javax.security.auth.login.Configuration.getConfiguration();
    javax.security.auth.login.Configuration.setConfiguration(
      org.apache.jackrabbit.oak.spi.security.authentication.ConfigurationUtil.getDefaultConfiguration(
        org.apache.jackrabbit.oak.spi.security.ConfigurationParameters.EMPTY ) );
    try {
      expectLoginFailure( () -> repository.login() );
      // a subject that is not the system one does not count either
      javax.security.auth.Subject someone = new javax.security.auth.Subject();
      someone.getPrincipals().add( new org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl( "someone" ) );
      expectLoginFailure( () -> {
        try {
          return javax.security.auth.Subject.doAs( someone,
            (java.security.PrivilegedExceptionAction<javax.jcr.Session>) () -> repository.login() );
        } catch ( java.security.PrivilegedActionException e ) {
          throw e.getException();
        }
      } );
      backend.loginAsSystem().logout();
    } finally {
      javax.security.auth.login.Configuration.setConfiguration( previous );
    }
  }

  /**
   * Security review: Oak's permission store (every ACL's principals and paths) and indexes (identifiers and properties
   * to paths) are not readable by Pentaho sessions; what JCR clients need from /jcr:system still is.
   */
  @Test
  public void oaksInternalContentIsHidden() throws Exception {
    Session suzy = pentahoLogin( SUZY, TOKEN );
    try {
      assertFalse( suzy.nodeExists( "/jcr:system/rep:permissionStore" ) );
      assertFalse( suzy.nodeExists( "/oak:index" ) );
      assertFalse( suzy.nodeExists( "/oak:index/uuid" ) );
      assertTrue( suzy.nodeExists( "/jcr:system/jcr:nodeTypes" ) );
      assertTrue( suzy.nodeExists( "/jcr:system/rep:namespaces" ) );
      assertTrue( "queries still work", suzy.getWorkspace().getQueryManager().createQuery(
        "SELECT * FROM [nt:unstructured] WHERE ISDESCENDANTNODE([/shared]) OR ISSAMENODE([/shared])",
        javax.jcr.query.Query.JCR_SQL2 ).execute().getNodes().hasNext() );
    } finally {
      suzy.logout();
    }
    Session admin = pentahoLogin( OakRepositoryBackend.DEFAULT_ADMIN_ID, TOKEN );
    try {
      assertTrue( admin.nodeExists( "/oak:index" ) );
    } finally {
      admin.logout();
    }
  }

  private interface Login {
    Session run() throws Exception;
  }

  private static void expectLoginFailure( Login login ) throws Exception {
    try {
      login.run().logout();
      fail( "expected the login to fail" );
    } catch ( LoginException expected ) {
      // rejected
    }
  }

  private static void acl( AccessControlManager acm, String path, String metadata, String principal,
                           String privilege ) throws Exception {
    JackrabbitAccessControlList list = AccessControlUtils.getAccessControlList( acm, path );
    for ( AccessControlEntry e : list.getAccessControlEntries() ) {
      list.removeAccessControlEntry( e );
    }
    list.addEntry( new PrincipalImpl( metadata ),
      new Privilege[] { acm.privilegeFromName( "jcr:retentionManagement" ) }, true );
    if ( principal != null ) {
      list.addEntry( new PrincipalImpl( principal ), new Privilege[] { acm.privilegeFromName( privilege ) }, true );
    }
    acm.setPolicy( path, list );
  }
}
