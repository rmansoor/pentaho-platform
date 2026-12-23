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
package org.pentaho.platform.security.sso;

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RepositoryFederatedUserPersistenceTest {

  private static final FederatedUser ALICE = new FederatedUser( "alice@example.test",
    List.of( "Business Analyst", "Authenticated" ), "kc", "sub-alice", "alice@example.test", Instant.parse( "2026-12-07T12:00:00Z" ) );

  private final IUnifiedRepository repo = mock( IUnifiedRepository.class );
  private final boolean[] ranAsSystem = { false };
  private final RepositoryFederatedUserPersistence persistence = new RepositoryFederatedUserPersistence( () -> repo,
    new RepositoryFederatedUserPersistence.SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        ranAsSystem[ 0 ] = true;
        return work.call();
      }
    }, RecordSealTest.SEAL );

  private static org.pentaho.platform.api.repository2.unified.data.node.DataNode sealed( FederatedUser user ) {
    return RecordSealTest.SEAL.seal( RepositoryFederatedUserPersistence.toNode( user ) );
  }

  private void stored( org.pentaho.platform.api.repository2.unified.data.node.DataNode... records ) {
    when( repo.getFile( "/etc/helix-sso/users" ) ).thenReturn( folder( "users", "users-id" ) );
    List<RepositoryFile> files = new java.util.ArrayList<>();
    for ( int i = 0; i < records.length; i++ ) {
      files.add( new RepositoryFile.Builder( "file-" + i, "user-" + i ).hidden( true ).build() );
      when( repo.getDataForRead( "file-" + i, NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( records[ i ] ) );
    }
    when( repo.getChildren( "users-id", "*", Boolean.TRUE ) ).thenReturn( files );
  }

  @Test
  public void aUserFilePlantedByAnotherUserIsRefused() throws Exception {
    FederatedUser planted = new FederatedUser( "mallory", List.of( "Administrator" ), "kc", "sub-m", null, null );
    stored( RepositoryFederatedUserPersistence.toNode( planted ), sealed( ALICE ) );
    assertEquals( List.of( ALICE ), persistence.loadAll() );
    assertEquals( java.util.Set.of( "file-0" ), persistence.refused() );
  }

  @Test
  public void oneUserIsReadFromTheirOwnFileOnlyAndOnlyWhenSealed() throws Exception {
    String path = "/etc/helix-sso/users/" + RepositoryFederatedUserPersistence.fileName( ALICE.getName() );
    when( repo.getFile( path ) ).thenReturn( new RepositoryFile.Builder( "alice-id", "x" ).hidden( true ).build() );
    when( repo.getDataForRead( "alice-id", NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( sealed( ALICE ) ) );
    assertEquals( ALICE, persistence.load( ALICE.getName() ) );
    verify( repo, never() ).getChildren( any(), any(), any() );
    assertEquals( null, persistence.load( "nobody" ) );

    // a sealed record of another user, copied under this name, is not taken
    FederatedUser other = new FederatedUser( "mallory", List.of( "Administrator" ), "kc", "sub-m", null, null );
    when( repo.getDataForRead( "alice-id", NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( sealed( other ) ) );
    assertEquals( null, persistence.load( ALICE.getName() ) );
    org.pentaho.platform.api.repository2.unified.data.node.DataNode changed = sealed( ALICE );
    changed.setProperty( "roles", "Administrator" );
    when( repo.getDataForRead( "alice-id", NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( changed ) );
    assertEquals( null, persistence.load( ALICE.getName() ) );
  }

  @Test
  public void aUserFileChangedByAnotherUserIsRefused() throws Exception {
    org.pentaho.platform.api.repository2.unified.data.node.DataNode rewritten = sealed( ALICE );
    rewritten.setProperty( "roles", "Administrator" );
    stored( rewritten );
    assertEquals( List.of(), persistence.loadAll() );
  }

  private static RepositoryFile folder( String name, String id ) {
    return new RepositoryFile.Builder( id, name ).folder( true ).build();
  }

  @Test
  public void nodeRoundTrip() {
    assertEquals( ALICE, RepositoryFederatedUserPersistence.fromNode( RepositoryFederatedUserPersistence.toNode( ALICE ) ) );
    FederatedUser entra = new FederatedUser( "eva@contoso.com", List.of( "Authenticated" ), "ms", "sub-eva",
      "72f988bf-86f1-41af-91ab-2d7cd011db47", "11111111-aaaa-4aaa-8aaa-000000000001", null, null );
    assertEquals( entra, RepositoryFederatedUserPersistence.fromNode( RepositoryFederatedUserPersistence.toNode( entra ) ) );
    FederatedUser bare = new FederatedUser( "bob", List.of(), null, null, null, null );
    assertEquals( bare, RepositoryFederatedUserPersistence.fromNode( RepositoryFederatedUserPersistence.toNode( bare ) ) );
    // CWBA-810: whether the address was verified is kept; an unverified one is never given out
    FederatedUser verified = new FederatedUser( "vic", List.of(), "kc", "s", null, null, "vic@example.test", true, null );
    FederatedUser back = RepositoryFederatedUserPersistence.fromNode( RepositoryFederatedUserPersistence.toNode( verified ) );
    assertEquals( verified, back );
    assertEquals( "vic@example.test", back.getVerifiedEmail() );
    FederatedUser before = RepositoryFederatedUserPersistence.fromNode( RepositoryFederatedUserPersistence.toNode(
      new FederatedUser( "vic", List.of(), "kc", "s", null, null, "vic@example.test", null ) ) );
    assertEquals( null, before.getVerifiedEmail() );
  }

  @Test
  public void fileNamesAreSafeAndStable() {
    String name = RepositoryFederatedUserPersistence.fileName( "a/b:c*?\"" );
    assertTrue( name, name.matches( "user-[0-9a-f]{64}" ) );
    assertEquals( name, RepositoryFederatedUserPersistence.fileName( "a/b:c*?\"" ) );
  }

  @Test
  public void firstSaveCreatesTheHiddenFolders() throws Exception {
    when( repo.getFile( "/etc" ) ).thenReturn( folder( "etc", "etc-id" ) );
    when( repo.createFolder( eq( "etc-id" ), any(), isNull() ) ).thenReturn( folder( "helix-sso", "root-id" ) );
    when( repo.createFolder( eq( "root-id" ), any(), isNull() ) ).thenReturn( folder( "users", "users-id" ) );

    persistence.save( ALICE );

    ArgumentCaptor<RepositoryFile> created = ArgumentCaptor.forClass( RepositoryFile.class );
    ArgumentCaptor<NodeRepositoryFileData> data = ArgumentCaptor.forClass( NodeRepositoryFileData.class );
    verify( repo ).createFile( eq( "users-id" ), created.capture(), data.capture(), isNull() );
    assertTrue( created.getValue().isHidden() );
    assertEquals( RepositoryFederatedUserPersistence.fileName( ALICE.getName() ), created.getValue().getName() );
    assertEquals( ALICE, RepositoryFederatedUserPersistence.fromNode( data.getValue().getNode() ) );
    assertTrue( RecordSealTest.SEAL.holds( data.getValue().getNode() ) );
    assertTrue( ranAsSystem[ 0 ] );
  }

  @Test
  public void laterSavesUpdateTheFile() throws Exception {
    RepositoryFile existing = new RepositoryFile.Builder( "file-id", RepositoryFederatedUserPersistence.fileName( ALICE.getName() ) ).build();
    when( repo.getFile( "/etc/helix-sso/users/" + existing.getName() ) ).thenReturn( existing );
    persistence.save( ALICE );
    verify( repo ).updateFile( eq( existing ), any( NodeRepositoryFileData.class ), isNull() );
    verify( repo, never() ).createFile( any(), any(), any( NodeRepositoryFileData.class ), any() );
  }

  @Test
  public void loadAllReadsEveryUserFile() throws Exception {
    RepositoryFile users = folder( "users", "users-id" );
    RepositoryFile file = new RepositoryFile.Builder( "file-id", "user-x" ).build();
    when( repo.getFile( "/etc/helix-sso/users" ) ).thenReturn( users );
    // hidden files are only listed when asked for (the plain getChildren skips them)
    when( repo.getChildren( "users-id", "*", Boolean.TRUE ) ).thenReturn( List.of( file, folder( "stray", "stray-id" ) ) );
    when( repo.getDataForRead( "file-id", NodeRepositoryFileData.class ) )
      .thenReturn( new NodeRepositoryFileData( sealed( ALICE ) ) );
    assertEquals( List.of( ALICE ), persistence.loadAll() );
    verify( repo, never() ).getChildren( any( java.io.Serializable.class ) );
  }

  @Test
  public void noFolderMeansNoUsers() throws Exception {
    assertEquals( List.of(), persistence.loadAll() );
    assertNull( repo.getFile( "/etc/helix-sso/users" ) );
  }

  @Test
  public void deleteRemovesTheFilePermanently() throws Exception {
    RepositoryFile existing = new RepositoryFile.Builder( "file-id", RepositoryFederatedUserPersistence.fileName( "bob" ) ).build();
    when( repo.getFile( "/etc/helix-sso/users/" + existing.getName() ) ).thenReturn( existing );
    persistence.delete( "bob" );
    verify( repo ).deleteFile( "file-id", true, null );
  }
}
