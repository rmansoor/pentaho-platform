/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Upgrades and removals of samples packages (CWBA-1121; design: Confluence 7799913, section 7), at start, as the
 * system. The rules, for what the record says the package wrote:
 *
 * <ul>
 *   <li><b>Upgrade</b>: a piece the new version changed is replaced when it is unchanged in the repository, kept when a
 *   user changed it, and stays deleted when a user deleted it. A file a schedule runs is replaced only in place (the
 *   same path and id); when that isn't possible, it is kept ({@code kept: scheduled}).</li>
 *   <li><b>A piece the new version hasn't, and the removal of the package</b>: an unchanged file is removed, unless a
 *   schedule runs it; one a user changed is kept and is no longer the package's. Then the empty folders. Then the
 *   catalogs, models and the connection, each only when unchanged and when nothing left uses it; a connection whose
 *   password a user changed is kept. The record goes when nothing of the package is left.</li>
 *   <li>When the schedules can't be checked, no file is removed or replaced at that start: the record stays as it is,
 *   and the next start tries again.</li>
 * </ul>
 */
final class SampleRemovals {

  private static final Logger log = LoggerFactory.getLogger( SamplePackages.class );

  private SampleRemovals() {
  }

  // ------------------------------------------------------------------------------------------------ upgrade

  /** Replaces the group's pieces the new version changed and that nobody changed in the repository. */
  static void replace( SamplePackages.Environment env, SamplePackages.Installed p, String group, String zip,
                       byte[] zipBytes, List<SamplePackages.Piece> toReplace, ObjectNode pieces,
                       SamplePackages.Counts counts ) throws SamplePackages.Failure, IOException {
    Optional<Set<String>> scheduled = Optional.empty();
    boolean asked = false;
    List<SamplePackages.Piece> go = new ArrayList<>();
    Map<String, String> idsBefore = new HashMap<>();
    for ( SamplePackages.Piece piece : toReplace ) {
      if ( piece.kind().equals( "file" ) ) {
        if ( !asked ) {
          scheduled = env.scheduledFiles();
          asked = true;
        }
        if ( scheduled.isEmpty() ) {
          log.warn( "Samples package {} {}: {} isn't replaced at this start, as the schedules can't be checked", p.id(),
            p.version(), piece.name() );
          continue;                                    // the entry stays: the next start tries again
        }
        if ( scheduled.get().contains( piece.name() ) ) {
          if ( !env.replacesInPlace( piece.name() ) ) {
            JsonNode old = pieces.path( piece.key() );
            pieces.set( piece.key(), SamplePackages.entry( piece, "kept", old.path( "stored" ).asText(), "kept: scheduled" ) );
            counts.kept++;
            SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept: scheduled; can't be replaced in place)" );
            continue;
          }
          env.fileId( piece.name() ).ifPresent( id -> idsBefore.put( piece.name(), id ) );
        }
      }
      go.add( piece );
    }
    if ( go.isEmpty() ) {
      return;
    }
    byte[] filtered = SamplePackages.filter( zipBytes, go, env::folderExists );
    try {
      env.replaceZip( p.id() + "-" + zip, filtered );
    } catch ( Exception e ) {
      throw new SamplePackages.Failure( group + ": the replacement failed: " + e.getMessage(), e );
    }
    List<String> missing = new ArrayList<>();
    for ( SamplePackages.Piece piece : go ) {
      Optional<String> now = SamplePackages.state( env, piece );
      // a piece kept as bytes must now be the new version's; one kept as nodes can only be checked for being there
      if ( now.isEmpty() || now.get().startsWith( "sha256:" ) && !now.get().equals( "sha256:" + piece.sha256() ) ) {
        missing.add( piece.key() );
        continue;
      }
      pieces.set( piece.key(), SamplePackages.entry( piece, "owned", now.get(), "replaced" ) );
      counts.replaced++;
      SamplesAudit.line( "replaced", p.id(), p.version(), piece.key() );
      String before = idsBefore.get( piece.name() );
      if ( before != null && !before.equals( env.fileId( piece.name() ).orElse( "" ) ) ) {
        log.error( "Samples package {} {}: {} was replaced, but not in place: check the schedules that run it", p.id(),
          p.version(), piece.name() );
      }
    }
    if ( !missing.isEmpty() ) {
      throw new SamplePackages.Failure( group + ": not replaced: " + String.join( ", ", missing ) );
    }
  }

  // ------------------------------------------------------------------------------------------------ removal

  /**
   * Removes a package whose record is there and which the Plugin Manager hasn't any more. Works from the record alone:
   * {@code samples.json} went with the package.
   *
   * @return a line for the log
   */
  static String removePackage( SamplePackages.Environment env, String id ) throws IOException {
    Optional<String> text = env.readRecord( id );
    if ( text.isEmpty() ) {
      return id + ": no record";
    }
    ObjectNode record = SamplePackages.readRecord( env, id );
    if ( !record.path( "pieces" ).isObject() ) {
      log.warn( "Samples package {}: removed from the Plugin Manager, but its record can't be read; nothing is removed",
        id );
      return id + ": removed from the Plugin Manager; its record can't be read";
    }
    ObjectNode pieces = (ObjectNode) record.get( "pieces" );
    String version = record.path( "version" ).asText( "" );
    String folder = record.path( "folder" ).asText( "" );
    if ( !validFolder( folder ) ) {
      folder = guessFolder( pieces );
    }
    SamplePackages.Counts counts = new SamplePackages.Counts();
    List<String> keys = new ArrayList<>();
    pieces.fieldNames().forEachRemaining( keys::add );
    Set<String> connections = new LinkedHashSet<>();
    keys.forEach( k -> {
      if ( k.startsWith( "connection:" ) ) {
        connections.add( k.substring( "connection:".length() ) );
      }
    } );
    boolean done = remove( env, id, version, folder, keys, pieces, counts, true );
    if ( done && pieces.isEmpty() ) {
      // CWBA-1468: before the record goes, so that a failure here is tried again at the next start
      decideDatabases( env, id, version, connections );
      env.deleteRecord( id );
      SamplesAudit.line( "remove-package", id, version, counts.toString() );
      log.info( "Samples package {} {}: removed from the server ({})", id, version, counts );
      return id + " " + version + ": removed (" + counts + ")";
    }
    record.put( "removing", true );
    record.put( "lastStart", env.now().toString() );
    SamplePackages.writeRecord( env, id, record );
    log.info( "Samples package {} {}: being removed ({}); the rest at the next start", id, version, counts );
    return id + " " + version + ": being removed (" + counts + ")";
  }

  /**
   * CWBA-1468: the package's sample database goes (its files renamed, never deleted) only when none of the package's
   * connections is left on the server. A connection that stays (a report or model that stays uses it, or someone made it
   * their own) still uses the database.
   */
  static void decideDatabases( SamplePackages.Environment env, String id, String version, Set<String> connections )
    throws IOException {
    Map<String, String> waiting = env.retiringDatabases();
    if ( waiting.values().stream().noneMatch( id::equals ) ) {
      return;
    }
    String staying = null;
    for ( String c : connections ) {
      if ( env.connectionState( c ).isPresent() ) {
        staying = c;
        break;
      }
    }
    for ( Map.Entry<String, String> db : waiting.entrySet() ) {
      if ( !db.getValue().equals( id ) ) {
        continue;
      }
      env.decideDatabase( db.getKey(), staying != null );
      SamplesAudit.line( staying != null ? "database-kept" : "database-renamed", id, version, "database:" + db.getKey()
        + ( staying != null ? " (kept: the connection " + staying + " stays)" : " (its files are renamed, not deleted)" ) );
    }
  }

  /**
   * Removes the record's pieces {@code keys} as for a removal of the package: see the class. What is no longer the
   * package's is dropped from {@code pieces}; what can't be decided at this start (the schedules can't be checked)
   * stays.
   *
   * @param wholePackage also the package's folder, when it is empty
   * @return true when everything was decided
   */
  static boolean remove( SamplePackages.Environment env, String id, String version, String folder, List<String> keys,
                         ObjectNode pieces, SamplePackages.Counts counts, boolean wholePackage ) throws IOException {
    Set<String> removedFiles = new HashSet<>();
    Set<String> folders = new TreeSet<>( Comparator.reverseOrder() );   // deepest first
    Optional<Set<String>> scheduled = null;
    boolean deferred = false;
    List<String> catalogs = new ArrayList<>();
    List<String> domains = new ArrayList<>();
    List<String> connections = new ArrayList<>();
    List<String> roles = new ArrayList<>();
    List<String> datasets = new ArrayList<>();
    Optional<SampleDatasetInstaller> installer = Optional.empty();
    for ( String key : keys ) {
      JsonNode e = pieces.path( key );
      int colon = key.indexOf( ':' );
      String kind = key.substring( 0, colon );
      String name = key.substring( colon + 1 );
      if ( !"owned".equals( e.path( "state" ).asText() ) ) {
        pieces.remove( key );                          // kept earlier: it isn't the package's
        continue;
      }
      String stored = e.path( "stored" ).asText();
      switch ( kind ) {
        case "file" -> {
          Optional<String> now = env.fileState( name );
          if ( now.isEmpty() ) {
            pieces.remove( key );                      // deleted by a user
          } else if ( !now.get().equals( stored ) ) {
            pieces.remove( key );
            counts.kept++;
            SamplesAudit.line( "kept", id, version, key + " (kept, edited: no longer the package's)" );
          } else {
            if ( scheduled == null ) {
              scheduled = env.scheduledFiles();
            }
            if ( scheduled.isEmpty() ) {
              log.warn( "Samples package {} {}: {} isn't removed at this start, as the schedules can't be checked", id,
                version, name );
              deferred = true;
            } else if ( scheduled.get().contains( name ) ) {
              pieces.remove( key );
              counts.kept++;
              SamplesAudit.line( "kept", id, version, key + " (kept: scheduled; no longer the package's)" );
            } else {
              env.deleteFile( name );
              pieces.remove( key );
              removedFiles.add( name );
              counts.removed++;
              SamplesAudit.line( "removed", id, version, key );
              for ( String f = SamplePackages.parent( name ); f.startsWith( folder + "/" ) || wholePackage && f.equals( folder );
                    f = SamplePackages.parent( f ) ) {
                folders.add( f );
              }
            }
          }
        }
        case "catalog", "domain", "connection" -> {
          Optional<String> now = kind.equals( "catalog" ) ? env.catalogState( name )
            : kind.equals( "domain" ) ? env.domainState( name ) : env.connectionState( name );
          if ( now.isEmpty() ) {
            pieces.remove( key );
          } else if ( !now.get().equals( stored ) ) {
            pieces.remove( key );
            counts.kept++;
            SamplesAudit.line( "kept", id, version, key + " (kept, edited: no longer the package's)" );
          } else if ( kind.equals( "connection" ) ) {
            Optional<Boolean> changed = SamplePackages.passwordChangedByRecord( env, name, e );
            if ( changed.orElse( true ) ) {
              // a password a user set, or one that can't be compared (a record from before CWBA-1121): kept
              pieces.remove( key );
              counts.kept++;
              SamplesAudit.line( "kept", id, version, key + ( changed.isPresent()
                ? " (kept, edited: its password was changed)" : " (kept: its password can't be compared)" ) );
            } else {
              connections.add( name );
            }
          } else {
            ( kind.equals( "catalog" ) ? catalogs : domains ).add( name );
          }
        }
        case "dataset" -> {
          // CWBA-1126: decided after the files (a report may use its model) and before the connection it uses
          if ( installer.isEmpty() && ( installer = env.datasetInstaller() ).isEmpty() ) {
            log.warn( "Samples package {} {}: the dataset {} isn't removed at this start, as data-access isn't there", id,
              version, name );
            deferred = true;
            continue;
          }
          Optional<String> now = installer.get().state( name );
          if ( now.isEmpty() ) {
            pieces.remove( key );                      // deleted by a user
          } else if ( !now.get().equals( stored ) ) {
            pieces.remove( key );
            counts.kept++;
            SamplesAudit.line( "kept", id, version, key + " (kept, edited: no longer the package's)" );
          } else {
            datasets.add( name );
          }
        }
        case "role" -> {
          // CWBA-1123: decided after the models, which name it
          Optional<String> now = SamplePackages.roleState( env, name );
          if ( now.isEmpty() ) {
            pieces.remove( key );                      // deleted by a user
          } else if ( !now.get().equals( stored ) ) {
            pieces.remove( key );
            counts.kept++;
            SamplesAudit.line( "kept", id, version, key + " (kept, edited: its permissions were changed)" );
          } else {
            roles.add( name );
          }
        }
        default -> pieces.remove( key );
      }
    }
    for ( String f : folders ) {
      env.deleteFolderIfEmpty( f );
    }
    if ( deferred ) {
      return false;                                    // the models wait too: files that stay may use them
    }

    // CWBA-1126: the datasets, unless reports that stay use what one published (data-access's rule: it refuses then)
    for ( String d : datasets ) {
      List<String> users = installer.get().delete( d );
      if ( !usedBy( id, version, "dataset:" + d, users, pieces, counts ) ) {
        removed( id, version, "dataset:" + d, pieces, counts );
      }
    }

    // the models and the connection, only when nothing left uses them
    Set<String> names = new LinkedHashSet<>( catalogs );
    domains.forEach( d -> names.add( d.replaceFirst( "\\.xmi$", "" ) ) );
    names.addAll( connections );
    Map<String, List<String>> uses = names.isEmpty() ? Map.of() : env.uses( names, removedFiles );
    List<String> removedCatalogs = new ArrayList<>();
    List<String> removedDomains = new ArrayList<>();
    List<String> staying = new ArrayList<>();
    for ( String c : catalogs ) {
      if ( usedBy( id, version, "catalog:" + c, uses.get( c ), pieces, counts ) ) {
        staying.add( "catalog " + c );
      } else {
        env.deleteCatalog( c );
        removed( id, version, "catalog:" + c, pieces, counts );
        removedCatalogs.add( c );
      }
    }
    for ( String d : domains ) {
      if ( usedBy( id, version, "domain:" + d, uses.get( d.replaceFirst( "\\.xmi$", "" ) ), pieces, counts ) ) {
        staying.add( "domain " + d );
      } else {
        env.deleteDomain( d );
        removed( id, version, "domain:" + d, pieces, counts );
        removedDomains.add( d );
        removedDomains.add( d.endsWith( ".xmi" ) ? d : d + ".xmi" );
      }
    }
    for ( String c : connections ) {
      List<String> users = new ArrayList<>( uses.getOrDefault( c, List.of() ) );
      for ( String r : env.referrers( c ) ) {
        if ( !removedFiles.contains( r ) ) {
          users.add( r );
        }
      }
      users.addAll( env.modelsUsing( c, removedCatalogs, removedDomains ) );
      if ( !usedBy( id, version, "connection:" + c, users, pieces, counts ) ) {
        env.deleteConnection( c );
        removed( id, version, "connection:" + c, pieces, counts );
      }
    }
    removeRoles( env, id, version, roles, !staying.isEmpty(), pieces, counts );
    return true;
  }

  /**
   * CWBA-1123: the package's data roles, unchanged since it made them, go when nobody is a member, no other samples
   * package's record has them, and none of the package's models stayed (a kept model may still grant to them).
   */
  static void removeRoles( SamplePackages.Environment env, String id, String version, List<String> roles,
                           boolean modelsStayed, ObjectNode pieces, SamplePackages.Counts counts ) throws IOException {
    if ( roles.isEmpty() ) {
      return;
    }
    Set<String> others = new HashSet<>();
    for ( String other : env.recordIds() ) {
      if ( other.equals( id ) ) {
        continue;
      }
      ObjectNode record = SamplePackages.readRecord( env, other );
      record.path( "pieces" ).fieldNames().forEachRemaining( k -> {
        if ( k.startsWith( "role:" ) ) {
          others.add( k.substring( "role:".length() ) );
        }
      } );
    }
    for ( String r : roles ) {
      String key = "role:" + r;
      List<String> members = env.roleMembers( r );
      String why = !members.isEmpty() ? "it has members"
        : others.contains( r ) ? "another samples package has it"
        : modelsStayed ? "a model of the package stayed, which may grant to it" : null;
      if ( why != null ) {
        pieces.remove( key );
        counts.kept++;
        SamplesAudit.line( "kept", id, version, key + " (kept: " + why + ")" );
      } else {
        env.deleteRole( r );
        removed( id, version, key, pieces, counts );
      }
    }
  }

  private static boolean usedBy( String id, String version, String key, List<String> users, ObjectNode pieces,
                                 SamplePackages.Counts counts ) {
    if ( users == null || users.isEmpty() ) {
      return false;
    }
    pieces.remove( key );
    counts.kept++;
    List<String> shown = users.size() > 3 ? new ArrayList<>( users.subList( 0, 3 ) ) : users;
    SamplesAudit.line( "kept", id, version, key + " (kept: used by " + String.join( ", ", shown )
      + ( users.size() > 3 ? " and " + ( users.size() - 3 ) + " more" : "" ) + ")" );
    return true;
  }

  private static void removed( String id, String version, String key, ObjectNode pieces, SamplePackages.Counts counts ) {
    pieces.remove( key );
    counts.removed++;
    SamplesAudit.line( "removed", id, version, key );
  }

  static boolean validFolder( String folder ) {
    return folder.startsWith( "/public/" ) && !folder.contains( ".." ) && !folder.contains( "\\" )
      && !folder.endsWith( "/" ) && folder.indexOf( '/', "/public/".length() ) < 0;
  }

  /** The business folder of a record from before CWBA-1121: {@code /public/<business>} of its files. */
  static String guessFolder( ObjectNode pieces ) {
    List<String> keys = new ArrayList<>();
    pieces.fieldNames().forEachRemaining( keys::add );
    for ( String k : keys ) {
      if ( k.startsWith( "file:/public/" ) ) {
        String path = k.substring( "file:".length() );
        int slash = path.indexOf( '/', "/public/".length() );
        if ( slash > 0 ) {
          return path.substring( 0, slash );
        }
      }
    }
    return "/public/-";                                // no file: no folder is removed
  }
}
