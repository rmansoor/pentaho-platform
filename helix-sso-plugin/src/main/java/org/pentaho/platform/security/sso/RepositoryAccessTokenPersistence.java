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

import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.DataProperty;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Access tokens in the repository: one hidden file per token under {@code /etc/helix-sso/tokens}
 * (admin-only, like the rest of {@code /etc}), holding the token's SHA-256 hash, never the token.
 * Read and written as the system user.
 */
public class RepositoryAccessTokenPersistence implements AccessTokenPersistence {

  static final String TOKENS = RepositoryFederatedUserPersistence.ROOT + "/tokens";

  private final Supplier<IUnifiedRepository> repository;
  private final RepositoryFederatedUserPersistence.SystemRunner system;

  public RepositoryAccessTokenPersistence() {
    this( () -> PentahoSystem.get( IUnifiedRepository.class ), new RepositoryFederatedUserPersistence.SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        ISecurityHelper helper = SecurityHelper.getInstance();
        return helper.runAsSystem( work );
      }
    } );
  }

  RepositoryAccessTokenPersistence( Supplier<IUnifiedRepository> repository, RepositoryFederatedUserPersistence.SystemRunner system ) {
    this.repository = repository;
    this.system = system;
  }

  @Override
  public List<AccessToken> loadAll() throws Exception {
    return system.run( () -> {
      IUnifiedRepository repo = repo();
      List<AccessToken> out = new ArrayList<>();
      RepositoryFile folder = repo.getFile( TOKENS );
      if ( folder == null ) {
        return out;
      }
      // hidden files are only listed when asked for
      for ( RepositoryFile file : repo.getChildren( folder.getId(), "*", Boolean.TRUE ) ) {
        if ( file.isFolder() ) {
          continue;
        }
        NodeRepositoryFileData data = repo.getDataForRead( file.getId(), NodeRepositoryFileData.class );
        AccessToken token = data == null ? null : fromNode( data.getNode() );
        if ( token != null ) {
          out.add( token );
        }
      }
      return out;
    } );
  }

  @Override
  public void save( AccessToken token ) throws Exception {
    system.run( () -> {
      IUnifiedRepository repo = repo();
      NodeRepositoryFileData data = new NodeRepositoryFileData( toNode( token ) );
      RepositoryFile existing = repo.getFile( TOKENS + RepositoryFile.SEPARATOR + fileName( token.getId() ) );
      if ( existing == null ) {
        repo.createFile( folder( repo ).getId(),
          new RepositoryFile.Builder( fileName( token.getId() ) ).hidden( true ).build(), data, null );
      } else {
        repo.updateFile( existing, data, null );
      }
      return null;
    } );
  }

  @Override
  public void delete( String id ) throws Exception {
    system.run( () -> {
      IUnifiedRepository repo = repo();
      RepositoryFile existing = repo.getFile( TOKENS + RepositoryFile.SEPARATOR + fileName( id ) );
      if ( existing != null ) {
        repo.deleteFile( existing.getId(), true, null );
      }
      return null;
    } );
  }

  private IUnifiedRepository repo() {
    IUnifiedRepository repo = repository.get();
    if ( repo == null ) {
      throw new IllegalStateException( "The repository is not available yet" );
    }
    return repo;
  }

  private static RepositoryFile folder( IUnifiedRepository repo ) {
    RepositoryFile tokens = repo.getFile( TOKENS );
    if ( tokens != null ) {
      return tokens;
    }
    RepositoryFile root = repo.getFile( RepositoryFederatedUserPersistence.ROOT );
    if ( root == null ) {
      RepositoryFile etc = repo.getFile( RepositoryFederatedUserPersistence.ETC );
      if ( etc == null ) {
        throw new IllegalStateException( RepositoryFederatedUserPersistence.ETC + " is missing from the repository" );
      }
      root = repo.createFolder( etc.getId(), new RepositoryFile.Builder( "helix-sso" ).folder( true ).hidden( true ).build(), null );
    }
    return repo.createFolder( root.getId(), new RepositoryFile.Builder( "tokens" ).folder( true ).hidden( true ).build(), null );
  }

  /** Token ids are generated (letters, digits, '-', '_'), so they are safe file names. */
  static String fileName( String id ) {
    return "token-" + id;
  }

  static DataNode toNode( AccessToken t ) {
    DataNode node = new DataNode( "access-token" );
    node.setProperty( "id", t.getId() );
    node.setProperty( "user", t.getUser() );
    if ( t.getName() != null ) {
      node.setProperty( "name", t.getName() );
    }
    node.setProperty( "hash", t.getHash() );
    if ( t.getCreated() != null ) {
      node.setProperty( "created", Date.from( t.getCreated() ) );
    }
    if ( t.getExpires() != null ) {
      node.setProperty( "expires", Date.from( t.getExpires() ) );
    }
    if ( t.getBinding() != null ) {
      node.setProperty( "binding", t.getBinding() );
    }
    if ( t.getLastUsed() != null ) {
      node.setProperty( "last-used", Date.from( t.getLastUsed() ) );
    }
    return node;
  }

  static AccessToken fromNode( DataNode node ) {
    String id = string( node, "id" );
    String user = string( node, "user" );
    String hash = string( node, "hash" );
    if ( id == null || user == null || hash == null ) {
      return null;
    }
    return new AccessToken( id, user, string( node, "name" ), hash, date( node, "created" ), date( node, "expires" ),
      date( node, "last-used" ), string( node, "binding" ) );
  }

  private static String string( DataNode node, String property ) {
    DataProperty p = node.getProperty( property );
    return p == null ? null : p.getString();
  }

  private static Instant date( DataNode node, String property ) {
    DataProperty p = node.getProperty( property );
    return p == null || p.getDate() == null ? null : p.getDate().toInstant();
  }
}
