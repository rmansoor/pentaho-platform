/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.connectors;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.pentaho.helix.connector.spi.DataFolders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The data folders administrators chose for connectors in Administration (CWBA-1371), such as DuckDB's and SQLite's.
 * Kept in {@code pentaho-solutions/system/}{@value #FILE}, read at start and given to connectors through
 * {@link DataFolders}; a connector reads its folder on every connect, so a change applies to new connections without
 * a restart. A connector's own system property and environment variable still win over this.
 *
 * <p>A folder is checked when it is chosen ({@link #check}): a full path to an existing folder, not a link, that the
 * server can read and write, and not the file system's root, the user's home or a folder holding it, nor one of the
 * server's own folders, a folder inside one, or a folder holding one. Paths are compared as real paths.
 */
public final class DataFolderSettings {

  public static final String FILE = "connector-data-folders.properties";
  private static final Logger log = LoggerFactory.getLogger( DataFolderSettings.class );
  private static final Pattern ID = Pattern.compile( "^[a-z0-9][a-z0-9-]{0,63}$" );
  private static volatile DataFolderSettings current;

  /** A refusal, with a code for the console; the message names the folder only. */
  public static final class Refused extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;

    public Refused( String code, String message ) {
      super( message, null, false, false );
      this.code = code;
    }

    public String code() {
      return code;
    }
  }

  private final Path file;
  private final Map<String, Path> serverFolders;
  private final Path home;
  private final Map<String, Path> chosen = new ConcurrentHashMap<>();

  /**
   * @param system        pentaho-solutions/system, where the choices are kept
   * @param serverFolders the server's own folders, by a name for messages ({@link #serverFolders(Path)})
   * @param home          the home folder of the user the server runs as, or null
   */
  public DataFolderSettings( Path system, Map<String, Path> serverFolders, Path home ) {
    this.file = system.resolve( FILE );
    this.serverFolders = new LinkedHashMap<>();
    serverFolders.forEach( ( name, p ) -> real( p ).ifPresent( r -> this.serverFolders.put( name, r ) ) );
    this.home = home == null ? null : real( home ).orElse( null );
    load();
  }

  /** At start: the choices of {@code system}, given to connectors from now on. */
  public static synchronized DataFolderSettings start( Path system ) {
    DataFolderSettings s = new DataFolderSettings( system, serverFolders( system ),
      Optional.ofNullable( System.getProperty( "user.home" ) ).map( Path::of ).orElse( null ) );
    current = s;
    DataFolders.use( s::chosen );
    return s;
  }

  /** The choices in use on this server; empty before the connectors start. */
  public static Optional<DataFolderSettings> current() {
    return Optional.ofNullable( current );
  }

  /**
   * The server's own folders, for {@code pentaho-solutions/system}: pentaho-solutions (the repository's Oak store is in
   * it), the server's data folder (HSQLDB), Tomcat's folders and Java's.
   */
  public static Map<String, Path> serverFolders( Path system ) {
    Map<String, Path> out = new LinkedHashMap<>();
    Path solutions = system.toAbsolutePath().normalize().getParent();
    if ( solutions != null ) {
      out.put( "pentaho-solutions", solutions );
      Path server = solutions.getParent();
      if ( server != null ) {
        out.put( "the server's data folder", server.resolve( "data" ) );
        out.put( "tomcat", server.resolve( "tomcat" ) );
      }
    }
    for ( String p : List.of( "catalina.base", "catalina.home" ) ) {
      String v = System.getProperty( p );
      if ( v != null && !v.isBlank() ) {
        out.put( "tomcat (" + p + ")", Path.of( v ) );
      }
    }
    String java = System.getProperty( "java.home" );
    if ( java != null && !java.isBlank() ) {
      out.put( "Java", Path.of( java ) );
    }
    return out;
  }

  /** The folder chosen for {@code connectorId}, or empty. */
  public Optional<Path> chosen( String connectorId ) {
    return connectorId == null ? Optional.empty() : Optional.ofNullable( chosen.get( connectorId ) );
  }

  /** Every choice, by connector id. */
  public Map<String, Path> all() {
    return new TreeMap<>( chosen );
  }

  /** Checks {@code folder} ({@link #check}), chooses it for {@code connectorId}; returns the folder chosen before. */
  public synchronized Optional<Path> set( String connectorId, String folder ) throws IOException {
    checkId( connectorId );
    Path real = check( folder );
    Optional<Path> before = chosen( connectorId );
    Map<String, Path> next = new TreeMap<>( chosen );
    next.put( connectorId, real );
    save( next );
    chosen.put( connectorId, real );
    return before;
  }

  /** Back to the connector's default; returns the folder chosen before. */
  public synchronized Optional<Path> clear( String connectorId ) throws IOException {
    checkId( connectorId );
    Optional<Path> before = chosen( connectorId );
    if ( before.isPresent() ) {
      Map<String, Path> next = new TreeMap<>( chosen );
      next.remove( connectorId );
      save( next );
      chosen.remove( connectorId );
    }
    return before;
  }

  /** The real path of {@code given} when it may be a connector's data folder; refused otherwise. */
  public Path check( String given ) {
    if ( given == null || given.isBlank() ) {
      throw new Refused( "EMPTY", "enter a folder" );
    }
    Path p;
    try {
      p = Path.of( given.trim() );
    } catch ( InvalidPathException e ) {
      throw new Refused( "BAD_PATH", "this isn't a path the server can use" );
    }
    if ( !p.isAbsolute() ) {
      throw new Refused( "NOT_ABSOLUTE", "give the folder as a full path" );
    }
    if ( !Files.exists( p, LinkOption.NOFOLLOW_LINKS ) ) {
      throw new Refused( "MISSING", "there is no such folder on the server" );
    }
    if ( Files.isSymbolicLink( p ) ) {
      throw new Refused( "LINK", "the folder is a link; give the folder it leads to" );
    }
    if ( !Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ) {
      throw new Refused( "NOT_A_FOLDER", "this is a file, not a folder" );
    }
    Path real;
    try {
      real = p.toRealPath();
    } catch ( IOException e ) {
      throw new Refused( "UNREADABLE", "the server can't read this folder" );
    }
    if ( real.getParent() == null ) {
      throw new Refused( "SERVER_FOLDER", "the root of the file system can't be a data folder" );
    }
    if ( home != null && home.startsWith( real ) ) {
      throw new Refused( "SERVER_FOLDER", "the home folder, or a folder holding it, can't be a data folder; choose a "
        + "folder inside it" );
    }
    for ( Map.Entry<String, Path> e : serverFolders.entrySet() ) {
      Path own = e.getValue();
      if ( real.startsWith( own ) || own.startsWith( real ) ) {
        throw new Refused( "SERVER_FOLDER", "this folder is, holds or is inside one of the server's own folders ("
          + e.getKey() + "); choose one outside them" );
      }
    }
    if ( !Files.isReadable( real ) ) {
      throw new Refused( "UNREADABLE", "the server can't read this folder" );
    }
    try {
      Path probe = Files.createTempFile( real, ".helix-write-check-", ".tmp" );
      try {
        Files.writeString( probe, "ok" );
      } finally {
        Files.deleteIfExists( probe );
      }
    } catch ( IOException | SecurityException e ) {
      throw new Refused( "NOT_WRITABLE", "the server can't write in this folder" );
    }
    return real;
  }

  private static void checkId( String connectorId ) {
    if ( connectorId == null || !ID.matcher( connectorId ).matches() ) {
      throw new Refused( "BAD_ID", "no such connector" );
    }
  }

  private void load() {
    if ( !Files.isRegularFile( file ) ) {
      return;
    }
    Properties p = new Properties();
    try ( InputStream in = Files.newInputStream( file ) ) {
      p.load( in );
    } catch ( IOException e ) {
      log.warn( "Connectors: {} can't be read; the connectors' default data folders apply", FILE );
      return;
    }
    for ( String id : p.stringPropertyNames() ) {
      String v = p.getProperty( id );
      if ( !ID.matcher( id ).matches() || v == null || v.isBlank() ) {
        continue;
      }
      try {
        Path folder = Path.of( v.trim() );
        if ( folder.isAbsolute() ) {
          chosen.put( id, folder );
        }
      } catch ( InvalidPathException e ) {
        log.warn( "Connectors: the data folder chosen for {} in {} isn't a path; its default applies", id, FILE );
      }
    }
  }

  /** Writes all choices to a temporary file beside {@value #FILE} and moves it into place in one step. */
  private void save( Map<String, Path> all ) throws IOException {
    Properties p = new Properties();
    all.forEach( ( id, folder ) -> p.setProperty( id, folder.toString() ) );
    Path tmp = Files.createTempFile( file.getParent(), "." + FILE + "-", ".tmp" );
    try {
      try ( OutputStream out = Files.newOutputStream( tmp ) ) {
        p.store( out, "Connector data folders chosen in Administration (CWBA-1371). A connector's own system property "
          + "and environment variable win over these." );
      }
      Files.move( tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING );
    } finally {
      Files.deleteIfExists( tmp );
    }
  }

  private static Optional<Path> real( Path p ) {
    try {
      return Optional.of( p.toAbsolutePath().normalize().toRealPath() );
    } catch ( IOException | InvalidPathException e ) {
      return Optional.empty();
    }
  }
}
