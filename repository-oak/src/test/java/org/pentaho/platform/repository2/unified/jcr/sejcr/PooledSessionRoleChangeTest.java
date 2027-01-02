/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.crosswalkdata.platform.repository.oak.OakRepositoryBackend;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoAuthenticationConfiguration;
import com.crosswalkdata.platform.repository.oak.security.login.PentahoPrincipalSource;
import com.crosswalkdata.platform.security.UserAccountChanges;
import org.apache.jackrabbit.api.security.JackrabbitAccessControlList;
import org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils;
import org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.security.userroledao.IUserAccountListener.Change;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * One server: a user's roles change while the pool holds a session of theirs for this thread. The next session the
 * pool hands out for that user must have the roles the user has now, not the ones it logged in with.
 */
@SuppressWarnings( "nls" )
public class PooledSessionRoleChangeTest {

  private static final String TOKEN = "ZchBOvP8q9FQ";

  private static final String SUZY = "suzy-/pentaho/acme";

  private static final String FINANCE = "Finance_/pentaho/acme";

  private static final String AUTHENTICATED = "Authenticated_/pentaho/acme";

  private static final String REPORT = "/finance/report";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  /** The users' roles now, as the platform's user details would give them after a change. */
  private final Map<String, Set<String>> roles = new ConcurrentHashMap<>();

  private OakRepositoryBackend backend;

  private GuavaCachePoolPentahoJcrSessionFactory pool;

  @Before
  public void setUp() throws Exception {
    UserAccountChanges.useCountFile( tmp.getRoot().toPath().resolve( "count" ) );
    roles.put( SUZY, Set.of( AUTHENTICATED, FINANCE ) );
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-pool-roles-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    backend.setPrincipalSource( new PentahoPrincipalSource() {
      @Override
      public Kind kind( String name ) {
        return roles.containsKey( name ) ? Kind.USER : name.contains( "_/" ) ? Kind.ROLE : Kind.UNKNOWN;
      }

      @Override
      public Set<String> roles( String user ) {
        return roles.getOrDefault( user, Set.of() );
      }
    } );
    backend.setPreAuthenticationTokens( TOKEN );
    pool = new GuavaCachePoolPentahoJcrSessionFactory( backend.start(), null );
    readableOnlyBy( FINANCE );
  }

  @After
  public void tearDown() {
    backend.stop();
    UserAccountChanges.useCountFile( null );
  }

  private void readableOnlyBy( String role ) throws Exception {
    Session admin = backend.loginAsAdmin();
    try {
      admin.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
      Node folder = admin.getRootNode().addNode( "finance", "nt:unstructured" );
      folder.addNode( "report", "nt:unstructured" );
      admin.save();
      AccessControlManager acm = admin.getAccessControlManager();
      JackrabbitAccessControlList list = AccessControlUtils.getAccessControlList( acm, "/finance" );
      for ( AccessControlEntry e : list.getAccessControlEntries() ) {
        list.removeAccessControlEntry( e );
      }
      // Pentaho's metadata entry: owner admin, not inheriting
      list.addEntry( new PrincipalImpl( "org.pentaho.jcr:admin-/pentaho/acme:false" ),
        new Privilege[] { acm.privilegeFromName( "jcr:retentionManagement" ) }, true );
      list.addEntry( new PrincipalImpl( role ), new Privilege[] { acm.privilegeFromName( "jcr:read" ) }, true );
      acm.setPolicy( "/finance", list );
      admin.save();
    } finally {
      admin.logout();
    }
  }

  /** What one request of the user sees: a session from the pool, given back afterwards. */
  private boolean canRead( String user ) throws Exception {
    SimpleCredentials creds = new SimpleCredentials( user, "ingnored".toCharArray() );
    creds.setAttribute( PentahoAuthenticationConfiguration.DEFAULT_TOKEN_ATTRIBUTE, TOKEN );
    Session s = pool.getSession( creds );
    try {
      return s.nodeExists( REPORT );
    } finally {
      pool.releaseSession( s, true );
    }
  }

  @Test
  public void aRoleTakenAwayNoLongerGrantsAccessOnTheNextRequest() throws Exception {
    assertTrue( "the role grants access", canRead( SUZY ) );
    assertTrue( "and again, from the pooled session", canRead( SUZY ) );

    roles.put( SUZY, Set.of( AUTHENTICATED ) );
    UserAccountChanges.changed( "suzy", Change.ROLES_CHANGED ); // what the user/role DAO reports after the commit

    assertFalse( "the role is gone: the next request must not read the file", canRead( SUZY ) );
  }

  @Test
  public void aRoleGivenGrantsAccessOnTheNextRequest() throws Exception {
    roles.put( SUZY, Set.of( AUTHENTICATED ) );
    assertFalse( canRead( SUZY ) );
    assertFalse( canRead( SUZY ) );

    roles.put( SUZY, Set.of( AUTHENTICATED, FINANCE ) );
    UserAccountChanges.changed( "suzy", Change.ROLES_CHANGED );

    assertTrue( "the role was given: the next request reads the file", canRead( SUZY ) );
  }

  @Test
  public void aRemovedUserGetsNoPooledSession() throws Exception {
    assertTrue( canRead( SUZY ) );

    roles.remove( SUZY );
    UserAccountChanges.changed( "suzy", Change.REMOVED );

    boolean refused;
    try {
      refused = !canRead( SUZY );
    } catch ( javax.jcr.LoginException e ) {
      refused = true;
    }
    assertTrue( "a removed user is not handed the session they had", refused );
  }
}
