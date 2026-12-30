/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Tray page's own settings file, {@code system/helix-tray/tray.properties}, as the Administration form reads and
 * writes it (CWBA-901). The admin token is stored encrypted ({@code ENC:}) and is never given back: the form only
 * learns whether one is set. Other lines and comments in the file are kept. The proxy reads the file again on its next
 * request, so a saved change applies at once.
 */
final class TraySettings {

  static final int MAX_URL = 2000;
  static final int MAX_TOKEN = 4096;

  /** What the form shows. */
  static final class View {
    final boolean enabled;
    final String url;
    final boolean tokenSet;
    final int timeoutMs;

    View( boolean enabled, String url, boolean tokenSet, int timeoutMs ) {
      this.enabled = enabled;
      this.url = url;
      this.tokenSet = tokenSet;
      this.timeoutMs = timeoutMs;
    }
  }

  /** A change the form asks for; {@code adminToken} null keeps the saved one. */
  static final class Change {
    boolean enabled;
    String url;
    String adminToken;
    boolean removeToken;
    Integer timeoutMs;
  }

  /** A change that can't be saved: the field and what's wrong, in plain words. */
  static final class Invalid extends Exception {
    final String field;

    Invalid( String field, String message ) {
      super( message );
      this.field = field;
    }
  }

  private TraySettings() {
  }

  static Properties read( Path file ) throws IOException {
    Properties p = new Properties();
    if ( file != null && Files.isRegularFile( file ) ) {
      try ( StringReader r = new StringReader( Files.readString( file, StandardCharsets.UTF_8 ) ) ) {
        p.load( r );
      }
    }
    return p;
  }

  static View view( Properties p ) {
    String url = trim( p.getProperty( "tray.url" ) );
    int timeout = TrayProxyConfig.DEFAULT_TIMEOUT_MS;
    try {
      String t = trim( p.getProperty( "tray.timeoutMs" ) );
      if ( t != null ) {
        timeout = Integer.parseInt( t );
      }
    } catch ( NumberFormatException e ) {
      // shown as the default; the proxy reports the problem
    }
    return new View( "true".equalsIgnoreCase( trim( p.getProperty( "tray.enabled" ) ) ), url == null ? "" : url,
      trim( p.getProperty( "tray.adminToken" ) ) != null, timeout );
  }

  /** The saved URL, without a trailing slash, as the proxy compares it. */
  static String savedUrl( Properties p ) {
    String url = trim( p.getProperty( "tray.url" ) );
    return url == null ? null : stripSlash( url );
  }

  /** A Tray address the server may call: http or https with a host, no user info, query or fragment. */
  static String checkUrl( String raw ) throws Invalid {
    String url = trim( raw );
    if ( url == null ) {
      throw new Invalid( "url", "Enter Tray's address, for example https://tray.internal:8443." );
    }
    if ( url.length() > MAX_URL ) {
      throw new Invalid( "url", "The address is too long." );
    }
    try {
      URI uri = new URI( url );
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase( Locale.ROOT );
      if ( !scheme.equals( "http" ) && !scheme.equals( "https" ) ) {
        throw new Invalid( "url", "The address must start with http:// or https://." );
      }
      if ( uri.getHost() == null ) {
        throw new Invalid( "url", "The address has no host name." );
      }
      if ( uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null ) {
        throw new Invalid( "url", "Give only the address: no user name, ? or #." );
      }
    } catch ( java.net.URISyntaxException e ) {
      throw new Invalid( "url", "That isn't a valid address." );
    }
    return stripSlash( url );
  }

  static String checkToken( String raw ) throws Invalid {
    String token = raw == null ? null : raw.trim();
    if ( token == null || token.isEmpty() ) {
      throw new Invalid( "adminToken", "Enter Tray's admin key (tray.admin-token in Tray's settings)." );
    }
    if ( token.length() > MAX_TOKEN ) {
      throw new Invalid( "adminToken", "The key is too long." );
    }
    for ( int i = 0; i < token.length(); i++ ) {
      char c = token.charAt( i );
      if ( Character.isWhitespace( c ) || Character.isISOControl( c ) ) {
        throw new Invalid( "adminToken", "That doesn't look like a key: it has spaces or line breaks." );
      }
    }
    return token;
  }

  /**
   * Applies the change to the file's text and writes it, readable by the server's account only. A new address needs
   * the key typed again, so a saved key is never sent to an address it wasn't saved for.
   */
  static void save( Path file, Change change, UnaryOperator<String> encrypt ) throws Invalid, IOException {
    Properties saved = read( file );
    String url = change.url == null || change.url.trim().isEmpty() ? null : checkUrl( change.url );
    String token = change.adminToken == null ? null : checkToken( change.adminToken );
    boolean hasSavedToken = trim( saved.getProperty( "tray.adminToken" ) ) != null;
    if ( change.enabled ) {
      if ( url == null ) {
        throw new Invalid( "url", "Enter Tray's address, for example https://tray.internal:8443." );
      }
      boolean sameUrl = url.equals( savedUrl( saved ) );
      if ( token == null && ( change.removeToken || !hasSavedToken ) ) {
        throw new Invalid( "adminToken", "Enter Tray's admin key (tray.admin-token in Tray's settings)." );
      }
      if ( token == null && !sameUrl ) {
        throw new Invalid( "adminToken", "Enter the key again for the new address." );
      }
    }
    Integer timeout = change.timeoutMs;
    if ( timeout != null && ( timeout < 100 || timeout > 600_000 ) ) {
      throw new Invalid( "timeoutMs", "The timeout must be between 100 and 600000 milliseconds." );
    }

    String text = file != null && Files.isRegularFile( file ) ? Files.readString( file, StandardCharsets.UTF_8 ) : "";
    text = property( text, "tray.enabled", change.enabled ? "true" : "false" );
    text = property( text, "tray.url", url == null ? "" : url );
    if ( token != null ) {
      text = property( text, "tray.adminToken", encrypt.apply( token ) );
    } else if ( change.removeToken || ( url != null && !url.equals( savedUrl( saved ) ) ) ) {
      text = property( text, "tray.adminToken", "" );
    }
    if ( timeout != null ) {
      text = property( text, "tray.timeoutMs", Integer.toString( timeout ) );
    }
    writeOwnerOnly( file, text );
  }

  /** Sets {@code key=value} on its line, or adds the line; other lines stay as they are. */
  static String property( String text, String key, String value ) {
    Pattern line = Pattern.compile( "(?m)^[ \\t]*" + Pattern.quote( key ) + "[ \\t]*[=:].*$" );
    String escaped = value.replace( "\\", "\\\\" );
    Matcher m = line.matcher( text );
    if ( m.find() ) {
      return text.substring( 0, m.start() ) + key + "=" + escaped + text.substring( m.end() );
    }
    return ( text.isEmpty() || text.endsWith( "\n" ) ? text : text + "\n" ) + key + "=" + escaped + "\n";
  }

  private static void writeOwnerOnly( Path file, String text ) throws IOException {
    Files.createDirectories( file.getParent() );
    Path tmp = file.resolveSibling( file.getFileName() + ".tmp" );
    Files.deleteIfExists( tmp );
    Files.createFile( tmp );
    restrict( tmp );
    Files.write( tmp, text.getBytes( StandardCharsets.UTF_8 ), StandardOpenOption.TRUNCATE_EXISTING );
    Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    restrict( file );
  }

  private static void restrict( Path path ) throws IOException {
    PosixFileAttributeView posix = Files.getFileAttributeView( path, PosixFileAttributeView.class );
    if ( posix != null ) {
      posix.setPermissions( PosixFilePermissions.fromString( "rw-------" ) );
      return;
    }
    AclFileAttributeView acl = Files.getFileAttributeView( path, AclFileAttributeView.class );
    FileOwnerAttributeView owner = Files.getFileAttributeView( path, FileOwnerAttributeView.class );
    if ( acl == null || owner == null ) {
      throw new IOException( "can't limit who reads " + path );
    }
    acl.setAcl( List.of( AclEntry.newBuilder().setType( AclEntryType.ALLOW ).setPrincipal( owner.getOwner() )
      .setPermissions( EnumSet.allOf( AclEntryPermission.class ) ).build() ) );
  }

  private static String stripSlash( String url ) {
    String u = url;
    while ( u.endsWith( "/" ) ) {
      u = u.substring( 0, u.length() - 1 );
    }
    return u;
  }

  private static String trim( String s ) {
    if ( s == null ) {
      return null;
    }
    String t = s.trim();
    return t.isEmpty() ? null : t;
  }
}
