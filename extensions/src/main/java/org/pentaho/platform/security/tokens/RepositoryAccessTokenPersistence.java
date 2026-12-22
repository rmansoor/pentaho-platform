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
package org.pentaho.platform.security.tokens;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.DataProperty;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Access tokens in the repository: one hidden file per token in a hidden folder under {@code /etc} (helix-sso:
 * {@code /etc/helix-sso/tokens}), holding the token's SHA-256 hash, never the token, and sealed with this server's key
 * ({@link RecordSeal}). Read and written as the system user; only sealed tokens with an expiry are taken. The folder
 * must be one of the repository's system folders, which only the system reads or writes.
 */
public class RepositoryAccessTokenPersistence implements AccessTokenPersistence {

  private static final Log logger = LogFactory.getLog( RepositoryAccessTokenPersistence.class );

  private static final String ETC = "/etc";

  private final String tokens;

  private final Supplier<IUnifiedRepository> repository;
  private final RecordSeal seal;
  /** Files already reported as refused, so that each is logged once. */
  private final Set<String> refused = ConcurrentHashMap.newKeySet();
  private final SystemRunner system;

  /**
   * @param folder       the tokens' folder, under {@code /etc} (e.g. {@code /etc/helix-sso/tokens})
   * @param systemFolder the folder, relative to pentaho-solutions, that holds the seal's key (e.g. {@code system/helix-sso})
   */
  public RepositoryAccessTokenPersistence( String folder, String systemFolder ) {
    this( folder, () -> PentahoSystem.get( IUnifiedRepository.class ), SystemRunner.platform(),
      RecordSeal.forPlatform( systemFolder ) );
  }

  public RepositoryAccessTokenPersistence( String folder, Supplier<IUnifiedRepository> repository, SystemRunner system,
                                           RecordSeal seal ) {
    if ( folder == null || !folder.startsWith( ETC + "/" ) || folder.contains( ".." ) || folder.endsWith( "/" ) ) {
      throw new IllegalArgumentException( "The tokens' folder must be under " + ETC + ": " + folder );
    }
    this.tokens = folder;
    this.repository = repository;
    this.system = system;
    this.seal = seal;
  }

  @Override
  public List<AccessToken> loadAll() throws Exception {
    return system.run( () -> {
      IUnifiedRepository repo = repo();
      List<AccessToken> out = new ArrayList<>();
      RepositoryFile folder = repo.getFile( tokens );
      if ( folder == null ) {
        return out;
      }
      // hidden files are only listed when asked for
      for ( RepositoryFile file : repo.getChildren( folder.getId(), "*", Boolean.TRUE ) ) {
        if ( file.isFolder() ) {
          continue;
        }
        NodeRepositoryFileData data = repo.getDataForRead( file.getId(), NodeRepositoryFileData.class );
        AccessToken token = data == null ? null : accepted( file, data.getNode() );
        if ( token != null ) {
          out.add( token );
        }
      }
      return out;
    } );
  }

  /**
   * The record in a file, used only when it carries this server's seal ({@link RecordSeal}). Anything else is
   * refused and logged once.
   */
  private AccessToken accepted( RepositoryFile file, DataNode node ) {
    if ( !seal.holds( node ) ) {
      return refuse( file, "it is not sealed by this server" );
    }
    AccessToken record = fromNode( node );
    if ( record != null && record.getExpires() == null ) {
      return refuse( file, "it has no expiry" );
    }
    return record;
  }

  private AccessToken refuse( RepositoryFile file, String why ) {
    if ( refused.add( String.valueOf( file.getId() ) ) ) {
      logger.warn( "Ignored the token file " + file.getPath() + " (" + file.getId() + "): " + why );
    }
    return null;
  }

  /** The ids of the files refused so far. */
  public Set<String> refused() {
    return Set.copyOf( refused );
  }

  @Override
  public void save( AccessToken token ) throws Exception {
    system.run( () -> {
      IUnifiedRepository repo = repo();
      NodeRepositoryFileData data = new NodeRepositoryFileData( seal.seal( toNode( token ) ) );
      RepositoryFile existing = repo.getFile( tokens + RepositoryFile.SEPARATOR + fileName( token.getId() ) );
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
      RepositoryFile existing = repo.getFile( tokens + RepositoryFile.SEPARATOR + fileName( id ) );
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

  /** The tokens' folder, made hidden (with any missing hidden folders above it) when it isn't there yet. */
  private RepositoryFile folder( IUnifiedRepository repo ) {
    RepositoryFile here = repo.getFile( tokens );
    if ( here != null ) {
      return here;
    }
    RepositoryFile etc = repo.getFile( ETC );
    if ( etc == null ) {
      throw new IllegalStateException( ETC + " is missing from the repository" );
    }
    RepositoryFile parent = etc;
    String path = ETC;
    for ( String name : tokens.substring( ETC.length() + 1 ).split( "/" ) ) {
      path = path + RepositoryFile.SEPARATOR + name;
      RepositoryFile next = repo.getFile( path );
      if ( next == null ) {
        next = repo.createFolder( parent.getId(), new RepositoryFile.Builder( name ).folder( true ).hidden( true ).build(), null );
      }
      parent = next;
    }
    return parent;
  }

  /** Token ids are generated (letters, digits, '-', '_'), so they are safe file names. */
  static String fileName( String id ) {
    return "token-" + id;
  }

  public static DataNode toNode( AccessToken t ) {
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
    if ( t.isScoped() ) {
      node.setProperty( "scopes", String.join( " ", t.getScopes() ) );
    }
    return node;
  }

  public static AccessToken fromNode( DataNode node ) {
    String id = string( node, "id" );
    String user = string( node, "user" );
    String hash = string( node, "hash" );
    if ( id == null || user == null || hash == null ) {
      return null;
    }
    return new AccessToken( id, user, string( node, "name" ), hash, date( node, "created" ), date( node, "expires" ),
      date( node, "last-used" ), string( node, "binding" ), scopes( string( node, "scopes" ) ) );
  }

  private static List<String> scopes( String stored ) {
    return stored == null || stored.isBlank() ? null : List.of( stored.trim().split( "\\s+" ) );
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
