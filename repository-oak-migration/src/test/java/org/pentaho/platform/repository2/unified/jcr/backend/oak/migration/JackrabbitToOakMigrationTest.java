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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.migration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

import javax.sql.DataSource;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.nodetype.NodeTypeManager;
import javax.jcr.nodetype.NodeTypeTemplate;
import javax.jcr.security.AccessControlList;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.Privilege;
import javax.jcr.version.VersionManager;

import org.apache.commons.dbcp2.BasicDataSource;
import org.apache.commons.io.FileUtils;
import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.jackrabbit.core.RepositoryImpl;
import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.apache.jackrabbit.core.security.principal.EveryonePrincipal;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;

/** CWBA-126: a Jackrabbit 2 repository with what Pentaho content has, moved to Oak and checked. */
@SuppressWarnings( "nls" )
public class JackrabbitToOakMigrationTest {

  static final String JR2_CONFIG = "<?xml version=\"1.0\"?>\n"
    + "<!DOCTYPE Repository PUBLIC \"-//The Apache Software Foundation//DTD Jackrabbit 2.0//EN\""
    + " \"http://jackrabbit.apache.org/dtd/repository-2.0.dtd\">\n"
    + "<Repository>\n"
    + "  <FileSystem class=\"org.apache.jackrabbit.core.fs.local.LocalFileSystem\">"
    + "<param name=\"path\" value=\"${rep.home}/repository\"/></FileSystem>\n"
    + "  <Security appName=\"Jackrabbit\">\n"
    + "    <SecurityManager class=\"org.apache.jackrabbit.core.DefaultSecurityManager\" workspaceName=\"security\">"
    // Jackrabbit 2's default user and group paths, stated so oak-upgrade carries them over (Pentaho's repository.xml
    // leaves them implicit, and Oak's defaults are /home/users and /home/groups)
    + "<UserManager class=\"org.apache.jackrabbit.core.security.user.UserManagerImpl\">"
    + "<param name=\"usersPath\" value=\"/rep:security/rep:authorizables/rep:users\"/>"
    + "<param name=\"groupsPath\" value=\"/rep:security/rep:authorizables/rep:groups\"/>"
    + "</UserManager></SecurityManager>\n"
    + "    <AccessManager class=\"org.apache.jackrabbit.core.security.DefaultAccessManager\"/>\n"
    + "    <LoginModule class=\"org.apache.jackrabbit.core.security.authentication.DefaultLoginModule\">"
    + "<param name=\"adminId\" value=\"admin\"/></LoginModule>\n"
    + "  </Security>\n"
    + "  <Workspaces rootPath=\"${rep.home}/workspaces\" defaultWorkspace=\"default\"/>\n"
    + "  <Workspace name=\"${wsp.name}\">\n"
    + "    <FileSystem class=\"org.apache.jackrabbit.core.fs.local.LocalFileSystem\">"
    + "<param name=\"path\" value=\"${wsp.home}\"/></FileSystem>\n"
    + "    <PersistenceManager class=\"org.apache.jackrabbit.core.persistence.bundle.BundleFsPersistenceManager\"/>\n"
    + "    <SearchIndex class=\"org.apache.jackrabbit.core.query.lucene.SearchIndex\">"
    + "<param name=\"path\" value=\"${wsp.home}/index\"/></SearchIndex>\n"
    + "  </Workspace>\n"
    + "  <Versioning rootPath=\"${rep.home}/version\">\n"
    + "    <FileSystem class=\"org.apache.jackrabbit.core.fs.local.LocalFileSystem\">"
    + "<param name=\"path\" value=\"${rep.home}/version\"/></FileSystem>\n"
    + "    <PersistenceManager class=\"org.apache.jackrabbit.core.persistence.bundle.BundleFsPersistenceManager\"/>\n"
    + "  </Versioning>\n"
    + "</Repository>\n";

  private File home;

  private File configFile;

  /**
   * Where the copy goes: an in-memory H2 database, or the database named by -Dmigration.targetUrl (with
   * -Dmigration.targetUser and -Dmigration.targetPassword), for example MySQL (CWBA-185). On a named database every
   * test uses its own table prefix, so the tests need one empty database between them, not one each.
   */
  private DataSource target;

  private String tablePrefix;

  private final ByteArrayOutputStream log = new ByteArrayOutputStream();

  @Before
  public void setUp() throws Exception {
    home = Files.createTempDirectory( "jr2-source" ).toFile();
    configFile = new File( home, "repository.xml" );
    FileUtils.writeStringToFile( configFile, JR2_CONFIG, StandardCharsets.UTF_8 );
    String url = System.getProperty( "migration.targetUrl" );
    if ( url == null || url.isEmpty() ) {
      JdbcDataSource h2 = new JdbcDataSource();
      h2.setURL( "jdbc:h2:mem:oak-migration-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
      target = h2;
      tablePrefix = "oak_";
    } else {
      BasicDataSource database = new BasicDataSource();
      database.setUrl( url );
      database.setUsername( System.getProperty( "migration.targetUser", "" ) );
      database.setPassword( System.getProperty( "migration.targetPassword", "" ) );
      target = database;
      tablePrefix = "m" + UUID.randomUUID().toString().substring( 0, 8 ) + "_";
    }
  }

  @After
  public void tearDown() throws Exception {
    if ( target instanceof BasicDataSource ) {
      ( (BasicDataSource) target ).close();
    }
    FileUtils.deleteDirectory( home );
  }

  private JackrabbitToOakMigration migration() {
    SourceConfig source = new SourceConfig( configFile, home, null, null, null, null, "admin" );
    return new JackrabbitToOakMigration( source, target, tablePrefix, new PrintStream( log ) );
  }

  /** Pentaho-like content: files versioned through a mixin extending mix:simpleVersionable, an ACL, a binary. */
  private void buildSource( boolean sameNameSiblings ) throws Exception {
    RepositoryImpl jr2 = RepositoryImpl.create( RepositoryConfig.create( configFile.getPath(), home.getPath() ) );
    try {
      Session s = jr2.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
      s.getWorkspace().getNamespaceRegistry().registerNamespace( "pho_mix", "http://www.pentaho.org/jcr/mix/2.0" );
      NodeTypeManager ntm = s.getWorkspace().getNodeTypeManager();
      NodeTypeTemplate versionable = ntm.createNodeTypeTemplate();
      versionable.setName( "pho_mix:pentahoVersionable" );
      versionable.setMixin( true );
      versionable.setDeclaredSuperTypeNames( new String[] { "mix:simpleVersionable" } );
      ntm.registerNodeType( versionable, false );

      Node folder = s.getRootNode().addNode( "pentaho", "nt:unstructured" );
      Node checkedIn = file( folder, "report.prpt", "v1" );
      Node checkedOut = file( folder, "draft.prpt", "d1" );
      if ( sameNameSiblings ) {
        folder.addNode( "dup", "nt:unstructured" );
        folder.addNode( "dup", "nt:unstructured" );
      }
      s.save();
      VersionManager vm = s.getWorkspace().getVersionManager();
      for ( Node n : new Node[] { checkedIn, checkedOut } ) {
        vm.checkin( n.getPath() );
        vm.checkout( n.getPath() );
        n.setProperty( "rev", 2 );
        s.save();
        vm.checkin( n.getPath() );
      }
      vm.checkout( checkedOut.getPath() );

      AccessControlManager acm = s.getAccessControlManager();
      AccessControlList acl = (AccessControlList) acm.getApplicablePolicies( "/pentaho" ).nextAccessControlPolicy();
      // a user where Pentaho keeps them (the default workspace, under the tenant: JcrUserRoleDao) ...
      java.util.Properties tenantPaths = new java.util.Properties();
      tenantPaths.put( org.apache.jackrabbit.core.security.user.PentahoUserManagerImpl
        .PARAM_USERS_PATH, SourceConfig.USERS_PATH + "/pentaho/tenant0" );
      tenantPaths.put( org.apache.jackrabbit.core.security.user.PentahoUserManagerImpl
        .PARAM_GROUPS_PATH, SourceConfig.GROUPS_PATH + "/pentaho/tenant0" );
      new org.apache.jackrabbit.core.security.user.PentahoUserManagerImpl(
        (org.apache.jackrabbit.core.SessionImpl) s, "admin", tenantPaths ).createUser( "suzy", "password" );
      s.save();
      // ... and one in Jackrabbit's own security workspace, which is not copied
      ( (JackrabbitSession) s ).getUserManager().createUser( "mallory", "password" );
      acl.addAccessControlEntry( EveryonePrincipal.getInstance(),
        new Privilege[] { acm.privilegeFromName( Privilege.JCR_READ ) } );
      // Jackrabbit's default ACL provider only takes principals from its security workspace (Pentaho's takes any)
      acl.addAccessControlEntry( new org.apache.jackrabbit.core.security.principal.PrincipalImpl( "mallory" ),
        new Privilege[] { acm.privilegeFromName( Privilege.JCR_ALL ) } );
      acm.setPolicy( "/pentaho", acl );
      s.save();
      s.logout();
    } finally {
      jr2.shutdown();
    }
  }

  private static Node file( Node folder, String name, String content ) throws Exception {
    Node file = folder.addNode( name, "nt:unstructured" );
    file.addMixin( "mix:referenceable" );
    file.addMixin( "pho_mix:pentahoVersionable" );
    file.setProperty( "data", folder.getSession().getValueFactory().createBinary(
      new ByteArrayInputStream( content.getBytes( StandardCharsets.UTF_8 ) ) ) );
    file.setProperty( "rev", 1 );
    return file;
  }

  @Test
  public void movesARepositoryAndOakCanVersionItsFiles() throws Exception {
    buildSource( false );
    MigrationReport report = migration().run();
    report.print( new PrintStream( log ) );
    report.print( System.out );
    String out = log.toString( StandardCharsets.UTF_8.name() );
    assertFalse( out, report.hasErrors() );
    assertEquals( out, 2, report.getCount( "versioned nodes linked to their history" ) );
    assertEquals( out, 1, report.getCount( "types moved from mix:simpleVersionable to mix:versionable" ) );
    assertTrue( out, report.getCount( "nodes compared" ) > 5 );
    assertEquals( out, 2, report.getCount( "versioned nodes compared" ) );
    assertEquals( out, 1, report.get( Preflight.STEP, "users and groups in Jackrabbit's security workspace (not "
      + "copied: Pentaho keeps its users in the default workspace)" ).getCount() );
    assertTrue( out, report.getCount( "users and groups compared" ) >= 1 );

    // the copy works on Oak as the server uses it: files version on
    OakRepositoryBackend oak = new OakRepositoryBackend();
    oak.setDataSource( target );
    oak.setTablePrefix( tablePrefix );
    oak.start();
    try {
      Session s = oak.loginAsSystem();
      VersionManager vm = s.getWorkspace().getVersionManager();
      assertTrue( vm.isCheckedOut( "/pentaho/draft.prpt" ) );
      assertFalse( vm.isCheckedOut( "/pentaho/report.prpt" ) );
      vm.checkout( "/pentaho/report.prpt" );
      s.getNode( "/pentaho/report.prpt" ).setProperty( "rev", 3 );
      s.save();
      assertEquals( "1.2", vm.checkin( "/pentaho/report.prpt" ).getName() );
      assertNotNull( s.getAccessControlManager().getPolicies( "/pentaho" )[ 0 ] );
      s.logout();
    } finally {
      oak.stop();
    }
  }

  /**
   * CWBA-127, the rollback path: backend=jackrabbit2 again finds the Jackrabbit 2 repository as it was before the
   * migration, whatever was done on Oak since (the migration only reads its source).
   */
  @Test
  public void rollingBackFindsJackrabbit2AsItWas() throws Exception {
    buildSource( false );
    assertFalse( migration().run().hasErrors() );

    // a while on Oak: a file changed and versioned, a file added, a file removed
    OakRepositoryBackend oak = new OakRepositoryBackend();
    oak.setDataSource( target );
    oak.setTablePrefix( tablePrefix );
    oak.start();
    try {
      Session s = oak.loginAsSystem();
      VersionManager vm = s.getWorkspace().getVersionManager();
      vm.checkout( "/pentaho/report.prpt" );
      s.getNode( "/pentaho/report.prpt" ).setProperty( "rev", 3 );
      s.save();
      vm.checkin( "/pentaho/report.prpt" );
      s.getNode( "/pentaho" ).addNode( "made-on-oak.prpt", "nt:unstructured" );
      s.getNode( "/pentaho/draft.prpt" ).remove();
      s.save();
      s.logout();
    } finally {
      oak.stop();
    }

    // back on Jackrabbit 2
    RepositoryImpl jr2 = RepositoryImpl.create( RepositoryConfig.create( configFile.getPath(), home.getPath() ) );
    try {
      Session s = jr2.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
      VersionManager vm = s.getWorkspace().getVersionManager();
      Node report = s.getNode( "/pentaho/report.prpt" );
      assertEquals( 2, report.getProperty( "rev" ).getLong() );
      assertFalse( vm.isCheckedOut( report.getPath() ) );
      javax.jcr.version.VersionIterator versions = vm.getVersionHistory( report.getPath() ).getAllVersions();
      assertEquals( "the root version and two check-ins", 3, versions.getSize() );
      assertTrue( s.nodeExists( "/pentaho/draft.prpt" ) );
      assertTrue( vm.isCheckedOut( "/pentaho/draft.prpt" ) );
      assertFalse( s.nodeExists( "/pentaho/made-on-oak.prpt" ) );
      assertEquals( "d1", org.apache.commons.io.IOUtils.toString( s.getNode( "/pentaho/draft.prpt" )
        .getProperty( "data" ).getBinary().getStream(), StandardCharsets.UTF_8 ) );
      assertEquals( 1, s.getAccessControlManager().getPolicies( "/pentaho" ).length );
      assertTrue( s.nodeExists( SourceConfig.USERS_PATH + "/pentaho/tenant0" ) );
      s.logout();
    } finally {
      jr2.shutdown();
    }
  }

  /**
   * CWBA-124: Pentaho keeps node data (PDI's shared objects) in a child of jcr:content whose node type says IGNORE on
   * versioning, under a jcr:content that says COPY. Jackrabbit 2 stores that child in every version (COPY takes the
   * whole subtree); oak-upgrade copies the version storage as stored, so a migrated version still has its data.
   */
  @Test
  public void migratedVersionsKeepTheirContentData() throws Exception {
    RepositoryImpl jr2 = RepositoryImpl.create( RepositoryConfig.create( configFile.getPath(), home.getPath() ) );
    try {
      Session s = jr2.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
      s.getWorkspace().getNamespaceRegistry().registerNamespace( "tst", "http://example.org/cwba-124" );
      NodeTypeManager ntm = s.getWorkspace().getNodeTypeManager();
      // like pho_nt:pentahoInternalFolder: children are not versioned on their own
      NodeTypeTemplate content = ntm.createNodeTypeTemplate();
      content.setName( "tst:content" );
      javax.jcr.nodetype.NodeDefinitionTemplate anyChild = ntm.createNodeDefinitionTemplate();
      anyChild.setName( "*" );
      anyChild.setRequiredPrimaryTypeNames( new String[] { "nt:base" } );
      anyChild.setDefaultPrimaryTypeName( "nt:unstructured" );
      anyChild.setOnParentVersion( javax.jcr.version.OnParentVersionAction.IGNORE );
      content.getNodeDefinitionTemplates().add( anyChild );
      // like pho_nt:pentahoFile (from nt:file): jcr:content is copied into a version
      NodeTypeTemplate file = ntm.createNodeTypeTemplate();
      file.setName( "tst:file" );
      file.setDeclaredSuperTypeNames( new String[] { "nt:base", "mix:versionable" } );
      javax.jcr.nodetype.NodeDefinitionTemplate jcrContent = ntm.createNodeDefinitionTemplate();
      jcrContent.setName( "jcr:content" );
      jcrContent.setRequiredPrimaryTypeNames( new String[] { "tst:content" } );
      jcrContent.setOnParentVersion( javax.jcr.version.OnParentVersionAction.COPY );
      file.getNodeDefinitionTemplates().add( jcrContent );
      ntm.registerNodeTypes( new javax.jcr.nodetype.NodeTypeDefinition[] { content, file }, false );

      Node shared = s.getRootNode().addNode( "partitions.kps", "tst:file" );
      shared.addNode( "jcr:content", "tst:content" ).addNode( "tst:partitionSchema", "nt:unstructured" )
        .setProperty( "description", "v1" );
      s.save();
      VersionManager vm = s.getWorkspace().getVersionManager();
      vm.checkin( shared.getPath() );
      vm.checkout( shared.getPath() );
      s.getNode( "/partitions.kps/jcr:content/tst:partitionSchema" ).setProperty( "description", "v2" );
      s.save();
      vm.checkin( shared.getPath() );
      javax.jcr.version.Version first = vm.getVersionHistory( shared.getPath() ).getVersion( "1.0" );
      assertEquals( "Jackrabbit 2 keeps the data in the version", "v1",
        first.getFrozenNode().getNode( "jcr:content/tst:partitionSchema" ).getProperty( "description" ).getString() );
      s.logout();
    } finally {
      jr2.shutdown();
    }

    assertFalse( migration().run().hasErrors() );

    OakRepositoryBackend oak = new OakRepositoryBackend();
    oak.setDataSource( target );
    oak.setTablePrefix( tablePrefix );
    oak.start();
    try {
      Session s = oak.loginAsSystem();
      javax.jcr.version.VersionHistory history = s.getWorkspace().getVersionManager()
        .getVersionHistory( "/partitions.kps" );
      for ( String[] expected : new String[][] { { "1.0", "v1" }, { "1.1", "v2" } } ) {
        Node frozen = history.getVersion( expected[ 0 ] ).getFrozenNode();
        assertTrue( "version " + expected[ 0 ] + " lost its data on Oak",
          frozen.hasNode( "jcr:content/tst:partitionSchema" ) );
        assertEquals( expected[ 1 ], frozen.getNode( "jcr:content/tst:partitionSchema" )
          .getProperty( "description" ).getString() );
      }
      s.logout();
    } finally {
      oak.stop();
    }
  }

  /** Review of #14: a source in use (the server running) is refused before anything is opened. */
  @Test
  public void aRepositoryInUseIsRefused() throws Exception {
    buildSource( false );
    RepositoryImpl running = RepositoryImpl.create( RepositoryConfig.create( configFile.getPath(), home.getPath() ) );
    try {
      migration().check();
      org.junit.Assert.fail( "a repository in use must be refused" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "is in use" ) );
    } finally {
      running.shutdown();
    }
    assertFalse( "refused, so nothing was opened or copied", migration().check().hasErrors() );
  }

  /** Review of #14: any content in the target refuses the copy (a repository, or a failed earlier run). */
  @Test
  public void aTargetWithContentIsRefused() throws Exception {
    buildSource( false );
    assertFalse( migration().run().hasErrors() );
    MigrationReport again = migration().run();
    assertTrue( again.hasErrors() );
    assertNotNull( again.get( "copy", "the target is not empty (a repository, or a failed earlier run: use empty "
      + "tables, another table prefix or an empty directory)" ) );
  }

  /** CWBA-178: into Oak's file store, as the bundled server uses it (oak.store=segment). */
  @Test
  public void movesARepositoryIntoTheSegmentStore() throws Exception {
    buildSource( false );
    File segment = new File( home, "oak" );
    SourceConfig source = new SourceConfig( configFile, home, null, null, null, null, "admin" );
    MigrationReport report = new JackrabbitToOakMigration( source, segment, new PrintStream( log ) ).run();
    report.print( new PrintStream( log ) );
    String out = log.toString( StandardCharsets.UTF_8.name() );
    assertFalse( out, report.hasErrors() );
    assertEquals( out, 2, report.getCount( "versioned nodes linked to their history" ) );

    OakRepositoryBackend oak = new OakRepositoryBackend();
    oak.setStore( "segment" );
    oak.setSegmentDirectory( new org.springframework.core.io.FileSystemResource( segment ) );
    oak.start();
    try {
      Session s = oak.loginAsSystem();
      VersionManager vm = s.getWorkspace().getVersionManager();
      vm.checkout( "/pentaho/report.prpt" );
      s.getNode( "/pentaho/report.prpt" ).setProperty( "rev", 3 );
      s.save();
      assertEquals( "1.2", vm.checkin( "/pentaho/report.prpt" ).getName() );
      s.logout();
    } finally {
      oak.stop();
    }
  }

  @Test
  public void sameNameSiblingsStopTheMigrationBeforeTheCopy() throws Exception {
    buildSource( true );
    MigrationReport checked = migration().check();
    checked.print( System.out );
    assertTrue( checked.hasErrors() );
    assertEquals( 1, checked.get( Preflight.STEP,
      "same-name siblings (Oak has none: rename or remove them first)" ).getCount() );

    MigrationReport report = migration().run();
    assertTrue( report.hasErrors() );
    assertEquals( 0, report.getCount( "versioned nodes linked to their history" ) );
    assertNull( "nothing copied", report.get( Verifier.STEP, "nodes missing in Oak" ) );
  }
}
