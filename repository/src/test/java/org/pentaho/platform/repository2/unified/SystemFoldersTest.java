/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/** Folders of the system under /etc: only the system and administrators reach them, whichever way they ask. */
public class SystemFoldersTest {
  private static final String SSO = "/etc/helix-sso";
  private static final String TOKENS = SSO + "/tokens";
  private static final String TOKEN = TOKENS + "/token-a";
  private static final Class<NodeRepositoryFileData> NODE = NodeRepositoryFileData.class;

  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );
  private final IUnifiedRepository repository = new ExceptionLoggingDecorator( stored, Map.of() );
  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );

  @Before
  public void setUp() throws Exception {
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    PentahoSystem.registerObject( policy );
    for ( String path : List.of( "/", "/etc", SSO, TOKENS, "/etc/other", "/home/pub", "/etc/helix-sso-notes" ) ) {
      file( path, true );
    }
    file( TOKEN, false );
    file( "/home/pub/token-b", false );
    file( "/etc/other/file", false );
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
    when( policy.isAllowed( anyString() ) ).thenAnswer( call -> is && AdministerSecurityAction.NAME.equals( call.getArgument( 0 ) ) );
  }

  private interface Call {
    Object call() throws Exception;
  }

  /** Every way to reach a file under the folder, or to move one into it. */
  private Map<String, Call> calls() {
    RepositoryFile token = stored.getFile( TOKEN );
    RepositoryFile planted = new RepositoryFile.Builder( "token-c" ).build();
    RepositoryFileAcl acl = new RepositoryFileAcl.Builder( TOKEN, "admin", RepositoryFileSid.Type.USER ).build();
    Map<String, Call> calls = new LinkedHashMap<>();
    calls.put( "create in", () -> repository.createFile( TOKENS, planted, null, null ) );
    calls.put( "create in, with an ACL", () -> repository.createFile( TOKENS, planted, null, acl, null ) );
    calls.put( "create folder in", () -> repository.createFolder( TOKENS, planted, null ) );
    calls.put( "create the folder itself", () -> repository.createFolder( "/etc", new RepositoryFile.Builder( "helix-sso" ).folder( true ).build(), null ) );
    calls.put( "update", () -> repository.updateFile( token, null, null ) );
    calls.put( "update the folder", () -> repository.updateFolder( stored.getFile( TOKENS ), null ) );
    calls.put( "read", () -> repository.getDataForRead( TOKEN, NODE ) );
    calls.put( "read to run", () -> repository.getDataForExecute( TOKEN, NODE ) );
    calls.put( "read in a batch", () -> repository.getDataForReadInBatch( List.of( token ), NODE ) );
    calls.put( "read to run in a batch", () -> repository.getDataForExecuteInBatch( List.of( token ), NODE ) );
    calls.put( "read a version", () -> repository.getDataAtVersionForRead( TOKEN, "1.0", NODE ) );
    calls.put( "read a version to run", () -> repository.getDataAtVersionForExecute( TOKEN, "1.0", NODE ) );
    calls.put( "file by path", () -> repository.getFile( TOKEN ) );
    calls.put( "file by path with texts", () -> repository.getFile( TOKEN, true ) );
    calls.put( "file by path, locale", () -> repository.getFile( TOKEN, (org.pentaho.platform.api.locale.IPentahoLocale) null ) );
    calls.put( "file by path, texts and locale", () -> repository.getFile( TOKEN, true, null ) );
    calls.put( "file by id", () -> repository.getFileById( TOKEN ) );
    calls.put( "file by id with texts", () -> repository.getFileById( TOKEN, true ) );
    calls.put( "file by id, locale", () -> repository.getFileById( TOKEN, (org.pentaho.platform.api.locale.IPentahoLocale) null ) );
    calls.put( "file by id, texts and locale", () -> repository.getFileById( TOKEN, true, null ) );
    calls.put( "file at a version", () -> repository.getFileAtVersion( TOKEN, "1.0" ) );
    calls.put( "permissions", () -> repository.getAcl( TOKEN ) );
    calls.put( "effective permissions", () -> repository.getEffectiveAces( TOKEN ) );
    calls.put( "effective permissions, forced", () -> repository.getEffectiveAces( TOKEN, true ) );
    calls.put( "change permissions", () -> repository.updateAcl( acl ) );
    calls.put( "access", () -> repository.hasAccess( TOKEN, EnumSet.of( RepositoryFilePermission.READ ) ) ? "yes" : null );
    calls.put( "versions", () -> repository.getVersionSummaries( TOKEN ) );
    calls.put( "a version", () -> repository.getVersionSummary( TOKEN, "1.0" ) );
    calls.put( "versions in a batch", () -> repository.getVersionSummaryInBatch( List.of( token ) ) );
    calls.put( "restore a version", () -> {
      repository.restoreFileAtVersion( TOKEN, "1.0", null );
      return null;
    } );
    calls.put( "remove a version", () -> {
      repository.deleteFileAtVersion( TOKEN, "1.0" );
      return null;
    } );
    calls.put( "trash", () -> {
      repository.deleteFile( TOKEN, null );
      return null;
    } );
    calls.put( "delete", () -> {
      repository.deleteFile( TOKEN, true, null );
      return null;
    } );
    calls.put( "restore from the trash", () -> {
      repository.undeleteFile( TOKEN, null );
      return null;
    } );
    calls.put( "lock", () -> {
      repository.lockFile( TOKEN, null );
      return null;
    } );
    calls.put( "unlock", () -> {
      repository.unlockFile( TOKEN );
      return null;
    } );
    calls.put( "may unlock", () -> repository.canUnlockFile( TOKEN ) ? "yes" : null );
    calls.put( "move out", () -> {
      repository.moveFile( TOKEN, "/home/pub/x", null );
      return null;
    } );
    calls.put( "move in", () -> {
      repository.moveFile( "/home/pub/token-b", TOKENS + "/token-b", null );
      return null;
    } );
    calls.put( "rename in", () -> {
      repository.moveFile( "/home/pub/token-b", TOKENS, null );
      return null;
    } );
    calls.put( "move the folder", () -> {
      repository.moveFile( SSO, "/home/pub/sso", null );
      return null;
    } );
    calls.put( "move a folder there", () -> {
      repository.moveFile( "/home/pub", SSO, null );
      return null;
    } );
    calls.put( "move /etc", () -> {
      repository.moveFile( "/etc", "/home/pub/etc", null );
      return null;
    } );
    calls.put( "copy out", () -> {
      repository.copyFile( TOKEN, "/home/pub/x", null );
      return null;
    } );
    calls.put( "copy in", () -> {
      repository.copyFile( "/home/pub/token-b", TOKENS + "/token-b", null );
      return null;
    } );
    calls.put( "copy /etc", () -> {
      repository.copyFile( "/etc", "/home/pub/etc", null );
      return null;
    } );
    calls.put( "trash /etc", () -> {
      repository.deleteFile( "/etc", null );
      return null;
    } );
    calls.put( "who refers to it", () -> repository.getReferrers( TOKEN ) );
    calls.put( "metadata", () -> repository.getFileMetadata( TOKEN ) );
    calls.put( "change metadata", () -> {
      repository.setFileMetadata( TOKEN, Map.of() );
      return null;
    } );
    calls.put( "locales by id", () -> repository.getAvailableLocalesForFileById( TOKEN ) );
    calls.put( "locales by path", () -> repository.getAvailableLocalesForFileByPath( TOKEN ) );
    calls.put( "locales of a file", () -> repository.getAvailableLocalesForFile( token ) );
    calls.put( "texts by id", () -> repository.getLocalePropertiesForFileById( TOKEN, "en" ) );
    calls.put( "texts by path", () -> repository.getLocalePropertiesForFileByPath( TOKEN, "en" ) );
    calls.put( "texts of a file", () -> repository.getLocalePropertiesForFile( token, "en" ) );
    calls.put( "change texts by id", () -> {
      repository.setLocalePropertiesForFileById( TOKEN, "en", new Properties() );
      return null;
    } );
    calls.put( "change texts by path", () -> {
      repository.setLocalePropertiesForFileByPath( TOKEN, "en", new Properties() );
      return null;
    } );
    calls.put( "change texts of a file", () -> {
      repository.setLocalePropertiesForFile( token, "en", new Properties() );
      return null;
    } );
    calls.put( "remove texts", () -> {
      repository.deleteLocalePropertiesForFile( token, "en" );
      return null;
    } );
    calls.put( "children", () -> repository.getChildren( TOKENS ) );
    calls.put( "children, filtered", () -> repository.getChildren( TOKENS, "*" ) );
    calls.put( "children, hidden too", () -> repository.getChildren( TOKENS, "*", true ) );
    calls.put( "children, by request", () -> repository.getChildren( new RepositoryRequest( TOKENS, true, 1, "*" ) ) );
    calls.put( "tree", () -> repository.getTree( TOKENS, -1, "*", true ) );
    calls.put( "tree, by request", () -> repository.getTree( new RepositoryRequest( TOKENS, true, -1, "*" ) ) );
    calls.put( "past a dot", () -> repository.getFile( "/etc/other/../helix-sso/tokens/token-a" ) );
    calls.put( "doubled slashes", () -> repository.getFile( "//etc//helix-sso/tokens/token-a" ) );
    return calls;
  }

  @Test
  public void othersAreRefusedEveryWay() throws Exception {
    administrator( false );
    for ( Map.Entry<String, Call> call : calls().entrySet() ) {
      clearInvocations( stored );
      try {
        Object answer = call.getValue().call();
        fail( call.getKey() + " answered " + answer );
      } catch ( SystemFolderRefusedException e ) {
        assertTrue( call.getKey() + ": " + e.getMessage(), e.getMessage().startsWith( "Only the system and administrators" ) );
      }
      // only looked up, never changed or read
      mockingDetails( stored ).getInvocations().forEach( done -> assertTrue( call.getKey() + " called " + done,
        done.getMethod().getName().matches( "getFile(ById)?" ) ) );
    }
  }

  @Test
  public void administratorsAndTheSystemGetThrough() throws Exception {
    administrator( true );
    for ( Map.Entry<String, Call> call : calls().entrySet() ) {
      call.getValue().call(); // the mock answers; nothing refused
    }
  }

  @Test
  public void listingsLeaveTheFolderOut() {
    administrator( false );
    RepositoryFile sso = stored.getFile( SSO );
    RepositoryFile other = stored.getFile( "/etc/other" );
    RepositoryFile notes = stored.getFile( "/etc/helix-sso-notes" );
    when( stored.getChildren( "/etc", "*", true ) ).thenReturn( List.of( sso, other, notes ) );
    when( stored.getChildren( any( RepositoryRequest.class ) ) ).thenReturn( List.of( sso, other, notes ) );
    RepositoryFile root = stored.getFile( "/" );
    RepositoryFile etc = stored.getFile( "/etc" );
    RepositoryFile tokens = stored.getFile( TOKENS );
    RepositoryFile token = stored.getFile( TOKEN );
    RepositoryFileTree tree = new RepositoryFileTree( root, List.of( new RepositoryFileTree( etc, List.of(
      new RepositoryFileTree( sso, List.of( new RepositoryFileTree( tokens, List.of() ) ) ), new RepositoryFileTree( other, List.of() ) ) ) ) );
    when( stored.getTree( any( RepositoryRequest.class ) ) ).thenReturn( tree );
    RepositoryFile trashed = new RepositoryFile.Builder( TOKEN, "token-a" ).originalParentFolderPath( TOKENS ).build();
    RepositoryFile mine = new RepositoryFile.Builder( "/home/pub/x", "x" ).originalParentFolderPath( "/home/pub" ).build();
    when( stored.getDeletedFiles() ).thenReturn( List.of( trashed, mine ) );
    when( stored.getAllDeletedFiles() ).thenReturn( List.of( trashed, mine ) );
    when( stored.getReferrers( "/etc/other/file" ) ).thenReturn( List.of( token, other ) );

    assertEquals( List.of( "other", "helix-sso-notes" ), names( repository.getChildren( "/etc", "*", true ) ) );
    assertEquals( List.of( "other", "helix-sso-notes" ), names( repository.getChildren( new RepositoryRequest( "/etc", true, 1, "*" ) ) ) );
    RepositoryFileTree seen = repository.getTree( new RepositoryRequest( "/", true, -1, "*" ) );
    assertEquals( List.of( "other" ), seen.getChildren().get( 0 ).getChildren().stream().map( t -> t.getFile().getName() ).toList() );
    assertEquals( List.of( "x" ), names( repository.getDeletedFiles() ) );
    assertEquals( List.of( "x" ), names( repository.getAllDeletedFiles() ) );
    assertEquals( List.of( "other" ), names( repository.getReferrers( "/etc/other/file" ) ) );

    administrator( true );
    assertEquals( 3, repository.getChildren( "/etc", "*", true ).size() );
    assertEquals( 2, repository.getDeletedFiles().size() );
  }

  @Test
  public void theSecretsOfDatasetsAreKeptTheSameWay() {
    administrator( false );
    file( "/etc/datasets", true );
    file( "/etc/datasets/secure", true );
    file( "/etc/datasets/secure/vfs-connections.json", false );
    file( "/etc/public-notes", true );
    assertThrows( SystemFolderRefusedException.class,
      () -> repository.getDataForRead( "/etc/datasets/secure/vfs-connections.json", NODE ) );
    assertThrows( SystemFolderRefusedException.class,
      () -> repository.createFile( "/etc/datasets/secure", new RepositoryFile.Builder( "x" ).build(), null, null ) );
    assertThrows( SystemFolderRefusedException.class, () -> repository.moveFile( "/etc/datasets", "/home/pub/d", null ) );
    repository.getFile( "/etc/public-notes" ); // other folders under /etc aren't part of this
  }

  @Test
  public void theSamplesPackagesRecordsAreKeptTheSameWay() {
    // CWBA-1119: what each samples package imported, adopted or kept; only the system reads and writes it
    administrator( false );
    file( "/etc/samples", true );
    file( "/etc/samples/samples-retail.json", false );
    assertThrows( SystemFolderRefusedException.class, () -> repository.getFile( "/etc/samples/samples-retail.json" ) );
    assertThrows( SystemFolderRefusedException.class,
      () -> repository.getDataForRead( "/etc/samples/samples-retail.json", NODE ) );
    assertThrows( SystemFolderRefusedException.class,
      () -> repository.createFile( "/etc/samples", new RepositoryFile.Builder( "x.json" ).build(), null, null ) );
  }

  @Test
  public void everyFolderOfTheSystemIsKept() {
    administrator( false );
    for ( String folder : SystemFolders.FOLDERS ) {
      String inside = folder + "/x";
      String parent = folder.substring( 0, folder.lastIndexOf( '/' ) );
      file( parent, true );
      file( folder, !folder.endsWith( ".json" ) );
      file( inside, false );
      file( folder + "-other", false );
      assertThrows( folder, SystemFolderRefusedException.class, () -> repository.getFile( folder ) );
      assertThrows( folder, SystemFolderRefusedException.class, () -> repository.getDataForRead( inside, NODE ) );
      assertThrows( folder, SystemFolderRefusedException.class,
        () -> repository.createFile( parent, new RepositoryFile.Builder( folder.substring( parent.length() + 1 ) ).build(), null, null ) );
      repository.getFile( folder + "-other" ); // a name that only starts the same isn't kept
    }
  }

  @Test
  public void otherFilesAreNotAffected() {
    administrator( false );
    repository.getFile( "/etc/other/file" );
    repository.getFile( "/etc/helix-sso-notes" );
    repository.getDataForRead( "/etc/other/file", NODE );
    repository.createFile( "/home/pub", new RepositoryFile.Builder( "y" ).build(), null, null );
    repository.copyFile( "/home/pub/token-b", "/home/pub/z", null );
    // a folder users publish to: elsewhere under /etc, only administrators change files (EtcWrites)
    repository.moveFile( "/home/pub/token-b", "/etc/pdi/token-b", null );
    repository.getChildren( "/etc" );
    repository.getTree( "/etc", -1, "*", true );
  }

  /**
   * A file the user can see by its id, say because its own permissions let the user read it, is found without the
   * system's help, and its path is still checked against the folders of the system.
   */
  @Test
  public void aFileTheUserSeesByIdIsStillCheckedByItsPath() throws Exception {
    administrator( false );
    ISecurityHelper noSystem = mock( ISecurityHelper.class );
    when( noSystem.runAsSystem( any() ) ).thenThrow( new AssertionError( "the system is not needed for a file the user sees" ) );
    SecurityHelper.setMockInstance( noSystem );
    RepositoryFile token = stored.getFile( TOKEN );
    Map<String, Call> byId = new LinkedHashMap<>();
    byId.put( "file by id", () -> repository.getFileById( TOKEN ) );
    byId.put( "read", () -> repository.getDataForRead( TOKEN, NODE ) );
    byId.put( "permissions", () -> repository.getAcl( TOKEN ) );
    byId.put( "update", () -> repository.updateFile( token, null, null ) );
    byId.put( "create in", () -> repository.createFile( TOKENS, new RepositoryFile.Builder( "token-c" ).build(), null, null ) );
    byId.put( "remove", () -> {
      repository.deleteFile( TOKEN, null );
      return null;
    } );
    byId.put( "move away", () -> {
      repository.moveFile( TOKEN, "/home/pub", null );
      return null;
    } );
    for ( Map.Entry<String, Call> call : byId.entrySet() ) {
      assertThrows( call.getKey(), SystemFolderRefusedException.class, () -> call.getValue().call() );
    }
  }

  private static List<String> names( List<RepositoryFile> files ) {
    return files.stream().map( RepositoryFile::getName ).toList();
  }
}
