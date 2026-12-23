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

package org.pentaho.platform.web.http.api.resources;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts a report's pictures into its HTML page (CWBA-541), so the page saved to a cloud connection opens anywhere.
 *
 * <p>For such a run the report engine writes its pictures to the server's temporary folder and links them as
 * {@code <context>/helix-embed/<token>/<name>}, the token being random for the run ({@link #pattern}). Only those
 * links are replaced, and each only by:</p>
 * <ul>
 *   <li>a file directly in that folder, named as the engine names them (no path), written during this run;</li>
 *   <li>that is a PNG, JPEG or GIF by its first bytes.</li>
 * </ul>
 * <p>Nothing else is read: no other file, no URL, no link the report's own text holds. The page with its pictures
 * must stay under a size limit; a picture used twice counts twice.</p>
 */
final class HtmlPagePictures {
  static final String PATH = "helix-embed/";
  private static final Pattern NAME = Pattern.compile( "[A-Za-z0-9][A-Za-z0-9._-]{0,200}" );

  private final String token;
  private final File folder;
  private final long since;
  private final long maxBytes;

  /**
   * @param token    this run's random token
   * @param folder   the server's temporary folder, where the engine writes the pictures
   * @param since    when the run started (ms): older files are never read
   * @param maxBytes the largest page, pictures included
   */
  HtmlPagePictures( String token, File folder, long since, long maxBytes ) {
    if ( token == null || !token.matches( "[A-Za-z0-9]{16,64}" ) ) {
      throw new IllegalArgumentException( "bad token" );
    }
    this.token = token;
    this.folder = folder;
    this.since = since;
    this.maxBytes = maxBytes;
  }

  /** The engine's {@code content-handler-pattern} for the run: {0} is the picture's name. */
  static String pattern( String token ) {
    return PATH + token + "/{0}";
  }

  /** A link to one of this run's pictures, whatever the context path before it; group 1 is the name. */
  private Pattern link() {
    return Pattern.compile( "[^\"'()\\s<>=]*" + Pattern.quote( PATH + token + "/" ) + "([A-Za-z0-9][A-Za-z0-9._-]{0,200})" );
  }

  /**
   * The page with this run's pictures in it.
   *
   * @throws IOException with a sentence for the schedule's owner when a picture can't be used or the page is too large
   */
  byte[] embed( byte[] page ) throws IOException {
    if ( page.length > maxBytes ) {
      throw tooLarge( page.length );
    }
    // byte for byte: the links are ASCII, the rest is left as it is whatever its encoding
    String text = new String( page, StandardCharsets.ISO_8859_1 );
    Matcher m = link().matcher( text );
    StringBuilder out = new StringBuilder( text.length() );
    long size = page.length;
    int last = 0;
    while ( m.find() ) {
      String uri = dataUri( m.group( 1 ) );
      size += uri.length() - ( m.end() - m.start() );
      if ( size > maxBytes ) {
        throw tooLarge( size );
      }
      out.append( text, last, m.start() ).append( uri );
      last = m.end();
    }
    out.append( text, last, text.length() );
    return out.toString().getBytes( StandardCharsets.ISO_8859_1 );
  }

  /** This run's pictures the page links to, to delete after the run whatever its outcome. */
  List<File> picturesOf( byte[] page ) {
    Set<String> names = new LinkedHashSet<>();
    Matcher m = link().matcher( new String( page, StandardCharsets.ISO_8859_1 ) );
    while ( m.find() ) {
      names.add( m.group( 1 ) );
    }
    List<File> files = new ArrayList<>();
    for ( String name : names ) {
      File f = fileOf( name );
      if ( f != null ) {
        files.add( f );
      }
    }
    return files;
  }

  /** The picture's file, only directly in the folder and only of this run; null otherwise. */
  private File fileOf( String name ) {
    if ( !NAME.matcher( name ).matches() || name.contains( ".." ) ) {
      return null;
    }
    try {
      File dir = folder.getCanonicalFile();
      File f = new File( dir, name ).getCanonicalFile();
      if ( !dir.equals( f.getParentFile() ) || !f.isFile() || Files.isSymbolicLink( new File( dir, name ).toPath() ) ) {
        return null;
      }
      // a file system may keep times to the second
      return f.lastModified() + 2_000 < since ? null : f;
    } catch ( IOException e ) {
      return null;
    }
  }

  private String dataUri( String name ) throws IOException {
    File f = fileOf( name );
    if ( f == null ) {
      throw new IOException( "A picture of the report (" + name + ") isn't there any more, so nothing was saved." );
    }
    if ( f.length() > maxBytes ) {
      throw tooLarge( f.length() );
    }
    byte[] data;
    try ( InputStream in = Files.newInputStream( f.toPath() ) ) {
      data = in.readNBytes( (int) Math.min( maxBytes + 1, Integer.MAX_VALUE - 8 ) );
    }
    String type = typeOf( data );
    if ( type == null ) {
      throw new IOException( "A picture of the report isn't a PNG, JPEG or GIF, so it can't be put into the page; nothing was saved." );
    }
    return "data:" + type + ";base64," + Base64.getEncoder().encodeToString( data );
  }

  /** The picture's type by its first bytes: PNG, JPEG or GIF; null for anything else. */
  static String typeOf( byte[] d ) {
    if ( d.length >= 8 && ( d[ 0 ] & 0xff ) == 0x89 && d[ 1 ] == 'P' && d[ 2 ] == 'N' && d[ 3 ] == 'G'
      && d[ 4 ] == 0x0d && d[ 5 ] == 0x0a && d[ 6 ] == 0x1a && d[ 7 ] == 0x0a ) {
      return "image/png";
    }
    if ( d.length >= 3 && ( d[ 0 ] & 0xff ) == 0xff && ( d[ 1 ] & 0xff ) == 0xd8 && ( d[ 2 ] & 0xff ) == 0xff ) {
      return "image/jpeg";
    }
    if ( d.length >= 6 && d[ 0 ] == 'G' && d[ 1 ] == 'I' && d[ 2 ] == 'F' && d[ 3 ] == '8'
      && ( d[ 4 ] == '7' || d[ 4 ] == '9' ) && d[ 5 ] == 'a' ) {
      return "image/gif";
    }
    return null;
  }

  private IOException tooLarge( long size ) {
    return new IOException( "The HTML page with its pictures would be " + mb( size ) + " MB, more than the limit of "
      + mb( maxBytes ) + " MB, so nothing was saved. Choose PDF, or show fewer rows or pictures." );
  }

  private static String mb( long bytes ) {
    return String.valueOf( Math.max( 1, Math.round( bytes / ( 1024.0 * 1024.0 ) ) ) );
  }
}
