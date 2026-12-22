/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/
package org.pentaho.platform.repository2.unified;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CWDI-367: what the repository counts as a possible change of PDI's shared objects, and when. */
public class SharedObjectsGenerationTest {
  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );
  private final IUnifiedRepository repository = new ExceptionLoggingDecorator( stored, Map.of() );

  @Before
  public void setUp() throws Exception {
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    // An administrator, so that no write is refused on the way.
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    PentahoSystem.registerObject( policy );
    // In these tests a file's id is its path.
    when( stored.getFileById( any() ) ).thenAnswer( call -> at( call.getArgument( 0 ).toString() ) );
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
  }

  private static RepositoryFile at( String path ) {
    return new RepositoryFile.Builder( path, path.substring( path.lastIndexOf( '/' ) + 1 ) ).path( path ).build();
  }

  /** How much the count moves while the work runs. */
  private static long counted( Runnable work ) {
    long before = SharedObjectsGeneration.current();
    work.run();
    return SharedObjectsGeneration.current() - before;
  }

  @Test
  public void sharedObjectsAreUnderEtcPdi() {
    assertTrue( SharedObjectsGeneration.isSharedObjects( "/etc/pdi" ) );
    assertTrue( SharedObjectsGeneration.isSharedObjects( "/etc/pdi/databases/warehouse.kdb" ) );
    assertTrue( SharedObjectsGeneration.isSharedObjects( "/etc/pdi/slaveServers/worker.ksl" ) );
    // Where they are can be made: /etc and the root.
    assertTrue( SharedObjectsGeneration.isSharedObjects( "/etc" ) );
    assertTrue( SharedObjectsGeneration.isSharedObjects( "/" ) );
    // Not known: counted, to be safe.
    assertTrue( SharedObjectsGeneration.isSharedObjects( null ) );

    assertFalse( SharedObjectsGeneration.isSharedObjects( "/etc/pdi-notes" ) );
    assertFalse( SharedObjectsGeneration.isSharedObjects( "/etc/mondrian/Sales" ) );
    assertFalse( SharedObjectsGeneration.isSharedObjects( "/home/admin/load.ktr" ) );
    assertFalse( SharedObjectsGeneration.isSharedObjects( "/public/pdi/databases" ) );
  }

  @Test
  public void aConnectionMadeOrChangedIsCounted() {
    RepositoryFile connection = at( "/etc/pdi/databases/warehouse.kdb" );
    when( stored.createFile( any(), any(), any(), nullable( String.class ) ) ).thenReturn( connection );
    when( stored.createFile( any(), any(), any(), any(), nullable( String.class ) ) ).thenReturn( connection );
    when( stored.updateFile( any(), any(), nullable( String.class ) ) ).thenReturn( connection );
    when( stored.createFolder( any(), any(), nullable( String.class ) ) ).thenReturn( at( "/etc/pdi/slaveServers" ) );
    when( stored.updateFolder( any(), nullable( String.class ) ) ).thenReturn( at( "/etc/pdi" ) );

    assertEquals( 1, counted( () -> repository.createFile( "/etc/pdi/databases", connection, null, null ) ) );
    assertEquals( 1, counted( () -> repository.createFile( "/etc/pdi/databases", connection, null, null, null ) ) );
    assertEquals( 1, counted( () -> repository.updateFile( connection, null, null ) ) );
    assertEquals( 1, counted( () -> repository.createFolder( "/etc/pdi", at( "/etc/pdi/slaveServers" ), null ) ) );
    assertEquals( 1, counted( () -> repository.updateFolder( at( "/etc/pdi" ), null ) ) );
  }

  @Test
  public void otherFilesMadeOrChangedAreNot() {
    RepositoryFile report = at( "/home/admin/sales.prpt" );
    when( stored.createFile( any(), any(), any(), nullable( String.class ) ) ).thenReturn( report );
    when( stored.updateFile( any(), any(), nullable( String.class ) ) ).thenReturn( report );
    when( stored.createFolder( any(), any(), nullable( String.class ) ) ).thenReturn( at( "/home/admin/q4" ) );

    assertEquals( 0, counted( () -> repository.createFile( "/home/admin", report, null, null ) ) );
    assertEquals( 0, counted( () -> repository.updateFile( report, null, null ) ) );
    assertEquals( 0, counted( () -> repository.createFolder( "/home/admin", at( "/home/admin/q4" ), null ) ) );
  }

  @Test
  public void aFileMadeInAFolderThatIsNotKnownIsCounted() {
    when( stored.getFileById( "gone" ) ).thenReturn( null );
    RepositoryFile report = at( "/home/admin/sales.prpt" );
    when( stored.createFile( any(), any(), any(), nullable( String.class ) ) ).thenReturn( report );

    assertEquals( 1, counted( () -> repository.createFile( "gone", report, null, null ) ) );
  }

  @Test
  public void theFileAWriteGivesBackIsNotRead() {
    // It may be a proxy that loads itself later: reading it at once would fix its path while the file still exists.
    RepositoryFile given = mock( RepositoryFile.class );
    when( stored.createFile( any(), any(), any(), nullable( String.class ) ) ).thenReturn( given );
    when( stored.updateFile( any(), any(), nullable( String.class ) ) ).thenReturn( given );
    when( stored.createFolder( any(), any(), nullable( String.class ) ) ).thenReturn( given );

    repository.createFile( "/etc/pdi/databases", at( "/etc/pdi/databases/warehouse.kdb" ), null, null );
    repository.updateFile( at( "/etc/pdi/databases/warehouse.kdb" ), null, null );
    repository.createFolder( "/etc/pdi", at( "/etc/pdi/slaveServers" ), null );
    verifyNoInteractions( given );
  }

  @Test
  public void everyRemoveMoveCopyAndRestoreIsCounted() {
    String id = "/home/admin/sales.prpt";
    assertEquals( 1, counted( () -> repository.deleteFile( id, null ) ) );
    assertEquals( 1, counted( () -> repository.deleteFile( id, true, null ) ) );
    assertEquals( 1, counted( () -> repository.deleteFileAtVersion( id, "1.0" ) ) );
    assertEquals( 1, counted( () -> repository.restoreFileAtVersion( id, "1.0", null ) ) );
    assertEquals( 1, counted( () -> repository.undeleteFile( id, null ) ) );
    assertEquals( 1, counted( () -> repository.moveFile( id, "/home/admin/old", null ) ) );
    assertEquals( 1, counted( () -> repository.copyFile( id, "/home/admin/old", null ) ) );
  }

  @Test
  public void aWriteThatFailsIsNotCounted() {
    when( stored.updateFile( any(), any(), nullable( String.class ) ) ).thenThrow( new IllegalStateException( "no" ) );
    doThrow( new IllegalStateException( "no" ) ).when( stored ).deleteFile( eq( "/etc/pdi/databases/warehouse.kdb" ),
      nullable( String.class ) );

    assertEquals( 0, counted( () -> assertThrows( RuntimeException.class,
      () -> repository.updateFile( at( "/etc/pdi/databases/warehouse.kdb" ), null, null ) ) ) );
    assertEquals( 0, counted( () -> assertThrows( RuntimeException.class,
      () -> repository.deleteFile( "/etc/pdi/databases/warehouse.kdb", null ) ) ) );
  }

  @Test
  public void readsAreNotCounted() {
    when( stored.getFile( anyString() ) ).thenReturn( at( "/etc/pdi/databases/warehouse.kdb" ) );
    assertEquals( 0, counted( () -> repository.getFile( "/etc/pdi/databases/warehouse.kdb" ) ) );
  }
}
