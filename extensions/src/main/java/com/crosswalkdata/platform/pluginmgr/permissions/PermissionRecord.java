/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code system/.plugin-manager/permissions.json} (CWBA-1114):
 * <pre>
 * { "permissions": { "&lt;id&gt;": { "plugin": "…", "seededAt": "…", "reason": "first-install", "roles": [ … ],
 *                                 "skipped": [ … ], "forget": true } },
 *   "plugins": { "&lt;plugin id&gt;": { "firstSeen": "…", "signedBy": "&lt;key id&gt;" } } }
 * </pre>
 * Every plugin permission id this server has seen, with the plugin that declared it and the roles it was given, and
 * every plugin seen at a start since this file exists. An id in it is never seeded again, and stays reserved for its
 * plugin after a remove, so another plugin can't take over its assignments (a plugin that {@code replaces} it can).
 * Only a remove with data forgets an id: the start-up apply marks the plugin's ids {@code forget}, and the seeder then
 * takes them out of every role and out of this file. It is kept apart from state.json, which forgets a plugin on
 * remove.
 */
public final class PermissionRecord {

  public static final String FILE = "permissions.json";

  private static final ObjectMapper JSON = new ObjectMapper().enable( SerializationFeature.INDENT_OUTPUT );
  private static final Object LOCK = new Object();

  /** Why an id went to the roles it went to. */
  public static final String FIRST_INSTALL = "first-install";
  public static final String UPGRADE_SEED = "upgrade-seed";
  /**
   * A permission of a plugin that was here before (an upgrade, or one that ships with the server) without keepAccess:
   * its default roles only, as on a first install (CWBA-1116).
   */
  public static final String DEFAULT_ROLES = "default-roles";
  /** A permission that names no default role: kept for administrators, on a first install and an upgrade alike. */
  public static final String ADMINS_ONLY = "admins-only";

  /** One recorded permission id. */
  public record Entry( String id, String plugin, String seededAt, String reason, List<String> roles,
                       List<String> skipped, boolean forget ) {

    Entry withPlugin( String p ) {
      return new Entry( id, p, seededAt, reason, roles, skipped, forget );
    }

    Entry forgotten() {
      return new Entry( id, plugin, seededAt, reason, roles, skipped, true );
    }
  }

  /** A plugin seen at a start: when first, and the key its package was signed with then (null: unsigned or built-in). */
  public record Seen( String firstSeen, String signedBy ) {
  }

  /** The whole file: permissions by id, plugins seen by id. {@code exists} is false before its first write. */
  public record Content( Map<String, Entry> permissions, Map<String, Seen> plugins, boolean exists ) {
  }

  private final Path file;

  /** @param pluginManagerRoot {@code system/.plugin-manager} */
  public PermissionRecord( Path pluginManagerRoot ) {
    this.file = pluginManagerRoot.resolve( FILE );
  }

  public Path file() {
    return file;
  }

  /** The file. One that can't be read is an error: nothing may be seeded twice. */
  public Content read() throws IOException {
    synchronized ( LOCK ) {
      Map<String, Entry> permissions = new LinkedHashMap<>();
      Map<String, Seen> plugins = new LinkedHashMap<>();
      if ( !Files.isRegularFile( file ) ) {
        return new Content( permissions, plugins, false );
      }
      JsonNode root = JSON.readTree( file.toFile() );
      if ( root == null || !root.isObject() ) {
        throw new IOException( file + " is not a JSON object" );
      }
      for ( Iterator<Map.Entry<String, JsonNode>> it = root.path( "permissions" ).fields(); it.hasNext(); ) {
        Map.Entry<String, JsonNode> e = it.next();
        JsonNode v = e.getValue();
        permissions.put( e.getKey(), new Entry( e.getKey(), v.path( "plugin" ).asText( null ),
          v.path( "seededAt" ).asText( null ), v.path( "reason" ).asText( null ), strings( v.path( "roles" ) ),
          strings( v.path( "skipped" ) ), v.path( "forget" ).asBoolean( false ) ) );
      }
      for ( Iterator<Map.Entry<String, JsonNode>> it = root.path( "plugins" ).fields(); it.hasNext(); ) {
        Map.Entry<String, JsonNode> e = it.next();
        plugins.put( e.getKey(), new Seen( e.getValue().path( "firstSeen" ).asText( null ),
          e.getValue().path( "signedBy" ).asText( null ) ) );
      }
      return new Content( permissions, plugins, true );
    }
  }

  /** The recorded permission ids. */
  public Map<String, Entry> permissions() throws IOException {
    return read().permissions();
  }

  /** Records {@code entry}, replacing what was there for its id. */
  public void put( Entry entry ) throws IOException {
    synchronized ( LOCK ) {
      Content c = read();
      c.permissions().put( entry.id(), entry );
      write( c );
    }
  }

  /**
   * Records the plugins seen at this start that weren't recorded yet, with the key their package was signed with
   * ({@code signers}; none for unsigned or built-in plugins). Writes the file even when there are none.
   */
  public void seen( Iterable<String> pluginIds, String at, Map<String, String> signers ) throws IOException {
    synchronized ( LOCK ) {
      Content c = read();
      for ( String id : pluginIds ) {
        c.plugins().putIfAbsent( id, new Seen( at, signers.get( id ) ) );
      }
      write( c );
    }
  }

  /** The key a plugin's package was signed with when it was first seen; null when unknown, unsigned or built-in. */
  public String signer( String pluginId ) throws IOException {
    Seen s = read().plugins().get( pluginId );
    return s == null ? null : s.signedBy();
  }

  /** Passes every id kept for {@code from} to {@code to} (a plugin renamed with {@code replaces}). Returns the ids. */
  public List<String> move( String from, String to ) throws IOException {
    synchronized ( LOCK ) {
      Content c = read();
      List<String> moved = new ArrayList<>();
      for ( Map.Entry<String, Entry> e : c.permissions().entrySet() ) {
        if ( from.equals( e.getValue().plugin() ) ) {
          e.setValue( e.getValue().withPlugin( to ) );
          moved.add( e.getKey() );
        }
      }
      Seen seen = c.plugins().remove( from );
      if ( seen != null ) {
        c.plugins().putIfAbsent( to, seen );
      }
      if ( !moved.isEmpty() || seen != null ) {
        write( c );
      }
      return moved;
    }
  }

  /** Marks every id of {@code plugin} to be forgotten at this start (remove with data). Returns how many. */
  public int markForget( String plugin ) throws IOException {
    synchronized ( LOCK ) {
      Content c = read();
      int n = 0;
      for ( Map.Entry<String, Entry> e : c.permissions().entrySet() ) {
        if ( plugin.equals( e.getValue().plugin() ) && !e.getValue().forget() ) {
          e.setValue( e.getValue().forgotten() );
          n++;
        }
      }
      // removed with its data: a later install is a first install again
      boolean wasSeen = c.plugins().remove( plugin ) != null;
      if ( n > 0 || wasSeen ) {
        write( c );
      }
      return n;
    }
  }

  /** Drops {@code id}, once its assignments are gone. */
  public void forget( String id ) throws IOException {
    synchronized ( LOCK ) {
      Content c = read();
      if ( c.permissions().remove( id ) != null ) {
        write( c );
      }
    }
  }

  private void write( Content c ) throws IOException {
    ObjectNode root = JSON.createObjectNode();
    ObjectNode ps = root.putObject( "permissions" );
    for ( Entry e : c.permissions().values() ) {
      ObjectNode o = ps.putObject( e.id() );
      o.put( "plugin", e.plugin() );
      o.put( "seededAt", e.seededAt() );
      if ( e.reason() != null ) {
        o.put( "reason", e.reason() );
      }
      ArrayNode roles = o.putArray( "roles" );
      e.roles().forEach( roles::add );
      if ( !e.skipped().isEmpty() ) {
        ArrayNode skipped = o.putArray( "skipped" );
        e.skipped().forEach( skipped::add );
      }
      if ( e.forget() ) {
        o.put( "forget", true );
      }
    }
    ObjectNode pl = root.putObject( "plugins" );
    c.plugins().forEach( ( id, seen ) -> {
      ObjectNode o = pl.putObject( id );
      o.put( "firstSeen", seen.firstSeen() );
      if ( seen.signedBy() != null ) {
        o.put( "signedBy", seen.signedBy() );
      }
    } );
    Files.createDirectories( file.getParent() );
    Path tmp = file.resolveSibling( FILE + ".tmp" );
    JSON.writeValue( tmp.toFile(), root );
    try {
      Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    } catch ( AtomicMoveNotSupportedException e ) {
      Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING );
    }
  }

  private static List<String> strings( JsonNode a ) {
    List<String> out = new ArrayList<>();
    a.forEach( n -> out.add( n.asText() ) );
    return List.copyOf( out );
  }
}
