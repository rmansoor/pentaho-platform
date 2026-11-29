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
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.security.AccessControlEntry;
import javax.jcr.security.AccessControlList;
import javax.jcr.security.AccessControlManager;
import javax.jcr.security.AccessControlPolicy;
import javax.jcr.security.AccessControlPolicyIterator;
import javax.jcr.security.Privilege;
import javax.jcr.version.VersionIterator;
import javax.jcr.version.VersionManager;

import org.apache.commons.io.FileUtils;
import org.apache.jackrabbit.api.JackrabbitSession;
import org.apache.jackrabbit.core.RepositoryImpl;
import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.apache.jackrabbit.core.security.principal.EveryonePrincipal;
import org.apache.jackrabbit.core.security.user.PentahoUserManagerImpl;
import org.apache.jackrabbit.oak.plugins.document.DocumentNodeStore;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBDocumentNodeStoreBuilder;
import org.apache.jackrabbit.oak.upgrade.RepositoryUpgrade;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.Test;

/**
 * What <code>oak-upgrade</code> does with a Jackrabbit 2 repository holding the things Pentaho content has, or that
 * Oak treats differently: same-name siblings, version history, an access control list, a user and a binary. Prints
 * an <code>OAK-PROBE</code> line per finding. Plain Jackrabbit security here; Pentaho's ACL provider is CWBA-120.
 */
@SuppressWarnings( "nls" )
public class OakUpgradeProbeTest {

  private static final String JR2_CONFIG = "<?xml version=\"1.0\"?>\n"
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

  @Test
  public void probeUpgradeOfAJackrabbit2Repository() throws Exception {
    File home = Files.createTempDirectory( "jr2-source" ).toFile();
    try {
      File configFile = new File( home, "repository.xml" );
      FileUtils.writeStringToFile( configFile, JR2_CONFIG, StandardCharsets.UTF_8 );
      buildSource( RepositoryConfig.create( configFile.getPath(), home.getPath() ) );

      JdbcDataSource ds = new JdbcDataSource();
      ds.setURL( "jdbc:h2:mem:oak-upgrade-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
      DocumentNodeStore store = RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder().setRDBConnection( ds )
        .build();
      try {
        long t0 = System.nanoTime();
        RepositoryUpgrade.copy( RepositoryConfig.create( configFile.getPath(), home.getPath() ), store );
        System.out.printf( "OAK-PROBE upgrade: copied in %d ms%n", ( System.nanoTime() - t0 ) / 1_000_000 );
        StringBuilder chain = new StringBuilder();
        org.apache.jackrabbit.oak.spi.state.NodeState n = store.getRoot();
        for ( String name : new String[] { "rep:security", "rep:authorizables", "rep:users", "pentaho", "tenant0" } ) {
          n = n.getChildNode( name );
          org.apache.jackrabbit.oak.api.PropertyState type = n.getProperty( "jcr:primaryType" );
          chain.append( " > " ).append( name ).append( " (" )
            .append( n.exists() ? ( type == null ? "no type" : type.getValue( org.apache.jackrabbit.oak.api.Type.NAME ) )
              : "missing" ).append( ")" );
        }
        System.out.println( "OAK-PROBE upgrade: Oak path after copy:" + chain );
        // the fix CWBA-126's post-processor needs: oak-upgrade leaves the folder Jackrabbit 2's own admin lived in
        // without a primary type, and Oak then refuses to create its admin user under it
        org.apache.jackrabbit.oak.spi.state.NodeBuilder root = store.getRoot().builder();
        int fixed = typeFolders( root.getChildNode( "rep:security" ) );
        store.merge( root, org.apache.jackrabbit.oak.spi.commit.EmptyHook.INSTANCE,
          org.apache.jackrabbit.oak.spi.commit.CommitInfo.EMPTY );
        System.out.println( "OAK-PROBE upgrade: untyped folders under /rep:security given rep:AuthorizableFolder: "
          + fixed );
      } finally {
        store.dispose();
      }
      // open the copy the way the server would: through the backend, with users where Pentaho keeps them
      OakRepositoryBackend backend = new OakRepositoryBackend();
      backend.setDataSource( ds );
      try {
        inspectTarget( backend.start() );
      } finally {
        backend.stop();
      }
    } finally {
      FileUtils.deleteDirectory( home );
    }
  }

  private static void buildSource( RepositoryConfig config ) throws Exception {
    RepositoryImpl jr2 = RepositoryImpl.create( config );
    try {
      Session s = jr2.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
      Node content = s.getRootNode().addNode( "content", "nt:unstructured" );
      content.addNode( "dup", "nt:unstructured" ).setProperty( "n", 1 );
      content.addNode( "dup", "nt:unstructured" ).setProperty( "n", 2 ); // same-name sibling, allowed in JR2
      Node versioned = content.addNode( "report", "nt:unstructured" );
      versioned.addMixin( "mix:versionable" );
      versioned.setProperty( "data", s.getValueFactory().createBinary(
        new ByteArrayInputStream( "v1".getBytes( StandardCharsets.UTF_8 ) ) ) );
      s.save();
      VersionManager vm = s.getWorkspace().getVersionManager();
      vm.checkin( "/content/report" );
      vm.checkout( "/content/report" );
      versioned.setProperty( "rev", 2 );
      s.save();
      vm.checkin( "/content/report" );

      AccessControlManager acm = s.getAccessControlManager();
      AccessControlPolicyIterator it = acm.getApplicablePolicies( "/content" );
      AccessControlList acl = (AccessControlList) it.nextAccessControlPolicy();
      acl.addAccessControlEntry( EveryonePrincipal.getInstance(),
        new Privilege[] { acm.privilegeFromName( Privilege.JCR_READ ) } );
      acm.setPolicy( "/content", acl );
      // a user in Jackrabbit's security workspace (the session's own user manager) ...
      ( (JackrabbitSession) s ).getUserManager().createUser( "suzy", "password" );
      // ... and one where Pentaho keeps users: JcrUserRoleDao's PentahoUserManagerImpl on a default-workspace
      // session, under the tenant's path
      java.util.Properties tenantPaths = new java.util.Properties();
      tenantPaths.put( PentahoUserManagerImpl.PARAM_USERS_PATH, PentahoUserManagerImpl.USERS_PATH + "/pentaho/tenant0" );
      tenantPaths.put( PentahoUserManagerImpl.PARAM_GROUPS_PATH,
        PentahoUserManagerImpl.GROUPS_PATH + "/pentaho/tenant0" );
      new PentahoUserManagerImpl( (org.apache.jackrabbit.core.SessionImpl) s, "admin", tenantPaths )
        .createUser( "tiffany", "password" );
      s.save();
      Node n = s.getNode( findTiffany( s ) );
      StringBuilder chain = new StringBuilder();
      while ( n.getDepth() > 0 ) {
        chain.insert( 0, " > " + n.getName() + " (" + n.getPrimaryNodeType().getName() + ")" );
        n = n.getParent();
      }
      System.out.println( "OAK-PROBE upgrade: JR2 path of a Pentaho-stored user:" + chain );
      s.logout();
    } finally {
      jr2.shutdown();
    }
  }

  private static int typeFolders( org.apache.jackrabbit.oak.spi.state.NodeBuilder folder ) {
    int fixed = 0;
    if ( !folder.hasProperty( "jcr:primaryType" ) ) {
      folder.setProperty( "jcr:primaryType", "rep:AuthorizableFolder", org.apache.jackrabbit.oak.api.Type.NAME );
      fixed++;
    }
    for ( String name : folder.getChildNodeNames() ) {
      org.apache.jackrabbit.oak.spi.state.NodeBuilder child = folder.getChildNode( name );
      // only folders: users and groups are typed nodes and are left alone
      if ( !child.hasProperty( "jcr:primaryType" ) || "rep:AuthorizableFolder".equals(
        child.getProperty( "jcr:primaryType" ).getValue( org.apache.jackrabbit.oak.api.Type.NAME ) ) ) {
        fixed += typeFolders( child );
      }
    }
    return fixed;
  }

  private static String findTiffany( Session s ) throws Exception {
    javax.jcr.query.QueryManager qm = s.getWorkspace().getQueryManager();
    NodeIterator it = qm.createQuery( "//element(*, rep:User)[@rep:principalName = 'tiffany']", "xpath" )
      .execute().getNodes();
    return it.nextNode().getPath();
  }

  private static void inspectTarget( Repository oak ) throws Exception {
    Session s = oak.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
    try {
      List<String> names = new ArrayList<>();
      NodeIterator children = s.getNode( "/content" ).getNodes();
      while ( children.hasNext() ) {
        Node c = children.nextNode();
        names.add( c.getName() + ( c.getIndex() > 1 ? "[" + c.getIndex() + "]" : "" ) );
      }
      System.out.println( "OAK-PROBE upgrade: children of /content after upgrade: " + names );

      VersionIterator versions =
        s.getWorkspace().getVersionManager().getVersionHistory( "/content/report" ).getAllVersions();
      int versionCount = 0; // Oak's iterator reports its size as -1 (unknown)
      while ( versions.hasNext() ) {
        versions.nextVersion();
        versionCount++;
      }
      System.out.println( "OAK-PROBE upgrade: versions of /content/report (incl. root version): " + versionCount );
      assertEquals( "root version plus two check-ins", 3, versionCount );
      assertEquals( 2, s.getProperty( "/content/report/data" ).getBinary().getSize() );

      List<String> aces = new ArrayList<>();
      for ( AccessControlPolicy p : s.getAccessControlManager().getPolicies( "/content" ) ) {
        if ( p instanceof AccessControlList ) {
          for ( AccessControlEntry e : ( (AccessControlList) p ).getAccessControlEntries() ) {
            aces.add( e.getPrincipal().getName() + "=" + e.getPrivileges().length + " privileges" );
          }
        }
      }
      System.out.println( "OAK-PROBE upgrade: ACL on /content: " + aces );
      assertTrue( "ACL kept", aces.stream().anyMatch( a -> a.startsWith( "everyone=" ) ) );

      org.apache.jackrabbit.api.security.user.UserManager users = ( (JackrabbitSession) s ).getUserManager();
      boolean suzy = users.getAuthorizable( "suzy" ) != null;
      org.apache.jackrabbit.api.security.user.Authorizable tiffany = users.getAuthorizable( "tiffany" );
      System.out.println( "OAK-PROBE upgrade: user from the JR2 security workspace (suzy) present: " + suzy );
      System.out.println( "OAK-PROBE upgrade: user stored the Pentaho way, default workspace (tiffany) present: "
        + ( tiffany != null ) + ( tiffany != null ? " at " + tiffany.getPath() : "" ) );
      // Oak has one workspace and oak-upgrade copies the default one: the security workspace is not migrated
      assertTrue( "Pentaho-stored users must survive the upgrade", tiffany != null );
    } finally {
      s.logout();
    }
  }
}
