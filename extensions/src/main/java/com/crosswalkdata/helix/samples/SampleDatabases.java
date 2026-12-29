/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.pkg.InstalledFiles;
import org.pentaho.helix.plugins.stage.StateFile;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginInventory;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginManagerFolders;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginParts;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginToggles;

/**
 * CWBA-1122: the HSQLDB sample databases the installed samples packages bring. A package declares one in its
 * {@code samples.json} ({@code "database": {"name", "seed", "sha256"}}); at each start, before the bundled HSQLDB server
 * is created (its database list is fixed then), this decides which of them it serves:
 * <ul>
 * <li>a database of a package the Plugin Manager installed and that is on, whose seed is the one installed, is served
 * at {@code file:./data/hsqldb/<name>db}; its seed is unzipped to {@code <seed folder>/<name>.script} when it changed,
 * and the server's usual seeding (CWBA-726) runs on it;</li>
 * <li>a turned-off package's database, or one refused (a bad name, a name two packages declare, a seed changed after
 * the install), is not served and its files are kept;</li>
 * <li>a database started before whose package is gone (removed, or no longer declaring it) has its files renamed to
 * {@code <file>.removed}, or {@code <file>.removed-<yyyyMMdd-HHmmss>} when a removed set exists already. Nothing is
 * ever deleted.</li>
 * </ul>
 * What was started is kept in {@code data/hsqldb/.sample-databases.json}, written atomically (a temporary file, then
 * moved). Only files are read: nothing of the platform has started yet.
 */
public final class SampleDatabases {

  private static final Log LOG = LogFactory.getLog( SampleDatabases.class );

  /** In the HSQLDB data folder: the sample databases started, with their packages. */
  public static final String RECORD = ".sample-databases.json";
  static final Pattern NAME = Pattern.compile( "[a-z][a-z0-9_]{0,30}" );
  /** The server's own databases, and the legacy samples': never a package's. */
  static final Set<String> RESERVED = Set.of( "hibernate", "quartz", "jackrabbit", "datasets", "sampledata" );
  static final long MAX_SEED = 64L << 20;
  static final long MAX_SCRIPT = 512L << 20;
  static final String REMOVED = ".removed";
  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern( "yyyyMMdd-HHmmss" );
  private static final ObjectMapper JSON = new ObjectMapper().enable( SerializationFeature.INDENT_OUTPUT );

  private SampleDatabases() {
  }

  /** A samples package found on disk; {@code off} when it is turned off. */
  public record Pkg( String id, String version, Path folder, boolean off ) {
  }

  /** A sample database to serve. */
  public record Started( String name, String url, String pkg, String version ) {
  }

  /**
   * @param started  the databases to serve, in package order
   * @param withheld the names not served this start whose files are kept (turned off, refused): the legacy databases
   *                 of the same name aren't served either
   * @param renamed  the databases whose files were renamed this start
   */
  public record Result( List<Started> started, Set<String> withheld, List<String> renamed ) {
  }

  /**
   * Once the HSQLDB server is up: one INFO line per sample database it serves. On this class's logger, which the
   * server's log4j2.xml shows at INFO (the listener's own package is at WARN).
   */
  public static void logStarted( List<Started> started ) {
    for ( Started s : started ) {
      LOG.info( String.format( "Sample databases: %s started, from package %s %s (%s)", s.name(), s.pkg(), s.version(),
        s.url() ) );
    }
  }

  /** The Plugin Manager's checksums of an installed package, by path relative to its folder. */
  @FunctionalInterface
  public interface Checksums {
    Optional<Map<String, String>> of( Path folder ) throws IOException;
  }

  /**
   * At start: the installed samples packages' databases.
   *
   * @param system   the solution's system folder
   * @param seeds    the folder of the seed scripts ({@code hsqldb-init-script})
   * @param data     the folder of the HSQLDB files ({@code ./data/hsqldb}, as HSQLDB resolves it)
   */
  public static Result atStart( Path system, Path seeds, Path data, Clock clock ) {
    List<Pkg> pkgs;
    try {
      pkgs = scan( system, clock );
    } catch ( IOException | RuntimeException e ) {
      // without the list nothing is known: serve none, rename none
      LOG.warn( "Sample databases: the installed packages can't be read, so no sample database is served this start: " + e );
      return new Result( List.of(), Set.of(), List.of() );
    }
    return prepare( pkgs, InstalledFiles::read, seeds, data, clock );
  }

  /** The samples packages the Plugin Manager installed (an installed manifest and a state entry), on or off. */
  static List<Pkg> scan( Path system, Clock clock ) throws IOException {
    JsonNode state = new StateFile( new PluginManagerFolders( system ).state() ).read().path( "plugins" );
    List<Pkg> out = new ArrayList<>();
    for ( Manifest m : PluginParts.installed( system, clock ) ) {
      String id = m.id();
      if ( !SamplePackages.validId( id ) || !state.has( id ) ) {
        continue;                                        // a folder dropped into system/ by hand is never taken
      }
      Path folder = system.resolve( id );
      if ( !Files.isDirectory( folder, LinkOption.NOFOLLOW_LINKS )
        || !Files.isRegularFile( folder.resolve( "samples" ).resolve( "samples.json" ), LinkOption.NOFOLLOW_LINKS ) ) {
        continue;                                        // not a samples package
      }
      boolean off = Files.exists( folder.resolve( PluginToggles.MARKER ), LinkOption.NOFOLLOW_LINKS );
      boolean leaving = PluginInventory.SKIP_MARKERS.stream().filter( x -> !x.equals( PluginToggles.MARKER ) )
        .anyMatch( x -> Files.exists( folder.resolve( x ), LinkOption.NOFOLLOW_LINKS ) );
      if ( leaving ) {
        continue;                                        // being removed: as gone
      }
      out.add( new Pkg( id, m.version().toString(), folder, off ) );
    }
    return out;
  }

  /** The declaration of one package, or the reason it is refused. */
  private record Declared( Pkg pkg, String name, byte[] seed, String sha256, String problem ) {
  }

  static Result prepare( List<Pkg> pkgs, Checksums checksums, Path seeds, Path data, Clock clock ) {
    Map<String, JsonNode> record = readRecord( data );
    List<Declared> declared = new ArrayList<>();
    Map<String, Integer> count = new HashMap<>();
    for ( Pkg p : pkgs ) {
      Declared d = declaration( p, checksums );
      if ( d == null ) {
        continue;                                        // declares no database
      }
      declared.add( d );
      if ( d.name() != null ) {
        count.merge( d.name(), 1, Integer::sum );
      }
    }

    List<Started> started = new ArrayList<>();
    Set<String> withheld = new LinkedHashSet<>();
    Map<String, ObjectNode> next = new TreeMap<>();
    for ( Declared d : declared ) {
      Pkg p = d.pkg();
      if ( d.name() == null ) {
        // which database it means is unknown: the ones this package had keep their files
        LOG.warn( String.format( "Sample databases: %s's database is not served: %s", p.id(), d.problem() ) );
        for ( Map.Entry<String, JsonNode> e : record.entrySet() ) {
          if ( p.id().equals( e.getValue().path( "package" ).asText() ) ) {
            withheld.add( e.getKey() );
            next.put( e.getKey(), (ObjectNode) e.getValue() );
          }
        }
        continue;
      }
      String problem = d.problem();
      if ( problem == null && count.get( d.name() ) > 1 ) {
        problem = "another installed package declares a database of the same name";
      }
      if ( problem == null && p.off() ) {
        LOG.info( String.format( "Sample databases: %s is turned off, so its database %s is not served; its files are kept",
          p.id(), d.name() ) );
      } else if ( problem != null ) {
        LOG.warn( String.format( "Sample databases: %s's database %s is not served, its files are kept: %s", p.id(),
          d.name(), problem ) );
      }
      if ( problem != null || p.off() ) {
        withheld.add( d.name() );
        JsonNode was = record.get( d.name() );
        if ( was != null && p.id().equals( was.path( "package" ).asText() ) ) {
          next.put( d.name(), (ObjectNode) was );        // still this package's: kept for when it is back
        }
        continue;
      }
      JsonNode was = record.get( d.name() );
      String unzipped = was != null ? was.path( "seedSha256" ).asText( "" ) : "";
      Path script = seeds.resolve( d.name() + ".script" );
      try {
        if ( !unzipped.equals( d.sha256() ) || !Files.isRegularFile( script, LinkOption.NOFOLLOW_LINKS ) ) {
          unzip( d.seed(), script );
        }
      } catch ( IOException e ) {
        withheld.add( d.name() );
        LOG.warn( String.format( "Sample databases: %s's database %s is not served, its files are kept: the seed can't be "
          + "unzipped to %s: %s", p.id(), d.name(), script, e ) );
        if ( was != null && p.id().equals( was.path( "package" ).asText() ) ) {
          next.put( d.name(), (ObjectNode) was );
        }
        continue;
      }
      started.add( new Started( d.name(), "file:./data/hsqldb/" + d.name() + "db", p.id(), p.version() ) );
      ObjectNode n = JSON.createObjectNode();
      n.put( "package", p.id() );
      n.put( "version", p.version() );
      n.put( "seedSha256", d.sha256() );
      next.put( d.name(), n );
    }

    // a database started before that no package serves or keeps any more: its package is gone
    List<String> renamed = new ArrayList<>();
    for ( Map.Entry<String, JsonNode> e : record.entrySet() ) {
      String name = e.getKey();
      if ( next.containsKey( name ) || withheld.contains( name ) || started.stream().anyMatch( s -> s.name().equals( name ) ) ) {
        continue;
      }
      if ( !NAME.matcher( name ).matches() || RESERVED.contains( name ) ) {
        continue;                                        // never a sample database's files: left alone, dropped
      }
      try {
        List<String> files = retire( data, name, clock );
        renamed.add( name );
        if ( files.isEmpty() ) {
          LOG.info( String.format( "Sample databases: %s's package %s is gone; the database had no files to rename", name,
            e.getValue().path( "package" ).asText() ) );
        }
      } catch ( IOException ex ) {
        LOG.warn( String.format( "Sample databases: %s's package %s is gone, but its files can't be renamed: %s", name,
          e.getValue().path( "package" ).asText(), ex ) );
        next.put( name, (ObjectNode) e.getValue() );     // tried again at the next start
      }
    }
    writeRecord( data, next );
    return new Result( List.copyOf( started ), Collections.unmodifiableSet( withheld ), List.copyOf( renamed ) );
  }

  /** The package's database declaration, checked; null when it declares none. */
  private static Declared declaration( Pkg p, Checksums checksums ) {
    try {
      Path samples = p.folder().resolve( "samples" );
      byte[] index = SamplePackages.readPlain( samples.resolve( "samples.json" ) );
      // nothing of samples.json is believed before it is known to be the one the Plugin Manager installed
      Map<String, String> sums = checksums.of( p.folder() ).orElse( null );
      if ( sums == null ) {
        return new Declared( p, null, null, null, "the Plugin Manager's checksums of the package are missing" );
      }
      SamplePackages.check( sums, "samples/samples.json", index );
      JsonNode db = SamplePackages.parse( index ).path( "database" );
      if ( db.isMissingNode() || db.isNull() ) {
        return null;
      }
      String name = db.path( "name" ).asText( "" );
      if ( !NAME.matcher( name ).matches() ) {
        return new Declared( p, null, null, null, "the name '" + name + "' isn't a database name (a-z, 0-9, _)" );
      }
      if ( RESERVED.contains( name ) ) {
        return new Declared( p, null, null, null, "the name " + name + " belongs to the server" );
      }
      String seedPath = "database/" + name + ".script.gz";
      if ( !seedPath.equals( db.path( "seed" ).asText() ) ) {
        return new Declared( p, name, null, null, "its seed must be samples/" + seedPath );
      }
      String sha = db.path( "sha256" ).asText( "" ).toLowerCase( java.util.Locale.ROOT );
      try {
        byte[] seed = readSeed( samples.resolve( seedPath ) );
        SamplePackages.check( sums, "samples/" + seedPath, seed );
        if ( !sha.equals( SamplePackages.sha256( seed ) ) ) {
          return new Declared( p, name, null, null, "its seed doesn't match the SHA-256 samples.json gives" );
        }
        return new Declared( p, name, seed, sha, null );
      } catch ( SamplePackages.Failure e ) {
        return new Declared( p, name, null, null, e.getMessage() );  // the name is known: samples.json was checked
      }
    } catch ( SamplePackages.Failure e ) {
      return new Declared( p, null, null, null, e.getMessage() );
    } catch ( IOException | RuntimeException e ) {
      return new Declared( p, null, null, null, e.toString() );
    }
  }

  private static byte[] readSeed( Path file ) throws SamplePackages.Failure, IOException {
    if ( !Files.isRegularFile( file, LinkOption.NOFOLLOW_LINKS ) ) {
      throw new SamplePackages.Failure( file.getFileName() + " is missing from the package, or isn't a plain file" );
    }
    if ( Files.size( file ) > MAX_SEED ) {
      throw new SamplePackages.Failure( file.getFileName() + " is larger than 64 MB" );
    }
    return Files.readAllBytes( file );
  }

  /** Unzips the seed to the script, through a temporary file; refuses more than {@link #MAX_SCRIPT} bytes. */
  static void unzip( byte[] gz, Path script ) throws IOException {
    unzip( gz, script, MAX_SCRIPT );
  }

  static void unzip( byte[] gz, Path script, long max ) throws IOException {
    Files.createDirectories( script.getParent() );
    Path tmp = Files.createTempFile( script.getParent(), script.getFileName().toString(), ".tmp" );
    try {
      try ( InputStream in = new GZIPInputStream( new ByteArrayInputStream( gz ) );
            OutputStream out = Files.newOutputStream( tmp ) ) {
        byte[] buf = new byte[ 1 << 16 ];
        long total = 0;
        for ( int n; ( n = in.read( buf ) ) > 0; ) {
          total += n;
          if ( total > max ) {
            throw new IOException( "the seed unzips to more than " + ( max >> 20 ) + " MB" );
          }
          out.write( buf, 0, n );
        }
      }
      move( tmp, script );
    } finally {
      Files.deleteIfExists( tmp );
    }
  }

  /**
   * Renames the files of database {@code name} ({@code <name>db}, {@code <name>db.*}) in the data folder to
   * {@code <file>.removed}, or {@code <file>.removed-<stamp>} when any of those exists already.
   *
   * @return the new file names
   */
  static List<String> retire( Path data, String name, Clock clock ) throws IOException {
    List<Path> files = new ArrayList<>();
    if ( Files.isDirectory( data ) ) {
      try ( DirectoryStream<Path> ds = Files.newDirectoryStream( data ) ) {
        for ( Path f : ds ) {
          String n = f.getFileName().toString();
          if ( ( n.equals( name + "db" ) || n.startsWith( name + "db." ) ) && !n.contains( REMOVED ) ) {
            files.add( f );
          }
        }
      }
    }
    Collections.sort( files );
    String suffix = REMOVED;
    for ( Path f : files ) {
      if ( Files.exists( data.resolve( f.getFileName() + REMOVED ), LinkOption.NOFOLLOW_LINKS ) ) {
        suffix = REMOVED + "-" + LocalDateTime.now( clock ).format( STAMP );
        break;
      }
    }
    List<String> out = new ArrayList<>();
    for ( Path f : files ) {
      Path to = data.resolve( f.getFileName() + suffix );
      if ( Files.exists( to, LinkOption.NOFOLLOW_LINKS ) ) {
        throw new IOException( to.getFileName() + " exists already" );
      }
      Files.move( f, to );
      out.add( to.getFileName().toString() );
    }
    if ( !out.isEmpty() ) {
      LOG.info( String.format( "Sample databases: %s's package is gone, so its files were renamed (nothing is deleted): %s",
        name, String.join( ", ", out ) ) );
    }
    return out;
  }

  /** The record, name to entry; empty when there is none or it can't be read. */
  static Map<String, JsonNode> readRecord( Path data ) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    Path f = data.resolve( RECORD );
    if ( !Files.isRegularFile( f, LinkOption.NOFOLLOW_LINKS ) ) {
      return out;
    }
    try {
      JsonNode dbs = JSON.readTree( f.toFile() ).path( "databases" );
      for ( Iterator<Map.Entry<String, JsonNode>> it = dbs.fields(); it.hasNext(); ) {
        Map.Entry<String, JsonNode> e = it.next();
        if ( e.getValue().isObject() ) {
          out.put( e.getKey(), e.getValue() );
        }
      }
    } catch ( IOException | RuntimeException e ) {
      LOG.warn( "Sample databases: " + f + " can't be read; no database is renamed this start: " + e );
    }
    return out;
  }

  private static void writeRecord( Path data, Map<String, ObjectNode> dbs ) {
    Path f = data.resolve( RECORD );
    try {
      if ( dbs.isEmpty() && !Files.exists( f ) ) {
        return;
      }
      ObjectNode root = JSON.createObjectNode();
      root.put( "formatVersion", 1 );
      ObjectNode all = root.putObject( "databases" );
      dbs.forEach( all::set );
      Files.createDirectories( data );
      Path tmp = Files.createTempFile( data, RECORD, ".tmp" );
      try {
        Files.write( tmp, JSON.writeValueAsBytes( root ) );
        move( tmp, f );
      } finally {
        Files.deleteIfExists( tmp );
      }
    } catch ( IOException e ) {
      LOG.warn( "Sample databases: " + f + " can't be written: " + e );
    }
  }

  private static void move( Path from, Path to ) throws IOException {
    try {
      Files.move( from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING );
    } catch ( AtomicMoveNotSupportedException e ) {
      Files.move( from, to, StandardCopyOption.REPLACE_EXISTING );
    }
  }
}
