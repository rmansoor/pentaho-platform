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
package org.pentaho.platform.plugin.services.pipelines;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.DataProperty;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.tokens.RecordSeal;
import org.pentaho.platform.security.tokens.SystemRunner;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The recipients of failure emails in the repository (CWBA-607), so every server of a cluster reads the same: one hidden
 * file per reference, {@code recipients-<reference>}, in {@link #FOLDER}. Read and written as the system; a record is
 * taken only when it carries a seal this server's key made ({@link RecordSeal}, key in {@code system/pipelines}), because
 * the repository's permissions don't keep others from writing under /etc. Only the entries that changed are written, so
 * servers adding and deleting their own entries at the same time don't undo each other's.
 */
final class RepositoryShelf implements ScheduledRunRecipients.Shelf {
  private static final Log logger = LogFactory.getLog( RepositoryShelf.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  static final String FOLDER = "/etc/pipelines/failure-mail";
  static final String SYSTEM_FOLDER = "system/pipelines";
  static final String NODE = "failure-mail-recipients";
  private static final String ETC = "/etc";
  private static final String PREFIX = "recipients-";
  /** References are UUIDs; anything else is never a file name here. */
  private static final Pattern REFERENCE = Pattern.compile( "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}" );

  private final Supplier<IUnifiedRepository> repository;
  private final SystemRunner system;
  private final RecordSeal seal;
  /** Files already reported as refused, so that each is logged once. */
  private final Set<String> refused = ConcurrentHashMap.newKeySet();

  RepositoryShelf() {
    this( () -> PentahoSystem.get( IUnifiedRepository.class ), SystemRunner.platform(), RecordSeal.forPlatform( SYSTEM_FOLDER ) );
  }

  RepositoryShelf( Supplier<IUnifiedRepository> repository, SystemRunner system, RecordSeal seal ) {
    this.repository = repository;
    this.system = system;
    this.seal = seal;
  }

  @Override
  public ObjectNode read() throws Exception {
    return system.run( () -> {
      IUnifiedRepository repo = repo();
      ObjectNode all = JSON.createObjectNode();
      RepositoryFile folder = repo.getFile( FOLDER );
      if ( folder == null ) {
        return all;
      }
      // hidden files are only listed when asked for
      for ( RepositoryFile file : repo.getChildren( folder.getId(), PREFIX + "*", Boolean.TRUE ) ) {
        String reference = reference( file );
        if ( reference == null ) {
          continue;
        }
        NodeRepositoryFileData data = repo.getDataForRead( file.getId(), NodeRepositoryFileData.class );
        ObjectNode entry = data == null ? null : accepted( file, reference, data.getNode() );
        if ( entry != null ) {
          all.set( reference, entry );
        }
      }
      return all;
    } );
  }

  @Override
  public void write( ObjectNode before, ObjectNode after ) throws Exception {
    system.run( () -> {
      IUnifiedRepository repo = repo();
      for ( Iterator<String> names = before.fieldNames(); names.hasNext(); ) {
        String reference = names.next();
        if ( !after.has( reference ) ) {
          RepositoryFile file = repo.getFile( path( reference ) );
          if ( file != null ) {
            repo.deleteFile( file.getId(), true, null );
          }
        }
      }
      for ( Map.Entry<String, JsonNode> e : after.properties() ) {
        if ( !e.getValue().equals( before.get( e.getKey() ) ) ) {
          save( repo, e.getKey(), e.getValue() );
        }
      }
      return null;
    } );
  }

  private void save( IUnifiedRepository repo, String reference, JsonNode entry ) {
    DataNode node = new DataNode( NODE );
    node.setProperty( "reference", reference );
    entry.properties().forEach( p -> node.setProperty( p.getKey(), p.getValue().asText() ) );
    NodeRepositoryFileData data = new NodeRepositoryFileData( seal.seal( node ) );
    RepositoryFile existing = repo.getFile( path( reference ) );
    if ( existing == null ) {
      repo.createFile( folder( repo ).getId(), new RepositoryFile.Builder( PREFIX + reference ).hidden( true ).versioned( false ).build(),
        data, null );
    } else {
      repo.updateFile( existing, data, null );
    }
  }

  /** The entry of a record this server sealed, for this reference; null for any other file. */
  private ObjectNode accepted( RepositoryFile file, String reference, DataNode node ) {
    if ( !seal.holds( node ) || !NODE.equals( node.getName() ) ) {
      return refuse( file );
    }
    DataProperty own = node.getProperty( "reference" );
    if ( own == null || !reference.equals( own.getString() ) ) {
      return refuse( file );
    }
    ObjectNode entry = JSON.createObjectNode();
    DataProperty at = node.getProperty( "at" );
    if ( at != null ) {
      entry.put( "at", at.getString() );
    }
    for ( String key : ScheduledRunRecipients.KEYS ) {
      DataProperty p = node.getProperty( key );
      if ( p != null && p.getString() != null ) {
        entry.put( key, p.getString() );
      }
    }
    return entry;
  }

  private ObjectNode refuse( RepositoryFile file ) {
    if ( refused.add( String.valueOf( file.getId() ) ) ) {
      // the path only: the file holds addresses
      logger.warn( "Ignored the file " + file.getPath() + ": it is not sealed by this server" );
    }
    return null;
  }

  private static String reference( RepositoryFile file ) {
    String name = file.getName();
    if ( file.isFolder() || name == null || !name.startsWith( PREFIX ) ) {
      return null;
    }
    String reference = name.substring( PREFIX.length() );
    return REFERENCE.matcher( reference ).matches() ? reference : null;
  }

  private static String path( String reference ) {
    if ( reference == null || !REFERENCE.matcher( reference ).matches() ) {
      throw new IllegalArgumentException( "Not a reference" );
    }
    return FOLDER + RepositoryFile.SEPARATOR + PREFIX + reference;
  }

  private IUnifiedRepository repo() {
    IUnifiedRepository repo = repository.get();
    if ( repo == null ) {
      throw new IllegalStateException( "The repository is not available yet" );
    }
    return repo;
  }

  /** The folder, made hidden (with any missing hidden folders above it) when it isn't there yet. */
  private static RepositoryFile folder( IUnifiedRepository repo ) {
    RepositoryFile here = repo.getFile( FOLDER );
    if ( here != null ) {
      return here;
    }
    RepositoryFile parent = repo.getFile( ETC );
    if ( parent == null ) {
      throw new IllegalStateException( ETC + " is missing from the repository" );
    }
    String path = ETC;
    for ( String name : FOLDER.substring( ETC.length() + 1 ).split( "/" ) ) {
      path = path + RepositoryFile.SEPARATOR + name;
      RepositoryFile next = repo.getFile( path );
      if ( next == null ) {
        next = repo.createFolder( parent.getId(), new RepositoryFile.Builder( name ).folder( true ).hidden( true ).build(), null );
      }
      parent = next;
    }
    return parent;
  }
}
