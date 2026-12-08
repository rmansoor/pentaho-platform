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
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import javax.jcr.NamespaceRegistry;
import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import javax.jcr.nodetype.NodeDefinition;
import javax.jcr.nodetype.NodeDefinitionTemplate;
import javax.jcr.nodetype.NodeTypeDefinition;
import javax.jcr.nodetype.NodeTypeManager;
import javax.jcr.nodetype.NodeTypeTemplate;
import javax.jcr.version.OnParentVersionAction;
import javax.jcr.version.Version;
import javax.jcr.version.VersionIterator;
import javax.jcr.version.VersionManager;

import org.apache.commons.io.FileUtils;
import org.apache.jackrabbit.core.RepositoryImpl;
import org.apache.jackrabbit.core.config.RepositoryConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.PentahoJcrConstants;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.OakRepositoryBackend;
import org.pentaho.platform.repository2.unified.jcr.sejcr.NodeTypeDefinitionProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.FileNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.FolderNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.HierarchyNodeNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.InternalFolderNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.LocaleNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.LocalizedStringNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.LockTokenStorageNtdProvider;
import org.pentaho.platform.repository2.unified.jcr.sejcr.ntdproviders.VersionableNtdProvider;
import org.springframework.core.io.FileSystemResource;

/**
 * CWBA-124 (review of #42): a repository made with the old pho_nt:pentahoInternalFolder, whose children were IGNORE on
 * versioning, takes the new definition (COPY) through the platform's startup call
 * (CredentialsStrategySessionFactory#registerNodeTypes: every provider, allowUpdate=true), on both engines: the
 * content made before stays as it was, and new versions of a node-data file keep their data.
 */
public class NodeTypeUpgradeTest {

  private File dir;

  @Before
  public void setUp() throws Exception {
    dir = Files.createTempDirectory( "nodetype-upgrade" ).toFile();
  }

  @After
  public void tearDown() throws Exception {
    FileUtils.deleteDirectory( dir );
  }

  /** What a session gives the test: open, and close (the repository's own shutdown included). */
  private interface Engine {
    Session open() throws Exception;

    void close() throws Exception;
  }

  @Test
  public void jackrabbit2TakesTheNewDefinition() throws Exception {
    File config = new File( dir, "repository.xml" );
    FileUtils.writeStringToFile( config, JackrabbitToOakMigrationTest.JR2_CONFIG, StandardCharsets.UTF_8 );
    upgrade( new Engine() {
      private RepositoryImpl jr2;

      @Override
      public Session open() throws Exception {
        jr2 = RepositoryImpl.create( RepositoryConfig.create( config.getPath(), dir.getPath() ) );
        return jr2.login( new SimpleCredentials( "admin", "admin".toCharArray() ) );
      }

      @Override
      public void close() {
        jr2.shutdown();
      }
    } );
  }

  @Test
  public void oakTakesTheNewDefinition() throws Exception {
    upgrade( new Engine() {
      private OakRepositoryBackend oak;

      @Override
      public Session open() throws Exception {
        oak = new OakRepositoryBackend();
        oak.setStore( "segment" );
        oak.setSegmentDirectory( new FileSystemResource( new File( dir, "oak" ) ) );
        oak.start();
        return oak.loginAsSystem();
      }

      @Override
      public void close() throws Exception {
        oak.stop();
      }
    } );
  }

  private void upgrade( Engine engine ) throws Exception {
    // before: the old definition, and content made with it
    Session s = engine.open();
    try {
      registerNamespaces( s );
      register( s, true );
      assertEquals( "IGNORE", childAction( s ) );
      Node folder = s.getRootNode().addNode( "existing", "nt:unstructured" );
      for ( int i = 0; i < 20; i++ ) {
        folder.addNode( "file" + i, "nt:unstructured" ).setProperty( "n", i );
      }
      nodeDataFile( s, "existing.kps", "old" );
      s.save();
      s.logout();
    } finally {
      engine.close();
    }

    // the restart: the platform registers its node types again, allowUpdate=true
    s = engine.open();
    try {
      assertEquals( "the old definition was kept until the update", "IGNORE", childAction( s ) );
      register( s, false );
      assertEquals( "COPY", childAction( s ) );
      Node folder = s.getNode( "/existing" );
      for ( int i = 0; i < 20; i++ ) {
        assertEquals( i, folder.getNode( "file" + i ).getProperty( "n" ).getLong() );
      }
      String data = "jcr:content/" + prefix( s, PentahoJcrConstants.PHO_NS ) + ":partitionSchema";
      assertEquals( "old", s.getNode( "/existing.kps" ).getNode( data ).getProperty( "description" ).getString() );

      // a node-data file made and versioned after the update keeps its data in every version
      nodeDataFile( s, "new.kps", "v1" );
      s.save();
      VersionManager vm = s.getWorkspace().getVersionManager();
      vm.checkin( "/new.kps" );
      vm.checkout( "/new.kps" );
      s.getNode( "/new.kps" ).getNode( data ).setProperty( "description", "v2" );
      s.save();
      vm.checkin( "/new.kps" );
      List<String> kept = new ArrayList<>();
      for ( VersionIterator it = vm.getVersionHistory( "/new.kps" ).getAllVersions(); it.hasNext(); ) {
        Version v = it.nextVersion();
        if ( !"jcr:rootVersion".equals( v.getName() ) ) {
          assertTrue( "version " + v.getName() + " lost its data", v.getFrozenNode().hasNode( data ) );
          kept.add( v.getFrozenNode().getNode( data ).getProperty( "description" ).getString() );
        }
      }
      assertEquals( List.of( "v1", "v2" ), kept );
      s.logout();
    } finally {
      engine.close();
    }

    // and the update stays: a later start finds COPY
    s = engine.open();
    try {
      assertEquals( "COPY", childAction( s ) );
      assertTrue( s.getNode( "/existing" ).hasNode( "file19" ) );
      s.logout();
    } finally {
      engine.close();
    }
  }

  private static void registerNamespaces( Session s ) throws Exception {
    NamespaceRegistry ns = s.getWorkspace().getNamespaceRegistry();
    String[][] all = { { "pho", PentahoJcrConstants.PHO_NS }, { "pho_nt", PentahoJcrConstants.PHO_NT_NS },
      { "pho_mix", PentahoJcrConstants.PHO_MIX_NS } };
    for ( String[] p : all ) {
      if ( !java.util.Arrays.asList( ns.getURIs() ).contains( p[ 1 ] ) ) {
        ns.registerNamespace( p[ 0 ], p[ 1 ] );
      }
    }
  }

  /** The platform's startup call; {@code old}: with the children of pentahoInternalFolder IGNORE, as before #42. */
  private static void register( Session s, boolean old ) throws Exception {
    NodeTypeManager ntm = s.getWorkspace().getNodeTypeManager();
    NodeTypeDefinitionProvider[] providers = { new InternalFolderNtdProvider(), new LocalizedStringNtdProvider(),
      new HierarchyNodeNtdProvider(), new FileNtdProvider(), new FolderNtdProvider(), new LockTokenStorageNtdProvider(),
      new VersionableNtdProvider(), new LocaleNtdProvider() };
    List<NodeTypeDefinition> ntds = new ArrayList<>();
    for ( NodeTypeDefinitionProvider p : providers ) {
      NodeTypeDefinition d = p.getNodeTypeDefinition( ntm, s.getValueFactory(), s.getRepository() );
      if ( old && p instanceof InternalFolderNtdProvider ) {
        for ( Object child : ( (NodeTypeTemplate) d ).getNodeDefinitionTemplates() ) {
          NodeDefinitionTemplate t = (NodeDefinitionTemplate) child;
          if ( "*".equals( t.getName() ) ) {
            t.setOnParentVersion( OnParentVersionAction.IGNORE );
          }
        }
      }
      ntds.add( d );
    }
    ntm.registerNodeTypes( ntds.toArray( new NodeTypeDefinition[ 0 ] ), true );
  }

  private static String childAction( Session s ) throws Exception {
    for ( NodeDefinition d : s.getWorkspace().getNodeTypeManager().getNodeType( "pho_nt:pentahoInternalFolder" )
      .getDeclaredChildNodeDefinitions() ) {
      if ( "*".equals( d.getName() ) ) {
        return OnParentVersionAction.nameFromValue( d.getOnParentVersion() );
      }
    }
    return null;
  }

  /** A node-data file as JcrRepositoryFileUtils makes one: pentahoFile, its jcr:content, the data child. */
  private static void nodeDataFile( Session s, String name, String description ) throws Exception {
    String nt = prefix( s, PentahoJcrConstants.PHO_NT_NS ) + ":";
    String pho = prefix( s, PentahoJcrConstants.PHO_NS ) + ":";
    String mix = prefix( s, PentahoJcrConstants.PHO_MIX_NS ) + ":";
    Node file = s.getRootNode().addNode( name, nt + "pentahoFile" );
    file.setProperty( pho + "contentType", "application/vnd.pentaho.partitionschema" );
    file.setProperty( pho + "lastModified", Calendar.getInstance() );
    file.addMixin( "mix:referenceable" );
    file.addMixin( mix + "pentahoVersionable" );
    file.addNode( "jcr:content", nt + "pentahoInternalFolder" ).addNode( pho + "partitionSchema", "nt:unstructured" )
      .setProperty( "description", description );
  }

  private static String prefix( Session s, String uri ) throws Exception {
    return s.getNamespacePrefix( uri );
  }
}
