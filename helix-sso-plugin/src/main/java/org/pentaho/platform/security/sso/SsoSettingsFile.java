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
package org.pentaho.platform.security.sso;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Changes {@code sso.properties} in place for the console's Single sign-on screen: the lines it
 * changes are rewritten where they are, the lines it removes go, new ones are added at the end, and
 * every comment and every other setting stays as the administrator wrote it.
 * <p>
 * A change is checked before anything is written (the new file must make valid {@link SsoSettings}),
 * written to a temporary file and moved over the old one, and refused when the file changed since the
 * screen read it ({@link #version}, a hash of its bytes).
 */
public class SsoSettingsFile {

  /** The file changed since the caller read it. */
  public static final class StaleException extends Exception {
    StaleException() {
      super( "sso.properties changed since it was read" );
    }
  }

  private final Path path;
  private final UnaryOperator<String> environment;
  private final UnaryOperator<String> decrypt;

  public SsoSettingsFile( String path ) {
    this( Path.of( path ), System::getenv );
  }

  SsoSettingsFile( Path path, UnaryOperator<String> environment ) {
    this( path, environment, SsoSettings.PLATFORM_DECRYPT );
  }

  SsoSettingsFile( Path path, UnaryOperator<String> environment, UnaryOperator<String> decrypt ) {
    this.path = path;
    this.environment = environment;
    this.decrypt = decrypt;
  }

  public Path path() {
    return path;
  }

  /** The file as it is now: its properties and its version. */
  public synchronized Snapshot read() throws IOException {
    byte[] bytes = Files.readAllBytes( path );
    return new Snapshot( parse( new String( bytes, StandardCharsets.UTF_8 ) ), version( bytes ) );
  }

  /** What {@link #read} returns. */
  public record Snapshot( Properties properties, String version ) {
  }

  /**
   * Applies the changes (key to new value; a null value removes the key) and the removals (every key
   * the predicate accepts that the changes don't set), checks the result, and writes it.
   *
   * @return the new settings, already checked, and the file's new version
   * @throws StaleException        when the file is no longer at {@code expectedVersion}
   * @throws IllegalStateException when the result is not valid; its message names the property, and
   *                               nothing is written
   */
  public synchronized Saved write( String expectedVersion, Map<String, String> changes, Predicate<String> remove )
    throws IOException, StaleException {
    byte[] bytes = Files.readAllBytes( path );
    if ( !version( bytes ).equals( expectedVersion ) ) {
      throw new StaleException();
    }
    String text = edit( new String( bytes, StandardCharsets.UTF_8 ), changes, remove );
    SsoSettings checked = new SsoSettings( parse( text ), environment, decrypt );
    byte[] out = text.getBytes( StandardCharsets.UTF_8 );
    Path temp = Files.createTempFile( path.getParent(), ".sso", ".properties" );
    try {
      Files.write( temp, out );
      ownerOnly( temp );
      try {
        Files.move( temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
      } catch ( AtomicMoveNotSupportedException e ) {
        Files.move( temp, path, StandardCopyOption.REPLACE_EXISTING );
      }
    } finally {
      Files.deleteIfExists( temp );
    }
    return new Saved( checked, version( out ) );
  }

  /** What {@link #write} returns. */
  public record Saved( SsoSettings settings, String version ) {
  }

  /** The file can hold client secrets: readable by the server's own account only, where the file system allows. */
  private static void ownerOnly( Path file ) {
    try {
      Files.setPosixFilePermissions( file, PosixFilePermissions.fromString( "rw-------" ) );
    } catch ( UnsupportedOperationException | IOException e ) {
      // Windows: the directory's permissions apply
    }
  }

  static Properties parse( String text ) {
    Properties properties = new Properties();
    try {
      properties.load( new StringReader( text ) );
    } catch ( IOException e ) {
      throw new IllegalStateException( e );
    }
    return properties;
  }

  static String version( byte[] bytes ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( bytes ) ).substring( 0, 20 );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  /**
   * The text with the changes made. Works on logical lines (a line ending in an odd number of
   * backslashes continues on the next), so a value spread over several lines is replaced as a whole.
   */
  static String edit( String text, Map<String, String> changes, Predicate<String> remove ) {
    Map<String, String> pending = new LinkedHashMap<>( changes );
    // a key set twice: Properties keeps the last, so later copies of a changed key go too
    Set<String> changed = new HashSet<>();
    List<String> out = new ArrayList<>();
    String[] lines = text.split( "\r?\n", -1 );
    int i = 0;
    while ( i < lines.length ) {
      int first = i;
      StringBuilder logical = new StringBuilder( lines[ i ] );
      while ( !isComment( lines[ first ] ) && continues( lines[ i ] ) && i + 1 < lines.length ) {
        logical.setLength( logical.length() - 1 );
        logical.append( lines[ ++i ].stripLeading() );
      }
      i++;
      String key = isComment( lines[ first ] ) ? null : keyOf( logical.toString() );
      if ( key == null ) {
        for ( int j = first; j < i; j++ ) {
          out.add( lines[ j ] );
        }
        continue;
      }
      if ( changed.contains( key ) ) {
        continue;
      }
      if ( pending.containsKey( key ) ) {
        changed.add( key );
        String value = pending.remove( key );
        if ( value != null ) {
          out.add( escapeKey( key ) + "=" + escapeValue( value ) );
        }
      } else if ( !remove.test( key ) ) {
        for ( int j = first; j < i; j++ ) {
          out.add( lines[ j ] );
        }
      }
    }
    // a file ending in a newline splits into a last empty line: keep new settings before it
    boolean trailingNewline = !out.isEmpty() && out.get( out.size() - 1 ).isEmpty();
    if ( trailingNewline ) {
      out.remove( out.size() - 1 );
    }
    boolean added = false;
    for ( Map.Entry<String, String> e : pending.entrySet() ) {
      if ( e.getValue() == null ) {
        continue;
      }
      if ( !added ) {
        out.add( "" );
        out.add( "# Added from the console's Single sign-on screen." );
        added = true;
      }
      out.add( escapeKey( e.getKey() ) + "=" + escapeValue( e.getValue() ) );
    }
    return String.join( "\n", out ) + "\n";
  }

  private static boolean isComment( String line ) {
    String t = line.stripLeading();
    return t.isEmpty() || t.startsWith( "#" ) || t.startsWith( "!" );
  }

  private static boolean continues( String line ) {
    int n = 0;
    for ( int k = line.length() - 1; k >= 0 && line.charAt( k ) == '\\'; k-- ) {
      n++;
    }
    return n % 2 == 1;
  }

  /** The key of a logical line, unescaped as {@link Properties} reads it. */
  static String keyOf( String line ) {
    Properties one = parse( line );
    return one.isEmpty() ? null : one.stringPropertyNames().iterator().next();
  }

  static String escapeKey( String key ) {
    StringBuilder b = new StringBuilder();
    for ( char c : key.toCharArray() ) {
      switch ( c ) {
        case ' ', '=', ':', '#', '!', '\\' -> b.append( '\\' ).append( c );
        default -> appendChar( b, c );
      }
    }
    return b.toString();
  }

  static String escapeValue( String value ) {
    StringBuilder b = new StringBuilder();
    for ( int k = 0; k < value.length(); k++ ) {
      char c = value.charAt( k );
      if ( c == ' ' && k == 0 ) {
        b.append( "\\ " );
      } else if ( c == '\\' ) {
        b.append( "\\\\" );
      } else {
        appendChar( b, c );
      }
    }
    return b.toString();
  }

  private static void appendChar( StringBuilder b, char c ) {
    switch ( c ) {
      case '\n' -> b.append( "\\n" );
      case '\r' -> b.append( "\\r" );
      case '\t' -> b.append( "\\t" );
      case '\f' -> b.append( "\\f" );
      default -> b.append( c );
    }
  }
}
