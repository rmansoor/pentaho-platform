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
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/** Under /etc, changes are for administrators and the system, but in the folders users publish to. */
public class EtcWritesTest {
  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );
  private final IUnifiedRepository repository = new ExceptionLoggingDecorator( stored, Map.of() );
  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );

  @Before
  public void setUp() throws Exception {
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    PentahoSystem.registerObject( policy );
    for ( String path : List.of( "/", "/etc", "/etc/settings", "/etc/mondrian", "/etc/mondrian/Sales", "/etc/metadata",
      "/etc/pdi", "/etc/pdi/databases", "/home/pub", "/etc/pdi-notes" ) ) {
      file( path, true );
    }
    for ( String path : List.of( "/etc/settings/file", "/etc/mondrian/Sales/schema.xml", "/etc/metadata/sales.xmi",
      "/etc/pdi/databases/warehouse.kdb", "/home/pub/report.prpt" ) ) {
      file( path, false );
    }
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
  }

  /** The id of a file is its path. */
  private RepositoryFile file( String path, boolean folder ) {
    RepositoryFile file = new RepositoryFile.Builder( path, path.substring( path.lastIndexOf( '/' ) + 1 ) )
      .path( path ).folder( folder ).build();
    when( stored.getFile( path ) ).thenReturn( file );
    when( stored.getFileById( path ) ).thenReturn( file );
    return file;
  }

  private void administrator( boolean is ) {
    when( policy.isAllowed( anyString() ) )
      .thenAnswer( call -> is && AdministerSecurityAction.NAME.equals( call.getArgument( 0 ) ) );
  }

  private interface Call {
    Object call() throws Exception;
  }

  /** Every change to a file, by its id, under the folder; or in the folder; or into it. */
  private Map<String, Call> changes( String folder, String file ) {
    RepositoryFile it = stored.getFile( file );
    RepositoryFile made = new RepositoryFile.Builder( "made" ).build();
    RepositoryFileAcl acl = new RepositoryFileAcl.Builder( file, "admin", RepositoryFileSid.Type.USER ).build();
    Map<String, Call> calls = new LinkedHashMap<>();
    calls.put( "create in", () -> repository.createFile( folder, made, null, null ) );
    calls.put( "create in, with permissions", () -> repository.createFile( folder, made, null, acl, null ) );
    calls.put( "create a folder in", () -> repository.createFolder( folder, made, null ) );
    calls.put( "create a folder in, with permissions", () -> repository.createFolder( folder, made, acl, null ) );
    calls.put( "update", () -> repository.updateFile( it, null, null ) );
    calls.put( "update the folder", () -> repository.updateFolder( stored.getFile( folder ), null ) );
    calls.put( "change permissions", () -> repository.updateAcl( acl ) );
    calls.put( "remove", () -> run( () -> repository.deleteFile( file, null ) ) );
    calls.put( "remove for good", () -> run( () -> repository.deleteFile( file, true, null ) ) );
    calls.put( "remove a version", () -> run( () -> repository.deleteFileAtVersion( file, "1.0" ) ) );
    calls.put( "restore a version", () -> run( () -> repository.restoreFileAtVersion( file, "1.0", null ) ) );
    calls.put( "lock", () -> run( () -> repository.lockFile( file, null ) ) );
    calls.put( "unlock", () -> run( () -> repository.unlockFile( file ) ) );
    calls.put( "move away", () -> run( () -> repository.moveFile( file, "/home/pub", null ) ) );
    calls.put( "move in", () -> run( () -> repository.moveFile( "/home/pub/report.prpt", folder, null ) ) );
    calls.put( "copy in", () -> run( () -> repository.copyFile( "/home/pub/report.prpt", folder, null ) ) );
    calls.put( "copy in under a name", () -> run( () -> repository.copyFile( "/home/pub/report.prpt",
      folder + "/copy.prpt", null ) ) );
    calls.put( "metadata", () -> run( () -> repository.setFileMetadata( file, Map.of() ) ) );
    calls.put( "texts by id", () -> run( () -> repository.setLocalePropertiesForFileById( file, "de", new Properties() ) ) );
    calls.put( "texts by path", () -> run( () -> repository.setLocalePropertiesForFileByPath( file, "de", new Properties() ) ) );
    calls.put( "texts", () -> run( () -> repository.setLocalePropertiesForFile( it, "de", new Properties() ) ) );
    calls.put( "remove texts", () -> run( () -> repository.deleteLocalePropertiesForFile( it, "de" ) ) );
    return calls;
  }

  private interface Work {
    void run() throws Exception;
  }

  private static Object run( Work work ) throws Exception {
    work.run();
    return "done";
  }

  @Test
  public void usersMayNotChangeFilesUnderEtc() {
    administrator( false );
    for ( Map.Entry<String, Call> change : changes( "/etc/settings", "/etc/settings/file" ).entrySet() ) {
      clearInvocations( stored );
      Exception e = assertThrows( change.getKey(), EtcWriteRefusedException.class, () -> change.getValue().call() );
      assertTrue( change.getKey(), e.getMessage().contains( "Only an administrator may change" ) );
      assertTrue( change.getKey() + " reached the repository", writes().isEmpty() );
    }
  }

  @Test
  public void usersMayStillChangeTheFoldersTheyPublishTo() throws Exception {
    administrator( false );
    String[][] open = { { "/etc/mondrian/Sales", "/etc/mondrian/Sales/schema.xml" },
      { "/etc/metadata", "/etc/metadata/sales.xmi" }, { "/etc/pdi/databases", "/etc/pdi/databases/warehouse.kdb" } };
    for ( String[] folder : open ) {
      for ( Map.Entry<String, Call> change : changes( folder[ 0 ], folder[ 1 ] ).entrySet() ) {
        if ( change.getKey().equals( "move away" ) ) {
          continue; // ends in /home/pub, which is open too, so it is checked below
        }
        try {
          change.getValue().call();
        } catch ( EtcWriteRefusedException e ) {
          fail( change.getKey() + " in " + folder[ 0 ] + ": " + e.getMessage() );
        }
      }
    }
  }

  @Test
  public void administratorsAndTheSystemChangeEverything() throws Exception {
    administrator( true );
    for ( Map.Entry<String, Call> change : changes( "/etc/settings", "/etc/settings/file" ).entrySet() ) {
      change.getValue().call();
    }
  }

  @Test
  public void readingIsNotAffected() {
    administrator( false );
    repository.getFile( "/etc/settings/file" );
    repository.getDataForRead( "/etc/settings/file", NodeRepositoryFileData.class );
    repository.getChildren( "/etc" );
    repository.getFileMetadata( "/etc/settings/file" );
  }

  @Test
  public void filesElsewhereAreNotAffected() throws Exception {
    administrator( false );
    repository.createFile( "/home/pub", new RepositoryFile.Builder( "new.prpt" ).build(), null, null );
    repository.deleteFile( "/home/pub/report.prpt", null );
    repository.createFolder( "/", new RepositoryFile.Builder( "public" ).folder( true ).build(), null );
  }

  @Test
  public void aFolderWhoseNameStartsLikeAnOpenOneIsNotOpen() {
    administrator( false );
    assertThrows( EtcWriteRefusedException.class,
      () -> repository.createFile( "/etc/pdi-notes", new RepositoryFile.Builder( "a" ).build(), null, null ) );
    assertThrows( EtcWriteRefusedException.class,
      () -> repository.createFolder( "/etc", new RepositoryFile.Builder( "pdi-notes" ).folder( true ).build(), null ) );
  }

  @Test
  public void pathsAreTakenAsTheyResolve() {
    assertTrue( EtcWrites.isClosed( EtcWrites.normalize( "/etc/pdi/../settings/file" ) ) );
    assertTrue( EtcWrites.isClosed( EtcWrites.normalize( "//etc//settings" ) ) );
    assertTrue( EtcWrites.isClosed( EtcWrites.normalize( "etc/settings" ) ) );
    assertTrue( EtcWrites.isClosed( EtcWrites.normalize( "/etc" ) ) );
    assertFalse( EtcWrites.isClosed( EtcWrites.normalize( "/etc/pdi/./databases" ) ) );
    assertFalse( EtcWrites.isClosed( EtcWrites.normalize( "/home/etc" ) ) );
    assertFalse( EtcWrites.isClosed( EtcWrites.normalize( "/etcetera" ) ) );
  }

  @Test
  public void aRenameOrMoveOutOfAnOpenFolderIntoAClosedOneIsRefused() {
    administrator( false );
    assertThrows( EtcWriteRefusedException.class,
      () -> repository.moveFile( "/etc/pdi/databases/warehouse.kdb", "/etc/settings", null ) );
    assertThrows( EtcWriteRefusedException.class,
      () -> repository.moveFile( "/etc/metadata/sales.xmi", "/etc/settings/sales.xmi", null ) );
  }

  @Test
  public void aFileComesBackFromTheTrashOnlyWhereItMayBeChanged() {
    administrator( false );
    RepositoryFile removed = new RepositoryFile.Builder( "t1", "file" ).path( "/home/pub/.trash/file" )
      .originalParentFolderPath( "/etc/settings" ).build();
    when( stored.getFileById( "t1" ) ).thenReturn( removed );
    assertThrows( EtcWriteRefusedException.class, () -> repository.undeleteFile( "t1", null ) );

    RepositoryFile mine = new RepositoryFile.Builder( "t2", "report.prpt" ).path( "/home/pub/.trash/report.prpt" )
      .originalParentFolderPath( "/home/pub" ).build();
    when( stored.getFileById( "t2" ) ).thenReturn( mine );
    repository.undeleteFile( "t2", null );
  }

  @Test
  public void eachRefusalIsLoggedOncePerUserAndPath() {
    administrator( false );
    EtcWrites etc = new EtcWrites( stored );
    for ( int i = 0; i < 3; i++ ) {
      assertThrows( EtcWriteRefusedException.class, () -> etc.checkId( "/etc/settings/file" ) );
    }
    assertEquals( 1, etc.loggedCount() );
    assertThrows( EtcWriteRefusedException.class, () -> etc.checkNew( "/etc/settings", "other" ) );
    assertEquals( 2, etc.loggedCount() );
  }

  /** What reached the stored repository, but lookups. */
  private List<String> writes() {
    return mockingDetails( stored ).getInvocations().stream().map( i -> i.getMethod().getName() )
      .filter( name -> !name.startsWith( "getFile" ) ).toList();
  }
}
