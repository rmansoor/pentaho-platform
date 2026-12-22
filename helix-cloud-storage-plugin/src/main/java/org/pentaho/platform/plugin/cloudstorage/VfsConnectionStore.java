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

package org.pentaho.platform.plugin.cloudstorage;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.security.ISecureSettings;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Where the VFS connections are kept, their secrets already sealed (CWBA-573). On the server this is
 * {@link InSecureSettings}: the file data-access grants this plugin ({@code vfs-connections.json}, administrator-only,
 * in the same format as before the move), so nothing moves and no one enters a secret again.
 */
public interface VfsConnectionStore {

  /** Every connection, as copies: changing one changes nothing until {@link #set}. */
  List<VfsConnectionRecord> get();

  /**
   * The connections to change and save back. The same as {@link #get} except where {@code get} fails closed: when the
   * file can't be trusted or read, {@code get} answers no connections (so nothing is used), while this refuses with
   * {@link Untrusted}, so that a save can't start from an empty list and make that permanent.
   */
  default List<VfsConnectionRecord> getForChange() {
    return get();
  }

  /** Replaces every connection. */
  void set( List<VfsConnectionRecord> connections );

  /** The file with the connections is there but can't be used, so it is not used and not changed. */
  class Untrusted extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    public Untrusted( String message, Throwable cause ) {
      super( message, cause );
    }
  }

  default Optional<VfsConnectionRecord> byId( String id ) {
    return get().stream().filter( c -> c.getId() != null && c.getId().equals( id ) ).findFirst();
  }

  default Optional<VfsConnectionRecord> named( String name ) {
    return get().stream().filter( c -> c.getName() != null && c.getName().equalsIgnoreCase( name ) ).findFirst();
  }

  /** For tests and tools. */
  final class InMemory implements VfsConnectionStore {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<VfsConnectionRecord>> LIST = new TypeReference<>() {
    };
    private List<VfsConnectionRecord> connections = new ArrayList<>();

    @Override
    public synchronized List<VfsConnectionRecord> get() {
      return MAPPER.convertValue( connections, LIST );
    }

    @Override
    public synchronized void set( List<VfsConnectionRecord> connections ) {
      this.connections = MAPPER.convertValue( connections, LIST );
    }
  }

  /** The file's shape, unchanged from data-access 1.0 (format freeze): a version and the connections. */
  @JsonIgnoreProperties( ignoreUnknown = true )
  final class File {
    public int version = 1;
    public List<VfsConnectionRecord> connections = new ArrayList<>();
  }

  /**
   * The connections in this plugin's secure settings file. Without a handle (data-access is missing or too old) there
   * are no connections and nothing can be saved.
   */
  final class InSecureSettings implements VfsConnectionStore {
    private static final Log LOG = LogFactory.getLog( InSecureSettings.class );
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Supplier<Optional<ISecureSettings>> handle;

    public InSecureSettings( Supplier<Optional<ISecureSettings>> handle ) {
      this.handle = handle;
    }

    @Override
    public List<VfsConnectionRecord> get() {
      try {
        return getForChange();
      } catch ( Untrusted e ) {
        return List.of();
      }
    }

    @Override
    public List<VfsConnectionRecord> getForChange() {
      ISecureSettings h = handle.get().orElseThrow( () -> new Untrusted( "Cloud storage has no settings file: "
        + "data-access isn't installed, or is older than the release that grants it", null ) );
      try {
        Optional<byte[]> bytes = h.read();
        return bytes.isEmpty() ? new ArrayList<>() : MAPPER.readValue( bytes.get(), File.class ).connections;
      } catch ( IOException | RuntimeException e ) {
        LOG.error( "The VFS connections aren't used: " + e.getMessage() );
        throw new Untrusted( "The VFS connections file can't be read", e );
      }
    }

    @Override
    public void set( List<VfsConnectionRecord> connections ) {
      ISecureSettings h = handle.get().orElseThrow( () -> new Untrusted( "Cloud storage has no settings file", null ) );
      File f = new File();
      f.connections = connections;
      try {
        h.write( MAPPER.writeValueAsBytes( f ) );
      } catch ( IOException e ) {
        throw new IllegalStateException( "The VFS connections could not be saved", e );
      }
    }
  }
}
