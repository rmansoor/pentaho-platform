/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.crosswalkdata.platform.repository.oak.OakRepositoryBackend;
import com.crosswalkdata.platform.repository.oak.OakTestSessions;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoAuthenticationConfiguration;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoPrincipalSource;
import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.jackrabbit.api.security.JackrabbitAccessControlList;
import org.apache.jackrabbit.api.security.user.Group;
import org.apache.jackrabbit.api.security.user.User;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils;
import org.apache.jackrabbit.oak.Oak;
import org.apache.jackrabbit.oak.jcr.Jcr;
import org.apache.jackrabbit.oak.plugins.document.DocumentNodeStore;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBDocumentNodeStoreBuilder;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBOptions;
import org.apache.jackrabbit.oak.security.internal.SecurityProviderBuilder;
import org.apache.jackrabbit.oak.spi.security.ConfigurationParameters;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl;
import org.apache.jackrabbit.oak.spi.security.user.UserConfiguration;
import org.apache.jackrabbit.oak.spi.security.user.UserConstants;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.jcr.Node;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Two cluster nodes on one document store (one H2 database). The users and groups are changed on node 1; node 2
 * holds a pooled session of the user. Node 2 must stop handing out that session within a few seconds.
 * <p>
 * Node 1 is a plain Oak repository on the same store, not a platform backend: whatever node 2 does, it can only have
 * learned of the change from the shared store.
 */
@SuppressWarnings( "nls" )
public class ClusterUserChangeTest {

  private static final String TOKEN = "ZchBOvP8q9FQ";

  private static final String SUZY = "suzy-/pentaho/acme";

  private static final String FINANCE = "Finance_/pentaho/acme";

  private static final String AUTHENTICATED = "Authenticated_/pentaho/acme";

  private static final String PREFIX = "pho_";

  /** How long node 2 may take: the document store's background read is 1 s; this leaves room for a slow machine. */
  private static final long BOUND_MS = 10_000;

  /** The users' roles as the platform's user details would give them (fresh, once their cache forgot the user). */
  private final Map<String, Set<String>> roles = new ConcurrentHashMap<>();

  private OakRepositoryBackend node2;

  private DocumentNodeStore node1Store;

  private Repository node1;

  private GuavaCachePoolPentahoJcrSessionFactory node2Pool;

  @Before
  public void setUp() throws Exception {
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-cluster-users-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );

    node2 = new OakRepositoryBackend();
    node2.setDataSource( ds );
    node2.setTablePrefix( PREFIX );
    node2.setClusterId( 2 );
    node2.setPrincipalSource( new PentahoPrincipalSource() {
      @Override
      public Kind kind( String name ) {
        return roles.containsKey( name ) ? Kind.USER : name.contains( "_/" ) ? Kind.ROLE : Kind.UNKNOWN;
      }

      @Override
      public Set<String> roles( String user ) {
        return roles.getOrDefault( user, Set.of() );
      }
    } );
    node2.setPreAuthenticationTokens( TOKEN );
    Repository repository2 = node2.start();
    node2Pool = new GuavaCachePoolPentahoJcrSessionFactory( repository2, null );
    // node 2's start-up content reaches other nodes with its next background write (1 s): node 1 must start on it
    Thread.sleep( 3_000 );

    node1Store = RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder()
      .setRDBConnection( ds, new RDBOptions().tablePrefix( PREFIX ) ).setClusterId( 1 ).build();
    ConfigurationParameters users = ConfigurationParameters.of( Map.of(
      UserConstants.PARAM_USER_PATH, OakRepositoryBackend.JACKRABBIT2_USERS_PATH,
      UserConstants.PARAM_GROUP_PATH, OakRepositoryBackend.JACKRABBIT2_GROUPS_PATH ) );
    node1 = new Jcr( new Oak( node1Store ) ).with( SecurityProviderBuilder.newBuilder()
      .with( ConfigurationParameters.of( UserConfiguration.NAME, users ) ).build() ).createRepository();

    // on node 1: suzy, in Finance, which alone may read /finance
    roles.put( SUZY, Set.of( AUTHENTICATED, FINANCE ) );
    onNode1( s -> {
      UserManager um = ( (JackrabbitSession) s ).getUserManager();
      User suzy = um.createUser( SUZY, "first-password" );
      Group finance = um.createGroup( FINANCE );
      finance.addMember( suzy );
      s.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
      Node folder = s.getRootNode().addNode( "finance", "nt:unstructured" );
      folder.addNode( "report", "nt:unstructured" );
      s.save();
      return null;
    } );
    Session admin2 = node2.loginAsAdmin();
    try {
      waitFor( "node 2 sees node 1's content", () -> {
        admin2.refresh( false );
        return admin2.nodeExists( "/finance/report" );
      }, 30_000 );
      AccessControlManager acm = admin2.getAccessControlManager();
      JackrabbitAccessControlList list = AccessControlUtils.getAccessControlList( acm, "/finance" );
      for ( AccessControlEntry e : list.getAccessControlEntries() ) {
        list.removeAccessControlEntry( e );
      }
      list.addEntry( new PrincipalImpl( "org.pentaho.jcr:admin-/pentaho/acme:false" ),
        new Privilege[] { acm.privilegeFromName( "jcr:retentionManagement" ) }, true );
      list.addEntry( new PrincipalImpl( FINANCE ), new Privilege[] { acm.privilegeFromName( "jcr:read" ) }, true );
      acm.setPolicy( "/finance", list );
      admin2.save();
    } finally {
      admin2.logout();
    }
    assertTrue( "node 2: the role grants access", canReadOnNode2( SUZY ) );
    assertTrue( "node 2: again, from the pooled session", canReadOnNode2( SUZY ) );
  }

  @After
  public void tearDown() {
    if ( node1 instanceof org.apache.jackrabbit.api.JackrabbitRepository ) {
      ( (org.apache.jackrabbit.api.JackrabbitRepository) node1 ).shutdown();
    }
    if ( node1Store != null ) {
      node1Store.dispose();
    }
    node2.stop();
  }

  private interface Work {
    Object run( Session s ) throws Exception;
  }

  private void onNode1( Work work ) throws Exception {
    Session s = OakTestSessions.system( node1 );
    try {
      work.run( s );
    } finally {
      s.logout();
    }
  }

  private boolean canReadOnNode2( String user ) throws Exception {
    SimpleCredentials creds = new SimpleCredentials( user, "ingnored".toCharArray() );
    creds.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE, TOKEN );
    Session s;
    try {
      s = node2Pool.getSession( creds );
    } catch ( javax.jcr.LoginException e ) {
      return false;
    }
    try {
      return s.nodeExists( "/finance/report" );
    } finally {
      node2Pool.releaseSession( s, true );
    }
  }

  private static long waitFor( String what, Callable<Boolean> condition, long limitMs ) throws Exception {
    long start = System.nanoTime();
    while ( !condition.call() ) {
      if ( ( System.nanoTime() - start ) / 1_000_000 > limitMs ) {
        fail( what + ": not within " + limitMs + " ms" );
      }
      Thread.sleep( 50 );
    }
    return ( System.nanoTime() - start ) / 1_000_000;
  }

  @Test
  public void aRoleTakenAwayOnNode1StopsGrantingOnNode2WithinSeconds() throws Exception {
    roles.put( SUZY, Set.of( AUTHENTICATED ) );
    onNode1( s -> {
      UserManager um = ( (JackrabbitSession) s ).getUserManager();
      ( (Group) um.getAuthorizable( FINANCE ) ).removeMember( um.getAuthorizable( SUZY ) );
      s.save();
      return null;
    } );
    long ms = waitFor( "node 2 stops granting the removed role", () -> !canReadOnNode2( SUZY ), BOUND_MS );
    System.out.println( "role removed on node 1: node 2 denied after " + ms + " ms" );
  }

  @Test
  public void aUserDeletedOnNode1GetsNoSessionOnNode2WithinSeconds() throws Exception {
    roles.remove( SUZY );
    onNode1( s -> {
      ( (JackrabbitSession) s ).getUserManager().getAuthorizable( SUZY ).remove();
      s.save();
      return null;
    } );
    long ms = waitFor( "node 2 refuses the deleted user", () -> !canReadOnNode2( SUZY ), BOUND_MS );
    System.out.println( "user deleted on node 1: node 2 refused after " + ms + " ms" );
  }

  @Test
  public void aRoleGivenOnNode1AppliesOnNode2WithinSeconds() throws Exception {
    // start without the role: taken away on node 1 and seen on node 2
    aRoleTakenAwayOnNode1StopsGrantingOnNode2WithinSeconds();
    assertFalse( canReadOnNode2( SUZY ) );

    roles.put( SUZY, Set.of( AUTHENTICATED, FINANCE ) );
    onNode1( s -> {
      UserManager um = ( (JackrabbitSession) s ).getUserManager();
      ( (Group) um.getAuthorizable( FINANCE ) ).addMember( um.getAuthorizable( SUZY ) );
      s.save();
      return null;
    } );
    long ms = waitFor( "node 2 applies the given role", () -> canReadOnNode2( SUZY ), BOUND_MS );
    System.out.println( "role given on node 1: node 2 granted after " + ms + " ms" );
  }

  @Test
  public void aPasswordSetOnNode1MakesNode2ForgetTheUserWithinSeconds() throws Exception {
    java.util.List<String> forgotten = new java.util.concurrent.CopyOnWriteArrayList<>();
    org.pentaho.platform.api.engine.security.userroledao.UserCaches.Cache recorder =
      new org.pentaho.platform.api.engine.security.userroledao.UserCaches.Cache() {
        @Override
        public void forget( String user ) {
          forgotten.add( user );
        }

        @Override
        public void forgetAll() {
          forgotten.add( "*" );
        }
      };
    org.pentaho.platform.api.engine.security.userroledao.UserCaches.register( recorder );
    try {
      onNode1( s -> {
        ( (User) ( (JackrabbitSession) s ).getUserManager().getAuthorizable( SUZY ) ).changePassword( "second" );
        s.save();
        return null;
      } );
      long ms = waitFor( "node 2 tells its user caches", () -> forgotten.contains( SUZY ), BOUND_MS );
      System.out.println( "password set on node 1: node 2 forgot the user after " + ms + " ms" );
      assertFalse( "a password change is one user's, not everyone's", forgotten.contains( "*" ) );
    } finally {
      org.pentaho.platform.api.engine.security.userroledao.UserCaches.unregister( recorder );
    }
  }
}
