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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/**
 * system/.plugin-manager/state.json: what the Plugin Manager installed ({@code plugins}, one entry per plugin, read by
 * {@link PluginInventory}) and everything it was asked to do ({@code history}, only ever appended to). Written whole
 * to a temporary file and renamed over the old one, so a reader never sees half a file.
 *
 * <pre>
 * { "version": 1,
 *   "plugins": { "&lt;id&gt;": { "version", "source", "sha256", "installedAt", "installedBy", "signedBy" } },
 *   "history": [ { "at", "by", "action", "id", "version", "source", "sha256", "signedBy", "result" } ] }
 * </pre>
 */
public class PluginStateFile {

  private static final ObjectMapper JSON = new ObjectMapper();
  /** One lock for every state file: the server has one system folder, and writes are rare. */
  private static final Object LOCK = new Object();

  private final Path file;

  public PluginStateFile( Path file ) {
    this.file = file;
  }

  /** Adds one event to the history. Values that are null are left out. */
  public void append( Map<String, String> event ) throws IOException {
    synchronized ( LOCK ) {
      ObjectNode root = read();
      ArrayNode history = root.withArray( "history" );
      ObjectNode e = history.addObject();
      event.forEach( ( k, v ) -> {
        if ( v != null ) {
          e.put( k, v );
        }
      } );
      write( root );
    }
  }

  /** Sets a plugin's entry (after an apply, CWBA-558), or removes it when {@code entry} is null. */
  public void plugin( String id, Map<String, String> entry ) throws IOException {
    synchronized ( LOCK ) {
      ObjectNode root = read();
      ObjectNode plugins = root.with( "plugins" );
      if ( entry == null ) {
        plugins.remove( id );
      } else {
        ObjectNode p = plugins.putObject( id );
        entry.forEach( ( k, v ) -> {
          if ( v != null ) {
            p.put( k, v );
          }
        } );
      }
      write( root );
    }
  }

  /** The whole file; an empty state when there is none yet. */
  public ObjectNode read() throws IOException {
    if ( !Files.isRegularFile( file ) ) {
      ObjectNode root = JSON.createObjectNode();
      root.put( "version", 1 );
      return root;
    }
    JsonNode node = JSON.readTree( file.toFile() );
    if ( !( node instanceof ObjectNode ) ) {
      throw new IOException( file + " is not a JSON object" );
    }
    return (ObjectNode) node;
  }

  private void write( ObjectNode root ) throws IOException {
    Files.createDirectories( file.getParent() );
    Path tmp = Files.createTempFile( file.getParent(), ".state-", ".json" );
    try {
      JSON.writerWithDefaultPrettyPrinter().writeValue( tmp.toFile(), root );
      Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    } finally {
      Files.deleteIfExists( tmp );
    }
  }
}
