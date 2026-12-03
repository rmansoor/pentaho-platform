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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.nodetype.NodeTypeManager;
import javax.jcr.nodetype.NodeTypeTemplate;
import javax.jcr.version.VersionManager;

import org.apache.commons.io.FileUtils;
import org.apache.jackrabbit.core.RepositoryImpl;
import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.apache.jackrabbit.oak.api.PropertyState;
import org.apache.jackrabbit.oak.plugins.document.DocumentNodeStore;
import org.apache.jackrabbit.oak.plugins.document.rdb.RDBDocumentNodeStoreBuilder;
import org.apache.jackrabbit.oak.spi.state.NodeState;
import org.apache.jackrabbit.oak.upgrade.RepositoryUpgrade;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.Test;

/**
 * CWBA-126 probe: Pentaho versions files with a mixin extending mix:simpleVersionable on Jackrabbit 2
 * (pho_mix:pentahoVersionable); on Oak it extends mix:versionable. What does oak-upgrade bring over for a
 * simple-versioned node, and can the mixin then be re-registered as Pentaho does (allowUpdate)?
 */
@SuppressWarnings( "nls" )
public class SimpleVersioningUpgradeProbeTest {

  private static NodeTypeTemplate mixin( NodeTypeManager ntm, String supertype ) throws Exception {
    NodeTypeTemplate t = ntm.createNodeTypeTemplate();
    t.setName( "test:versionable" );
    t.setMixin( true );
    t.setDeclaredSuperTypeNames( new String[] { supertype } );
    return t;
  }

  @Test
  public void probeSimpleVersionedNodes() throws Exception {
    File home = Files.createTempDirectory( "jr2-simple" ).toFile();
    try {
      File configFile = new File( home, "repository.xml" );
      FileUtils.writeStringToFile( configFile, OakUpgradeProbeTest.JR2_CONFIG, StandardCharsets.UTF_8 );
      RepositoryImpl jr2 = RepositoryImpl.create( RepositoryConfig.create( configFile.getPath(), home.getPath() ) );
      try {
        Session s = jr2.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
        s.getWorkspace().getNamespaceRegistry().registerNamespace( "test", "http://example.com/test" );
        NodeTypeManager ntm = s.getWorkspace().getNodeTypeManager();
        ntm.registerNodeType( mixin( ntm, "mix:simpleVersionable" ), false );
        Node file = s.getRootNode().addNode( "file", "nt:unstructured" );
        file.addMixin( "mix:referenceable" );
        file.addMixin( "test:versionable" );
        file.setProperty( "rev", 1 );
        s.save();
        VersionManager vm = s.getWorkspace().getVersionManager();
        vm.checkin( "/file" );
        vm.checkout( "/file" );
        file.setProperty( "rev", 2 );
        s.save();
        vm.checkin( "/file" );
        System.out.println( "OAK-PROBE simple: JR2 properties: " + names( file ) );
        s.logout();
      } finally {
        jr2.shutdown();
      }

      JdbcDataSource ds = new JdbcDataSource();
      ds.setURL( "jdbc:h2:mem:oak-simple-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
      DocumentNodeStore store = RDBDocumentNodeStoreBuilder.newRDBDocumentNodeStoreBuilder().setRDBConnection( ds )
        .build();
      try {
        RepositoryUpgrade.copy( RepositoryConfig.create( configFile.getPath(), home.getPath() ), store );
        NodeState file = store.getRoot().getChildNode( "file" );
        StringBuilder props = new StringBuilder();
        for ( PropertyState p : file.getProperties() ) {
          props.append( p.getName() ).append( '=' ).append( p.toString().replaceAll( ".*= ", "" ) ).append( "; " );
        }
        System.out.println( "OAK-PROBE simple: Oak properties after copy: " + props );
        NodeState storage = store.getRoot().getChildNode( "jcr:system" ).getChildNode( "jcr:versionStorage" );
        System.out.println( "OAK-PROBE simple: version storage has children: " + storage.getChildNodeCount( 100 ) );
        // the repair: link the node to its copied history, as mix:versionable needs
        String uuid = file.getString( "jcr:uuid" );
        NodeState history = findHistory( storage, uuid );
        System.out.println( "OAK-PROBE simple: history found: " + ( history != null ) );
        String base = null;
        long latest = Long.MIN_VALUE;
        for ( String name : history.getChildNodeNames() ) {
          NodeState v = history.getChildNode( name );
          if ( "nt:version".equals( v.getName( "jcr:primaryType" ) ) && !"jcr:rootVersion".equals( name ) ) {
            long created = org.apache.jackrabbit.util.ISO8601.parse( v.getProperty( "jcr:created" ).getValue(
              org.apache.jackrabbit.oak.api.Type.DATE ) ).getTimeInMillis();
            if ( created >= latest ) {
              latest = created;
              base = v.getString( "jcr:uuid" );
            }
          }
        }
        org.apache.jackrabbit.oak.spi.state.NodeBuilder root = store.getRoot().builder();
        org.apache.jackrabbit.oak.spi.state.NodeBuilder fb = root.getChildNode( "file" );
        fb.setProperty( "jcr:versionHistory", history.getString( "jcr:uuid" ), org.apache.jackrabbit.oak.api.Type.REFERENCE );
        fb.setProperty( "jcr:baseVersion", base, org.apache.jackrabbit.oak.api.Type.REFERENCE );
        fb.setProperty( "jcr:predecessors", java.util.Collections.<String>emptyList(),
          org.apache.jackrabbit.oak.api.Type.REFERENCES );
        store.merge( root, org.apache.jackrabbit.oak.spi.commit.EmptyHook.INSTANCE,
          org.apache.jackrabbit.oak.spi.commit.CommitInfo.EMPTY );
      } finally {
        store.dispose();
      }

      OakRepositoryBackend backend = new OakRepositoryBackend();
      backend.setDataSource( ds );
      try {
        Session s = OakTestSessions.system( backend.start() );
        NodeTypeManager ntm = s.getWorkspace().getNodeTypeManager();
        String outcome;
        try {
          ntm.registerNodeType( mixin( ntm, "mix:versionable" ), true );
          outcome = "re-registered as mix:versionable";
        } catch ( Exception e ) {
          outcome = "refused: " + e;
        }
        System.out.println( "OAK-PROBE simple: re-registration: " + outcome );
        try {
          s.getWorkspace().getVersionManager().checkout( "/file" );
          s.getNode( "/file" ).setProperty( "rev", 3 );
          s.save();
          javax.jcr.version.Version v = s.getWorkspace().getVersionManager().checkin( "/file" );
          javax.jcr.version.VersionIterator all = s.getWorkspace().getVersionManager().getVersionHistory( "/file" )
            .getAllVersions();
          int count = 0;
          while ( all.hasNext() ) {
            all.nextVersion();
            count++;
          }
          System.out.println( "OAK-PROBE simple: checkin on Oak after migration: ok, new version " + v.getName()
            + ", versions incl. root: " + count );
        } catch ( Exception e ) {
          System.out.println( "OAK-PROBE simple: checkin on Oak after migration: " + e );
        }
        s.logout();
      } finally {
        backend.stop();
      }
    } finally {
      FileUtils.deleteDirectory( home );
    }
  }

  private static NodeState findHistory( NodeState folder, String versionableUuid ) {
    for ( String name : folder.getChildNodeNames() ) {
      NodeState child = folder.getChildNode( name );
      if ( "nt:versionHistory".equals( child.getName( "jcr:primaryType" ) ) ) {
        if ( versionableUuid.equals( child.getString( "jcr:versionableUuid" ) ) ) {
          return child;
        }
      } else {
        NodeState found = findHistory( child, versionableUuid );
        if ( found != null ) {
          return found;
        }
      }
    }
    return null;
  }

  private static String names( Node n ) throws Exception {
    StringBuilder b = new StringBuilder();
    javax.jcr.PropertyIterator it = n.getProperties();
    while ( it.hasNext() ) {
      b.append( it.nextProperty().getName() ).append( ' ' );
    }
    return b.toString();
  }
}
