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
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RepositoryAccessTokenPersistenceTest {

  private static final AccessToken TOKEN = new AccessToken( "abc123", "alice", "Spoon", "ff00", Instant.parse( "2026-12-07T12:00:00Z" ),
    Instant.parse( "2027-03-07T12:00:00Z" ), null, "keycloak|sub-1" );

  private final IUnifiedRepository repo = mock( IUnifiedRepository.class );
  private final RepositoryAccessTokenPersistence persistence = new RepositoryAccessTokenPersistence( () -> repo,
    new RepositoryFederatedUserPersistence.SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        return work.call();
      }
    } );

  @Test
  public void nodeRoundTrip() {
    assertEquals( TOKEN, RepositoryAccessTokenPersistence.fromNode( RepositoryAccessTokenPersistence.toNode( TOKEN ) ) );
  }

  @Test
  public void loadsHiddenTokenFiles() throws Exception {
    RepositoryFile folder = new RepositoryFile.Builder( "tokens-id", "tokens" ).folder( true ).build();
    RepositoryFile file = new RepositoryFile.Builder( "file-id", "token-abc123" ).hidden( true ).build();
    when( repo.getFile( "/etc/helix-sso/tokens" ) ).thenReturn( folder );
    when( repo.getChildren( "tokens-id", "*", Boolean.TRUE ) ).thenReturn( List.of( file ) );
    when( repo.getDataForRead( "file-id", NodeRepositoryFileData.class ) )
      .thenReturn( new NodeRepositoryFileData( RepositoryAccessTokenPersistence.toNode( TOKEN ) ) );
    assertEquals( List.of( TOKEN ), persistence.loadAll() );
  }

  @Test
  public void deleteIsPermanent() throws Exception {
    RepositoryFile file = new RepositoryFile.Builder( "file-id", "token-abc123" ).build();
    when( repo.getFile( "/etc/helix-sso/tokens/token-abc123" ) ).thenReturn( file );
    persistence.delete( "abc123" );
    verify( repo ).deleteFile( "file-id", true, null );
  }
}
