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

package org.pentaho.platform.web.legacysamples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * CWBA-525 step 5: the clean-up of the old samples (Steel Wheels and SampleData) on a server updated from a build that
 * had them. A new server never has them (step 4).
 *
 * <p>{@link #preview()} says what would go and what stays, with the reason for each; {@link #remove(boolean)} applies
 * the same rules. Nothing happens on its own: an administrator runs it from the console, after the preview.
 *
 * <ul>
 *   <li>A <b>file</b> goes only if it is as shipped: its content is one of the versions the builds shipped
 *   ({@link Manifest}, SHA-256). A file the repository keeps in its own form (transformations and jobs) can't be
 *   compared that way: it goes only if it was never saved after it was imported (within {@link #IMPORT_SLACK_MS}). A changed, added or scheduled file
 *   stays. A <b>folder</b> goes only when nothing is left in it. The CDF/CDE/CDA samples ({@code keep}) are never
 *   touched.</li>
 *   <li>The <b>catalogs, the metadata domain and the connection</b> go only if nothing that stays uses them: no file,
 *   dataset, other catalog or other domain names them.</li>
 *   <li>The <b>database</b>'s files are renamed {@code *.removed}, never deleted, and only once the connection is gone:
 *   the next start then doesn't serve it.</li>
 *   <li>An old <b>user</b> goes only if they own nothing, have no schedule and still have the shipped password. The
 *   password is checked on the server, against the stored hash; it is never logged or returned.</li>
 * </ul>
 */
public class LegacySamples {

  /** What the server is asked about and told to do: the platform in {@code PlatformEnvironment}, a fake in tests. */
  public interface Environment {
    /** A file or folder at that path, or empty. */
    Optional<Entry> entry( String path );

    /** What a folder holds, as paths. */
    List<String> children( String folder );

    /** SHA-256 of a file's content as stored, or empty when the repository keeps it in a form of its own. */
    Optional<String> sha256( String path );

    /** Every file outside the given paths that names one of the names, as name to the files' paths. */
    Map<String, List<String>> uses( Collection<String> names, Set<String> except );

    /** The input file and owner of every schedule; empty when the scheduler can't be asked. */
    Optional<List<Schedule>> schedules();

    /** The files each user owns, outside the given paths. */
    Map<String, Integer> owned( Collection<String> users, Set<String> except );

    boolean catalog( String name );

    /** Other catalogs and domains that use the connection, as descriptions ("catalog Sales"). */
    List<String> modelsUsing( String connection, Collection<String> exceptCatalogs, Collection<String> exceptDomains );

    boolean domain( String id );

    boolean connection( String name );

    /** Repository files that refer to the connection (transformations and jobs, also in a trash). */
    List<String> referrers( String connection );

    /** The database's files, if it is served from files here. */
    List<String> databaseFiles( String database );

    boolean user( String name );

    /** Whether the user's stored password is still the shipped one; empty when it can't be checked here. */
    Optional<Boolean> shippedPassword( String name );

    void deleteFile( String path );

    void deleteFolder( String path );

    void deleteCatalog( String name );

    void deleteDomain( String id );

    void deleteConnection( String name );

    /** Stops serving the database and renames its files to {@code <name>.removed}. */
    void retireDatabase( String database );

    void deleteUser( String name );

    void audit( String line );
  }

  public record Entry( String path, boolean folder, String owner, long created, long modified ) {
  }

  public record Schedule( String input, String owner ) {
  }

  /** One thing the clean-up looked at: {@code remove} true if it goes. */
  public record Item( String kind, String name, boolean remove, String reason ) {
  }

  public record Report( List<Item> items, boolean dryRun, boolean applied ) {
    public boolean anything() {
      return !items.isEmpty();
    }
  }

  /** The old samples as shipped (legacy-samples-manifest.json, made by tools/sample-data/legacy_manifest.py). */
  public record Manifest( Map<String, List<String>> files, List<String> folders, List<String> keep,
                          List<String> catalogs, List<String> domains, String connection, List<String> users,
                          String database ) {

    public static Manifest shipped() {
      try ( InputStream in = LegacySamples.class.getResourceAsStream( "legacy-samples-manifest.json" ) ) {
        if ( in == null ) {
          throw new IllegalStateException( "legacy-samples-manifest.json is missing from the server" );
        }
        return parse( new ObjectMapper().readTree( in ) );
      } catch ( IOException e ) {
        throw new UncheckedIOException( e );
      }
    }

    static Manifest parse( JsonNode j ) {
      Map<String, List<String>> files = new LinkedHashMap<>();
      j.path( "files" ).fields().forEachRemaining( f -> files.put( f.getKey(), strings( f.getValue() ) ) );
      return new Manifest( files, strings( j.path( "folders" ) ), strings( j.path( "keep" ) ),
        strings( j.path( "catalogs" ) ), strings( j.path( "domains" ) ), j.path( "connection" ).asText(),
        strings( j.path( "users" ) ), j.path( "database" ).asText() );
    }

    private static List<String> strings( JsonNode a ) {
      List<String> out = new ArrayList<>();
      a.forEach( n -> out.add( n.asText() ) );
      return out;
    }
  }

  /**
   * CWBA-1124: one business of the 1.0 samples that the first-start import (samples.zip) put on servers before the
   * samples packages: its package's id and what it shipped, with the same rules as the old samples. No database (it stays
   * with the server until CWBA-1122) and no users.
   */
  public record BusinessSet( String packageId, String business, Manifest manifest ) {

    /** The sets of business-samples-1.0-manifest.json (written by .github/business-samples-manifest.py). */
    public static List<BusinessSet> shipped() {
      try ( InputStream in = LegacySamples.class.getResourceAsStream( "business-samples-1.0-manifest.json" ) ) {
        if ( in == null ) {
          throw new IllegalStateException( "business-samples-1.0-manifest.json is missing from the server" );
        }
        return parse( new ObjectMapper().readTree( in ) );
      } catch ( IOException e ) {
        throw new UncheckedIOException( e );
      }
    }

    static List<BusinessSet> parse( JsonNode j ) {
      List<BusinessSet> out = new ArrayList<>();
      for ( JsonNode s : j.path( "sets" ) ) {
        out.add( new BusinessSet( s.path( "package" ).asText(), s.path( "business" ).asText(), Manifest.parse( s ) ) );
      }
      return out;
    }
  }

  /**
   * The 1.0 business samples (CWBA-1124), business by business: one whose samples package is installed is left to the
   * package (a single {@code package} item says so); the others by the old samples' rules. With {@code remove}, removes
   * what goes, unless {@code dryRun}.
   */
  public static Report businessSamples( Environment env, List<BusinessSet> sets,
                                        java.util.function.Predicate<String> packageInstalled, boolean remove,
                                        boolean dryRun ) {
    List<Item> items = new ArrayList<>();
    boolean applied = false;
    for ( BusinessSet s : sets ) {
      if ( packageInstalled.test( s.packageId() ) ) {
        items.add( new Item( "package", s.packageId(), false, PACKAGE_INSTALLED ) );
        continue;
      }
      LegacySamples one = new LegacySamples( env, s.manifest() );
      Report r = remove ? one.remove( dryRun ) : one.preview();
      items.addAll( r.items() );
      applied |= r.applied();
    }
    return new Report( items, !remove || dryRun, applied );
  }

  /** The importer writes a transformation twice, a moment apart: a save seconds later is the import itself. */
  static final long IMPORT_SLACK_MS = 5_000;
  /** CWBA-1124: the second set, the 1.0 business samples (Meridian Health, Flowboard SaaS, Retail). */
  public static final String BUSINESS_SET = "business-1.0";
  static final String PACKAGE_INSTALLED = "its samples package is installed, which looks after these samples: stays";
  static final String AS_SHIPPED = "as shipped";
  static final String NEVER_SAVED = "as imported, never saved since";
  static final String CHANGED = "changed since it was shipped: stays";
  static final String SAVED = "saved since it was imported: stays";
  static final String SCHEDULED = "a schedule runs it: stays";
  static final String NO_SCHEDULER = "the schedules can't be checked: stays";
  static final String EMPTY = "empty once the files above are gone";
  static final String NOT_EMPTY = "holds other files: stays";
  static final String UNUSED = "only the old samples use it";
  static final String PASSWORD_CHANGED = "password changed: stays";
  static final String PASSWORD_UNKNOWN = "password can't be checked on this server: stays";
  static final String OWNS_NOTHING = "owns nothing, has no schedule, shipped password";

  private final Environment env;
  private final Manifest manifest;

  public LegacySamples( Environment env, Manifest manifest ) {
    this.env = env;
    this.manifest = manifest;
  }

  public Report preview() {
    return new Report( plan(), true, false );
  }

  /** Removes what {@link #preview()} says goes. With {@code dryRun} it only answers what would go, as the preview. */
  public Report remove( boolean dryRun ) {
    List<Item> items = plan();
    if ( dryRun ) {
      return new Report( items, true, false );
    }
    // files first, then the folders they were in, then the models, the connection, its database, the users. One that
    // can't be removed stays and says why; what depends on it (the database, on the connection) stays too.
    List<Item> out = new ArrayList<>( items );
    boolean connectionFailed = false;
    for ( String kind : List.of( "file", "folder", "catalog", "domain", "connection", "database", "user" ) ) {
      for ( int n = 0; n < out.size(); n++ ) {
        Item i = out.get( n );
        if ( !i.remove() || !i.kind().equals( kind ) ) {
          continue;
        }
        if ( kind.equals( "database" ) && connectionFailed ) {
          out.set( n, new Item( kind, i.name(), false, "the connection couldn't be removed, so its database stays" ) );
          continue;
        }
        try {
          apply( i );
          env.audit( "legacy samples clean-up: " + i.kind() + " removed: " + i.name() );
        } catch ( RuntimeException e ) {
          connectionFailed |= kind.equals( "connection" );
          out.set( n, new Item( kind, i.name(), false, "couldn't be removed: " + e.getMessage() ) );
          env.audit( "legacy samples clean-up: " + i.kind() + " not removed: " + i.name() );
        }
      }
    }
    return new Report( out, false, true );
  }

  private void apply( Item i ) {
    switch ( i.kind() ) {
      case "file" -> env.deleteFile( i.name() );
      case "folder" -> env.deleteFolder( i.name() );
      case "catalog" -> env.deleteCatalog( i.name() );
      case "domain" -> env.deleteDomain( i.name() );
      case "connection" -> env.deleteConnection( i.name() );
      case "database" -> env.retireDatabase( i.name() );
      case "user" -> env.deleteUser( i.name() );
      default -> throw new IllegalArgumentException( i.kind() );
    }
  }

  private List<Item> plan() {
    List<Item> items = new ArrayList<>();
    Set<String> scheduled = new HashSet<>();
    Map<String, Integer> schedulesBy = new LinkedHashMap<>();
    Optional<List<Schedule>> schedules = env.schedules();
    for ( Schedule s : schedules.orElse( List.of() ) ) {
      if ( s.input() != null ) {
        scheduled.add( s.input() );
      }
      if ( s.owner() != null ) {
        schedulesBy.merge( s.owner(), 1, Integer::sum );
      }
    }

    // files
    Set<String> going = new LinkedHashSet<>();
    for ( Map.Entry<String, List<String>> f : manifest.files().entrySet() ) {
      String path = f.getKey();
      if ( kept( path ) ) {
        continue;
      }
      Optional<Entry> e = env.entry( path );
      if ( e.isEmpty() || e.get().folder() ) {
        continue;
      }
      if ( schedules.isEmpty() ) {
        items.add( new Item( "file", path, false, NO_SCHEDULER ) );
        continue;
      }
      if ( scheduled.contains( path ) ) {
        items.add( new Item( "file", path, false, SCHEDULED ) );
        continue;
      }
      Optional<String> sha = env.sha256( path );
      if ( sha.isPresent() ) {
        boolean shipped = f.getValue().contains( sha.get() );
        items.add( new Item( "file", path, shipped, shipped ? AS_SHIPPED : CHANGED ) );
        if ( shipped ) {
          going.add( path );
        }
      } else {
        boolean untouched = e.get().modified() - e.get().created() <= IMPORT_SLACK_MS;
        items.add( new Item( "file", path, untouched, untouched ? NEVER_SAVED : SAVED ) );
        if ( untouched ) {
          going.add( path );
        }
      }
    }

    // folders, deepest first: empty once what goes is gone (and the folders in it that go)
    for ( String folder : manifest.folders() ) {
      if ( kept( folder ) ) {
        continue;
      }
      Optional<Entry> e = env.entry( folder );
      if ( e.isEmpty() || !e.get().folder() ) {
        continue;
      }
      boolean empty = going.containsAll( env.children( folder ) );
      items.add( new Item( "folder", folder, empty, empty ? EMPTY : NOT_EMPTY ) );
      if ( empty ) {
        going.add( folder );
      }
    }

    // models and the connection: only if nothing that stays names them
    List<String> catalogs = manifest.catalogs().stream().filter( env::catalog ).toList();
    List<String> domains = manifest.domains().stream().filter( env::domain ).toList();
    String connection = env.connection( manifest.connection() ) ? manifest.connection() : null;
    List<String> names = new ArrayList<>( catalogs );
    domains.forEach( d -> names.add( d.replaceFirst( "\\.xmi$", "" ) ) );
    if ( connection != null ) {
      names.add( connection );
    }
    Map<String, List<String>> uses = names.isEmpty() ? Map.of() : env.uses( names, going );
    for ( String c : catalogs ) {
      items.add( unless( "catalog", c, uses.get( c ), List.of() ) );
    }
    for ( String d : domains ) {
      items.add( unless( "domain", d, uses.get( d.replaceFirst( "\\.xmi$", "" ) ), List.of() ) );
    }
    boolean connectionGoes = false;
    if ( connection != null ) {
      List<String> refer = new ArrayList<>( env.modelsUsing( connection, catalogs, domains ) );
      for ( String r : env.referrers( connection ) ) {
        if ( !going.contains( r ) ) {
          refer.add( r );
        }
      }
      Item c = unless( "connection", connection, uses.get( connection ), refer );
      // the old models go with it only if they go too: a catalog or domain that stays still needs it
      List<String> stayingModels = new ArrayList<>();
      for ( Item i : items ) {
        if ( !i.remove() && ( i.kind().equals( "catalog" ) || i.kind().equals( "domain" ) ) ) {
          stayingModels.add( i.kind() + " " + i.name() );
        }
      }
      if ( c.remove() && !stayingModels.isEmpty() ) {
        c = new Item( "connection", connection, false, "used by " + String.join( ", ", stayingModels ) + ": stays" );
      }
      items.add( c );
      connectionGoes = c.remove();
    }

    // the database: its files renamed once the connection is gone (or was gone already)
    // (none for the 1.0 business samples: their databases stay with the server until CWBA-1122)
    if ( !manifest.database().isEmpty() && !env.databaseFiles( manifest.database() ).isEmpty() ) {
      boolean retire = connection == null || connectionGoes;
      items.add( new Item( "database", manifest.database(), retire, retire
        ? "files renamed to *.removed (not deleted); the next start doesn't serve it"
        : "the " + manifest.connection() + " connection stays, so its database stays" ) );
    }

    // users
    List<String> users = manifest.users().stream().filter( env::user ).toList();
    Map<String, Integer> owned = users.isEmpty() ? Map.of() : env.owned( users, going );
    for ( String u : users ) {
      int files = owned.getOrDefault( u, 0 );
      int jobs = schedulesBy.getOrDefault( u, 0 );
      Item i;
      if ( schedules.isEmpty() ) {
        i = new Item( "user", u, false, NO_SCHEDULER );
      } else if ( files > 0 ) {
        i = new Item( "user", u, false, "owns " + files + ( files == 1 ? " file" : " files" ) + ": stays" );
      } else if ( jobs > 0 ) {
        i = new Item( "user", u, false, "has " + jobs + ( jobs == 1 ? " schedule" : " schedules" ) + ": stays" );
      } else {
        Optional<Boolean> shipped = env.shippedPassword( u );
        i = shipped.isEmpty() ? new Item( "user", u, false, PASSWORD_UNKNOWN )
          : shipped.get() ? new Item( "user", u, true, OWNS_NOTHING ) : new Item( "user", u, false, PASSWORD_CHANGED );
      }
      items.add( i );
    }
    return items;
  }

  private static Item unless( String kind, String name, List<String> files, List<String> models ) {
    List<String> by = new ArrayList<>( models );
    if ( files != null ) {
      by.addAll( files );
    }
    if ( by.isEmpty() ) {
      return new Item( kind, name, true, UNUSED );
    }
    List<String> shown = by.size() > 3 ? by.subList( 0, 3 ) : by;
    return new Item( kind, name, false, "used by " + String.join( ", ", shown )
      + ( by.size() > 3 ? " and " + ( by.size() - 3 ) + " more" : "" ) + ": stays" );
  }

  private boolean kept( String path ) {
    for ( String k : manifest.keep() ) {
      if ( path.equals( k ) || path.startsWith( k + "/" ) ) {
        return true;
      }
    }
    return false;
  }
}
