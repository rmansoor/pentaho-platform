/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * CWBA-1127: a samples package's state, for the Plugins page, and its Restore samples request.
 *
 * <p>The record ({@code /etc/samples/<id>.json}) has no "deleted" or "edited" state: a deleted piece is an entry whose
 * repository item is gone, an edited one an owned entry whose item isn't what the record stored. So the state reads
 * each piece as the importer does. Piece names are the record's keys ({@code file:/public/...},
 * {@code connection:Retail}, {@code role:Board}, {@code dataset:...}): never a file's content, a connection's details
 * or a password.</p>
 *
 * <p>Restore samples writes {@code restore: {requestedAt, by}} into the record. At the next start the importer drops the
 * entries whose piece is missing, of what can be imported at that start (a group waiting for an engine, or datasets
 * while data-access isn't there, keep theirs), then imports as usual: what is missing comes back as the package has
 * it now, an edited piece is never touched, and one recreated by hand meanwhile is adopted or kept by the usual rules.
 * A restored role gets the package's permissions and no members; a connection of that name that is there is never
 * overwritten.</p>
 */
public final class SampleState {

  /** The record's field for a Restore samples request. */
  public static final String RESTORE = "restore";
  private static final ObjectMapper JSON = new ObjectMapper();
  /** The order the state lists pieces in: what the others need first. */
  private static final List<String> KINDS = List.of( "role", "connection", "domain", "catalog", "dataset", "file" );

  /** The id isn't an installed, enabled samples package. */
  public static final class NotFound extends Exception {
    private static final long serialVersionUID = 1L;

    NotFound( String id ) {
      super( id + " isn't an installed samples package" );
    }
  }

  /** Restore samples can't be asked for: nothing of the package was imported yet, or its record can't be read. */
  public static final class NothingToRestore extends Exception {
    private static final long serialVersionUID = 1L;

    NothingToRestore( String id ) {
      super( id + " has no samples imported yet: they come at the next start" );
    }

    NothingToRestore( String id, String why ) {
      super( id + ": " + why );
    }
  }

  /** CWBA-1193: there is no record to clear, or the package is being removed. */
  public static final class NothingToClear extends Exception {
    private static final long serialVersionUID = 1L;

    NothingToClear( String message ) {
      super( message );
    }
  }

  private SampleState() {
  }

  /**
   * The package's state: {@code id, version, lastStart, lastChange, stopped, failedStarts, lastFailure, groups,
   * datasets, kept, missing, restore}. Read only.
   */
  public static ObjectNode describe( SamplePackages.Environment env, String id ) throws NotFound, IOException {
    SamplePackages.Installed p = installed( env, id );
    Layout layout = layout( env, p );
    ObjectNode record = SamplePackages.readRecord( env, id );
    boolean imported = record.has( "lastStart" );
    Set<String> served = served( env );
    Optional<SampleDatasetInstaller> installer = env.datasetInstaller();

    ObjectNode out = JSON.createObjectNode();
    out.put( "id", id );
    out.put( "version", p.version() );
    out.put( "recordState", recordState( env, id ) );
    putText( out, "lastStart", record.path( "lastStart" ) );
    if ( record.path( "lastChange" ).isObject() ) {
      out.set( "lastChange", record.get( "lastChange" ) );
    } else {
      out.putNull( "lastChange" );
    }
    out.put( "stopped", record.path( "stopped" ).asBoolean( false ) );
    out.put( "failedStarts", record.path( "failedStarts" ).asInt( 0 ) );
    putText( out, "lastFailure", record.path( "lastFailure" ) );

    Map<String, List<String>> waitingFor = new LinkedHashMap<>();
    ArrayNode groups = out.putArray( "groups" );
    for ( Map.Entry<String, List<String>> g : layout.needs().entrySet() ) {
      List<String> missing = g.getValue().stream().filter( t -> !served.contains( t ) ).sorted().toList();
      ObjectNode n = groups.addObject();
      n.put( "id", g.getKey() );
      n.put( "state", !missing.isEmpty() ? "waiting" : imported ? "imported" : "pending" );
      ArrayNode types = n.putArray( "waitingFor" );
      missing.forEach( types::add );
      if ( !missing.isEmpty() ) {
        waitingFor.put( g.getKey(), missing );
      }
    }
    if ( layout.pieces().stream().anyMatch( x -> x.kind().equals( "dataset" ) ) ) {
      ObjectNode d = out.putObject( "datasets" );
      String why = record.path( "waiting" ).path( SamplePackages.DATASETS_GROUP ).path( 0 ).asText( "" );
      if ( installer.isEmpty() ) {
        why = "data-access";
      }
      if ( why.isEmpty() ) {
        d.putNull( "waitingFor" );
      } else {
        d.put( "waitingFor", why );
      }
    } else {
      out.putNull( "datasets" );
    }

    JsonNode pieces = record.path( "pieces" );
    ArrayNode kept = out.putArray( "kept" );
    ArrayNode missing = out.putArray( "missing" );
    for ( SamplePackages.Piece piece : sorted( layout.pieces() ) ) {
      JsonNode entry = pieces.get( piece.key() );
      if ( entry == null ) {
        continue;                                      // not imported yet: it comes at a start, with no Restore
      }
      Optional<Optional<String>> live = live( env, installer, piece );
      if ( live.isEmpty() ) {
        continue;                                      // can't be read now (a dataset without data-access)
      }
      if ( live.get().isEmpty() ) {
        ObjectNode n = missing.addObject();
        n.put( "piece", piece.key() );
        n.put( "kind", piece.kind() );
        n.put( "group", piece.group() );
        String notNow = notNow( piece, waitingFor, installer.isPresent() );
        n.put( "restorable", notNow == null );
        if ( notNow != null ) {
          n.put( "notNow", notNow );
        }
        continue;
      }
      String why = null;
      if ( "kept".equals( entry.path( "state" ).asText() ) ) {
        why = entry.path( "how" ).asText( "kept" );
      } else if ( !live.get().get().equals( entry.path( "stored" ).asText() )
        || piece.kind().equals( "connection" )
        && SamplePackages.passwordChangedByRecord( env, piece.name(), entry ).orElse( false ) ) {
        why = "edited";
      }
      if ( why != null ) {
        ObjectNode n = kept.addObject();
        n.put( "piece", piece.key() );
        n.put( "kind", piece.kind() );
        n.put( "group", piece.group() );
        n.put( "why", why );
      }
    }
    if ( record.path( RESTORE ).isObject() ) {
      ObjectNode r = out.putObject( RESTORE );
      putText( r, "requestedAt", record.get( RESTORE ).path( "requestedAt" ) );
      putText( r, "by", record.get( RESTORE ).path( "by" ) );
    } else {
      out.putNull( RESTORE );
    }
    return out;
  }

  /** Asks for Restore samples at the next start; the state after. */
  public static ObjectNode requestRestore( SamplePackages.Environment env, String id, String user )
    throws NotFound, NothingToRestore, IOException {
    installed( env, id );
    if ( "unreadable".equals( recordState( env, id ) ) ) {
      throw new NothingToRestore( id, "its record can't be read, so Restore samples can't work; an administrator can clear "
        + "the record" );
    }
    ObjectNode record = SamplePackages.readRecord( env, id );
    if ( !record.path( "pieces" ).isObject() ) {
      throw new NothingToRestore( id );
    }
    ObjectNode r = record.putObject( RESTORE );
    r.put( "requestedAt", env.now().toString() );
    r.put( "by", user == null ? "?" : user );
    SamplePackages.writeRecord( env, id, record );
    return describe( env, id );
  }

  /**
   * The package's record: {@code ok} (readable), {@code unreadable} (there, but not JSON or of another format: the
   * importer treats it as empty and overwrites nothing) or {@code none} (the package wasn't imported yet).
   */
  public static String recordState( SamplePackages.Environment env, String id ) throws IOException {
    Optional<String> text = env.readRecord( id );
    if ( text.isEmpty() ) {
      return "none";
    }
    try {
      JsonNode n = JSON.readTree( text.get() );
      return n instanceof ObjectNode && n.path( "formatVersion" ).asInt( -1 ) == SamplePackages.RECORD_FORMAT ? "ok"
        : "unreadable";
    } catch ( IOException | RuntimeException e ) {
      return "unreadable";
    }
  }

  /** A record entry the package keeps owning through a clear: its datasets and pipelines, which can't be adopted again. */
  private static boolean keptThroughAClear( String key ) {
    return key.startsWith( "dataset:" ) || key.startsWith( "file:" ) && ( key.endsWith( ".ktr" ) || key.endsWith( ".kjb" ) );
  }

  /**
   * CWBA-1193: clears the package's record, for one that can't be read (Restore samples can't work on it) and the rare
   * start over; Restore samples comes first otherwise. The next start imports the package from nothing: what was
   * deleted comes back, what was changed is kept as the user's. A readable record keeps the entries of the datasets
   * and pipelines, which an import from nothing couldn't adopt again (it would record them as the user's); an
   * unreadable one has nothing to keep. A pending Restore request, and a stop after failed starts, go with it. Audited
   * on {@code helix.audit.samples}.
   */
  public static ObjectNode clearRecord( SamplePackages.Environment env, String id, String user )
    throws NotFound, NothingToClear, IOException {
    SamplePackages.Installed p = installed( env, id );
    String state = recordState( env, id );
    if ( "none".equals( state ) ) {
      throw new NothingToClear( id + " has no record to clear" );
    }
    String detail;
    if ( "unreadable".equals( state ) ) {
      env.deleteRecord( id );
      detail = "unreadable";
    } else {
      ObjectNode record = SamplePackages.readRecord( env, id );
      if ( record.path( "removing" ).asBoolean( false ) ) {
        throw new NothingToClear( id + " is being removed" );
      }
      ObjectNode kept = JSON.createObjectNode();
      kept.put( "formatVersion", SamplePackages.RECORD_FORMAT );
      kept.put( "id", id );
      putText( kept, "version", record.path( "version" ) );
      putText( kept, "folder", record.path( "folder" ) );
      ObjectNode pieces = kept.putObject( "pieces" );
      record.path( "pieces" ).fields().forEachRemaining( e -> {
        if ( keptThroughAClear( e.getKey() ) ) {
          pieces.set( e.getKey(), e.getValue() );
        }
      } );
      if ( pieces.isEmpty() ) {
        env.deleteRecord( id );
      } else {
        SamplePackages.writeRecord( env, id, kept );
      }
      detail = "kept=" + pieces.size();
    }
    SamplesAudit.line( "clear-record", id, p.version(), "user=" + ( user == null ? "?" : user ) + " " + detail );
    return describe( env, id );
  }

  /** Cancels a Restore samples request that hasn't been used yet; the state after. */
  public static ObjectNode cancelRestore( SamplePackages.Environment env, String id ) throws NotFound, IOException {
    installed( env, id );
    ObjectNode record = SamplePackages.readRecord( env, id );
    if ( record.has( RESTORE ) ) {
      record.remove( RESTORE );
      SamplePackages.writeRecord( env, id, record );
    }
    return describe( env, id );
  }

  /**
   * At a start with a Restore samples request: drops the record's entries whose piece is missing, of the pieces that
   * can be imported now, so that the import brings them back. Returns their keys.
   */
  static List<String> dropMissing( SamplePackages.Environment env, List<SamplePackages.Piece> all, JsonNode waiting,
                                   ObjectNode pieces ) throws IOException {
    Optional<SampleDatasetInstaller> installer = env.datasetInstaller();
    List<String> dropped = new ArrayList<>();
    for ( SamplePackages.Piece piece : all ) {
      if ( !pieces.has( piece.key() ) ) {
        continue;
      }
      boolean now = piece.kind().equals( "dataset" ) ? installer.isPresent() : !waiting.has( piece.group() );
      if ( !now ) {
        continue;                                      // its group waits for an engine: Restore again once it's there
      }
      Optional<Optional<String>> live = live( env, installer, piece );
      if ( live.isPresent() && live.get().isEmpty() ) {
        pieces.remove( piece.key() );
        dropped.add( piece.key() );
      }
    }
    return dropped;
  }

  /** Why a missing piece can't come back at the next start; null when it can. */
  private static String notNow( SamplePackages.Piece piece, Map<String, List<String>> waitingFor, boolean dataAccess ) {
    if ( piece.kind().equals( "dataset" ) ) {
      return dataAccess ? null : "data-access";
    }
    List<String> types = waitingFor.get( piece.group() );
    return types == null ? null : String.join( ", ", types );
  }

  /** The piece's state now; empty when it can't be told now (a dataset while data-access isn't there). */
  private static Optional<Optional<String>> live( SamplePackages.Environment env,
                                                  Optional<SampleDatasetInstaller> installer,
                                                  SamplePackages.Piece piece ) throws IOException {
    switch ( piece.kind() ) {
      case "role":
        return Optional.of( SamplePackages.roleState( env, piece.name() ) );
      case "dataset":
        return installer.isEmpty() ? Optional.empty() : Optional.of( installer.get().state( piece.name() ) );
      case "file":
        return Optional.of( env.fileState( piece.name() ) );
      case "domain":
        return Optional.of( env.domainState( piece.name() ) );
      case "catalog":
        return Optional.of( env.catalogState( piece.name() ) );
      case "connection":
        return Optional.of( env.connectionState( piece.name() ) );
      default:
        return Optional.empty();
    }
  }

  private static List<SamplePackages.Piece> sorted( List<SamplePackages.Piece> pieces ) {
    List<SamplePackages.Piece> out = new ArrayList<>();
    for ( String k : KINDS ) {
      pieces.stream().filter( x -> x.kind().equals( k ) ).forEach( out::add );
    }
    return out;
  }

  private static void putText( ObjectNode out, String field, JsonNode value ) {
    if ( value.isTextual() ) {
      out.put( field, value.asText() );
    } else {
      out.putNull( field );
    }
  }

  private static Set<String> served( SamplePackages.Environment env ) throws IOException {
    Set<String> out = new HashSet<>();
    for ( String t : env.servedTypes() ) {
      out.add( t.toLowerCase( Locale.ROOT ) );
    }
    return out;
  }

  private static SamplePackages.Installed installed( SamplePackages.Environment env, String id ) throws NotFound,
    IOException {
    if ( !SamplePackages.validId( id ) ) {
      throw new NotFound( String.valueOf( id ) );
    }
    for ( SamplePackages.Installed p : env.installed() ) {
      if ( p.id().equals( id ) ) {
        return p;
      }
    }
    throw new NotFound( id );
  }

  /** The package's groups (with the content types each needs) and pieces, from its checked samples.json. */
  private record Layout( Map<String, List<String>> needs, List<SamplePackages.Piece> pieces ) {
  }

  private static Layout layout( SamplePackages.Environment env, SamplePackages.Installed p ) throws IOException {
    try {
      Path samples = p.folder().resolve( "samples" );
      byte[] indexBytes = SamplePackages.readPlain( samples.resolve( "samples.json" ) );
      Map<String, String> sums = env.installedChecksums( p.folder() ).orElseThrow( () -> new SamplePackages.Failure(
        "the Plugin Manager's checksums of the package are missing" ) );
      SamplePackages.check( sums, "samples/samples.json", indexBytes );
      JsonNode index = SamplePackages.parse( indexBytes );
      Map<String, List<String>> needs = new LinkedHashMap<>();
      for ( JsonNode g : index.path( "groups" ) ) {
        List<String> types = new ArrayList<>();
        g.path( "needs" ).forEach( t -> types.add( t.asText().toLowerCase( Locale.ROOT ) ) );
        needs.put( g.path( "id" ).asText(), types );
      }
      List<SamplePackages.Piece> pieces = new ArrayList<>();
      for ( JsonNode n : index.path( "pieces" ) ) {
        String kind = n.path( "kind" ).asText();
        String name = kind.equals( "file" ) ? n.path( "path" ).asText() : n.path( "id" ).asText();
        String group = kind.equals( "role" ) ? "roles" : n.path( "group" ).asText();
        pieces.add( new SamplePackages.Piece( group, kind, name, n.path( "sha256" ).asText( "" ),
          n.path( "dataSource" ).asText( "" ) ) );
      }
      pieces.addAll( SamplePackages.datasetPieces( index ) );
      return new Layout( needs, pieces );
    } catch ( SamplePackages.Failure e ) {
      throw new IOException( p.id() + ": " + e.getMessage(), e );
    }
  }
}
