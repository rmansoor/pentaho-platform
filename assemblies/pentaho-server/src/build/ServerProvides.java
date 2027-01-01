/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * CWBA-554: writes {@code pentaho-solutions/system/.plugin-manager/provides.json}, the server's statement of what it
 * provides: its Helix and platform versions, the Kettle version it embeds (kettle-core's), every copy of the libraries we patch,
 * with version and SHA-256, and the plugins that come with it (each {@code pentaho-solutions/system/<id>/plugin.xml}
 * in the solutions zip; the Plugins page lists them as coming with Helix), and the JDBC drivers in {@code tomcat/lib}
 * that the platform needs for its own databases (CWBA-631, decision D7: {@code platformDrivers}, with their driver classes;
 * drivers for customer data come with connector plugins). The Plugin Manager checks a package's requirements against it, with the server stopped or
 * running. Run by the pentaho-server-ce build (pom.xml, exec-maven-plugin) as a single-file Java program:
 *
 * <pre>
 *   java ServerProvides.java --out FILE --helix VERSION --platform VERSION --libraries a,b,c
 *        [--commit SHA] [--platform-driver JAR]... WAR SOLUTIONS_ZIP
 * </pre>
 *
 * Fails (exit code 1) when a named library has no copy in the WAR or the solutions zip, so a renamed or dropped jar
 * can't leave the file silently incomplete.
 */
public class ServerProvides {

  static final int SCHEMA = 1;
  /** {@code <name>-<version>.jar}, the version starting with a digit. */
  static final Pattern JAR = Pattern.compile( "([A-Za-z][A-Za-z0-9._-]*?)-(\\d[A-Za-z0-9._-]*)\\.jar" );
  static final String WEBAPP = "tomcat/webapps/pentaho/";
  /** A plugin in the solutions zip: {@code pentaho-solutions/system/<id>/plugin.xml}. */
  static final Pattern PLUGIN = Pattern.compile( "pentaho-solutions/system/([^/]+)/plugin\\.xml" );

  record Library( String name, String version, String path, String sha256 ) { }

  /** A JDBC driver in {@code tomcat/lib} for the platform's own databases. */
  record PlatformDriver( String name, String version, String path, String sha256, List<String> classes ) { }

  static final String TOMCAT_LIB = "tomcat/lib/";

  public static void main( String[] args ) throws IOException {
    String out = null, helix = null, platform = null, commit = null;
    Set<String> names = new LinkedHashSet<>();
    List<Path> archives = new ArrayList<>();
    List<Path> driverJars = new ArrayList<>();
    for ( int i = 0; i < args.length; i++ ) {
      switch ( args[ i ] ) {
        case "--out" -> out = args[ ++i ];
        case "--helix" -> helix = args[ ++i ];
        case "--platform" -> platform = args[ ++i ];
        case "--commit" -> commit = args[ ++i ];
        case "--platform-driver" -> driverJars.add( Path.of( args[ ++i ] ) );
        case "--libraries" -> {
          for ( String n : args[ ++i ].split( "," ) ) {
            if ( !n.isBlank() ) {
              names.add( n.trim() );
            }
          }
        }
        default -> archives.add( Path.of( args[ i ] ) );
      }
    }
    if ( out == null || helix == null || platform == null || names.isEmpty() || archives.size() != 2 ) {
      System.err.println( "usage: ServerProvides --out FILE --helix V --platform V --libraries a,b [--commit SHA] "
        + "[--platform-driver JAR]... WAR SOLUTIONS_ZIP" );
      System.exit( 2 );
    }

    List<Library> libraries = new ArrayList<>();
    String[] kettle = { null };
    scan( archives.get( 0 ), WEBAPP, names, libraries, ( name, version ) -> {
      // CWBA-885: kettle-engine moved to system/pipelines/lib; kettle-core stays in WEB-INF/lib with the same version
      if ( name.equals( "kettle-core" ) ) {
        kettle[ 0 ] = version;
      }
    } );
    scan( archives.get( 1 ), "", names, libraries, ( name, version ) -> { } );
    List<String> plugins = plugins( archives.get( 1 ) );
    if ( plugins.isEmpty() ) {
      System.err.println( "ServerProvides: no plugins (pentaho-solutions/system/<id>/plugin.xml) in " + archives.get( 1 ) );
      System.exit( 1 );
    }
    libraries.sort( Comparator.comparing( Library::name ).thenComparing( Library::path ) );

    List<String> missing = new ArrayList<>();
    for ( String n : names ) {
      if ( libraries.stream().noneMatch( l -> l.name().equals( n ) ) ) {
        missing.add( n );
      }
    }
    if ( !missing.isEmpty() ) {
      System.err.println( "ServerProvides: the server has no copy of " + String.join( ", ", missing ) );
      System.exit( 1 );
    }
    if ( kettle[ 0 ] == null ) {
      System.err.println( "ServerProvides: no kettle-core jar in " + WEBAPP + "WEB-INF/lib" );
      System.exit( 1 );
    }

    List<PlatformDriver> drivers = new ArrayList<>();
    for ( Path jar : driverJars ) {
      PlatformDriver d = platformDriver( jar );
      if ( d == null ) {
        System.err.println( "ServerProvides: " + jar + " is not a JDBC driver (no META-INF/services/java.sql.Driver)" );
        System.exit( 1 );
      }
      drivers.add( d );
    }
    drivers.sort( Comparator.comparing( PlatformDriver::name ) );

    Path file = Path.of( out );
    Files.createDirectories( file.toAbsolutePath().getParent() );
    Files.writeString( file, json( helix, platform, kettle[ 0 ], commit, plugins, libraries, drivers ), StandardCharsets.UTF_8 );
    System.out.println( "ServerProvides: wrote " + file + " (" + libraries.size() + " library copies, " + plugins.size() + " plugins, "
      + drivers.size() + " platform drivers)" );
  }

  /** The plugin folders in the solutions zip, sorted. */
  static List<String> plugins( Path archive ) throws IOException {
    java.util.TreeSet<String> out = new java.util.TreeSet<>();
    try ( ZipInputStream zip = new ZipInputStream( Files.newInputStream( archive ) ) ) {
      for ( ZipEntry e; ( e = zip.getNextEntry() ) != null; ) {
        Matcher m = PLUGIN.matcher( e.getName() );
        if ( !e.isDirectory() && m.matches() ) {
          out.add( m.group( 1 ) );
        }
      }
    }
    return List.copyOf( out );
  }

  /** A driver jar as it lands in {@code tomcat/lib}: its name, version, checksum and driver classes; null if it has none. */
  static PlatformDriver platformDriver( Path jar ) throws IOException {
    String base = jar.getFileName().toString();
    Matcher m = JAR.matcher( base );
    if ( !m.matches() ) {
      throw new IOException( "not a <name>-<version>.jar: " + jar );
    }
    List<String> classes = new ArrayList<>();
    try ( java.util.jar.JarFile j = new java.util.jar.JarFile( jar.toFile() ) ) {
      ZipEntry e = j.getEntry( "META-INF/services/java.sql.Driver" );
      if ( e == null ) {
        return null;
      }
      for ( String line : new String( j.getInputStream( e ).readAllBytes(), StandardCharsets.UTF_8 ).split( "\\R" ) ) {
        String c = line.replaceAll( "#.*", "" ).trim();
        if ( !c.isEmpty() ) {
          classes.add( c );
        }
      }
    }
    try ( InputStream in = Files.newInputStream( jar ) ) {
      return new PlatformDriver( m.group( 1 ), m.group( 2 ), TOMCAT_LIB + base, sha256( in ), List.copyOf( classes ) );
    }
  }

  interface Seen {
    void jar( String name, String version );
  }

  /** Every jar in an archive: the named libraries are recorded with their checksum. */
  static void scan( Path archive, String prefix, Set<String> names, List<Library> into, Seen seen ) throws IOException {
    try ( ZipInputStream zip = new ZipInputStream( Files.newInputStream( archive ) ) ) {
      for ( ZipEntry e; ( e = zip.getNextEntry() ) != null; ) {
        if ( e.isDirectory() ) {
          continue;
        }
        String entry = e.getName();
        String base = entry.substring( entry.lastIndexOf( '/' ) + 1 );
        Matcher m = JAR.matcher( base );
        if ( !m.matches() ) {
          continue;
        }
        seen.jar( m.group( 1 ), m.group( 2 ) );
        if ( names.contains( m.group( 1 ) ) ) {
          into.add( new Library( m.group( 1 ), m.group( 2 ), prefix + entry, sha256( zip ) ) );
        }
      }
    }
  }

  static String sha256( InputStream in ) {
    try {
      MessageDigest md = MessageDigest.getInstance( "SHA-256" );
      byte[] buf = new byte[ 65536 ];
      for ( int n; ( n = in.read( buf ) ) > 0; ) {
        md.update( buf, 0, n );
      }
      return HexFormat.of().formatHex( md.digest() );
    } catch ( IOException e ) {
      throw new UncheckedIOException( e );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  static String json( String helix, String platform, String kettle, String commit, List<String> plugins,
                      List<Library> libraries, List<PlatformDriver> drivers ) {
    StringBuilder b = new StringBuilder( "{\n" );
    b.append( "  \"schema\": " ).append( SCHEMA ).append( ",\n" );
    b.append( "  \"product\": \"helix-server\",\n" );
    b.append( "  \"helix\": " ).append( str( helix ) ).append( ",\n" );
    b.append( "  \"platform\": " ).append( str( platform ) ).append( ",\n" );
    b.append( "  \"kettle\": " ).append( str( kettle ) ).append( ",\n" );
    // Maven leaves ${env.GITHUB_SHA} as it is outside CI
    if ( commit != null && !commit.isBlank() && !commit.startsWith( "${" ) ) {
      b.append( "  \"commit\": " ).append( str( commit ) ).append( ",\n" );
    }
    b.append( "  \"plugins\": [" );
    for ( int i = 0; i < plugins.size(); i++ ) {
      b.append( i == 0 ? "" : ", " ).append( str( plugins.get( i ) ) );
    }
    b.append( "],\n" );
    b.append( "  \"platformDrivers\": [" );
    for ( int i = 0; i < drivers.size(); i++ ) {
      PlatformDriver d = drivers.get( i );
      b.append( i == 0 ? "\n" : ",\n" )
        .append( "    {\"name\": " ).append( str( d.name() ) )
        .append( ", \"version\": " ).append( str( d.version() ) )
        .append( ", \"path\": " ).append( str( d.path() ) )
        .append( ", \"sha256\": " ).append( str( d.sha256() ) )
        .append( ", \"classes\": [" );
      for ( int k = 0; k < d.classes().size(); k++ ) {
        b.append( k == 0 ? "" : ", " ).append( str( d.classes().get( k ) ) );
      }
      b.append( "]}" );
    }
    b.append( drivers.isEmpty() ? "],\n" : "\n  ],\n" );
    b.append( "  \"libraries\": [" );
    for ( int i = 0; i < libraries.size(); i++ ) {
      Library l = libraries.get( i );
      b.append( i == 0 ? "\n" : ",\n" )
        .append( "    {\"name\": " ).append( str( l.name() ) )
        .append( ", \"version\": " ).append( str( l.version() ) )
        .append( ", \"path\": " ).append( str( l.path() ) )
        .append( ", \"sha256\": " ).append( str( l.sha256() ) ).append( "}" );
    }
    return b.append( libraries.isEmpty() ? "]\n}\n" : "\n  ]\n}\n" ).toString();
  }

  static String str( String s ) {
    StringBuilder b = new StringBuilder( "\"" );
    for ( char c : s.toCharArray() ) {
      switch ( c ) {
        case '"' -> b.append( "\\\"" );
        case '\\' -> b.append( "\\\\" );
        default -> {
          if ( c < 0x20 ) {
            b.append( String.format( "\\u%04x", (int) c ) );
          } else {
            b.append( c );
          }
        }
      }
    }
    return b.append( '"' ).toString();
  }
}
