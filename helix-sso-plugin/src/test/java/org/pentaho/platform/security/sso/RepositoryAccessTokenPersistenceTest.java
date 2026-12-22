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

import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.RepositoryAccessTokenPersistence;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RepositoryAccessTokenPersistenceTest {

  private static final AccessToken TOKEN = new AccessToken( "abc123", "alice", "Spoon", "ff00", Instant.parse( "2026-12-07T12:00:00Z" ),
    Instant.parse( "2027-03-07T12:00:00Z" ), null, "keycloak|sub-1" );

  private final IUnifiedRepository repo = mock( IUnifiedRepository.class );
  private final RepositoryAccessTokenPersistence persistence = new RepositoryAccessTokenPersistence( "/etc/helix-sso/tokens", () -> repo,
    new RepositoryFederatedUserPersistence.SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        return work.call();
      }
    }, RecordSealTest.SEAL );

  private static DataNode sealed( AccessToken token ) {
    return RecordSealTest.SEAL.seal( RepositoryAccessTokenPersistence.toNode( token ) );
  }

  /** Token files in the folder, each with the record it holds. */
  private void stored( DataNode... records ) {
    RepositoryFile folder = new RepositoryFile.Builder( "tokens-id", "tokens" ).folder( true ).build();
    when( repo.getFile( "/etc/helix-sso/tokens" ) ).thenReturn( folder );
    List<RepositoryFile> files = new java.util.ArrayList<>();
    for ( int i = 0; i < records.length; i++ ) {
      RepositoryFile file = new RepositoryFile.Builder( "file-" + i, "token-" + i ).hidden( true ).build();
      files.add( file );
      when( repo.getDataForRead( "file-" + i, NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( records[ i ] ) );
    }
    when( repo.getChildren( "tokens-id", "*", Boolean.TRUE ) ).thenReturn( files );
  }

  @Test
  public void nodeRoundTrip() {
    assertEquals( TOKEN, RepositoryAccessTokenPersistence.fromNode( RepositoryAccessTokenPersistence.toNode( TOKEN ) ) );
  }

  @Test
  public void scopesRoundTripAndAnUnscopedRecordHasNone() {
    AccessToken scoped = new AccessToken( "s1", "alice", "Airflow", "00aa", Instant.parse( "2026-12-01T00:00:00Z" ),
      Instant.parse( "2027-03-07T12:00:00Z" ), null, null, List.of( "scheduler:run-now" ) );
    assertEquals( scoped, RepositoryAccessTokenPersistence.fromNode( RepositoryAccessTokenPersistence.toNode( scoped ) ) );
    assertEquals( List.of( "scheduler:run-now" ),
      RepositoryAccessTokenPersistence.fromNode( RepositoryAccessTokenPersistence.toNode( scoped ) ).getScopes() );
    assertNull( RepositoryAccessTokenPersistence.toNode( TOKEN ).getProperty( "scopes" ) );
    assertEquals( List.of(), RepositoryAccessTokenPersistence.fromNode( RepositoryAccessTokenPersistence.toNode( TOKEN ) ).getScopes() );
  }

  @Test
  public void loadsHiddenTokenFiles() throws Exception {
    stored( sealed( TOKEN ) );
    assertEquals( List.of( TOKEN ), persistence.loadAll() );
  }

  @Test
  public void aTokenFilePlantedByAnotherUserIsRefused() throws Exception {
    AccessToken planted = new AccessToken( "zz1", "admin", "x", "00ff", null, Instant.parse( "2027-03-07T12:00:00Z" ), null );
    stored( RepositoryAccessTokenPersistence.toNode( planted ), sealed( TOKEN ) );
    assertEquals( List.of( TOKEN ), persistence.loadAll() );
    assertEquals( Set.of( "file-0" ), persistence.refused() );
  }

  @Test
  public void aTokenFileChangedByAnotherUserIsRefused() throws Exception {
    DataNode rewritten = sealed( TOKEN );
    rewritten.setProperty( "user", "admin" );
    stored( rewritten );
    assertEquals( List.of(), persistence.loadAll() );
    assertEquals( List.of(), persistence.loadAll() ); // and said once only
    assertEquals( Set.of( "file-0" ), persistence.refused() );
  }

  @Test
  public void aTokenWithoutAnExpiryIsRefusedEvenIfSealed() throws Exception {
    AccessToken forever = new AccessToken( "zz2", "alice", "x", "00ff", Instant.parse( "2026-12-07T12:00:00Z" ), null, null );
    stored( sealed( forever ) );
    assertEquals( List.of(), persistence.loadAll() );
  }

  @Test
  public void aLocalUsersTokenWithoutABindingIsKeptWhenSealedWithAnExpiry() throws Exception {
    AccessToken local = new AccessToken( "loc1", "pat", "Spoon", "00ff", Instant.parse( "2026-12-07T12:00:00Z" ),
      Instant.parse( "2027-03-07T12:00:00Z" ), null, null );
    stored( sealed( local ) );
    assertEquals( List.of( local ), persistence.loadAll() );
  }

  @Test
  public void savedTokensAreSealed() throws Exception {
    RepositoryFile folder = new RepositoryFile.Builder( "tokens-id", "tokens" ).folder( true ).build();
    when( repo.getFile( "/etc/helix-sso/tokens" ) ).thenReturn( folder );
    persistence.save( TOKEN );
    ArgumentCaptor<NodeRepositoryFileData> data = ArgumentCaptor.forClass( NodeRepositoryFileData.class );
    verify( repo ).createFile( eq( "tokens-id" ), any( RepositoryFile.class ), data.capture(), isNull() );
    assertTrue( RecordSealTest.SEAL.holds( data.getValue().getNode() ) );
  }

  @Test
  public void deleteIsPermanent() throws Exception {
    RepositoryFile file = new RepositoryFile.Builder( "file-id", "token-abc123" ).build();
    when( repo.getFile( "/etc/helix-sso/tokens/token-abc123" ) ).thenReturn( file );
    persistence.delete( "abc123" );
    verify( repo ).deleteFile( "file-id", true, null );
  }
}
