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

package org.pentaho.platform.tray.launcher;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The server's own settings the bundled Tray needs or fills in: the server's address, the Tray page's settings
 * (helix-tray) and Studio Pipelines'. Only empty settings are filled; an administrator's values are never replaced.
 */
final class ServerSettings {

  private ServerSettings() {
  }

  /**
   * The server's address as workers fetch runs from it: fully-qualified-server-url, without the slash at the end. It
   * must be the same text the server checks a worker's claim against.
   */
  static String serverUrl( Path serverProperties ) throws IOException {
    Properties p = load( serverProperties );
    String url = p.getProperty( "fully-qualified-server-url", "" ).trim().replaceAll( "/+$", "" );
    if ( url.isEmpty() ) {
      throw new IOException( "fully-qualified-server-url isn't set in " + serverProperties );
    }
    if ( !usable( url ) ) {
      throw new IOException( "the server's fully-qualified-server-url (" + url + ") must be https, or an address of this "
        + "machine (localhost or 127.0.0.1), for the bundled worker to fetch runs from it" );
    }
    return url;
  }

  /** https, or this machine: what Tray and the worker accept. */
  static boolean usable( String url ) {
    try {
      URI u = new URI( url );
      if ( "https".equalsIgnoreCase( u.getScheme() ) ) {
        return true;
      }
      String host = u.getHost() == null ? "" : u.getHost().toLowerCase( Locale.ROOT );
      return "http".equalsIgnoreCase( u.getScheme() )
        && ( host.equals( "localhost" ) || host.equals( "[::1]" ) || host.matches( "127(\\.\\d{1,3}){3}" ) );
    } catch ( Exception e ) {
      return false;
    }
  }

  /**
   * The Tray another installation set up before (an upgrade), or null: the Tray page (helix-tray) or Studio Pipelines
   * already point to a Tray that isn't this one.
   */
  static String otherTray( Layout l, String ours ) throws IOException {
    if ( Files.isRegularFile( l.trayPluginSettings() ) ) {
      Properties p = load( l.trayPluginSettings() );
      String url = p.getProperty( "tray.url", "" ).trim().replaceAll( "/+$", "" );
      if ( "true".equalsIgnoreCase( p.getProperty( "tray.enabled", "" ).trim() ) && !url.isEmpty() && !url.equals( ours ) ) {
        return url;
      }
    }
    if ( Files.isRegularFile( l.pipelinesSettings() ) ) {
      String url = element( Files.readString( l.pipelinesSettings(), StandardCharsets.UTF_8 ), "tray-url" );
      url = url == null ? "" : url.trim().replaceAll( "/+$", "" );
      if ( !url.isEmpty() && !url.equals( ours ) ) {
        return url;
      }
    }
    return null;
  }

  /** Fills in the Tray page's settings when they are empty. True when the file changed. */
  static boolean fillTrayPage( Path file, String trayUrl, String adminToken ) throws IOException {
    if ( !Files.isRegularFile( file ) ) {
      return false; // the Tray page isn't installed; the next start fills it in once it is
    }
    String text = Files.readString( file, StandardCharsets.UTF_8 );
    Properties p = load( file );
    boolean enabled = "true".equalsIgnoreCase( p.getProperty( "tray.enabled", "" ).trim() );
    String url = p.getProperty( "tray.url", "" ).trim();
    String token = p.getProperty( "tray.adminToken", "" ).trim();
    if ( enabled && !url.isEmpty() && !token.isEmpty() ) {
      return false;
    }
    if ( !url.isEmpty() && !url.replaceAll( "/+$", "" ).equals( trayUrl ) ) {
      return false; // someone else's Tray: leave it
    }
    text = property( text, "tray.enabled", "true" );
    text = property( text, "tray.url", trayUrl );
    if ( token.isEmpty() ) {
      text = property( text, "tray.adminToken", adminToken );
    }
    OwnerOnly.write( file, text );
    return true;
  }

  /** Fills in Studio Pipelines' Tray settings when they are empty, and turns its runs on Tray on. */
  static boolean fillPipelines( Path file, String trayUrl, String submitToken ) throws IOException {
    if ( !Files.isRegularFile( file ) ) {
      return false;
    }
    String text = Files.readString( file, StandardCharsets.UTF_8 );
    String url = element( text, "tray-url" );
    String token = element( text, "tray-submit-token" );
    if ( url != null && !url.isBlank() ) {
      return false; // set by an administrator, or by an earlier start
    }
    text = element( text, "tray-url", trayUrl );
    if ( token == null || token.isBlank() ) {
      text = element( text, "tray-submit-token", submitToken );
    }
    text = element( text, "server-runs-enabled", "true" );
    OwnerOnly.write( file, text );
    return true;
  }

  static Properties load( Path file ) throws IOException {
    Properties p = new Properties();
    if ( Files.isRegularFile( file ) ) {
      try ( Reader r = new StringReader( Files.readString( file, StandardCharsets.UTF_8 ) ) ) {
        p.load( r );
      }
    }
    return p;
  }

  /** Replaces {@code key=...} in a properties text, keeping its comments, or adds the line. */
  static String property( String text, String key, String value ) {
    Pattern line = Pattern.compile( "(?m)^[ \\t]*" + Pattern.quote( key ) + "[ \\t]*[=:].*$" );
    String escaped = value.replace( "\\", "\\\\" );
    Matcher m = line.matcher( text );
    if ( m.find() ) {
      return text.substring( 0, m.start() ) + key + "=" + escaped + text.substring( m.end() );
    }
    return ( text.isEmpty() || text.endsWith( "\n" ) ? text : text + "\n" ) + key + "=" + escaped + "\n";
  }

  /** The text of {@code <name>...</name>}, or null when there is no such element. */
  static String element( String xml, String name ) {
    Matcher m = Pattern.compile( "<" + name + ">([^<]*)</" + name + ">|<" + name + "\\s*/>" ).matcher( xml );
    return m.find() ? ( m.group( 1 ) == null ? "" : unescape( m.group( 1 ) ) ) : null;
  }

  /** Sets {@code <name>value</name>}, or adds it before {@code </settings>}. */
  static String element( String xml, String name, String value ) {
    String set = "<" + name + ">" + escape( value ) + "</" + name + ">";
    Matcher m = Pattern.compile( "<" + name + ">[^<]*</" + name + ">|<" + name + "\\s*/>" ).matcher( xml );
    if ( m.find() ) {
      return xml.substring( 0, m.start() ) + set + xml.substring( m.end() );
    }
    int end = xml.lastIndexOf( "</settings>" );
    if ( end < 0 ) {
      throw new IllegalArgumentException( "not a settings file" );
    }
    return xml.substring( 0, end ) + "  " + set + "\n" + xml.substring( end );
  }

  private static String escape( String s ) {
    return s.replace( "&", "&amp;" ).replace( "<", "&lt;" ).replace( ">", "&gt;" );
  }

  private static String unescape( String s ) {
    return s.replace( "&lt;", "<" ).replace( "&gt;", ">" ).replace( "&amp;", "&" );
  }
}
