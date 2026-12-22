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

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;

import javax.jcr.ItemExistsException;
import javax.jcr.Node;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.lock.Lock;
import javax.jcr.lock.LockManager;
import javax.jcr.nodetype.NodeTypeDefinition;
import javax.jcr.nodetype.NodeTypeManager;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.RepositoryBackendFactoryBean;
import org.pentaho.platform.repository2.unified.jcr.sejcr.NodeTypeDefinitionProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.FileNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.FolderNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.HierarchyNodeNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.InternalFolderNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.LocaleNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.LocalizedStringNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.LockTokenStorageNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.VersionableNtdProvider;

/**
 * Starts the Oak backend on an in-memory H2 database. Also answers the CWBA-119 questions about Oak's behaviour where
 * Pentaho relies on Jackrabbit 2: lock timeouts and lock tokens, same-name siblings. Each probe prints a
 * <code>OAK-PROBE</code> line with what Oak did.
 */
@SuppressWarnings( "nls" )
public class OakRepositoryBackendTest {

  private JdbcDataSource dataSource;

  private OakRepositoryBackend backend;

  private Repository repository;

  private final List<Session> sessions = new ArrayList<>();

  @Before
  public void setUp() throws Exception {
    dataSource = new JdbcDataSource();
    // kept open between starts, so a restart finds the same tables
    dataSource.setURL( "jdbc:h2:mem:oak-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    backend = new OakRepositoryBackend();
    backend.setDataSource( dataSource );
    backend.setTablePrefix( "pho_" );
    repository = backend.start();
  }

  @After
  public void tearDown() {
    sessions.forEach( Session::logout );
    backend.stop();
  }

  private Session admin() throws Exception {
    Session s = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( repository );
    sessions.add( s );
    return s;
  }

  @Test
  public void startsWritesAndReadsBack() throws Exception {
    Session writer = admin();
    Node folder = writer.getRootNode().addNode( "pentaho", "nt:unstructured" );
    folder.setProperty( "title", "Pentaho" );
    writer.save();

    Session reader = admin();
    assertEquals( "Pentaho", reader.getNode( "/pentaho" ).getProperty( "title" ).getString() );
    assertEquals( "Apache Jackrabbit Oak", repository.getDescriptor( Repository.REP_NAME_DESC ) );
  }

  @Test
  public void contentSurvivesARestartOnTheSameDatabase() throws Exception {
    Session writer = admin();
    writer.getRootNode().addNode( "kept", "nt:unstructured" );
    writer.save();
    tearDown();

    backend = new OakRepositoryBackend();
    backend.setDataSource( dataSource );
    backend.setTablePrefix( "pho_" );
    repository = backend.start();
    assertTrue( admin().nodeExists( "/kept" ) );
  }

  @Test
  public void startsThroughTheFactoryBean() throws Exception {
    tearDown();
    OakRepositoryBackend oak = new OakRepositoryBackend();
    oak.setDataSource( dataSource );
    RepositoryBackendFactoryBean factory = new RepositoryBackendFactoryBean();
    factory.setBackends( Arrays.asList( oak ) );
    factory.setBackend( "oak" );
    factory.afterPropertiesSet();
    try {
      Session s = org.pentaho.platform.repository2.unified.jcr.backend.oak.OakTestSessions.system( factory.getObject() );
      assertNotNull( s.getRootNode() );
      s.logout();
    } finally {
      factory.destroy();
    }
    // tearDown stops the backend from setUp again: stopping twice must be harmless
  }

  @Test( expected = IllegalStateException.class )
  public void startsOnlyOnce() throws Exception {
    backend.start();
  }

  /** Pentaho's own node types and namespaces, registered the way CredentialsStrategySessionFactory does. */
  @Test
  public void registersPentahoNodeTypesAndStoresAFile() throws Exception {
    Session s = admin();
    registerPentahoSchema( s );

    Node folder = s.getRootNode().addNode( "reports", "pho_nt:pentahoFolder" );
    Node file = folder.addNode( "sales.prpt", "pho_nt:pentahoFile" );
    file.setProperty( "pho:contentType", "prpt" ); // mandatory in pho_nt:pentahoFile
    file.setProperty( "pho:hidden", false );
    file.setProperty( "pho:lastModified", Calendar.getInstance() );
    Node content = file.addNode( "jcr:content", "nt:resource" );
    content.setProperty( "jcr:mimeType", "application/zip" );
    content.setProperty( "jcr:data", s.getValueFactory().createBinary(
      new ByteArrayInputStream( "report".getBytes( StandardCharsets.UTF_8 ) ) ) );
    s.save();

    Session reader = admin();
    Node read = reader.getNode( "/reports/sales.prpt" );
    assertEquals( "pho_nt:pentahoFile", read.getPrimaryNodeType().getName() );
    assertEquals( 6, read.getNode( "jcr:content" ).getProperty( "jcr:data" ).getBinary().getSize() );
  }

  /**
   * The backend decides with Pentaho's rules: a non-inheriting ACL cuts off what the root grants. With Oak's own
   * rules, entries always add up down the tree, so suzy could read /secret.
   */
  @Test
  public void appliesPentahoAccessDecisions() throws Exception {
    Session admin = admin();
    admin.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
    // as DefaultBackingRepositoryLifecycleManager does at startup
    ( (org.apache.jackrabbit.api.JackrabbitWorkspace) admin.getWorkspace() ).getPrivilegeManager()
      .registerPrivilege( "pho:aclManagement", false, new String[ 0 ] );
    ( (org.apache.jackrabbit.api.JackrabbitSession) admin ).getUserManager().createUser( "suzy", "password" );
    admin.getRootNode().addNode( "open", "nt:unstructured" );
    admin.getRootNode().addNode( "secret", "nt:unstructured" );
    admin.save();

    javax.jcr.security.AccessControlManager acm = admin.getAccessControlManager();
    acl( acm, "/", null, new String[] { "everyone", "jcr:read" } );
    acl( acm, "/open", "org.pentaho.jcr:admin:true" );
    acl( acm, "/secret", "org.pentaho.jcr:admin:false" );
    admin.save();

    Session suzy = repository.login( new SimpleCredentials( "suzy", "password".toCharArray() ) );
    sessions.add( suzy );
    assertTrue( "inherits the root's read", suzy.nodeExists( "/open" ) );
    assertFalse( "does not inherit: the root's read stops here", suzy.nodeExists( "/secret" ) );
  }

  /** Replaces the ACL on a path: the Pentaho metadata entry first (if given), then principal/privilege pairs. */
  private static void acl( javax.jcr.security.AccessControlManager acm, String path, String metadata,
                           String[]... entries ) throws Exception {
    org.apache.jackrabbit.api.security.JackrabbitAccessControlList list =
      org.apache.jackrabbit.commons.jackrabbit.authorization.AccessControlUtils.getAccessControlList( acm, path );
    for ( javax.jcr.security.AccessControlEntry e : list.getAccessControlEntries() ) {
      list.removeAccessControlEntry( e );
    }
    if ( metadata != null ) {
      list.addEntry( new org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl( metadata ),
        new javax.jcr.security.Privilege[] { acm.privilegeFromName( "jcr:retentionManagement" ) }, true );
    }
    for ( String[] e : entries ) {
      list.addEntry( new org.apache.jackrabbit.oak.spi.security.principal.PrincipalImpl( e[ 0 ] ),
        new javax.jcr.security.Privilege[] { acm.privilegeFromName( e[ 1 ] ) }, true );
    }
    acm.setPolicy( path, list );
  }

  /** Oak does not support same-name siblings: the second child with the same name is refused. */
  @Test
  public void probeSameNameSiblings() throws Exception {
    Session s = admin();
    Node parent = s.getRootNode().addNode( "sns", "nt:unstructured" );
    parent.addNode( "child", "nt:unstructured" );
    String outcome;
    try {
      parent.addNode( "child", "nt:unstructured" );
      s.save();
      outcome = "allowed (" + parent.getNodes( "child" ).getSize() + " children named child)";
    } catch ( ItemExistsException e ) {
      outcome = "refused with ItemExistsException";
    }
    System.out.println( "OAK-PROBE same-name siblings on nt:unstructured: " + outcome );
    assertEquals( "refused with ItemExistsException", outcome );
  }

  /**
   * DefaultLockHelper's sequence: an open-scoped lock with timeoutHint Long.MAX_VALUE, the token saved, then another
   * session adds the token and unlocks.
   */
  @Test
  public void probeOpenScopedLockAndTokenHandOver() throws Exception {
    Session owner = admin();
    Node file = owner.getRootNode().addNode( "locked", "nt:unstructured" );
    file.addMixin( "mix:lockable" );
    owner.save();

    LockManager ownerLocks = owner.getWorkspace().getLockManager();
    Lock lock = ownerLocks.lock( "/locked", false, false, Long.MAX_VALUE, "suzy" );
    String token = lock.getLockToken();
    System.out.println( "OAK-PROBE open-scoped lock: token=" + ( token != null ) + " secondsRemaining="
      + lock.getSecondsRemaining() + " sessionScoped=" + lock.isSessionScoped() + " owner=" + lock.getLockOwner() );
    assertNotNull( "open-scoped locks must hand out a token", token );
    // Oak ignores ownerInfo and reports the session's user: DefaultLockHelper loses the lock date and message
    // it packs into ownerInfo (CWBA-122)
    assertEquals( "the session's user id, not ownerInfo", owner.getUserID() == null ? "" : owner.getUserID(),
      lock.getLockOwner() );
    owner.logout();

    Session other = admin();
    LockManager otherLocks = other.getWorkspace().getLockManager();
    assertTrue( "lock survives the owner's logout", otherLocks.isLocked( "/locked" ) );
    otherLocks.addLockToken( token );
    otherLocks.unlock( "/locked" );
    assertFalse( otherLocks.isLocked( "/locked" ) );
    System.out.println( "OAK-PROBE lock token hand-over to another session: unlock succeeded" );
  }

  /**
   * CWBA-122: DefaultLockHelper's owner info (owner, date, message) recorded as the lock owner, as on Jackrabbit 2; the
   * lock is still held by its token, not by the owner name.
   */
  @Test
  public void lockKeepsIntendedOwnerInfo() throws Exception {
    Session owner = admin();
    Node file = owner.getRootNode().addNode( "lockedInfo", "nt:unstructured" );
    file.addMixin( "mix:lockable" );
    owner.save();
    final String ownerInfo = "suzy-/pentaho/acme:1332272120111:a message";
    LockManager ownerLocks = owner.getWorkspace().getLockManager();
    Lock lock = org.pentaho.platform.repository2.unified.jcr.JcrIntendedValues.withLockOwner( ownerInfo,
      () -> ownerLocks.lock( "/lockedInfo", true, false, Long.MAX_VALUE, ownerInfo ) );
    assertEquals( ownerInfo, lock.getLockOwner() );
    assertEquals( ownerInfo, owner.getNode( "/lockedInfo" ).getProperty( "jcr:lockOwner" ).getString() );
    String token = lock.getLockToken();
    owner.logout();

    Session other = admin();
    LockManager otherLocks = other.getWorkspace().getLockManager();
    otherLocks.addLockToken( token );
    otherLocks.unlock( "/lockedInfo" );
    assertFalse( otherLocks.isLocked( "/lockedInfo" ) );
  }

  /** CWBA-122: a checkin dated as asked (imports keep the original date), as VersionManagerImpl#checkin(path, date). */
  @Test
  public void checkinKeepsIntendedDate() throws Exception {
    Session s = admin();
    Node file = s.getRootNode().addNode( "dated", "nt:unstructured" );
    file.addMixin( "mix:versionable" );
    s.save();
    final Calendar created = Calendar.getInstance();
    created.clear();
    created.set( 2000, Calendar.JULY, 4, 15, 8, 56 );
    javax.jcr.version.VersionManager versions = s.getWorkspace().getVersionManager();
    javax.jcr.version.Version v = org.pentaho.platform.repository2.unified.jcr.JcrIntendedValues.withVersionCreated(
      created, () -> versions.checkin( "/dated" ) );
    assertEquals( created.getTimeInMillis(), v.getCreated().getTimeInMillis() );

    versions.checkout( "/dated" );
    javax.jcr.version.Version undated = versions.checkin( "/dated" );
    assertTrue( "without an intended date the version is dated now",
      undated.getCreated().getTimeInMillis() > created.getTimeInMillis() );
  }

  /** CWBA-122: the trash lookup (DefaultDeleteHelper#getDeletedFiles) uses an index instead of traversing. */
  @Test
  public void trashLookupUsesIndex() throws Exception {
    Session s = admin();
    registerPentahoSchema( s );
    Node trash = s.getRootNode().addNode( "trash", "nt:unstructured" );
    trash.addNode( "f1", "nt:unstructured" ).setProperty( "pho:origParentFolderPath", "/home/suzy" );
    trash.addNode( "f2", "nt:unstructured" ).setProperty( "pho:origParentFolderPath", "/home/tiffany" );
    s.save();
    String query = "SELECT * FROM [nt:base] AS selector WHERE ISDESCENDANTNODE(selector, [/trash])"
      + " AND selector.[pho:origParentFolderPath] = '/home/suzy'";
    javax.jcr.query.QueryManager qm = s.getWorkspace().getQueryManager();
    String plan = qm.createQuery( "explain " + query, javax.jcr.query.Query.JCR_SQL2 ).execute().getRows().nextRow()
      .getValue( "plan" ).getString();
    assertTrue( plan, plan.contains( PentahoIndexInitializer.TRASH_INDEX ) );
    javax.jcr.NodeIterator found = qm.createQuery( query, javax.jcr.query.Query.JCR_SQL2 ).execute().getNodes();
    assertEquals( "/trash/f1", found.nextNode().getPath() );
    assertFalse( found.hasNext() );
  }

  private OakRepositoryBackend freshBackend( JdbcDataSource ds ) {
    OakRepositoryBackend b = new OakRepositoryBackend();
    b.setDataSource( ds );
    b.setTablePrefix( "oak_" );
    return b;
  }

  private static JdbcDataSource freshDatabase() {
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-guard-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    return ds;
  }

  private static void expectRefused( OakRepositoryBackend b ) throws Exception {
    try {
      b.start();
      b.stop();
      fail( "an empty Oak repository over Jackrabbit 2 data must be refused" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "migration tool" ) );
      // CWBA-282: what to run; CWBA-182: no backend=jackrabbit2 to fall back on
      assertTrue( expected.getMessage(), expected.getMessage().contains( "./migrate-repository.sh" ) );
      // CWBA-661: the tool is a separate download
      assertTrue( expected.getMessage(), expected.getMessage().contains( "helix-repository-migration-" ) );
      assertTrue( expected.getMessage(), expected.getMessage().contains( "previous release" ) );
      assertFalse( expected.getMessage(), expected.getMessage().contains( "backend=jackrabbit2" ) );
    }
  }

  /** CWBA-179: Jackrabbit 2's home holds a repository and Oak's store is empty: refused, unless allowed. */
  @Test
  public void emptyOakOverAJackrabbit2HomeIsRefused() throws Exception {
    java.io.File home = java.nio.file.Files.createTempDirectory( "jr2-home" ).toFile();
    try {
      java.io.File ws = new java.io.File( home, "workspaces/default" );
      assertTrue( ws.mkdirs() );
      assertTrue( new java.io.File( ws, "workspace.xml" ).createNewFile() );
      JdbcDataSource ds = freshDatabase();
      OakRepositoryBackend b = freshBackend( ds );
      b.setJackrabbit2Home( new org.springframework.core.io.FileSystemResource( home ) );
      expectRefused( b );

      b.setAllowEmptyOverJackrabbit2( "true" );
      b.start();
      b.stop();
    } finally {
      org.apache.commons.io.FileUtils.deleteDirectory( home );
    }
  }

  private static void createJackrabbit2Tables( JdbcDataSource ds, String schema ) throws Exception {
    try ( java.sql.Connection c = ds.getConnection() ) {
      String prefix = schema == null ? "" : schema + ".";
      if ( schema != null ) {
        c.createStatement().execute( "CREATE SCHEMA " + schema );
      }
      c.createStatement().execute( "CREATE TABLE " + prefix + "default_BUNDLE ( NODE_ID BINARY(16), BUNDLE_DATA BLOB )" );
      c.createStatement().execute( "CREATE TABLE " + prefix + "default_REFS ( NODE_ID BINARY(16), REFS_DATA BLOB )" );
    }
  }

  /** CWBA-179: Jackrabbit 2's tables in the same database (jdbc/jackrabbit) and Oak's store is empty: refused. */
  @Test
  public void emptyOakOverJackrabbit2TablesIsRefused() throws Exception {
    JdbcDataSource ds = freshDatabase();
    createJackrabbit2Tables( ds, null );
    expectRefused( freshBackend( ds ) );
  }

  /** Review of #16: a lone *_BUNDLE table, or Jackrabbit 2's tables in another schema, do not block Oak. */
  @Test
  public void unrelatedBundleTablesDoNotBlockOak() throws Exception {
    JdbcDataSource ds = freshDatabase();
    try ( java.sql.Connection c = ds.getConnection() ) {
      c.createStatement().execute( "CREATE TABLE PRODUCT_BUNDLE ( ID INT )" );
    }
    createJackrabbit2Tables( ds, "OTHER_APP" );
    OakRepositoryBackend b = freshBackend( ds );
    b.start();
    b.stop();
  }

  /** CWBA-179: an Oak repository that exists (migrated, or started before) starts, Jackrabbit 2 data or not. */
  @Test
  public void anExistingOakRepositoryStartsBesideJackrabbit2Data() throws Exception {
    JdbcDataSource ds = freshDatabase();
    OakRepositoryBackend b = freshBackend( ds );
    b.start();
    b.stop();
    createJackrabbit2Tables( ds, null );
    b = freshBackend( ds );
    b.start();
    b.stop();
  }

  /** CWBA-124: HSQLDB (the bundled server's default) is refused with a message that says so. */
  @Test
  public void hsqldbIsRefusedClearly() throws Exception {
    org.hsqldb.jdbc.JDBCDataSource hsqldb = new org.hsqldb.jdbc.JDBCDataSource();
    hsqldb.setURL( "jdbc:hsqldb:mem:oak-" + UUID.randomUUID() );
    hsqldb.setUser( "SA" );
    hsqldb.setPassword( "" );
    OakRepositoryBackend other = new OakRepositoryBackend();
    other.setDataSource( hsqldb );
    try {
      other.start();
      other.stop();
      fail( "HSQLDB must be refused" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "H2, PostgreSQL" ) );
    }
  }

  /** CWBA-124: Oak's own admin user has no password, so admin/admin does not log in. */
  @Test
  public void oaksAdminUserHasNoPassword() throws Exception {
    try {
      repository.login( new SimpleCredentials( "admin", "admin".toCharArray() ) ).logout();
      fail( "admin/admin must not log in" );
    } catch ( javax.jcr.LoginException expected ) {
      // no password
    }
  }

  /** CWBA-124: a repository whose admin user still has a password (made before, or by another tool) loses it. */
  @Test
  public void anExistingAdminPasswordIsRemovedOnStart() throws Exception {
    Session s = backend.loginAsSystem();
    ( (org.apache.jackrabbit.api.security.user.User) ( (org.apache.jackrabbit.api.JackrabbitSession) s )
      .getUserManager().getAuthorizable( "admin" ) ).changePassword( "admin" );
    s.save();
    repository.login( new SimpleCredentials( "admin", "admin".toCharArray() ) ).logout();
    s.logout();

    backend.stop();
    repository = backend.start();
    try {
      repository.login( new SimpleCredentials( "admin", "admin".toCharArray() ) ).logout();
      fail( "the password must be gone after a restart" );
    } catch ( javax.jcr.LoginException expected ) {
      // removed
    }
  }

  /** A lock with a short timeout: does Oak expire it? */
  @Test
  public void probeLockTimeoutHint() throws Exception {
    Session s = admin();
    Node file = s.getRootNode().addNode( "timed", "nt:unstructured" );
    file.addMixin( "mix:lockable" );
    s.save();
    Lock lock = s.getWorkspace().getLockManager().lock( "/timed", false, false, 1, "suzy" );
    Thread.sleep( 2_000 );
    boolean stillLocked = s.getWorkspace().getLockManager().isLocked( "/timed" );
    System.out.println( "OAK-PROBE lock timeoutHint=1s: secondsRemaining at lock=" + lock.getSecondsRemaining()
      + ", still locked after 2s=" + stillLocked );
  }

  private static void registerPentahoSchema( Session s ) throws Exception {
    s.getWorkspace().getNamespaceRegistry().registerNamespace( "pho", "http://www.pentaho.org/jcr/2.0" );
    s.getWorkspace().getNamespaceRegistry().registerNamespace( "pho_nt", "http://www.pentaho.org/jcr/nt/2.0" );
    s.getWorkspace().getNamespaceRegistry().registerNamespace( "pho_mix", "http://www.pentaho.org/jcr/mix/2.0" );
    NodeTypeManager ntMgr = s.getWorkspace().getNodeTypeManager();
    // same providers, same order as repository.spring.xml
    List<NodeTypeDefinitionProvider> providers = Arrays.asList( new InternalFolderNtdProvider(),
      new LocalizedStringNtdProvider(), new HierarchyNodeNtdProvider(), new FileNtdProvider(),
      new FolderNtdProvider(), new LockTokenStorageNtdProvider(), new VersionableNtdProvider(),
      new LocaleNtdProvider() );
    List<NodeTypeDefinition> ntds = new ArrayList<>();
    for ( NodeTypeDefinitionProvider p : providers ) {
      ntds.add( p.getNodeTypeDefinition( ntMgr, s.getValueFactory() ) );
    }
    ntMgr.registerNodeTypes( ntds.toArray( new NodeTypeDefinition[ 0 ] ), true );
  }

  /**
   * CWBA-125: the trash folder has no ordered children. Oak keeps an orderable folder's child order as one hidden list
   * on the folder, rewritten with every child added, so each deletion into a large trash wrote the whole list.
   */
  @Test
  public void theTrashFolderTypeHasNoChildOrder() throws Exception {
    Session s = admin();
    registerPentahoSchema( s );
    javax.jcr.nodetype.NodeType trashType = s.getWorkspace().getNodeTypeManager().getNodeType(
      "pho_nt:pentahoTrashFolder" );
    org.junit.Assert.assertFalse( trashType.hasOrderableChildNodes() );
    org.junit.Assert.assertTrue( trashType.isNodeType( "pho_nt:pentahoInternalFolder" ) );
    org.junit.Assert.assertTrue( s.getWorkspace().getNodeTypeManager().getNodeType( "pho_nt:pentahoInternalFolder" )
      .hasOrderableChildNodes() );

    // a trash made before the type (or copied by the migration tool) is an ordered internal folder
    Node trash = s.getRootNode().addNode( "home", "pho_nt:pentahoFolder" ).addNode( ".trash",
      "pho_nt:pentahoInternalFolder" );
    trash.addNode( "pho:f1", "pho_nt:pentahoInternalFolder" );
    trash.addNode( "pho:f2", "pho_nt:pentahoInternalFolder" );
    s.save();
    org.junit.Assert.assertTrue( trashState().hasProperty( ":childOrder" ) );

    // what DefaultDeleteHelper does on the next deletion
    trash.setPrimaryType( "pho_nt:pentahoTrashFolder" );
    trash.addNode( "pho:f3", "pho_nt:pentahoInternalFolder" );
    s.save();
    org.junit.Assert.assertFalse( trashState().hasProperty( ":childOrder" ) );
    assertEquals( 3, admin().getNode( "/home/.trash" ).getNodes().getSize() );
    assertEquals( "pho_nt:pentahoTrashFolder", admin().getNode( "/home/.trash" ).getPrimaryNodeType().getName() );

    // registered once: a restart finds the type and keeps it
    tearDown();
    sessions.clear();
    backend = new OakRepositoryBackend();
    backend.setDataSource( dataSource );
    backend.setTablePrefix( "pho_" );
    repository = backend.start();
    org.junit.Assert.assertFalse( admin().getWorkspace().getNodeTypeManager().getNodeType( "pho_nt:pentahoTrashFolder" )
      .hasOrderableChildNodes() );
  }

  private org.apache.jackrabbit.oak.spi.state.NodeState trashState() {
    return backend.nodeStore().getRoot().getChildNode( "home" ).getChildNode( ".trash" );
  }

  /** CWBA-125: a late lease renewal must not lock a single server out of its own repository. */
  @Test
  public void theLeaseCheckIsLenientUnlessConfigured() {
    OakRepositoryBackend backend = new OakRepositoryBackend();
    org.junit.Assert.assertEquals( org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode.LENIENT,
      backend.getLeaseCheckMode() );
    backend.setLeaseCheckMode( "strict" );
    org.junit.Assert.assertEquals( org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode.STRICT,
      backend.getLeaseCheckMode() );
    backend.setLeaseCheckMode( "${repository.oak.leaseCheckMode:LENIENT}" );
    org.junit.Assert.assertEquals( org.apache.jackrabbit.oak.plugins.document.LeaseCheckMode.LENIENT,
      backend.getLeaseCheckMode() );
  }

  /** CWBA-125: the document store's cache size; anything that is not a size keeps Oak's default. */
  @Test
  public void theCacheSizeIsOaksDefaultUnlessConfigured() {
    OakRepositoryBackend backend = new OakRepositoryBackend();
    org.junit.Assert.assertEquals( 0, backend.getCacheSizeMb() );
    backend.setCacheSizeMb( " 1024 " );
    org.junit.Assert.assertEquals( 1024, backend.getCacheSizeMb() );
    for ( String unset : new String[] { null, "", "${repository.oak.cacheSizeMb:}", "lots", "-5" } ) {
      backend.setCacheSizeMb( unset );
      org.junit.Assert.assertEquals( unset, 0, backend.getCacheSizeMb() );
    }
  }

  /** Review of #24: a cache size larger than a quarter of the heap is cut down to that quarter. */
  @Test
  public void theCacheSizeIsCappedAtAQuarterOfTheHeap() {
    long heap8g = 8L * 1024 * 1024 * 1024;
    org.junit.Assert.assertEquals( 1024, OakRepositoryBackend.cappedCacheSizeMb( 1024, heap8g ) );
    org.junit.Assert.assertEquals( 2048, OakRepositoryBackend.cappedCacheSizeMb( 2048, heap8g ) );
    org.junit.Assert.assertEquals( 2048, OakRepositoryBackend.cappedCacheSizeMb( 40000, heap8g ) );
    // unset stays unset (Oak's default); a heap without a limit leaves the setting alone
    org.junit.Assert.assertEquals( 0, OakRepositoryBackend.cappedCacheSizeMb( 0, heap8g ) );
    org.junit.Assert.assertEquals( 40000, OakRepositoryBackend.cappedCacheSizeMb( 40000, Long.MAX_VALUE ) );
  }
}
