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
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.file.Files;

import javax.jcr.Node;
import javax.jcr.Session;
import javax.jcr.version.VersionManager;

import org.apache.commons.io.FileUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.core.io.FileSystemResource;

/** CWBA-178: the Oak backend on its file store (TarMK), as the bundled server uses it: no database. */
@SuppressWarnings( "nls" )
public class SegmentStoreBackendTest {

  private File dir;

  private OakRepositoryBackend backend;

  @Before
  public void setUp() throws Exception {
    dir = Files.createTempDirectory( "oak-segment" ).toFile();
    backend = segmentBackend( new File( dir, "oak" ) );
  }

  @After
  public void tearDown() throws Exception {
    backend.stop();
    FileUtils.deleteDirectory( dir );
  }

  private static OakRepositoryBackend segmentBackend( File store ) {
    OakRepositoryBackend b = new OakRepositoryBackend();
    b.setStore( "segment" );
    b.setSegmentDirectory( new FileSystemResource( store ) );
    return b;
  }

  @Test
  public void keepsContentAcrossRestartsWithoutADatabase() throws Exception {
    backend.start();
    Session s = backend.loginAsSystem();
    Node file = s.getRootNode().addNode( "report", "nt:unstructured" );
    file.addMixin( "mix:versionable" );
    file.setProperty( "rev", 1 );
    s.save();
    VersionManager vm = s.getWorkspace().getVersionManager();
    vm.checkin( "/report" );
    vm.checkout( "/report" );
    s.getNode( "/report" ).setProperty( "rev", 2 );
    s.save();
    vm.checkin( "/report" );
    s.logout();
    backend.stop();
    assertTrue( "store files written", new File( dir, "oak" ).list().length > 0 );

    backend = segmentBackend( new File( dir, "oak" ) );
    backend.start();
    s = backend.loginAsSystem();
    assertEquals( 2, s.getProperty( "/report/rev" ).getLong() );
    javax.jcr.version.VersionIterator versions = s.getWorkspace().getVersionManager().getVersionHistory( "/report" )
      .getAllVersions();
    int count = 0;
    while ( versions.hasNext() ) {
      versions.nextVersion();
      count++;
    }
    assertEquals( "root version and two check-ins", 3, count );
    // what the backend sets up on start is there too: Pentaho's index, the user store's ACL, no Oak admin password
    assertTrue( s.nodeExists( "/oak:index/" + PentahoIndexInitializer.TRASH_INDEX ) );
    assertTrue( s.getAccessControlManager().getPolicies( "/rep:security" ).length > 0 );
    try {
      backend.start();
      fail( "already started" );
    } catch ( IllegalStateException expected ) {
      // one store, one repository
    }
    s.logout();
  }

  @Test
  public void theUpgradeGuardCoversTheSegmentStore() throws Exception {
    File home = new File( dir, "jackrabbit2/workspaces/default" );
    assertTrue( home.mkdirs() );
    assertTrue( new File( home, "workspace.xml" ).createNewFile() );
    backend.setJackrabbit2Home( new FileSystemResource( new File( dir, "jackrabbit2" ) ) );
    try {
      backend.start();
      fail( "an empty Oak repository over Jackrabbit 2 data must be refused" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "migration tool" ) );
    }
    assertFalse( "the store is released after a refused start", new File( dir, "oak/repo.lock" ).exists()
      && !new File( dir, "oak/repo.lock" ).delete() );
    backend.setAllowEmptyOverJackrabbit2( "true" );
    backend.start();
  }

  @Test
  public void aSegmentStoreNeedsADirectory() throws Exception {
    OakRepositoryBackend b = new OakRepositoryBackend();
    b.setStore( "segment" );
    try {
      b.start();
      fail( "no directory" );
    } catch ( IllegalStateException expected ) {
      assertTrue( expected.getMessage().contains( "segmentDirectory" ) );
    }
  }
}
